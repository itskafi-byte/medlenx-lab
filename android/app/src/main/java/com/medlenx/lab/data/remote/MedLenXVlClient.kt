package com.medlenx.lab.data.remote

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.medlenx.lab.BuildConfig
import com.medlenx.lab.data.model.VlScanResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed class VlOutcome {
    data class Success(val result: VlScanResult, val rawContent: String) : VlOutcome()
    data class Failure(
        val message: String,
        val retryable: Boolean = false,
        val httpCode: Int? = null,
        val providerMessage: String? = null,
        val reasoningRejected: Boolean = false,
        val keyFailover: Boolean = false,
    ) : VlOutcome()
    data object NoKey : VlOutcome()
}

/** Direct MedLenX VL access embeds an extractable API key in the APK. */
class MedLenXVlClient(
    private val httpClient: OkHttpClient,
    private val json: Json,
    private val apiKey: String = BuildConfig.MEDLENX_VL_API_KEY,
    private val keyMonitor: OpenRouterKeyMonitor? = null,
) {
    private fun redact(value: String, activeKey: String = apiKey): String {
        val keys = (1..5).mapNotNull { keyMonitor?.key(it) } + listOf(apiKey, activeKey)
        val withoutKey = keys.filter { it.isNotBlank() }.sortedByDescending { it.length }.fold(value) { text, key -> text.replace(key, "[REDACTED]") }
        val providerName = SERVICE_URL.substringAfter("https://").substringBefore('.')
        return withoutKey.replace(providerName, "MedLenX VL", ignoreCase = true)
    }
    val hasKey get() = keyMonitor?.hasConfiguredKeys() ?: apiKey.isNotBlank()
    val displayName get() = "MedLenX VL"

    suspend fun scanPrescription(bitmap: Bitmap): VlOutcome = withContext(Dispatchers.IO) {
        if (!hasKey) return@withContext VlOutcome.NoKey
        try {
            val fullImage = Base64.encodeToString(ImagePrep.bitmapUploadJpeg(bitmap), Base64.NO_WRAP)
            val payload = MedLenXVlScanProtocol.requestBody(fullImage)
            val monitor = keyMonitor
            if (monitor == null) {
                requestWithFallback(payload) { modelPayload -> requestModel(modelPayload) }
            } else {
                val selected = monitor.selected.value
                val slots = monitor.orderedSlots()
                if (slots.isEmpty()) return@withContext VlOutcome.Failure("All configured AI keys are cooling down. Try again shortly.", retryable = true)
                requestWithKeyFailover(slots, selected == 0 || monitor.autoFailover.value) { slot ->
                    requestWithFallback(payload) { modelPayload ->
                        val result = requestModel(modelPayload, monitor.key(slot))
                        if (result is VlOutcome.Failure && result.httpCode == 429) monitor.markRateLimited(slot)
                        if (result is VlOutcome.Failure && result.httpCode == 401) monitor.markInvalid(slot)
                        result
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            Log.e("MedLenXVlScan", "Image preparation error", e)
            VlOutcome.Failure("Not enough memory to prepare this image. Try a smaller photo.")
        } catch (e: Exception) {
            val message = redact(e.localizedMessage ?: e.toString())
            Log.e("MedLenXVlScan", "Image preparation error: $message")
            VlOutcome.Failure(message)
        }
    }

    internal suspend fun requestModel(payload: JsonObject, slotKey: String = apiKey): VlOutcome {
        try {
            val request = Request.Builder()
                .url(SERVICE_URL)
                .header("Authorization", "Bearer $slotKey")
                .header("HTTP-Referer", "https://medlenx.com")
                .header("X-Title", "MedLenX Lab")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            val response = httpClient.newCall(request).awaitBody()
            val problem = MedLenXVlErrors.fromResponse(json, response.body, response.code)
            if (!response.isSuccessful || problem != null) {
                // Redact before trimming so a key cannot be exposed by truncation.
                val rawProviderMessage = MedLenXVlErrors.providerMessage(json, response.body)
                val providerMessage = rawProviderMessage
                    ?.let { redact(it, slotKey) }?.replace(Regex("\\s+"), " ")?.trim()?.take(140)?.takeIf { it.isNotEmpty() }
                val dailyLimit = response.code == 429 &&
                    rawProviderMessage?.contains("free-models-per-day", ignoreCase = true) == true
                val retryable = response.code in setOf(404, 408, 429, 500, 502, 503, 504) && !dailyLimit
                Log.e("MedLenXVlScan", "HTTP ${response.code}; provider request failed")
                return VlOutcome.Failure(
                    message = problem?.message ?: "MedLenX VL request failed (HTTP ${response.code})",
                    retryable = retryable,
                    httpCode = response.code,
                    providerMessage = providerMessage,
                    reasoningRejected = response.code == 400 &&
                        rawProviderMessage?.contains("reasoning", ignoreCase = true) == true,
                    keyFailover = response.code == 401 || dailyLimit,
                )
            }
            return try {
                val text = MedLenXVlScanProtocol.assistantText(json, response.body)
                VlOutcome.Success(result = GeminiScanParser.parse(json, text), rawContent = text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("MedLenXVlScan", "HTTP ${response.code}; invalid scan response")
                VlOutcome.Failure("MedLenX VL returned an invalid scan response (HTTP ${response.code}).", true, response.code)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.e("MedLenXVlScan", "Network request failed")
            return VlOutcome.Failure("MedLenX VL network request failed.", retryable = true)
        } catch (e: Exception) {
            val message = redact(e.localizedMessage ?: e.toString(), slotKey)
            Log.e("MedLenXVlScan", "API Error: $message")
            return VlOutcome.Failure(message)
        }
    }

    companion object {
        private const val SERVICE_URL = "https://openrouter.ai/api/v1/chat/completions"
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(240, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS).build()
        fun defaultJson(): Json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true; explicitNulls = false }
    }
}

/** JSON contract for the OpenAI-compatible multimodal chat endpoint. */
internal object MedLenXVlScanProtocol {
    val MODELS = listOf(
        "google/gemma-4-31b-it:free",
        "google/gemma-4-26b-a4b-it:free",
        "nvidia/nemotron-3.5-super-vl:free",
        "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free",
        "openrouter/free",
    )
    private const val PROMPT = """Read this full prescription page. Extract all prescribed medicine lines under Rx in top-to-bottom order; ignore clinic headers, patient labels and doctor letterhead. Never output patient identifiers and never infer a manufacturer. Exclude dosage-form prefixes such as Tab, Tab., Fab, Cap, Syp, Inj, Drop, Cream, Gel, Oint, Susp, Spray and Inhaler from brand_name; put only the clean brand in brand_name, such as Diamicron MR, and use form for the dosage form. Use empty strings for unknown text and 0 confidence for illegible names. Return only a JSON object with every field shown, and a medicines array of any length: {"doctor":{"name":"","bmdc_no":"","qualifications":"","hospital":"","department":"","specialty":"","chamber":"","district":"","upazila":"","territory":""},"patient_info":{"masked":true,"note":"Patient identifiers masked"},"prescription_date":"","medicines":[{"brand_name":"","form":"","strength":"","frequency":"","duration":"","confidence":0.0}]}. Confidence must be between 0.0 and 1.0. Read only what is visible."""

    fun requestBody(fullImage: String): JsonObject = buildJsonObject {
        put("model", MODELS.first())
        put("reasoning", buildJsonObject { put("enabled", false) })
        put("temperature", 0.1)
        put("max_tokens", 4096)
        put("messages", buildJsonArray {
            add(buildJsonObject {
                put("role", "user")
                put("content", buildJsonArray {
                    add(buildJsonObject { put("type", "text"); put("text", PROMPT) })
                    add(buildJsonObject {
                        put("type", "image_url")
                        put("image_url", buildJsonObject { put("url", "data:image/jpeg;base64,$fullImage") })
                    })
                })
            })
        })
    }

    fun assistantText(json: Json, body: String): String {
        val root = json.parseToJsonElement(body) as? JsonObject ?: error("MedLenX VL returned an invalid response")
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
            ?: error("MedLenX VL returned no choices")
        val finish = (choice["finish_reason"] as? JsonPrimitive)?.contentOrNull
        check(finish == "stop") { "MedLenX VL did not complete the scan: $finish" }
        val message = choice["message"] as? JsonObject ?: error("MedLenX VL returned no message")
        val text = message["content"] as? JsonPrimitive ?: error("MedLenX VL returned no text")
        check(text.isString && text.content.isNotBlank()) { "MedLenX VL returned no text" }
        return text.content
    }
}

/** Account-wide failures may advance to another configured slot; other failures do not. */
internal suspend fun requestWithKeyFailover(
    slots: List<Int>, enabled: Boolean, attempt: suspend (Int) -> VlOutcome,
): VlOutcome {
    var last: VlOutcome = VlOutcome.NoKey
    for (slot in slots) {
        currentCoroutineContext().ensureActive()
        val outcome = attempt(slot)
        currentCoroutineContext().ensureActive()
        last = outcome
        if (outcome !is VlOutcome.Failure || !outcome.keyFailover || !enabled) return outcome
    }
    return last
}

/** Try the ordered models with the same image, stopping on account errors or cancellation. */
internal suspend fun requestWithFallback(
    payload: JsonObject,
    pause: suspend () -> Unit = { delay(1000) },
    attempt: suspend (JsonObject) -> VlOutcome,
): VlOutcome {
    suspend fun safeAttempt(body: JsonObject): VlOutcome = try {
        attempt(body)
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        VlOutcome.Failure("MedLenX VL network request failed.", retryable = true)
    }

    var lastHttpFailure: VlOutcome.Failure? = null
    var lastFailure: VlOutcome.Failure? = null
    for ((index, model) in MedLenXVlScanProtocol.MODELS.withIndex()) {
        if (index > 0) pause()
        currentCoroutineContext().ensureActive()
        val body = JsonObject(payload + ("model" to JsonPrimitive(model)))
        var outcome = safeAttempt(body)
        if (outcome is VlOutcome.Failure && outcome.httpCode != null) lastHttpFailure = outcome
        if (outcome is VlOutcome.Failure && outcome.reasoningRejected && body.containsKey("reasoning")) {
            currentCoroutineContext().ensureActive()
            outcome = safeAttempt(JsonObject(body - "reasoning"))
            if (outcome is VlOutcome.Failure && outcome.httpCode != null) lastHttpFailure = outcome
            if (outcome is VlOutcome.Failure && outcome.httpCode == 400) {
                outcome = outcome.copy(retryable = true)
            }
        }
        currentCoroutineContext().ensureActive()
        if (outcome !is VlOutcome.Failure) return outcome
        lastFailure = outcome
        if (!outcome.retryable) break
    }
    val failure = checkNotNull(lastFailure)
    val http = lastHttpFailure
    val details = http?.let {
        listOfNotNull("HTTP ${it.httpCode}", it.providerMessage ?: it.message).joinToString(": ")
    }
    return failure.copy(message = if (details != null) "MedLenX VL: $details" else failure.message)
}

internal data class HttpResult(val code: Int, val isSuccessful: Boolean, val body: String)

/** Close the response and cancel the underlying request when the coroutine is cancelled. */
internal suspend fun Call.awaitBody(): HttpResult = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(e)
        }
        override fun onResponse(call: Call, response: Response) {
            try {
                val result = response.use { HttpResult(it.code, it.isSuccessful, it.body?.string() ?: "") }
                continuation.resume(result)
            } catch (e: Exception) {
                continuation.resumeWithException(e)
            }
        }
    })
}

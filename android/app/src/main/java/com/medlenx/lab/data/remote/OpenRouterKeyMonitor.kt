package com.medlenx.lab.data.remote

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.TimeUnit

enum class KeyStatus { AVAILABLE, RATE_LIMITED, EXPIRED, INVALID, UNCONFIGURED, UNKNOWN }

data class KeyAvailability(
    val slotIndex: Int,
    val status: KeyStatus,
    val limitRemaining: Double? = null,
    val limit: Double? = null,
    val dailyUsed: Double? = null,
    val dailyLimit: Double? = null,
    val dailyRemaining: Double? = null,
    val expiresAt: String? = null,
    val lastCheckedEpochMs: Long = 0,
    val cooldownUntilEpochMs: Long = 0,
)

/** No credentials are included in observable state, persisted preferences or errors. */
class OpenRouterKeyMonitor(context: Context, keys: List<String>, httpClient: OkHttpClient, private val json: Json) {
    private val keys = (0 until 3).map { keys.getOrNull(it)?.trim().orEmpty() }
    private val prefs = context.applicationContext.getSharedPreferences("vl_key_availability", Context.MODE_PRIVATE)
    private val client = httpClient.newBuilder().callTimeout(12, TimeUnit.SECONDS).build()
    private val mutableSlots = MutableStateFlow(this.keys.mapIndexed { i, key -> load(i + 1, key) })
    val slots: StateFlow<List<KeyAvailability>> = mutableSlots
    private val mutableSelected = MutableStateFlow(prefs.getInt("selected", 0).let {
        if (it !in 0..3 || (it != 0 && this.keys[it - 1].isBlank())) 0 else it
    })
    val selected: StateFlow<Int> = mutableSelected
    private val mutableFailover = MutableStateFlow(prefs.getBoolean("auto_failover", true))
    val autoFailover: StateFlow<Boolean> = mutableFailover

    internal fun key(slot: Int): String = keys.getOrNull(slot - 1).orEmpty()
    fun select(slot: Int) {
        if (slot !in 0..3 || (slot != 0 && key(slot).isBlank())) return
        mutableSelected.value = slot
        prefs.edit().putInt("selected", slot).apply()
    }
    fun setAutoFailover(enabled: Boolean) {
        mutableFailover.value = enabled
        prefs.edit().putBoolean("auto_failover", enabled).apply()
    }
    fun hasConfiguredKeys(): Boolean = keys.any { it.isNotBlank() }
    fun orderedSlots(): List<Int> = orderKeySlots(mutableSlots.value, mutableSelected.value)

    @Synchronized private fun update(value: KeyAvailability) {
        val index = value.slotIndex - 1
        mutableSlots.value = mutableSlots.value.toMutableList().also { it[index] = value }
        val prefix = "slot_${value.slotIndex}_${keyFingerprint(keys[index])}_"
        prefs.edit().putString(prefix + "status", value.status.name)
            .putString(prefix + "limitRemaining", value.limitRemaining?.toString())
            .putString(prefix + "limit", value.limit?.toString())
            .putString(prefix + "dailyUsed", value.dailyUsed?.toString())
            .putString(prefix + "dailyLimit", value.dailyLimit?.toString())
            .putString(prefix + "dailyRemaining", value.dailyRemaining?.toString())
            .putString(prefix + "expiresAt", value.expiresAt)
            .putLong(prefix + "checked", value.lastCheckedEpochMs)
            .putLong(prefix + "cooldown", value.cooldownUntilEpochMs).apply()
    }
    @Synchronized fun markRateLimited(slot: Int) {
        val current = mutableSlots.value.getOrNull(slot - 1) ?: return
        update(current.copy(status = KeyStatus.RATE_LIMITED, cooldownUntilEpochMs = System.currentTimeMillis() + 60_000))
    }
    @Synchronized fun markInvalid(slot: Int) {
        val current = mutableSlots.value.getOrNull(slot - 1) ?: return
        update(current.copy(status = KeyStatus.INVALID))
    }
    suspend fun refresh() = withContext(Dispatchers.IO) {
        keys.forEachIndexed { index, key ->
            if (key.isBlank()) return@forEachIndexed
            val slot = index + 1
            val current = mutableSlots.value[index]
            val result = try {
                val request = Request.Builder().url("https://openrouter.ai/api/v1/key")
                    .header("Authorization", "Bearer $key").get().build()
                val response = client.newCall(request).awaitBody()
                parseKeyAvailability(json, response.body, response.code, slot, System.currentTimeMillis())
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { current.copy(status = KeyStatus.UNKNOWN, lastCheckedEpochMs = System.currentTimeMillis()) }
            // A quota refresh must not erase a cooldown observed by a concurrent scan.
            currentCoroutineContext().ensureActive()
            synchronized(this@OpenRouterKeyMonitor) {
                val latest = mutableSlots.value[index]
                val cooldown = maxOf(latest.cooldownUntilEpochMs, result.cooldownUntilEpochMs)
                val status = when {
                    latest.status == KeyStatus.INVALID && current.status != KeyStatus.INVALID -> KeyStatus.INVALID
                    cooldown > System.currentTimeMillis() && result.status == KeyStatus.AVAILABLE -> KeyStatus.RATE_LIMITED
                    else -> result.status
                }
                update(result.copy(status = status, cooldownUntilEpochMs = cooldown))
            }
        }
    }
    private fun load(slot: Int, key: String): KeyAvailability {
        if (key.isBlank()) return KeyAvailability(slot, KeyStatus.UNCONFIGURED)
        val prefix = "slot_${slot}_${keyFingerprint(key)}_"
        val status = runCatching { KeyStatus.valueOf(prefs.getString(prefix + "status", "UNKNOWN") ?: "UNKNOWN") }.getOrDefault(KeyStatus.UNKNOWN)
        fun number(name: String) = prefs.getString(prefix + name, null)?.toDoubleOrNull()
        return KeyAvailability(slot, status, number("limitRemaining"), number("limit"), number("dailyUsed"),
            number("dailyLimit"), number("dailyRemaining"), prefs.getString(prefix + "expiresAt", null),
            prefs.getLong(prefix + "checked", 0), prefs.getLong(prefix + "cooldown", 0))
    }
}

/** Numbered slot one overrides the legacy key; empty slots retain their indices. */
internal fun resolveConfiguredKeySlots(numbered: List<String>, legacy: String): List<String> =
    (0 until 3).map { index -> numbered.getOrNull(index)?.trim().orEmpty().ifBlank {
        if (index == 0) legacy.trim() else ""
    } }

internal fun keyFingerprint(key: String): String = MessageDigest.getInstance("SHA-256")
    .digest(key.toByteArray(Charsets.UTF_8)).take(8).joinToString("") { byte ->
        val n = byte.toInt() and 0xff
        "0123456789abcdef"[n shr 4].toString() + "0123456789abcdef"[n and 15]
    }

internal fun parseKeyAvailability(json: Json, body: String, code: Int, slot: Int, now: Long): KeyAvailability {
    val data = runCatching { (json.parseToJsonElement(body) as? JsonObject)?.get("data") as? JsonObject }.getOrNull()
    fun num(obj: JsonObject?, name: String): Double? = (obj?.get(name) as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
    val daily = data?.get("free_model_daily_requests") as? JsonObject
    val used = num(daily, "used") ?: num(daily, "usage") ?: num(data, "free_model_daily_requests")
    val limit = num(daily, "limit") ?: num(data, "free_model_daily_limit")
    val remaining = num(daily, "remaining") ?: if (limit != null && used != null) (limit - used).coerceAtLeast(0.0) else null
    val rawExpiry = (data?.get("expires_at") as? JsonPrimitive)?.contentOrNull
    val parsedExpiry = rawExpiry?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val expires = parsedExpiry?.toString()
    val expiry = parsedExpiry?.toEpochMilli()
    val status = when {
        code == 401 -> KeyStatus.INVALID
        code == 429 -> KeyStatus.RATE_LIMITED
        code !in 200..299 || data == null -> KeyStatus.UNKNOWN
        expiry != null && expiry <= now -> KeyStatus.EXPIRED
        remaining != null && remaining <= 0 -> KeyStatus.RATE_LIMITED
        else -> KeyStatus.AVAILABLE
    }
    return KeyAvailability(slot, status, num(data, "limit_remaining"), num(data, "limit"), used, limit, remaining, expires, now,
        if (code == 429) now + 60_000 else 0)
}

internal fun orderKeySlots(slots: List<KeyAvailability>, selected: Int, now: Long = System.currentTimeMillis()): List<Int> {
    val configured = slots.filter { it.slotIndex in 1..3 && it.status != KeyStatus.UNCONFIGURED }
    val sorted = configured.sortedWith(compareBy<KeyAvailability> {
        when {
            it.cooldownUntilEpochMs > now -> 3
            it.expiresAt?.let { date -> runCatching { Instant.parse(date).toEpochMilli() <= now }.getOrDefault(false) } == true -> 2
            it.status == KeyStatus.AVAILABLE -> 0
            it.status == KeyStatus.UNKNOWN || (it.status == KeyStatus.RATE_LIMITED && it.cooldownUntilEpochMs in 1..now) -> 1
            else -> 2
        }
    }.thenByDescending { it.dailyRemaining ?: Double.NEGATIVE_INFINITY }
        .thenBy { it.expiresAt?.let { date -> runCatching { Instant.parse(date).toEpochMilli() }.getOrNull() } ?: Long.MAX_VALUE }
        .thenBy { it.slotIndex })
    val ready = sorted.filter { it.cooldownUntilEpochMs <= now }
    return if (selected == 0 || configured.none { it.slotIndex == selected }) ready.map { it.slotIndex }
    else listOf(selected) + ready.filter { it.slotIndex != selected }.map { it.slotIndex }
}

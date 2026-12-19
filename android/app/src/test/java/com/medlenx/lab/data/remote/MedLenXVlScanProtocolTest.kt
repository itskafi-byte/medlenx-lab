package com.medlenx.lab.data.remote

import kotlinx.serialization.json.Json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import com.medlenx.lab.data.model.VlScanResult
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MedLenXVlScanProtocolTest {
    @Test fun payloadContainsOneFullImage() {
        val body = MedLenXVlScanProtocol.requestBody("FULL")
        assertEquals("google/gemma-4-31b-it:free", body.getValue("model").jsonPrimitive.content)
        assertEquals("false", body.getValue("reasoning").jsonObject.getValue("enabled").jsonPrimitive.content)
        val message = body.getValue("messages").jsonArray.single().jsonObject
        assertEquals("user", message.getValue("role").jsonPrimitive.content)
        val parts = message.getValue("content").jsonArray
        assertEquals(2, parts.size)
        assertEquals(setOf("model", "messages", "temperature", "max_tokens", "reasoning"), body.keys)
        assertEquals("0.1", body.getValue("temperature").jsonPrimitive.content)
        assertEquals("4096", body.getValue("max_tokens").jsonPrimitive.content)
        assertEquals(setOf("role", "content"), message.keys)
        assertEquals(setOf("type", "text"), parts[0].jsonObject.keys)
        assertEquals("text", parts[0].jsonObject.getValue("type").jsonPrimitive.content)
        assertTrue(parts[0].jsonObject.getValue("text").jsonPrimitive.content.contains("prescription_date"))
        parts.drop(1).forEach { part ->
            assertEquals(setOf("type", "image_url"), part.jsonObject.keys)
            assertEquals(setOf("url"), part.jsonObject.getValue("image_url").jsonObject.keys)
        }
        val urls = parts.filter { it.jsonObject.getValue("type").jsonPrimitive.content == "image_url" }
            .map { it.jsonObject.getValue("image_url").jsonObject.getValue("url").jsonPrimitive.content }
        assertEquals(listOf("data:image/jpeg;base64,FULL"), urls)
    }

    @Test fun fullChainPreservesImageAndStopsOnFinalSuccess() = runBlocking {
        val payload = MedLenXVlScanProtocol.requestBody("FULL")
        val calls = mutableListOf<kotlinx.serialization.json.JsonObject>()
        val success = VlOutcome.Success(VlScanResult(), "{}")
        var pauses = 0
        val result = requestWithFallback(payload, { pauses++ }) { request ->
            calls.add(request)
            if (calls.size == 5) success else VlOutcome.Failure("failed", retryable = true)
        }
        assertEquals(success, result)
        assertEquals(listOf("google/gemma-4-31b-it:free", "google/gemma-4-26b-a4b-it:free",
            "nvidia/nemotron-3.5-super-vl:free", "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free",
            "openrouter/free"), calls.map { it.getValue("model").jsonPrimitive.content })
        assertEquals(4, pauses)
        assertTrue(calls.all { it.getValue("messages") == payload.getValue("messages") })
    }

    @Test fun networkExceptionAdvancesToNextModel() = runBlocking {
        var calls = 0
        val success = VlOutcome.Success(VlScanResult(), "{}")
        val result = requestWithFallback(MedLenXVlScanProtocol.requestBody("FULL"), {}) {
            if (++calls == 1) throw java.io.IOException("timeout") else success
        }
        assertEquals(success, result)
        assertEquals(2, calls)
    }

    @Test fun cancellationNeverStartsFallback() = runBlocking {
        var calls = 0
        try {
            requestWithFallback(MedLenXVlScanProtocol.requestBody("FULL"), {}) {
                calls++; throw CancellationException("cancelled")
            }
            throw AssertionError("Expected cancellation")
        } catch (_: CancellationException) { assertEquals(1, calls) }
    }

    @Test fun cancellationDuringFallbackDelayNeverStartsFallback() = runBlocking {
        val primaryFailed = CompletableDeferred<Unit>()
        var calls = 0
        val job = launch {
            requestWithFallback(MedLenXVlScanProtocol.requestBody("FULL"), {
                primaryFailed.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }) { calls++; VlOutcome.Failure("failed", retryable = true) }
        }
        primaryFailed.await()
        job.cancelAndJoin()
        assertEquals(1, calls)
    }

    @Test fun extractsResponseTextWithoutChangingFencedJson() {
        val content = "```json\n{\"ok\":true}\n```"
        val body = """{"choices":[{"finish_reason":"stop","message":{"content":${JsonPrimitive(content)}}}]}"""
        assertEquals(content, MedLenXVlScanProtocol.assistantText(Json, body))
    }

    @Test fun passesExtractedFencedResponseToExistingParser() {
        val content = """```json
{"doctor":{"name":"","bmdc_no":"","qualifications":"","hospital":"","department":"","specialty":"","chamber":"","district":"","upazila":"","territory":""},"patient_info":{"masked":true,"note":"masked"},"prescription_date":"","medicines":[{"brand_name":"Napa","form":"","strength":"","frequency":"","duration":"","confidence":0.9}]}
```"""
        val body = """{"choices":[{"finish_reason":"stop","message":{"content":${JsonPrimitive(content)}}}]}"""
        val parsed = GeminiScanParser.parse(Json, MedLenXVlScanProtocol.assistantText(Json, body))
        assertEquals("Napa", parsed.medicines.single().brandName)
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsTruncatedResponse() {
        MedLenXVlScanProtocol.assistantText(Json, """{"choices":[{"finish_reason":"length","message":{"content":"{}"}}]}""")
    }
}

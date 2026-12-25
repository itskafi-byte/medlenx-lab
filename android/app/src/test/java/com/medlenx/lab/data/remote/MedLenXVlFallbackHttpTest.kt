package com.medlenx.lab.data.remote

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MedLenXVlFallbackHttpTest {
    private val content = """{"doctor":{"name":"","bmdc_no":"","qualifications":"","hospital":"","department":"","specialty":"","chamber":"","district":"","upazila":"","territory":""},"patient_info":{"masked":true,"note":""},"prescription_date":"","medicines":[{"brand_name":"Napa","form":"","strength":"","frequency":"","duration":"","confidence":0.9}]}"""
    private val success = """{"choices":[{"finish_reason":"stop","message":{"content":${JsonPrimitive(content)}}}]}"""

    private suspend fun runResponses(responses: List<Pair<Int, String>>): Pair<VlOutcome, List<JsonObject>> {
        val requests = mutableListOf<JsonObject>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("Bearer secret-test-key", request.header("Authorization"))
            val buffer = Buffer()
            checkNotNull(request.body).writeTo(buffer)
            requests.add(Json.parseToJsonElement(buffer.readUtf8()) as JsonObject)
            val (code, body) = responses[requests.size - 1]
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("test")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val client = MedLenXVlClient(http, Json, "secret-test-key")
        val result = requestWithFallback(MedLenXVlScanProtocol.requestBody("FULL"), {}) { client.requestModel(it) }
        return result to requests
    }

    @Test fun parseFailureAndHttpErrorsReachFinalRouter() = runBlocking {
        val invalid = """{"choices":[{"finish_reason":"stop","message":{"content":"not json"}}]}"""
        val (result, requests) = runResponses(listOf(200 to invalid, 404 to "{}", 429 to "{}", 503 to "{}", 200 to success))
        assertTrue(result is VlOutcome.Success)
        assertEquals(MedLenXVlScanProtocol.MODELS, requests.map { it.getValue("model").jsonPrimitive.content })
        assertTrue(requests.all { it.getValue("messages") == requests.first().getValue("messages") })
    }

    @Test fun retryableHttpCodesAndNonStopFinishAdvance() = runBlocking {
        for (code in listOf(404, 408, 429, 500, 502, 503, 504)) {
            val (result, requests) = runResponses(listOf(code to "{}", 200 to success))
            assertTrue(result is VlOutcome.Success)
            assertEquals(2, requests.size)
        }
        val truncated = """{"choices":[{"finish_reason":"length","message":{"content":"{}"}}]}"""
        val (result, requests) = runResponses(listOf(200 to truncated, 200 to success))
        assertTrue(result is VlOutcome.Success)
        assertEquals(2, requests.size)
    }

    @Test fun secondReasoningRejectionMovesToNextModel() = runBlocking {
        val rejection = """{"error":{"message":"reasoning parameter unsupported"}}"""
        val (result, requests) = runResponses(listOf(400 to rejection, 400 to rejection, 200 to success))
        assertTrue(result is VlOutcome.Success)
        assertEquals(3, requests.size)
        assertEquals(requests[0].getValue("model"), requests[1].getValue("model"))
        assertEquals(MedLenXVlScanProtocol.MODELS[1], requests[2].getValue("model").jsonPrimitive.content)
        assertTrue(requests[2].containsKey("reasoning"))
    }

    @Test fun authenticationBudgetAndDailyLimitFailFastAndRedact() = runBlocking {
        for ((code, message) in listOf(401 to "secret-test-key invalid", 402 to "credit exhausted", 429 to "free-models-per-day exhausted")) {
            val (result, requests) = runResponses(listOf(code to """{"error":{"message":${JsonPrimitive(message)}}}"""))
            assertEquals(1, requests.size)
            val failure = result as VlOutcome.Failure
            assertEquals(code != 402, failure.keyFailover)
            val text = failure.message
            assertTrue(text.contains("HTTP $code"))
            assertFalse(text.contains("secret-test-key"))
            if (code == 429) assertTrue(text.contains("free-models-per-day"))
        }
    }

    @Test fun reasoningRejectionRetriesSameModelWithoutReasoning() = runBlocking {
        val (result, requests) = runResponses(listOf(400 to """{"error":{"message":"reasoning parameter is unsupported"}}""", 200 to success))
        assertTrue(result is VlOutcome.Success)
        assertEquals(2, requests.size)
        assertEquals(requests[0].getValue("model"), requests[1].getValue("model"))
        assertTrue(requests[0].containsKey("reasoning"))
        assertFalse(requests[1].containsKey("reasoning"))
        assertEquals(requests[0].getValue("messages"), requests[1].getValue("messages"))
    }

    @Test fun lastHttpErrorIsTrimmedAndRedacted() = runBlocking {
        val body = """{"error":{"message":${JsonPrimitive("secret-test-key " + "x".repeat(200))}}}"""
        val (result, requests) = runResponses(List(5) { 503 to body })
        assertEquals(5, requests.size)
        val message = (result as VlOutcome.Failure).message
        assertTrue(message.contains("HTTP 503"))
        assertTrue(message.contains("[REDACTED]"))
        assertFalse(message.contains("secret-test-key"))
        assertTrue(message.substringAfter("HTTP 503: ").length <= 140)
    }
}

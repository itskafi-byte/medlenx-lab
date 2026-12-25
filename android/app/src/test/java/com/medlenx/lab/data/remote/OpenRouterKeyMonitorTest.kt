package com.medlenx.lab.data.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenRouterKeyMonitorTest {
    @Test fun threeChannelsUseLegacyFallbackOnlyForFirst() {
        assertEquals(listOf("legacy", "", ""), resolveConfiguredKeySlots(emptyList(), "legacy"))
        assertEquals(listOf("one", "two", "three"),
            resolveConfiguredKeySlots(listOf("one", "two", "three", "ignored", "ignored"), "legacy"))
        assertEquals(listOf("legacy", "two", ""), resolveConfiguredKeySlots(listOf(" ", "two", ""), "legacy"))
    }

    @Test fun parsesQuotaLimitsAndExpiration() {
        val body = """{"data":{"limit":50,"limit_remaining":12.5,"expires_at":"2099-01-01T00:00:00Z","free_model_daily_requests":{"used":2,"limit":50}}}"""
        val result = parseKeyAvailability(Json, body, 200, 1, 1_000)
        assertEquals(KeyStatus.AVAILABLE, result.status)
        assertEquals(12.5, result.limitRemaining!!, 0.0)
        assertEquals(50.0, result.limit!!, 0.0)
        assertEquals(2.0, result.dailyUsed!!, 0.0)
        assertEquals(50.0, result.dailyLimit!!, 0.0)
        assertEquals(48.0, result.dailyRemaining!!, 0.0)
        assertEquals("2099-01-01T00:00:00Z", result.expiresAt)
        assertEquals(1_000L, result.lastCheckedEpochMs)
        assertEquals(KeyStatus.EXPIRED, parseKeyAvailability(Json, """{"data":{"expires_at":"2000-01-01T00:00:00Z"}}""", 200, 1, 2_000_000_000_000).status)
        assertEquals(KeyStatus.INVALID, parseKeyAvailability(Json, "{}", 401, 1, 1000).status)
        val limited = parseKeyAvailability(Json, "{}", 429, 1, 1000)
        assertEquals(KeyStatus.RATE_LIMITED, limited.status)
        assertTrue(limited.cooldownUntilEpochMs > 1000)
        assertEquals(KeyStatus.UNKNOWN, parseKeyAvailability(Json, "{}", 200, 1, 1000).status)
    }

    @Test fun orderingHonorsSelectionAvailabilityQuotaAndCooldown() {
        val slots = listOf(
            KeyAvailability(1, KeyStatus.AVAILABLE, dailyRemaining = 5.0),
            KeyAvailability(2, KeyStatus.AVAILABLE, dailyRemaining = 20.0),
            KeyAvailability(3, KeyStatus.RATE_LIMITED, cooldownUntilEpochMs = 2000),
        )
        assertEquals(listOf(2, 1), orderKeySlots(slots, 0, 1000))
        assertEquals(listOf(3, 2, 1), orderKeySlots(slots, 3, 1000))
    }

    @Test fun failoverCanReachTheThirdChannel() = runBlocking {
        val attempts = mutableListOf<Int>()
        val success = VlOutcome.Success(com.medlenx.lab.data.model.VlScanResult(), "{}")
        val result = requestWithKeyFailover(listOf(1, 2, 3), true) { channel ->
            attempts.add(channel)
            if (channel < 3) VlOutcome.Failure("unavailable", keyFailover = true) else success
        }
        assertEquals(success, result)
        assertEquals(listOf(1, 2, 3), attempts)
    }

    @Test fun keyFailoverStopsForDisabledAndNonKeyErrorsAndPreservesCancellation() = runBlocking {
        val accountFailure = VlOutcome.Failure("account", keyFailover = true)
        val ordinaryFailure = VlOutcome.Failure("model", keyFailover = false)
        val calls = mutableListOf<Int>()
        val result = requestWithKeyFailover(listOf(1, 2, 3), true) { slot ->
            calls.add(slot)
            if (slot == 1) accountFailure else ordinaryFailure
        }
        assertEquals(ordinaryFailure, result)
        assertEquals(listOf(1, 2), calls)
        calls.clear()
        requestWithKeyFailover(listOf(1, 2), false) { calls.add(it); accountFailure }
        assertEquals(listOf(1), calls)
        calls.clear()
        try {
            requestWithKeyFailover(listOf(1, 2), true) { calls.add(it); throw CancellationException() }
            throw AssertionError("expected cancellation")
        } catch (_: CancellationException) { assertEquals(listOf(1), calls) }
        assertFalse(keyFingerprint("sample-value").contains("sample-value"))
    }
}

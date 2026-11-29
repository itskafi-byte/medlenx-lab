package com.medlenx.lab.data.repo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldRoutingTest {
    @Test fun reassignedManagerIsUnroutableWithoutRerouting() {
        assertTrue(FieldRouting.formerManager("co", "old", "co", "new"))
        assertFalse(FieldRouting.formerManager("co", "new", "co", "new"))
        assertFalse(FieldRouting.formerManager("other", "old", "co", "new"))
        assertFalse(FieldRouting.formerManager("co", "old", "co", null))
    }
}

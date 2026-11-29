package com.medlenx.lab.data.repo

import org.junit.Assert.*
import org.junit.Test

class PrescriptionFingerprintTest {
    private fun scan(id: String, name: String = "Dr. Rakibul Islam", time: Long = 100000L,
                     names: List<String> = listOf("Diamicron MR", "Cipricin", "Monas", "Seclo", "Brufen")) =
        PrescriptionFingerprint.Scan(id, "mpo", name, names.map { PrescriptionFingerprint.Medicine(it) }, time)

    @Test fun matchesRephotographedContentWithPrefixesAndOcrDifference() {
        val original = scan("a")
        val repeat = scan("b", "Prof Rakibul Islam", 110000L, listOf("Fab Diamicron MR", "Ciplocin", "Monas", "Seclo", "Brufen"))
        assertTrue(PrescriptionFingerprint.contentMatches(original, repeat))
        assertEquals(PrescriptionFingerprint.digest(original), PrescriptionFingerprint.digest(original.copy(scanId = "other")))
    }

    @Test fun rejectsOtherDoctorsAndLowOverlap() {
        assertFalse(PrescriptionFingerprint.contentMatches(scan("a"), scan("b", "Dr Other Doctor")))
        assertFalse(PrescriptionFingerprint.contentMatches(scan("a"), scan("b", names = listOf("Napa", "Ace", "Monas"))))
        assertFalse(PrescriptionFingerprint.contentMatches(scan("a"), scan("b").copy(creatorUid = "other")))
    }

    @Test fun reconciliationIsChronologicalAndOneToOne() {
        val a = scan("a", time = 100000L); val b = scan("b", time = 110000L); val c = scan("c", time = 120000L)
        assertEquals(mapOf("b" to "a", "c" to "a"), PrescriptionFingerprint.reconcile(listOf(c, b, a)))
        assertTrue(PrescriptionFingerprint.overlap(listOf(PrescriptionFingerprint.Medicine("Monas"), PrescriptionFingerprint.Medicine("Monas")), listOf(PrescriptionFingerprint.Medicine("Monas"))) < .7)
    }
}

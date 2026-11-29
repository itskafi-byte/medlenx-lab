package com.medlenx.lab.data.repo

import org.junit.Assert.assertEquals
import org.junit.Test

class DoctorGroupingTest {
    @Test fun blankSpecialtyDoesNotSplitSameDoctor() {
        val names = listOf("Dr. Rakibul Islam", "DR Rakibul   Islam", "rakibul islam")
        assertEquals(1, names.map(DoctorGrouping::key).distinct().size)
        assertEquals("Pediatrics", DoctorGrouping.specialty(listOf("Pediatrics", "", "pediatrics")))
        val groups = DoctorGrouping.summarize(names.zip(listOf("Pediatrics", "Pediatrics", "")))
        assertEquals(1, groups.size)
        assertEquals(3, groups.single().count)
        assertEquals("Pediatrics", groups.single().specialty)
    }
    @Test fun multiIdLeaderboardGroupingRetainsAllPrescriptions() {
        val rows = listOf(
            DoctorGrouping.Snapshot("Dr. Rakibul Islam", "Pediatrics", 11L, listOf("rx1", "rx2")),
            DoctorGrouping.Snapshot("rakibul islam", "", 22L, listOf("rx3")),
        )
        val group = DoctorGrouping.group(rows).single()
        assertEquals(listOf(11L, 22L), group.doctorIds)
        assertEquals("Pediatrics", group.specialty)
        val drilldown = rows.filter { DoctorGrouping.matches(it.name, group.key) }.flatMap { it.value }
        assertEquals(listOf("rx1", "rx2", "rx3"), drilldown)
    }
    @Test fun specialtyTieIsDeterministic() {
        assertEquals("Cardiology", DoctorGrouping.specialty(listOf("Neurology", "Cardiology", "")))
    }
}

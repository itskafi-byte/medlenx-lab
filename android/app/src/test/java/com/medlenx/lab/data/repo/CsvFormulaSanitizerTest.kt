package com.medlenx.lab.data.repo

import com.medlenx.lab.data.local.RecentMedicineRow
import com.medlenx.lab.data.export.ExportDocuments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvFormulaSanitizerTest {

    @Test
    fun sanitizeFormula_prefixesDangerousLeadingCharactersOnly() {
        assertEquals("'=SUM(A1:A2)", PyCsv.sanitizeFormula("=SUM(A1:A2)"))
        assertEquals("'  +cmd|' /C calc'!A0", PyCsv.sanitizeFormula("  +cmd|' /C calc'!A0"))
        assertEquals("'-2+3", PyCsv.sanitizeFormula("-2+3"))
        assertEquals("'@IMPORTXML()", PyCsv.sanitizeFormula("@IMPORTXML()"))
        assertEquals("'\tmalicious", PyCsv.sanitizeFormula("\tmalicious"))
        assertEquals("Napa Extra 500mg", PyCsv.sanitizeFormula("Napa Extra 500mg"))
        assertEquals("Square Pharmaceuticals PLC", PyCsv.sanitizeFormula("Square Pharmaceuticals PLC"))
        assertEquals("", PyCsv.sanitizeFormula(""))
    }

    @Test
    fun itemsToCsv_and_recentMedicinesCsv_neutralizeFormulaPayloads() {
        val line = RxAuditLine(
            brand = "=HYPERLINK(\"http://evil\")",
            strength = "+500mg",
            type = "Tablet",
            generic = "@Paracetamol",
            company = "-ACME",
            confidencePercent = 92,
        )
        val rxCsv = RxAudit.itemsToCsv(listOf(line), ownCompany = "Square")
        assertTrue(rxCsv.contains("\"'=HYPERLINK(\"\"http://evil\"\")\""))
        assertTrue(rxCsv.contains("'+500mg"))
        assertTrue(rxCsv.contains("'@Paracetamol"))
        assertTrue(rxCsv.contains("'-ACME"))

        val recent = RecentMedicineRow(
            createdAt = 1_700_000_000_000L,
            mrId = "=MR1",
            doctorName = "+Dr. Evil",
            doctorSpecialty = "@Cardiology",
            brandName = "-Monas",
            generic = "Montelukast",
            companyName = "=ACME",
            dosageForm = "Tablet",
            strength = "10mg",
            dosage = "0+0+1",
            confidenceScore = 0.95,
            companyVerified = true,
            district = "Dhaka",
            upazila = "Dhanmondi",
            territory = "Dhanmondi-1",
            prescriptionId = 42L,
        )
        val recentCsv = ExportDocuments.recentMedicinesCsv(listOf(recent))
        assertTrue(recentCsv.contains("'=MR1"))
        assertTrue(recentCsv.contains("'+Dr. Evil"))
        assertTrue(recentCsv.contains("'@Cardiology"))
        assertTrue(recentCsv.contains("'-Monas"))
        assertTrue(recentCsv.contains("'=ACME"))
    }
}

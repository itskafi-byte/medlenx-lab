package com.medlenx.lab.data.repo

import com.medlenx.lab.data.local.CompanyShareRow
import com.medlenx.lab.data.local.MostPrescribedRow
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class AnalyticsDenominatorTest {
    @Test fun bundledAliasesShareTheSameDenominator() {
        val file = listOf(File("src/main/assets/manufacturer_aliases.json"), File("android/app/src/main/assets/manufacturer_aliases.json")).first { it.exists() }
        val entries = Json.parseToJsonElement(file.readText()).jsonArray
        val aliases = entries.flatMap { entry ->
            val obj = entry.jsonObject
            val canonical = obj.getValue("canonical").jsonPrimitive.content
            (obj.getValue("aliases").jsonArray.map { it.jsonPrimitive.content } + canonical)
                .map { it.trim().lowercase(Locale.ROOT) to canonical }
        }.toMap()
        val names = listOf("ACME Lab", "acme laboratories ltd.", "Square")
        val companies = names.map { CompanyAliases.canonical(it, aliases) }
        assertEquals(companies[0], companies[1])
        val rows = companies.groupingBy { it }.eachCount().map { CompanyShareRow(it.key, it.value) }
        val companyShare = AnalyticsMetrics.companyShare(rows, minPercent = 0.0)
        val bar = AnalyticsMetrics.mostPrescribed(listOf(MostPrescribedRow("Brand", "", companies[0], 2)), companies.size).single()
        assertEquals(companyShare.first { it.company == companies[0] }.percentage, bar.marketSharePercent, 0.001)
        assertEquals("66.7%", String.format(Locale.US, "%.1f%%", bar.marketSharePercent))
    }
    @Test fun sharesUseIdentifiedPopulationRatherThanTopPage() {
        val bars = AnalyticsMetrics.mostPrescribed(listOf(MostPrescribedRow("Monas", "", "ACME", 3)), 28)
        assertEquals(10.7, bars.single().marketSharePercent, 0.001)
        val companies = AnalyticsMetrics.companyShare(listOf(CompanyShareRow("ACME", 7), CompanyShareRow("Other", 21), CompanyShareRow("Unknown", 9)))
        assertEquals(25.0, companies.first { it.company == "ACME" }.percentage, 0.001)
    }
}

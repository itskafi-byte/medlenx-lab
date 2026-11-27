package com.medlenx.lab.ui.screens.field

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.medlenx.lab.ui.components.PrimaryAction
import androidx.compose.material3.ExperimentalMaterial3Api
import com.medlenx.lab.ui.components.EnterpriseCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.flowOf

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FieldWorkScreen(vm: FieldWorkViewModel) {
    val session by vm.graph.deviceState.memberSession.collectAsState()
    val member = session?.takeIf { it.uid == vm.uid } ?: vm.captureMember()
    val company = member?.companyId.orEmpty()
    val day = LocalDate.now()
    val start = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val end = day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val callsFlow = remember(vm.uid, company) { if (company.isBlank()) flowOf(emptyList()) else vm.dao.callsForMpo(vm.uid, company) }
    val pharmacyFlow = remember(vm.uid, company) { if (company.isBlank()) flowOf(emptyList()) else vm.dao.pharmacyForMpo(vm.uid, company) }
    val reportsFlow = remember(vm.uid, company) { if (company.isBlank()) flowOf(emptyList()) else vm.dao.reportsForMpo(vm.uid, company) }
    val scansFlow = remember(vm.uid, company, start, end) { vm.graph.database.prescriptionDao().observeFieldScanCount(vm.uid, company, start, end) }
    val calls by callsFlow.collectAsState(initial = emptyList())
    val pharmacies by pharmacyFlow.collectAsState(initial = emptyList())
    val reports by reportsFlow.collectAsState(initial = emptyList())
    val scans by scansFlow.collectAsState(initial = 0)
    val todayCalls = calls.filter { it.visitedAt >= start && it.visitedAt < end }
    val todayPharmacies = pharmacies.filter { it.visitedAt >= start && it.visitedAt < end }
    val morning = todayCalls.count { it.session == "MORNING" }
    val evening = todayCalls.count { it.session == "EVENING" }
    var tab by remember { mutableStateOf(0) }
    var chamber by remember { mutableStateOf("MORNING") }
    var callSheet by remember { mutableStateOf(false) }
    var pharmacySheet by remember { mutableStateOf(false) }
    val time = remember { DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Daily field workflow", style = MaterialTheme.typography.headlineSmall)
        if (member == null) Text("Waiting for a verified MPO membership. Field records cannot be saved yet.")
        vm.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        ScrollableTabRow(selectedTabIndex = tab) {
            listOf("Doctor calls", "Pharmacy visits", "End-of-day DCR").forEachIndexed { i, title ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
            }
        }
        when (tab) {
            0 -> {
                Text("Today's calls: $morning morning + $evening evening · goal 10–15")
                androidx.compose.foundation.layout.Row {
                    androidx.compose.material3.FilterChip(selected = chamber == "MORNING", onClick = { chamber = "MORNING" }, label = { Text("Morning Chamber") })
                    androidx.compose.material3.FilterChip(selected = chamber == "EVENING", onClick = { chamber = "EVENING" }, label = { Text("Evening Chamber") })
                }
                PrimaryAction(onClick = { callSheet = true }, enabled = member != null) { Text("Log Doctor Call") }
                todayCalls.filter { it.session == chamber }.forEach { call ->
                    EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                        Text("${call.doctorName} · ${call.specialty}")
                        Text("${java.time.Instant.ofEpochMilli(call.visitedAt).atZone(ZoneId.systemDefault()).format(time)} · ${call.syncStatus}")
                    } }
                }
            }
            1 -> {
                Text("Today's visits: ${todayPharmacies.count()} · goal 15–20")
                Text("Orders: BDT ${String.format(java.util.Locale.US, "%.2f", todayPharmacies.sumOf { it.orderAmountBdt })} · Stock-outs: ${todayPharmacies.count { it.stockStatus == "OUT_OF_STOCK" }}")
                PrimaryAction(onClick = { pharmacySheet = true }, enabled = member != null) { Text("Log Pharmacy Visit") }
                todayPharmacies.forEach { visit -> EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                    Text("${visit.pharmacyName} · ${visit.stockStatus.replace('_', ' ')}")
                    Text("BDT ${String.format(java.util.Locale.US, "%.2f", visit.orderAmountBdt)} · ${visit.syncStatus}")
                } } }
            }
            else -> DcrSubmissionCard(vm, day, morning, evening, todayPharmacies.count(), scans,
                todayPharmacies.sumOf { it.orderAmountBdt }, reports)
        }
    }
    if (callSheet) DoctorCallSheet(vm, chamber) { callSheet = false }
    if (pharmacySheet) PharmacyVisitSheet(vm) { pharmacySheet = false }
}

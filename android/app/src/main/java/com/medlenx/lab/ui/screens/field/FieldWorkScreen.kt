package com.medlenx.lab.ui.screens.field

import com.medlenx.lab.ui.screens.asm.joinMeta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.LocalPharmacy
import com.medlenx.lab.ui.components.EnterpriseSegments
import com.medlenx.lab.ui.components.EnterpriseProgress
import com.medlenx.lab.ui.components.EnterpriseStatusPill
import com.medlenx.lab.ui.components.EnterpriseEmpty
import com.medlenx.lab.ui.components.MetricTile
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
        Text("Daily Field Workflow", style = MaterialTheme.typography.headlineSmall)
        if (member == null) Text("Waiting for a verified MPO membership. Field records cannot be saved yet.")
        vm.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        EnterpriseSegments(listOf("Doctor Calls", "Pharmacies", "Daily DCR"), tab) { tab = it }
        when (tab) {
            0 -> {
                EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Today's Doctor Calls", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        EnterpriseStatusPill("${todayCalls.size} / 15 Goal", Color(0xFFDBEAFE), Color(0xFF1E40AF))
                    }
                    EnterpriseProgress(todayCalls.size / 15f)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile("Morning Chamber", morning.toString(), Modifier.weight(1f))
                        MetricTile("Evening Chamber", evening.toString(), Modifier.weight(1f))
                    }
                    EnterpriseSegments(listOf("Morning Chamber", "Evening Chamber"), if (chamber == "MORNING") 0 else 1) { chamber = if (it == 0) "MORNING" else "EVENING" }
                    PrimaryAction(onClick = { callSheet = true }, modifier = Modifier.fillMaxWidth(), enabled = member != null) { Text("+ Log Doctor Call") }
                } }
                if (todayCalls.none { it.session == chamber }) EnterpriseEmpty("No ${if (chamber == "MORNING") "Morning" else "Evening"} Chamber Calls Logged", "Tap Log Doctor Call to record visits, brands and samples.", Icons.Filled.Person)
                todayCalls.filter { it.session == chamber }.forEach { call ->
                    EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                        Text(joinMeta(call.doctorName, call.specialty))
                        Text(joinMeta(java.time.Instant.ofEpochMilli(call.visitedAt).atZone(ZoneId.systemDefault()).format(time), call.syncStatus))
                    } }
                }
            }
            1 -> {
                EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Afternoon Pharmacy Visits", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        EnterpriseStatusPill("${todayPharmacies.size} / 15 Goal", Color(0xFFDBEAFE), Color(0xFF1E40AF))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile("Visits Today", todayPharmacies.size.toString(), Modifier.weight(1f))
                        MetricTile("Orders Booked (BDT)", String.format(java.util.Locale.US, "%.2f", todayPharmacies.sumOf { it.orderAmountBdt }), Modifier.weight(1f))
                    }
                    Text("Stock-Outs: ${todayPharmacies.count { it.stockStatus == "OUT_OF_STOCK" }}", style = MaterialTheme.typography.bodySmall)
                    PrimaryAction(onClick = { pharmacySheet = true }, modifier = Modifier.fillMaxWidth(), enabled = member != null) { Text("+ Log Pharmacy Visit") }
                } }
                if (todayPharmacies.isEmpty()) EnterpriseEmpty("No Pharmacy Visits Yet", "Tap Log Pharmacy Visit to record today's visits.", Icons.Filled.LocalPharmacy)
                todayPharmacies.forEach { visit -> EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                    Text(joinMeta(visit.pharmacyName, visit.stockStatus.replace('_', ' ')))
                    Text(joinMeta("BDT ${String.format(java.util.Locale.US, "%.2f", visit.orderAmountBdt)}", visit.syncStatus))
                } } }
            }
            else -> DcrSubmissionCard(vm, day, morning, evening, todayPharmacies.count(), scans,
                todayPharmacies.sumOf { it.orderAmountBdt }, reports)
        }
    }
    if (callSheet) DoctorCallSheet(vm, chamber) { callSheet = false }
    if (pharmacySheet) PharmacyVisitSheet(vm) { pharmacySheet = false }
}

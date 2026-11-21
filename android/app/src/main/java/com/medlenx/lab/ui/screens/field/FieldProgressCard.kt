package com.medlenx.lab.ui.screens.field

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.flowOf

@Composable
fun FieldProgressCard(vm: FieldWorkViewModel, onOpen: () -> Unit) {
    val session by vm.graph.deviceState.memberSession.collectAsState()
    val member = session?.takeIf { it.uid == vm.uid } ?: vm.captureMember()
    val company = member?.companyId.orEmpty()
    val day = LocalDate.now()
    val start = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val end = day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val callsFlow = remember(vm.uid, company) { if (company.isBlank()) flowOf(emptyList()) else vm.dao.callsForMpo(vm.uid, company) }
    val visitsFlow = remember(vm.uid, company) { if (company.isBlank()) flowOf(emptyList()) else vm.dao.pharmacyForMpo(vm.uid, company) }
    val reportsFlow = remember(vm.uid, company) { if (company.isBlank()) flowOf(emptyList()) else vm.dao.reportsForMpo(vm.uid, company) }
    val scansFlow = remember(vm.uid, company, start, end) { vm.graph.database.prescriptionDao().observeFieldScanCount(vm.uid, company, start, end) }
    val calls by callsFlow.collectAsState(initial = emptyList())
    val visits by visitsFlow.collectAsState(initial = emptyList())
    val reports by reportsFlow.collectAsState(initial = emptyList())
    val scans by scansFlow.collectAsState(initial = 0)
    val todaysCalls = calls.filter { it.visitedAt >= start && it.visitedAt < end }
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Supervisor: ${member?.managerName ?: member?.managerUid ?: "Not assigned"} · Territory: ${member?.territory.orEmpty().ifBlank { "Not assigned" }}", style = MaterialTheme.typography.bodySmall)
        Text("Today's Field Progress", style = MaterialTheme.typography.titleMedium)
        Text("Morning ${todaysCalls.count { it.session == "MORNING" }} · Evening ${todaysCalls.count { it.session == "EVENING" }} · Pharmacy ${visits.count { it.visitedAt >= start && it.visitedAt < end }} · Rx $scans")
        Text("DCR: ${reports.firstOrNull { it.reportDate == day.toString() }?.status ?: "Not submitted"}")
        Button(onClick = onOpen) { Text("Open Field / DCR") }
    } }
}

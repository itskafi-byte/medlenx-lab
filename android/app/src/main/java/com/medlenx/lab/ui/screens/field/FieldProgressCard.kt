package com.medlenx.lab.ui.screens.field

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import com.medlenx.lab.ui.components.EnterpriseCard
import com.medlenx.lab.ui.components.PrimaryAction
import com.medlenx.lab.ui.components.MetricTile
import com.medlenx.lab.ui.components.EnterpriseStatusPill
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
    val reportStatus = reports.firstOrNull { it.reportDate == day.toString() }?.status
    val status = when (reportStatus) { "SUBMITTED" -> "Submitted"; "REVIEWED" -> "Reviewed"; else -> "Not submitted" }
    EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Supervisor: ${member?.managerName ?: member?.managerUid ?: "Not assigned"} · Territory: ${member?.territory.orEmpty().ifBlank { "Not assigned" }}",
            style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B), maxLines = 2, overflow = TextOverflow.Ellipsis)
        HorizontalDivider(color = Color(0xFFE2E8F0))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Today's Field Progress", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            EnterpriseStatusPill("DCR: $status", if (reportStatus == "REVIEWED") Color(0xFFDCFCE7) else if (reportStatus == "SUBMITTED") Color(0xFFDBEAFE) else Color(0xFFF1F5F9), Color(0xFF334155))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MetricTile("Morning", todaysCalls.count { it.session == "MORNING" }.toString(), Modifier.weight(1f))
            MetricTile("Evening", todaysCalls.count { it.session == "EVENING" }.toString(), Modifier.weight(1f))
            MetricTile("Pharmacy", visits.count { it.visitedAt >= start && it.visitedAt < end }.toString(), Modifier.weight(1f))
            MetricTile("Rx", scans.toString(), Modifier.weight(1f))
        }
        PrimaryAction(onClick = onOpen, modifier = Modifier.fillMaxWidth()) { Text("Open Field / DCR") }
    } }
}

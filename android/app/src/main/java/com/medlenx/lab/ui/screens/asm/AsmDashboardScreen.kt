package com.medlenx.lab.ui.screens.asm

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import com.medlenx.lab.ui.components.EnterpriseCard
import com.medlenx.lab.ui.components.PrimaryAction
import com.medlenx.lab.ui.components.SecondaryAction
import com.medlenx.lab.ui.components.MetricTile
import com.medlenx.lab.ui.components.EnterpriseStatusPill
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.medlenx.lab.data.sync.TeamFeedRepository
import com.medlenx.lab.data.sync.TeamFeedState
import com.medlenx.lab.ui.components.OfficerAvatar
import com.medlenx.lab.ui.screens.team.TeamFeed
import com.medlenx.lab.ui.screens.team.TeamMapSection
import com.medlenx.lab.ui.screens.team.MapMode
import com.medlenx.lab.data.repo.ScanPoint
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

@Composable
fun AsmDashboardScreen(vm: AsmDashboardViewModel, onInspect: (String) -> Unit, onCoTravel: (String) -> Unit) {
    val session by vm.membership.collectAsState()
    val company = vm.verifiedCompany()
    if (company == null || session == null) { Text("Waiting for verified supervisor membership."); return }
    val uid = vm.uid
    val teamFlow = remember(company, uid) { vm.dao.team(uid, company) }
    val scansFlow = remember(company, uid) { vm.dao.scansForManager(company, uid, "") }
    val callsFlow = remember(company, uid) { vm.dao.callsForManager(uid, company, "") }
    val visitsFlow = remember(company, uid) { vm.dao.pharmacyForManager(uid, company, "") }
    val reportsFlow = remember(company, uid) { vm.dao.reportsForManager(uid, company, "") }
    val targetsFlow = remember(company, uid) { vm.dao.targetsForManager(uid, company, "") }
    val team by teamFlow.collectAsState(initial = emptyList())
    val allScans by scansFlow.collectAsState(initial = emptyList())
    val allCalls by callsFlow.collectAsState(initial = emptyList())
    val allVisits by visitsFlow.collectAsState(initial = emptyList())
    val allReports by reportsFlow.collectAsState(initial = emptyList())
    val allTargets by targetsFlow.collectAsState(initial = emptyList())
    val ids = team.map { it.uid }.toSet()
    val scans = allScans.filter { it.creatorUid in ids && (it.duplicateOf == null || it.duplicateApproved) }
    val calls = allCalls.filter { it.userId in ids }
    val visits = allVisits.filter { it.userId in ids }
    val reports = allReports.filter { it.userId in ids }
    val targets = allTargets.filter { it.mpoUid in ids }
    val day = LocalDate.now(); val zone = ZoneId.systemDefault()
    val start = day.atStartOfDay(zone).toInstant().toEpochMilli(); val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val month = YearMonth.now(); val monthStart = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val days30 = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
    val today = scans.filter { it.createdAt in start until end }
    val monthScans = scans.filter { it.createdAt >= monthStart && it.createdAt < end }
    val currentTargets = targets.filter { it.month == month.toString() }
    val monthlyTarget = currentTargets.sumOf { it.monthlyRxTarget }
    val active = team.count { m -> today.any { it.creatorUid == m.uid } || calls.any { it.userId == m.uid && it.visitedAt in start until end } || visits.any { it.userId == m.uid && it.visitedAt in start until end } || reports.any { it.userId == m.uid && it.reportDate == day.toString() } }
    val submitted = team.count { m -> reports.any { it.userId == m.uid && it.reportDate == day.toString() && it.status in listOf("SUBMITTED", "REVIEWED") } }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refreshGeneration by remember { mutableIntStateOf(0) }
    val feed = remember(company, uid, refreshGeneration) {
        combine(teamFlow, TeamFeedRepository.observe(context.applicationContext, uid)) { members, state ->
            val assigned = members.map { it.uid }.toSet()
            state.copy(scans = state.scans.filter { it.createdByUid in assigned })
        }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), TeamFeedState())
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Zone Command", style = MaterialTheme.typography.headlineSmall)
                Text("${session?.zone.orEmpty()} · ${session?.district.orEmpty()}", style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SecondaryAction(onClick = { vm.refresh(); refreshGeneration++ }) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(" Refresh", maxLines = 1)
            }
        }
        EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("Team Rx", "${today.count()} today · ${scans.count { it.createdAt >= days30 }} / 30d", Modifier.weight(1f))
                MetricTile("Active MPOs", "$active / ${team.count()}", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("Monthly Target", if (monthlyTarget > 0) "${monthScans.count() * 100 / monthlyTarget}%" else "Not set", Modifier.weight(1f))
                MetricTile("DCRs Today", "$submitted sent · ${team.count() - submitted} pending", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("Stock-Outs", "${visits.count { it.visitedAt in start until end && it.stockStatus == "OUT_OF_STOCK" }} today", Modifier.weight(1f))
                MetricTile("Off-Territory", "${today.count { it.territoryVerdict == "OFF_TERRITORY" }} alerts · ${today.count { it.territoryVerdict == "UNKNOWN" }} unknown", Modifier.weight(1f))
            }
        } }
        Text("Assigned MPOs", style = MaterialTheme.typography.titleLarge)
        if (team.isEmpty()) Text("No active assigned MPOs in the local roster. Refresh when online.")
        team.forEach { mpo ->
            val mineToday = today.count { it.creatorUid == mpo.uid }
            val mineMonth = monthScans.count { it.creatorUid == mpo.uid }
            val target = currentTargets.firstOrNull { it.mpoUid == mpo.uid }
            val daily = target?.dailyRxTarget ?: mpo.dailyRxTarget
            val dcr = reports.firstOrNull { it.userId == mpo.uid && it.reportDate == day.toString() }
            val callsToday = calls.filter { it.userId == mpo.uid && it.visitedAt in start until end }
            val pharmacies = visits.count { it.userId == mpo.uid && it.visitedAt in start until end }
            val status = when { today.any { it.creatorUid == mpo.uid && it.territoryVerdict == "OFF_TERRITORY" } -> "Off-Territory Flag"; dcr?.status in listOf("SUBMITTED", "REVIEWED") -> "DCR Sent"; mineToday > 0 || callsToday.isNotEmpty() || pharmacies > 0 -> "Active Today"; else -> "No Activity" }
            EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                    OfficerAvatar(imageUri = null, avatarId = mpo.avatarId, size = 40.dp)
                    Column(Modifier.weight(1f)) {
                        Text(mpo.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${mpo.employeeId} · ${mpo.territory}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    EnterpriseStatusPill(status, when (status) { "DCR Sent" -> Color(0xFFDBEAFE); "Active Today" -> Color(0xFFDCFCE7); "Off-Territory Flag" -> Color(0xFFFEE2E2); else -> Color(0xFFF1F5F9) }, Color(0xFF334155))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Rx Today", style = MaterialTheme.typography.labelMedium)
                    Text("$mineToday / $daily", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                }
                val progress = if (daily > 0) (mineToday.toFloat() / daily).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(8.dp).background(Color(0xFFE2E8F0), RoundedCornerShape(50))
                    .semantics { progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f) }) {
                    Box(Modifier.fillMaxWidth(progress).height(8.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)))
                }
                Text(if (target != null && target.monthlyRxTarget > 0) "Month Target: $mineMonth / ${target.monthlyRxTarget} · ${mineMonth * 100 / target.monthlyRxTarget}%" else "Month Target: $mineMonth · not set", style = MaterialTheme.typography.bodySmall)
                Text("Doctor Calls: ${callsToday.count { it.session == "MORNING" }}M / ${callsToday.count { it.session == "EVENING" }}E · Pharmacy: $pharmacies", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryAction(onClick = { onInspect(mpo.uid) }, modifier = Modifier.weight(1f)) { Text("Inspect MPO", maxLines = 1) }
                    SecondaryAction(onClick = { onCoTravel(mpo.uid) }, modifier = Modifier.weight(1f)) { Text("Log Co-Travel", maxLines = 1) }
                }
            } }
        }
        TeamFeed(feed)
        val points = scans.mapNotNull { rx ->
            val lat = rx.lat; val lng = rx.lng
            if (lat == null || lng == null || !lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) null
            else ScanPoint(rx.id, rx.createdAt, rx.creatorUid, rx.doctorName, rx.geoDistrict, rx.territory, lat, lng,
                rx.territoryVerdict == "OFF_TERRITORY", rx.duplicateOf != null && !rx.duplicateApproved, rx.totalMedicines)
        }
        TeamMapSection(regions = emptyList(), points = points, mode = MapMode.DENSITY, onModeChange = {}, densityOnly = true)
    }
}

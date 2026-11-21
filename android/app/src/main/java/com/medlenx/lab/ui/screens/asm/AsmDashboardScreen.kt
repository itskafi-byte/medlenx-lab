package com.medlenx.lab.ui.screens.asm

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
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Zone command", style = MaterialTheme.typography.headlineSmall)
        Text("${session?.zone.orEmpty()} · ${session?.district.orEmpty()}")
        OutlinedButton(onClick = { vm.refresh(); refreshGeneration++ }) { Text("Refresh team data") }
        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Team prescriptions: ${today.count()} today · ${scans.count { it.createdAt >= days30 }} in 30 days")
            Text("Active MPOs today: $active / ${team.count()}")
            Text(if (monthlyTarget > 0) "Monthly target achievement: ${monthScans.count() * 100 / monthlyTarget}%" else "Monthly target achievement: not allocated")
            Text("DCRs today: $submitted submitted · ${team.count() - submitted} pending")
            Text("Stock-out visits today: ${visits.count { it.visitedAt in start until end && it.stockStatus == "OUT_OF_STOCK" }}")
            Text("Off-territory alerts: ${today.count { it.territoryVerdict == "OFF_TERRITORY" }} today · ${today.count { it.territoryVerdict == "UNKNOWN" }} unknown", style = MaterialTheme.typography.bodySmall)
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
            val status = when { today.any { it.creatorUid == mpo.uid && it.territoryVerdict == "OFF_TERRITORY" } -> "Off-Territory Flag"; dcr?.status in listOf("SUBMITTED", "REVIEWED") -> "DCR Submitted"; mineToday > 0 || callsToday.isNotEmpty() || pharmacies > 0 -> "Active Today"; else -> "No Activity" }
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OfficerAvatar(imageUri = null, avatarId = mpo.avatarId, size = 40.dp)
                    Column { Text(mpo.displayName, style = MaterialTheme.typography.titleMedium); Text("${mpo.employeeId} · ${mpo.territory}") }
                }
                Text(status, style = MaterialTheme.typography.labelMedium)
                Text("Rx today $mineToday / $daily")
                LinearProgressIndicator(progress = { if (daily > 0) (mineToday.toFloat() / daily).coerceIn(0f, 1f) else 0f }, modifier = Modifier.fillMaxWidth())
                Text(if (target != null && target.monthlyRxTarget > 0) "Month: $mineMonth / ${target.monthlyRxTarget} · ${mineMonth * 100 / target.monthlyRxTarget}%" else "Month: $mineMonth · no target")
                Text("Doctor calls ${callsToday.count { it.session == "MORNING" }} morning / ${callsToday.count { it.session == "EVENING" }} evening · Pharmacy $pharmacies")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onInspect(mpo.uid) }) { Text("Inspect MPO") }
                    OutlinedButton(onClick = { onCoTravel(mpo.uid) }) { Text("Log Co-Travel") }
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

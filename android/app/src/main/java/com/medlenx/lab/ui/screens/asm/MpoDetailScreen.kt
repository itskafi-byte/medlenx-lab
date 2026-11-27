package com.medlenx.lab.ui.screens.asm

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import com.medlenx.lab.ui.components.PrimaryAction
import com.medlenx.lab.ui.components.EnterpriseCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.medlenx.lab.ui.components.SecondaryAction
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.medlenx.lab.data.local.PrescriptionEntity
import com.medlenx.lab.data.local.ScannedMedicineEntity
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MpoDetailScreen(vm: AsmDashboardViewModel, reviewVm: MpoDetailViewModel, mpoUid: String,
                    onTargets: (String) -> Unit, onCoTravel: (String) -> Unit) {
    val session by vm.membership.collectAsState()
    val company = vm.verifiedCompany()
    if (company == null || session == null) { Text("Verified supervisor membership required."); return }
    val uid = vm.uid
    val team by remember(uid, company) { vm.dao.team(uid, company) }.collectAsState(initial = emptyList())
    val mpo = team.firstOrNull { it.uid == mpoUid }
    if (mpo == null) { Text("This MPO is not in your active assigned roster."); return }
    val scans by remember(company, uid, mpoUid) { vm.dao.scansForManager(company, uid, mpoUid) }.collectAsState(initial = emptyList())
    val calls by remember(company, uid, mpoUid) { vm.dao.callsForManager(uid, company, mpoUid) }.collectAsState(initial = emptyList())
    val reports by remember(company, uid, mpoUid) { vm.dao.reportsForManager(uid, company, mpoUid) }.collectAsState(initial = emptyList())
    val pharmacies by remember(company, uid, mpoUid) { vm.dao.pharmacyForManager(uid, company, mpoUid) }.collectAsState(initial = emptyList())
    val targets by remember(company, uid, mpoUid) { vm.dao.targetsForManager(uid, company, mpoUid) }.collectAsState(initial = emptyList())
    val coaching by remember(company, uid, mpoUid) { vm.dao.jointForManager(uid, company, mpoUid) }.collectAsState(initial = emptyList())
    val month = YearMonth.now(); val zone = ZoneId.systemDefault()
    val from = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val target = targets.firstOrNull { it.month == month.toString() }
    val rxMonth = scans.count { it.createdAt >= from && (it.duplicateOf == null || it.duplicateApproved) }
    var tab by remember(mpoUid) { mutableStateOf(0) }
    var selected by remember(mpoUid) { mutableStateOf<PrescriptionEntity?>(null) }
    var meds by remember { mutableStateOf<List<ScannedMedicineEntity>>(emptyList()) }
    var ownCompany by remember(uid) { mutableStateOf("") }
    LaunchedEffect(uid, company) {
        val profile = vm.graph.profileDao.current(uid)?.company.orEmpty()
        val resolved = com.medlenx.lab.data.repo.MedicineMatcher.resolveOwnCompany(profile)
        ownCompany = if (resolved.confirmed) vm.graph.database.manufacturerAliasDao().canonicalFor(resolved.name) ?: resolved.name else ""
    }
    LaunchedEffect(selected?.id) { meds = selected?.let { vm.graph.database.prescriptionDao().medicinesFor(uid, it.id) }.orEmpty() }
    selected?.let { rx ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text("${rx.doctorName} · Medicines") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                meds.forEach { med -> Text("${med.brandName} · ${med.generic} · ${med.companyName.orEmpty()} · ${com.medlenx.lab.data.repo.RxAudit.confidencePercentOf(med.confidenceScore)}%\n" + if (ownCompany.isBlank() || med.companyName.isNullOrBlank()) "Own/competitor: unavailable" else if (com.medlenx.lab.data.repo.MedicineMatcher.sameCompany(med.companyName, ownCompany)) "Own (company match)" else "Competitor (company match)") }
                if (meds.isEmpty()) Text("No medicines available.")
            }
        }, confirmButton = { TextButton(onClick = { selected = null }) { Text("Close") } })
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(mpo.displayName, style = MaterialTheme.typography.headlineSmall)
        Text("${mpo.employeeId} · ${mpo.territory} · ${mpo.district}")
        Text(if (target != null) "Month: $rxMonth / ${target.monthlyRxTarget} · Daily target ${target.dailyRxTarget}" else "Month: $rxMonth · no allocation")
        LinearProgressIndicator(progress = { if (target != null && target.monthlyRxTarget > 0) (rxMonth.toFloat() / target.monthlyRxTarget).coerceIn(0f, 1f) else 0f }, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryAction(onClick = { onTargets(mpoUid) }, modifier = Modifier.weight(1f)) { Text("Allocate targets") }
            SecondaryAction(onClick = { onCoTravel(mpoUid) }, modifier = Modifier.weight(1f)) { Text("Log co-travel") }
        }
        ScrollableTabRow(selectedTabIndex = tab) {
            listOf("Prescriptions", "DCRs & Calls", "Pharmacies", "Targets & Coaching").forEachIndexed { i, label ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) })
            }
        }
        when (tab) {
            0 -> scans.forEach { rx -> EnterpriseCard(Modifier.fillMaxWidth().clickable { selected = rx }) { Column(Modifier.padding(12.dp)) {
                Text("${rx.doctorName} · ${rx.doctorSpecialty}")
                Text("${Instant.ofEpochMilli(rx.createdAt).atZone(zone).toLocalDate()} · ${rx.territory}")
                Text("Geofence: ${rx.territoryVerdict.replace('_', ' ')} · Tap for medicines", style = MaterialTheme.typography.bodySmall)
            } } }
            1 -> {
                reviewVm.message?.let { Text(it) }
                reports.forEach { report ->
                    var feedback by remember(report.id) { mutableStateOf(report.asmFeedback) }
                    EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${report.reportDate} · ${report.status} · ${report.syncStatus}")
                        Text("Calls ${report.morningDoctorCalls} / ${report.eveningDoctorCalls} · Pharmacies ${report.pharmacyVisitsCount} · Rx ${report.rxScannedCount}")
                        Text("Market feedback: ${report.marketFeedback}")
                        if (report.status == "SUBMITTED" && report.syncStatus == "UPLOADED") {
                            OutlinedTextField(feedback, { feedback = it }, label = { Text("Coaching feedback") }, modifier = Modifier.fillMaxWidth())
                            PrimaryAction(onClick = { reviewVm.review(report, feedback) }, enabled = !reviewVm.busy) { Text("Review & Add Coaching Feedback") }
                        } else if (report.asmFeedback.isNotBlank()) Text("Coaching: ${report.asmFeedback}")
                    } }
                }
                Text("Doctor calls", style = MaterialTheme.typography.titleMedium)
                calls.forEach { call -> Text("${Instant.ofEpochMilli(call.visitedAt).atZone(zone).toLocalDate()} · ${call.session} · ${call.doctorName} · ${call.specialty}") }
            }
            2 -> pharmacies.forEach { p -> EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                Text("${p.pharmacyName} · ${p.stockStatus.replace('_', ' ')}")
                Text("Out of stock: ${p.outOfStockBrands} · Competitor: ${p.fastMovingCompetitor}")
                Text("Order BDT ${String.format(java.util.Locale.US, "%.2f", p.orderAmountBdt)} · ${p.notes}")
            } } }
            else -> {
                targets.forEach { t -> Text("${t.month} · Daily ${t.dailyRxTarget} · Monthly ${t.monthlyRxTarget} · Brands ${t.brandTargetsJson}") }
                coaching.forEach { c -> EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                    Text("${c.date} · Pitch ${c.pitchRating}/5 · Discipline ${c.disciplineRating}/5")
                    Text("${c.coachingNotes}\nFollow-up: ${c.actionItems}")
                } } }
            }
        }
    }
}

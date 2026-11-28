package com.medlenx.lab.ui.screens.asm

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.font.FontWeight
import com.medlenx.lab.data.local.AuditFeedEvent
import com.medlenx.lab.data.local.PrescriptionEntity
import com.medlenx.lab.data.local.ScannedMedicineEntity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import com.medlenx.lab.ui.components.EnterpriseEmpty
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import com.medlenx.lab.ui.components.PrimaryAction
import com.medlenx.lab.ui.components.MetricTile
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.medlenx.lab.data.export.AnalyticsExportManager
import com.medlenx.lab.data.local.CompanyShareRow
import com.medlenx.lab.data.local.MostPrescribedRow
import com.medlenx.lab.data.local.ScanExportRow
import com.medlenx.lab.data.local.TopBrandRow
import com.medlenx.lab.data.repo.AnalyticsMetrics
import com.medlenx.lab.data.repo.MedicineMatcher
import com.medlenx.lab.ui.components.MlxCard
import com.medlenx.lab.ui.screens.analytics.AnalyticsViewModel
import com.medlenx.lab.ui.screens.analytics.MostPrescribedBarChart
import com.medlenx.lab.ui.screens.analytics.ShareOfVoiceDonut
import com.medlenx.lab.ui.screens.analytics.centreSoV
import com.medlenx.lab.ui.screens.analytics.toBarData
import com.medlenx.lab.ui.screens.analytics.toDonutData
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** All widgets and exports derive from the same tenant/manager/roster-scoped snapshot. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AsmAnalyticsScreen(vm: AsmDashboardViewModel, analytics: AnalyticsViewModel, onInspect: (String) -> Unit) {
    val session by vm.membership.collectAsState()
    val company = vm.verifiedCompany()
    if (company == null || session == null || analytics.verifiedTeamCompany() != company) { Text("Verified supervisor membership required."); return }
    val team by remember(company, vm.uid) { vm.dao.team(vm.uid, company) }.collectAsState(initial = emptyList())
    var selected by remember(company) { mutableStateOf("") }
    val flow = remember(company, selected) { analytics.scopedTeamAudits(company, selected.takeIf { it.isNotBlank() }) }
    val fetched by flow.collectAsState(initial = emptyList())
    val assigned = team.map { it.uid }.toSet()
    LaunchedEffect(assigned, selected) { if (selected.isNotBlank() && selected !in assigned) selected = "" }
    // Protect against a stale Flow emission during a scope/roster transition.
    val events = fetched.filter { e -> e.prescription.userId == vm.uid && e.prescription.companyId == company &&
        e.prescription.managerUid == vm.uid && e.prescription.creatorUid in assigned &&
        (selected.isBlank() || e.prescription.creatorUid == selected) && e.prescription.syncStatus == "UPLOADED" &&
        (e.prescription.duplicateOf == null || e.prescription.duplicateApproved) }
    val profile by remember(vm.uid) { vm.graph.profileDao.observe(vm.uid) }.collectAsState(initial = null)
    var ownCompany by remember(company) { mutableStateOf("") }
    LaunchedEffect(profile?.company, company) {
        val own = MedicineMatcher.resolveOwnCompany(profile?.company)
        ownCompany = if (own.confirmed) vm.graph.database.manufacturerAliasDao().canonicalFor(own.name) ?: own.name else ""
    }
    val now = System.currentTimeMillis(); val span = 30L * 24 * 60 * 60 * 1000
    val month = events.filter { it.prescription.createdAt >= now - span && it.prescription.createdAt <= now }
    val previous = events.filter { it.prescription.createdAt >= now - 2 * span && it.prescription.createdAt < now - span }
    val items = month.flatMap { it.medicines }
    val previousItems = previous.flatMap { it.medicines }
    fun isOwn(name: String?) = ownCompany.isNotBlank() && MedicineMatcher.sameCompany(name, ownCompany)
    val brands = items.filter { it.brandName.isNotBlank() }.groupBy { Triple(it.brandName, it.generic, it.companyName) }
        .map { (key, value) -> MostPrescribedRow(key.first, key.second, key.third, value.count()) }
        .sortedByDescending { it.captureCount }.take(8)
    val companyRows = items.mapNotNull { it.companyName?.takeIf { name -> name.isNotBlank() } }
        .groupingBy { it }.eachCount().map { CompanyShareRow(it.key, it.value) }.sortedByDescending { it.count }
    val bar = AnalyticsMetrics.mostPrescribed(brands)
    val shares = AnalyticsMetrics.companyShare(companyRows)
    val ownCount = items.count { isOwn(it.companyName) }
    val dayStart = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val top = brands.firstOrNull()?.let { TopBrandRow(it.brandName, it.companyName, it.captureCount) }
    val doctors = month.map { it.prescription.doctorName.trim().lowercase() to it.prescription.doctorSpecialty.trim().lowercase() }
        .filter { it.first.isNotBlank() }.toSet().size
    val allDoctors = events.map { it.prescription.doctorName.trim().lowercase() to it.prescription.doctorSpecialty.trim().lowercase() }
        .filter { it.first.isNotBlank() }.toSet().size
    val kpis = AnalyticsMetrics.dashboardKpis(
        totalToday = events.count { it.prescription.createdAt >= dayStart && it.prescription.createdAt <= now },
        totalWeek = events.count { it.prescription.createdAt >= now - 7L * 24 * 60 * 60 * 1000 && it.prescription.createdAt <= now },
        totalMonth = month.count(), totalAll = events.count(), scansCur = month.count(), scansPrev = previous.count(),
        itemsTotal = items.count(), ownCount = ownCount, prevItems = previousItems.count(),
        prevOwn = previousItems.count { isOwn(it.companyName) }, topBrand = top, activeDoctors = doctors,
        totalDoctors = allDoctors, ownCompanyName = ownCompany)
    val leaders = month.filter { it.prescription.doctorName.isNotBlank() }
        .groupBy { it.prescription.doctorName.trim().lowercase() to it.prescription.doctorSpecialty.trim().lowercase() }
        .values.sortedByDescending { it.count() }
    var selectedRx by remember(company) { mutableStateOf<PrescriptionEntity?>(null) }
    var selectedMedicine by remember(company) { mutableStateOf<ScannedMedicineEntity?>(null) }
    var doctorGroup by remember(company) { mutableStateOf<List<AuditFeedEvent>?>(null) }
    var brandKey by remember(company) { mutableStateOf<String?>(null) }
    var companyKey by remember(company) { mutableStateOf<String?>(null) }
    var otherCompanies by remember(company) { mutableStateOf<List<String>?>(null) }
    otherCompanies?.let { names -> ModalBottomSheet(onDismissRequest = { otherCompanies = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp)) {
            Text("Other Companies", style = MaterialTheme.typography.titleLarge)
            names.forEach { name -> Text(name + "  ›", Modifier.fillMaxWidth().clickable { otherCompanies = null; companyKey = name }.padding(vertical = 8.dp)) }
        }
    } }
    selectedRx?.takeIf { rx -> events.any { it.prescription.id == rx.id } }?.let { rx ->
        AsmPrescriptionDetailSheet(vm, rx, ownCompany, onDismiss = { selectedRx = null }, onInspect = onInspect)
    }
    selectedMedicine?.let { med -> MedexQuickInfoSheet(vm, med.medexProductId, med.brandName, med.generic) { selectedMedicine = null } }
    doctorGroup?.let { chosen ->
        val group = month.filter { event -> chosen.any { it.prescription.id == event.prescription.id } }
        if (group.isNotEmpty()) ModalBottomSheet(onDismissRequest = { doctorGroup = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(joinMeta(group.first().prescription.doctorName, group.first().prescription.doctorSpecialty), style = MaterialTheme.typography.titleLarge)
                val withMeds = group.filter { it.medicines.isNotEmpty() }
                val avg = if (withMeds.isEmpty() || ownCompany.isBlank()) "Unavailable" else String.format(java.util.Locale.US, "%.1f%%", withMeds.map { e -> e.medicines.count { isOwn(it.companyName) }.toDouble() / e.medicines.size }.average() * 100)
                Text("${group.size} prescriptions · Average own share: $avg")
                val topBrands = group.flatMap { it.medicines }.map { it.brandName }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(5)
                Text("Top brands: " + topBrands.joinToString { "${it.key} (${it.value})" }.ifBlank { "None recorded" })
                group.forEach { event -> SupervisorRxCard(event.prescription, event.medicines, onClick = { doctorGroup = null; selectedRx = event.prescription }, onMedicine = { selectedMedicine = it }) }
            }
        }
    }
    brandKey?.let { key ->
        val matching = month.filter { e -> e.medicines.any { it.brandName == key } }
        ModalBottomSheet(onDismissRequest = { brandKey = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(key, style = MaterialTheme.typography.titleLarge)
                matching.firstOrNull()?.medicines?.firstOrNull { it.brandName == key }?.let { med ->
                    Text(joinMeta(med.generic, med.companyName, med.dosageForm, med.strength))
                    TextButton(onClick = { selectedMedicine = med }) { Text("View MedEx catalogue") }
                }
                Text("${matching.size} prescriptions in the last 30 days")
                matching.forEach { event -> SupervisorRxCard(event.prescription, event.medicines, onClick = { brandKey = null; selectedRx = event.prescription }, onMedicine = { selectedMedicine = it }) }
            }
        }
    }
    companyKey?.let { key ->
        val matches = month.flatMap { e -> e.medicines.filter { it.companyName == key }.map { e.prescription.id to it.brandName } }
        val total = items.count { !it.companyName.isNullOrBlank() }
        ModalBottomSheet(onDismissRequest = { companyKey = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(key, style = MaterialTheme.typography.titleLarge)
                matches.groupBy { it.second.ifBlank { "Unidentified medicine" } }.entries.sortedByDescending { it.value.size }.forEach { entry ->
                    Text("${entry.key}: ${entry.value.map { it.first }.distinct().size} prescriptions · ${if (total > 0) entry.value.size * 100 / total else 0}% of identified-company medicines")
                }
            }
        }
    }
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    val scopeName = if (selected.isBlank()) "All My MPOs" else team.firstOrNull { it.uid == selected }?.displayName ?: "Unavailable MPO"
    val exportRows = month.flatMap { e ->
        val rx = e.prescription
        if (e.medicines.isEmpty()) listOf(ScanExportRow(rx.createdAt, rx.doctorName, rx.doctorSpecialty, "", ""))
        else e.medicines.map { med -> ScanExportRow(rx.createdAt, rx.doctorName, rx.doctorSpecialty,
            med.brandName.ifBlank { med.generic }, med.companyName.orEmpty()) }
    }
    fun export(pdf: Boolean) {
        val expectedSelection = selected; val expectedRoster = assigned; val data = exportRows; val summary = kpis; val label = scopeName
        scope.launch {
            try {
                check(vm.verifiedCompany() == company && analytics.verifiedTeamCompany() == company && selected == expectedSelection && team.map { it.uid }.toSet() == expectedRoster)
                val file = withContext(Dispatchers.IO) {
                    if (pdf) AnalyticsExportManager.pdf(context, profile?.fullName.orEmpty(), null, null, summary, "Team · $label · last 30 days")
                    else AnalyticsExportManager.csvRows(context, data)
                }
                check(vm.verifiedCompany() == company && analytics.verifiedTeamCompany() == company && selected == expectedSelection && team.map { it.uid }.toSet() == expectedRoster) { "Scope changed during export." }
                AnalyticsExportManager.share(context, file, if (pdf) "application/pdf" else "text/csv")
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { Toast.makeText(context, e.message ?: "Could not export analytics", Toast.LENGTH_LONG).show() }
        }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Team Analytics · Last 30 Days", style = MaterialTheme.typography.headlineSmall)
        Text("MPO Scope")
        LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 0.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { FilterChip(selected = selected.isBlank(), onClick = { selected = "" }, label = { Text("All My MPOs", maxLines = 1) }) }
            items(team, key = { it.uid }) { person ->
                FilterChip(selected = selected == person.uid, onClick = { selected = person.uid }, modifier = Modifier.widthIn(max = 220.dp),
                    label = { Text(joinMeta(person.displayName, person.territory), maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryAction(onClick = { export(false) }, modifier = Modifier.weight(1f)) { Text("Export CSV", maxLines = 1) }
            PrimaryAction(onClick = { export(true) }, modifier = Modifier.weight(1f)) { Text("Export PDF", maxLines = 1) }
        }
        MlxCard(shape = 18.dp, borderColor = androidx.compose.ui.graphics.Color(0xFFE2E8F0)) { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("Total Prescriptions", month.count().toString(), Modifier.weight(1f))
                MetricTile("Today / Week", "${kpis.totalPrescriptions.today} / ${kpis.totalPrescriptions.week}", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("Identified Medicines", items.count().toString(), Modifier.weight(1f))
                MetricTile("Active Doctors", doctors.toString(), Modifier.weight(1f))
            }
            Text(if (ownCompany.isNotBlank() && items.isNotEmpty()) "Market Share · $ownCompany: ${kpis.marketShare.percentage}%" else "Market Share: unavailable", style = MaterialTheme.typography.bodySmall)
        } }
        MlxCard(shape = 18.dp, borderColor = androidx.compose.ui.graphics.Color(0xFFE2E8F0)) { Column {
            Text("Most Prescribed Medicines", style = MaterialTheme.typography.titleMedium)
            if (brands.isEmpty()) Text("No prescription data in the last 30 days.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
            else {
                MostPrescribedBarChart(bar.toBarData(), onBarClick = { brandKey = it })
            }
        } }
        MlxCard(shape = 18.dp, borderColor = androidx.compose.ui.graphics.Color(0xFFE2E8F0)) { Column {
            Text("Share of Voice", style = MaterialTheme.typography.titleMedium)
            if (companyRows.isEmpty()) Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                Text("No Share of Voice data in the last 30 days.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val (caption, value) = shares.centreSoV(ownCompany)
                ShareOfVoiceDonut(shares.toDonutData(), caption, value, ownCompany = ownCompany, onSliceClick = { slice ->
                    if (slice.isOthers) otherCompanies = slice.members else companyKey = slice.name
                })
            }
        } }
        MlxCard { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Doctor Leaderboard", style = MaterialTheme.typography.titleMedium)
            Text("Grouped by doctor name and specialty; matching names may be combined.", style = MaterialTheme.typography.bodySmall)
            if (leaders.isEmpty()) Text("No doctor activity in this period.")
            leaders.take(20).forEachIndexed { index, group ->
                val sample = group.first().prescription
                val withItems = group.filter { it.medicines.isNotEmpty() }
                val ownAverage = if (withItems.isEmpty() || ownCompany.isBlank()) null else
                    withItems.map { rx -> rx.medicines.count { isOwn(it.companyName) }.toDouble() / rx.medicines.count() }.average() * 100
                Row(Modifier.fillMaxWidth().clickable { doctorGroup = group }.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(36.dp).background(when (index) { 0 -> Color(0xFFFEF3C7); 1 -> Color(0xFFE2E8F0); 2 -> Color(0xFFFED7AA); else -> Color(0xFFF1F5F9) }, CircleShape), contentAlignment = Alignment.Center) {
                        Text("#${index + 1}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(sample.doctorName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        if (sample.doctorSpecialty.isNotBlank()) Text(sample.doctorSpecialty, style = MaterialTheme.typography.bodySmall)
                        androidx.compose.material3.LinearProgressIndicator(progress = { ((ownAverage ?: 0.0) / 100).toFloat() }, modifier = Modifier.fillMaxWidth().height(4.dp))
                    }
                    Text("${group.size} Rx\n${ownAverage?.let { String.format(java.util.Locale.US, "%.1f%% Own", it) } ?: "Share unavailable"}  ›", style = MaterialTheme.typography.labelSmall)
                }
                HorizontalDivider()
            }
        } }
        Text("Recent Prescriptions", style = MaterialTheme.typography.titleMedium)
        if (events.isEmpty()) EnterpriseEmpty("No Recent Prescriptions", "Synced prescriptions from your team will appear here.", Icons.Filled.Description)
        events.take(20).forEach { event -> SupervisorRxCard(event.prescription, event.medicines, onClick = { selectedRx = event.prescription }, onMedicine = { selectedMedicine = it }) }
        Text("Team data reflects synced results; older scans may lack capture metadata. CSV includes the last 30 days.", style = MaterialTheme.typography.bodySmall)
    }
}

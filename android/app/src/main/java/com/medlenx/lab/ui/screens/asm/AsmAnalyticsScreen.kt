package com.medlenx.lab.ui.screens.asm

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import com.medlenx.lab.ui.components.MedicineChip
import com.medlenx.lab.ui.components.EnterpriseStatusPill
import com.medlenx.lab.ui.components.displayMedicineText
import com.medlenx.lab.ui.screens.analytics.donutColors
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
import com.medlenx.lab.data.repo.DoctorGrouping
import com.medlenx.lab.data.repo.AnalyticsMetrics
import com.medlenx.lab.data.repo.CompanyAliases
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
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    var aliases by remember(company) { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(company) {
        aliases = vm.graph.database.manufacturerAliasDao().allAliases().associate { it.aliasString.trim().lowercase(java.util.Locale.ROOT) to it.canonicalCompanyId }
    }
    fun canonical(name: String?): String = CompanyAliases.canonical(name, aliases)
    val auditEvents = fetched.filter { e -> e.prescription.userId == vm.uid && e.prescription.companyId == company &&
        e.prescription.managerUid == vm.uid && e.prescription.creatorUid in assigned &&
        (selected.isBlank() || e.prescription.creatorUid == selected) && e.prescription.syncStatus == "UPLOADED" }
        .map { event -> event.copy(medicines = event.medicines.map { med -> med.copy(companyName = canonical(med.companyName)) }) }
    val events = auditEvents.filter { !it.prescription.isDuplicate || it.prescription.duplicateApproved }
    val profile by remember(vm.uid) { vm.graph.profileDao.observe(vm.uid) }.collectAsState(initial = null)
    var ownCompany by remember(company) { mutableStateOf("") }
    LaunchedEffect(profile?.company, company) {
        val own = MedicineMatcher.resolveOwnCompany(profile?.company)
        ownCompany = if (own.confirmed) vm.graph.database.manufacturerAliasDao().canonicalFor(own.name) ?: own.name else ""
    }
    val now = System.currentTimeMillis(); val span = 30L * 24 * 60 * 60 * 1000
    val month = events.filter { it.prescription.createdAt >= now - span }
    val previous = events.filter { it.prescription.createdAt >= now - 2 * span && it.prescription.createdAt < now - span }
    val items = month.flatMap { it.medicines }
    val previousItems = previous.flatMap { it.medicines }
    fun isOwn(name: String?) = ownCompany.isNotBlank() && canonical(name).equals(ownCompany.trim(), ignoreCase = true)
    fun identified(med: ScannedMedicineEntity) = !med.companyName.isNullOrBlank() && !med.companyName.orEmpty().contains("unknown", ignoreCase = true) && !med.companyName.orEmpty().contains("live search failed", ignoreCase = true)
    val identifiedItems = items.filter(::identified)
    val brands = identifiedItems.filter { it.brandName.isNotBlank() }.groupBy { it.brandName }
        .map { (key, value) -> MostPrescribedRow(key, value.minOf { it.generic }, value.map { it.companyName }.distinctBy { it.orEmpty().lowercase(java.util.Locale.ROOT) }.singleOrNull().orEmpty(), value.count()) }
        .sortedByDescending { it.captureCount }.take(8)
    val companyRows = identifiedItems.mapNotNull { it.companyName?.takeIf { name -> name.isNotBlank() } }
        .groupBy { it.lowercase(java.util.Locale.ROOT) }.values.map { CompanyShareRow(it.first(), it.size) }.sortedByDescending { it.count }
    val bar = AnalyticsMetrics.mostPrescribed(brands, identifiedItems.size)
    val shares = AnalyticsMetrics.companyShare(companyRows)
    val ownCount = identifiedItems.count { isOwn(it.companyName) }
    val identifiedPrevious = previousItems.filter(::identified)
    val dayStart = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val top = brands.firstOrNull()?.let { TopBrandRow(it.brandName, it.companyName, it.captureCount) }
    val doctors = month.map { DoctorGrouping.key(it.prescription.doctorName) }.filter { it.isNotBlank() }.toSet().size
    val allDoctors = events.map { DoctorGrouping.key(it.prescription.doctorName) }.filter { it.isNotBlank() }.toSet().size
    val kpis = AnalyticsMetrics.dashboardKpis(
        totalToday = events.count { it.prescription.createdAt >= dayStart && it.prescription.createdAt <= now },
        totalWeek = events.count { it.prescription.createdAt >= now - 7L * 24 * 60 * 60 * 1000 && it.prescription.createdAt <= now },
        totalMonth = month.count(), totalAll = events.count(), scansCur = month.count(), scansPrev = previous.count(),
        itemsTotal = identifiedItems.count(), ownCount = ownCount, prevItems = identifiedPrevious.count(),
        prevOwn = identifiedPrevious.count { isOwn(it.companyName) }, topBrand = top, activeDoctors = doctors,
        totalDoctors = allDoctors, ownCompanyName = ownCompany)
    val leaders = month.filter { DoctorGrouping.key(it.prescription.doctorName).isNotBlank() }
        .groupBy { DoctorGrouping.key(it.prescription.doctorName) }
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
            names.forEach { name -> Text(displayMedicineText(name) + "  ›", Modifier.fillMaxWidth().clickable { otherCompanies = null; companyKey = name }.padding(vertical = 8.dp)) }
        }
    } }
    selectedRx?.takeIf { rx -> auditEvents.any { it.prescription.id == rx.id } }?.let { rx ->
        AsmPrescriptionDetailSheet(vm, rx, ownCompany, onDismiss = { selectedRx = null }, onInspect = onInspect)
    }
    selectedMedicine?.let { med -> MedexQuickInfoSheet(vm, med.medexProductId, med.brandName, med.generic) { selectedMedicine = null } }
    doctorGroup?.let { chosen ->
        val group = month.filter { event -> chosen.any { it.prescription.id == event.prescription.id } }
        if (group.isNotEmpty()) ModalBottomSheet(onDismissRequest = { doctorGroup = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color.White) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(40.dp).background(Color(0xFFEFF6FF), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Person, contentDescription = null, tint = Color(0xFF1D4ED8)) }
                    Column { Text(group.first().prescription.doctorName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); DoctorGrouping.specialty(group.map { it.prescription.doctorSpecialty }).takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B)) } }
                }
                val withMeds = group.filter { it.medicines.isNotEmpty() }
                val avg = if (withMeds.isEmpty() || ownCompany.isBlank()) "Unavailable" else String.format(java.util.Locale.US, "%.1f%%", withMeds.map { e -> e.medicines.count { isOwn(it.companyName) }.toDouble() / e.medicines.size }.average() * 100)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { MetricTile("Prescriptions", "${group.size} Rx", Modifier.weight(1f)); MetricTile("Avg Own Share", avg, Modifier.weight(1f)) }
                Text("Top Prescribed Brands", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val topBrands = group.flatMap { it.medicines }.filter { it.brandName.isNotBlank() }.groupBy { it.brandName }.entries.sortedByDescending { it.value.size }.take(5)
                if (topBrands.isEmpty()) Text("No brands recorded.", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    topBrands.forEach { entry -> val med = entry.value.first(); MedicineChip("${entry.key} · ${entry.value.size}", isOwn(med.companyName), onClick = { selectedMedicine = med }) }
                }
                Text("Prescriptions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                group.forEach { event -> SupervisorRxCard(event.prescription, event.medicines, ownCompany, onClick = { doctorGroup = null; selectedRx = event.prescription }, onMedicine = { selectedMedicine = it }) }
            }
        }
    }
    brandKey?.let { key ->
        val matching = month.filter { e -> e.medicines.any { it.brandName == key && identified(it) } }
        val matchingItems = identifiedItems.count { it.brandName == key }
        ModalBottomSheet(onDismissRequest = { brandKey = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color.White) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(displayMedicineText(key), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                matching.firstOrNull()?.medicines?.firstOrNull { it.brandName == key }?.let { med ->
                    Text(joinMeta(displayMedicineText(med.generic), displayMedicineText(med.companyName), med.dosageForm, med.strength), style = MaterialTheme.typography.bodySmall)
                    EnterpriseStatusPill(if (med.companyName.isNullOrBlank() || ownCompany.isBlank()) "Company unavailable" else if (isOwn(med.companyName)) "Own" else "Competitor", if (isOwn(med.companyName)) Color(0xFFECFDF5) else Color(0xFFF1F5F9), if (isOwn(med.companyName)) Color(0xFF047857) else Color(0xFF475569))
                    TextButton(onClick = { selectedMedicine = med }) { Text("View MedEx catalogue") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { MetricTile("Prescriptions (30d)", "${matching.size} Rx", Modifier.weight(1f)); MetricTile("Share of identified-company mentions", String.format(java.util.Locale.US, "%.1f%%", if (identifiedItems.isEmpty()) 0.0 else matchingItems * 100.0 / identifiedItems.size), Modifier.weight(1f)) }
                Text("Prescribing Doctors & MPOs", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                matching.groupBy { joinMeta(it.prescription.doctorName.ifBlank { "Unknown doctor" }, it.prescription.creatorName.ifBlank { "Unknown MPO" }) }.entries.sortedByDescending { it.value.size }.forEach { entry ->
                    Column(Modifier.fillMaxWidth().border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth()) { Text(entry.key, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall); EnterpriseStatusPill("${entry.value.size} Rx", Color(0xFFF1F5F9), Color(0xFF475569)) }
                        DrillProgress(if (matching.isEmpty()) 0f else entry.value.size.toFloat() / matching.size, Color(0xFF2563EB))
                    }
                }
                matching.forEach { event -> SupervisorRxCard(event.prescription, event.medicines, ownCompany, onClick = { brandKey = null; selectedRx = event.prescription }, onMedicine = { selectedMedicine = it }) }
            }
        }
    }
    companyKey?.let { key ->
        val matches = month.flatMap { e -> e.medicines.filter { it.companyName.orEmpty().equals(key, ignoreCase = true) }.map { e.prescription.id to it.brandName } }
        val total = identifiedItems.size
        val donut = shares.toDonutData()
        val sliceIndex = donut.indexOfFirst { !it.isOthers && it.name == key }
        val accent = if (sliceIndex >= 0) donutColors(donut, ownCompany)[sliceIndex] else Color(0xFF94A3B8)
        ModalBottomSheet(onDismissRequest = { companyKey = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color.White) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(14.dp).background(accent, RoundedCornerShape(4.dp)))
                    Text(displayMedicineText(key), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    if (isOwn(key)) EnterpriseStatusPill("Own", Color(0xFFECFDF5), Color(0xFF047857))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { MetricTile("Total Mentions", matches.size.toString(), Modifier.weight(1f)); MetricTile("Share of Voice", String.format(java.util.Locale.US, "%.1f%%", if (total == 0) 0.0 else matches.size * 100.0 / total), Modifier.weight(1f)) }
                Text("Brand Breakdown", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Share of identified-company medicine mentions", style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
                matches.groupBy { it.second }.entries.sortedByDescending { it.value.size }.forEach { entry ->
                    Column(Modifier.fillMaxWidth().border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(12.dp)).clickable(enabled = entry.key.isNotBlank()) { companyKey = null; brandKey = entry.key }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth()) {
                            Text(displayMedicineText(entry.key.ifBlank { "Unidentified medicine" }), Modifier.weight(1f), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                            Text("${entry.value.map { it.first }.distinct().size} Rx  ·  ${String.format(java.util.Locale.US, "%.1f%%", if (total == 0) 0.0 else entry.value.size * 100.0 / total)}", style = MaterialTheme.typography.labelMedium)
                        }
                        DrillProgress(if (total == 0) 0f else entry.value.size.toFloat() / total, accent)
                    }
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
                MetricTile("Identified Medicines", identifiedItems.count().toString(), Modifier.weight(1f))
                MetricTile("Active Doctors", doctors.toString(), Modifier.weight(1f))
            }
            Text(if (ownCompany.isNotBlank() && identifiedItems.isNotEmpty()) "Market Share · $ownCompany: ${String.format(java.util.Locale.US, "%.1f%%", kpis.marketShare.percentage)}" else "Market Share: unavailable", style = MaterialTheme.typography.bodySmall)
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
                Row(Modifier.fillMaxWidth().clickable { doctorGroup = group }.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(36.dp).background(when (index) { 0 -> Color(0xFFFEF3C7); 1 -> Color(0xFFE2E8F0); 2 -> Color(0xFFFED7AA); else -> Color(0xFFF1F5F9) }, CircleShape), contentAlignment = Alignment.Center) { Text("#${index + 1}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Column { Text(sample.doctorName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold); DoctorGrouping.specialty(group.map { it.prescription.doctorSpecialty }).takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) } }
                        DrillProgress(((ownAverage ?: 0.0) / 100).toFloat(), Color(0xFF2563EB))
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${group.size} Rx", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        val bg = if ((ownAverage ?: 0.0) >= 25) Color(0xFFECFDF5) else if ((ownAverage ?: 0.0) > 0) Color(0xFFEFF6FF) else Color(0xFFF1F5F9)
                        val fg = if ((ownAverage ?: 0.0) >= 25) Color(0xFF047857) else if ((ownAverage ?: 0.0) > 0) Color(0xFF1D4ED8) else Color(0xFF475569)
                        EnterpriseStatusPill(ownAverage?.let { String.format(java.util.Locale.US, "%.1f%% Own", it) } ?: "Unavailable", bg, fg)
                    }
                    Icon(Icons.Filled.ChevronRight, contentDescription = "Inspect doctor", modifier = Modifier.size(18.dp))
                }
                HorizontalDivider()
            }
        } }
        Text("Recent Prescriptions", style = MaterialTheme.typography.titleMedium)
        if (auditEvents.isEmpty()) EnterpriseEmpty("No Recent Prescriptions", "Synced prescriptions from your team will appear here.", Icons.Filled.Description)
        auditEvents.take(20).forEach { event -> SupervisorRxCard(event.prescription, event.medicines, ownCompany, onClick = { selectedRx = event.prescription }, onMedicine = { selectedMedicine = it }) }
        Text("Team data reflects synced results; older scans may lack capture metadata. CSV includes the last 30 days.", style = MaterialTheme.typography.bodySmall)
    }
}

/** Rounded progress track with no Material stop indicator. */
@Composable
private fun DrillProgress(progress: Float, color: Color) {
    Box(Modifier.fillMaxWidth().height(6.dp).background(Color(0xFFE2E8F0), CircleShape)) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(6.dp).background(color, CircleShape))
    }
}

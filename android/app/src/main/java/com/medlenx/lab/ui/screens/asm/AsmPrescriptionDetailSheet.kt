package com.medlenx.lab.ui.screens.asm

import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import com.medlenx.lab.ui.components.MedicineChip
import com.medlenx.lab.ui.components.displayMedicineText
import com.medlenx.lab.ui.components.MetricTile
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.medlenx.lab.data.local.MedexEntity
import com.medlenx.lab.data.local.PrescriptionEntity
import com.medlenx.lab.data.local.ScannedMedicineEntity
import com.medlenx.lab.data.repo.MedicineMatcher
import com.medlenx.lab.data.repo.RxAudit
import com.medlenx.lab.ui.components.EnterpriseCard
import com.medlenx.lab.ui.components.EnterpriseStatusPill
import com.medlenx.lab.ui.components.OfficerAvatar
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun joinMeta(vararg parts: String?): String = parts.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.joinToString(" · ")
private fun dateTime(time: Long) = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd MMM yyyy, h:mm a", Locale.US))
private fun verdict(value: String) = when (value) { "IN_TERRITORY" -> "In Territory"; "OFF_TERRITORY" -> "Off Territory"; else -> "Location Unknown" }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SupervisorRxCard(rx: PrescriptionEntity, meds: List<ScannedMedicineEntity>, ownCompany: String, onClick: () -> Unit, onMedicine: (ScannedMedicineEntity) -> Unit) {
    val ownCount = meds.count { ownCompany.isNotBlank() && MedicineMatcher.sameCompany(it.companyName, ownCompany) }
    EnterpriseCard(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(rx.doctorName.ifBlank { "Unknown doctor" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (rx.doctorSpecialty.isNotBlank()) Text(rx.doctorSpecialty, style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
                }
                if (ownCount > 0 && meds.isNotEmpty()) EnterpriseStatusPill(String.format(Locale.US, "%.1f%% Own", ownCount * 100.0 / meds.size), Color(0xFFECFDF5), Color(0xFF047857))
                EnterpriseStatusPill("${meds.size} Meds", Color(0xFFF1F5F9), Color(0xFF475569))
                Icon(Icons.Filled.ChevronRight, contentDescription = "Inspect prescription", modifier = Modifier.size(18.dp))
            }
            Text(joinMeta(rx.creatorName, rx.territory, dateTime(rx.createdAt)), style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                meds.take(5).forEach { med -> MedicineChip(med.brandName.ifBlank { med.generic.ifBlank { "Unidentified" } }, ownCompany.isNotBlank() && MedicineMatcher.sameCompany(med.companyName, ownCompany), onClick = { onMedicine(med) }) }
                if (meds.size > 5) MedicineChip("+${meds.size - 5} more", more = true)
            }
            if (rx.isDuplicate) DuplicateStatusPill(rx.duplicateApproved)
            EnterpriseStatusPill(verdict(rx.territoryVerdict), when (rx.territoryVerdict) { "IN_TERRITORY" -> Color(0xFFDCFCE7); "OFF_TERRITORY" -> Color(0xFFFEE2E2); else -> Color(0xFFF1F5F9) }, Color(0xFF334155))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AsmPrescriptionDetailSheet(vm: AsmDashboardViewModel, rx: PrescriptionEntity, ownCompany: String,
                               onDismiss: () -> Unit, onInspect: (String) -> Unit) {
    var meds by remember(rx.id) { mutableStateOf<List<ScannedMedicineEntity>>(emptyList()) }
    var original by remember(rx.id, rx.duplicateOfScanId) { mutableStateOf<PrescriptionEntity?>(null) }
    LaunchedEffect(rx.id, rx.duplicateOfScanId) {
        original = rx.duplicateOfScanId?.let { vm.graph.database.prescriptionDao().findScopedScan(vm.uid, rx.companyId, it, rx.creatorUid) }
    }
    var drug by remember(rx.id) { mutableStateOf<ScannedMedicineEntity?>(null) }
    LaunchedEffect(rx.id, vm.uid) { meds = vm.graph.database.prescriptionDao().medicinesFor(vm.uid, rx.id) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color.White) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(rx.doctorName.ifBlank { "Unknown doctor" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (rx.doctorSpecialty.isNotBlank()) Text(rx.doctorSpecialty, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF64748B))
            if (rx.isDuplicate) {
                DuplicateStatusPill(rx.duplicateApproved)
                Text((if (rx.duplicateApproved) "Owner-approved duplicate." else "Unapproved duplicate; excluded from credit.") +
                    (original?.let { " Earlier scan: ${dateTime(it.createdAt)}." } ?: ""),
                    Modifier.fillMaxWidth().background(Color(0xFFFFF7ED), RoundedCornerShape(10.dp)).padding(10.dp), style = MaterialTheme.typography.bodySmall)
            }
            val pillColor = when (rx.territoryVerdict) { "IN_TERRITORY" -> Color(0xFFDCFCE7); "OFF_TERRITORY" -> Color(0xFFFEE2E2); else -> Color(0xFFF1F5F9) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(dateTime(rx.createdAt), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                EnterpriseStatusPill(verdict(rx.territoryVerdict), pillColor, Color(0xFF334155))
            }
            Row(Modifier.fillMaxWidth().background(Color(0xFFF8FAFC), RoundedCornerShape(14.dp)).border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(14.dp)).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OfficerAvatar(imageUri = null, fallbackName = rx.creatorName, size = 40.dp)
                Column(Modifier.weight(1f)) { Text("Scanned by ${rx.creatorName.ifBlank { "Name unavailable" }}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall); Text(joinMeta(rx.territory, rx.district, rx.upazila), style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B)) }
                Text("Inspect MPO ›", modifier = Modifier.background(Color(0xFFEFF6FF), RoundedCornerShape(50)).clickable(enabled = rx.creatorUid.isNotBlank()) { onDismiss(); onInspect(rx.creatorUid) }.padding(horizontal = 8.dp, vertical = 8.dp), color = Color(0xFF1D4ED8), style = MaterialTheme.typography.labelSmall)
            }
            val own = meds.count { ownCompany.isNotBlank() && MedicineMatcher.sameCompany(it.companyName, ownCompany) }
            val share = if (meds.isEmpty() || ownCompany.isBlank()) "Unavailable" else String.format(Locale.US, "%.1f%%", own * 100.0 / meds.size)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MetricTile("Total Meds", meds.size.toString(), Modifier.weight(1f))
                MetricTile("Own Brands", if (ownCompany.isBlank()) "—" else own.toString(), Modifier.weight(1f))
                MetricTile("Own Share", share, Modifier.weight(1f))
            }
            if (meds.isEmpty()) Text("No medicines available.")
            meds.forEach { med ->
                val ownLabel = if (ownCompany.isBlank() || med.companyName.isNullOrBlank()) "Company unavailable" else if (MedicineMatcher.sameCompany(med.companyName, ownCompany)) "Own" else "Competitor"
                val ownMed = ownLabel == "Own"
                Row(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).border(1.dp, if (ownMed) Color(0xFFA7F3D0) else Color(0xFFE2E8F0), RoundedCornerShape(12.dp)).clickable { drug = med }.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.width(4.dp).height(72.dp).background(if (ownMed) Color(0xFF10B981) else Color(0xFFCBD5E1), RoundedCornerShape(50)))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(displayMedicineText(med.brandName.ifBlank { med.generic.ifBlank { "Unidentified medicine" } }), fontWeight = FontWeight.Bold)
                        Text(joinMeta(displayMedicineText(med.generic), displayMedicineText(med.companyName)), style = MaterialTheme.typography.bodySmall, color = Color(0xFF475569))
                        val dosage = joinMeta(med.dosageForm, med.strength, med.dosage)
                        if (dosage.isNotBlank()) Text(dosage, style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            EnterpriseStatusPill(ownLabel, if (ownMed) Color(0xFFECFDF5) else Color(0xFFF1F5F9), if (ownMed) Color(0xFF047857) else Color(0xFF334155))
                            EnterpriseStatusPill("AI ${RxAudit.confidencePercentOf(med.confidenceScore)}%", Color(0xFFEFF6FF), Color(0xFF1E40AF))
                            Text("Drug Info ›", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                        }
                    }
                }
            }
            OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().navigationBarsPadding()) { Text("Close") }
        }
    }
    drug?.let { med -> MedexQuickInfoSheet(vm, med.medexProductId, med.brandName, med.generic) { drug = null } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MedexQuickInfoSheet(vm: AsmDashboardViewModel, id: String?, brand: String, generic: String, onDismiss: () -> Unit) {
    var results by remember(id, brand, generic) { mutableStateOf<List<MedexEntity>>(emptyList()) }
    var loading by remember(id, brand, generic) { mutableStateOf(true) }
    LaunchedEffect(id, brand, generic) {
        val dao = vm.graph.database.medexDao()
        val byId = id?.takeIf { it.isNotBlank() }?.let { dao.byId(it) }
        val byBrand = if (byId == null && brand.isNotBlank()) dao.byBrandExact(brand).take(10) else emptyList()
        results = if (byId != null) listOf(byId) else byBrand.ifEmpty { if (generic.isNotBlank()) dao.byGenericExact(generic) else emptyList() }
        loading = false
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color.White) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("MedEx Drug Quick-Info", style = MaterialTheme.typography.titleLarge)
            if (loading) Text("Looking up catalogue…") else if (results.isEmpty()) Text("No matching catalogue entry found.")
            results.forEach { item -> EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                Text(displayMedicineText(item.brandName), fontWeight = FontWeight.Bold)
                Text(joinMeta(displayMedicineText(item.generic), item.strength, item.form, displayMedicineText(item.company)))
                Text("Pack and price information is not available in the local catalogue.", style = MaterialTheme.typography.bodySmall)
            } } }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Close") }
        }
    }
}

/** Live feed can precede Room restore. Show only metadata actually present in that feed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AsmLivePrescriptionSheet(vm: AsmDashboardViewModel, scan: com.medlenx.lab.data.sync.TeamScan,
                             onDismiss: () -> Unit, onInspect: (String) -> Unit) {
    var drug by remember(scan.id) { mutableStateOf<com.medlenx.lab.data.sync.TeamMedicine?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color.White) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(scan.doctor.ifBlank { "Unknown doctor" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (scan.specialty.isNotBlank()) Text(scan.specialty)
            Text(scan.captureTimestamp?.let { dateTime(it) } ?: "Capture time unavailable")
            Text(joinMeta("Scanned by ${scan.officer.ifBlank { "Name unavailable" }}", scan.territory))
            EnterpriseStatusPill("Location Unknown", Color(0xFFF1F5F9), Color(0xFF334155))
            Text("Live feed preview. Full capture details become available when team history syncs to this device.", style = MaterialTheme.typography.bodySmall)
            Text("${scan.medicines.size} medicines", fontWeight = FontWeight.Bold)
            scan.medicines.forEach { med -> EnterpriseCard(Modifier.fillMaxWidth().clickable { drug = med }) { Column(Modifier.padding(12.dp)) {
                Text(displayMedicineText(med.brand.ifBlank { med.generic.ifBlank { "Unidentified medicine" } }), fontWeight = FontWeight.Bold)
                Text(joinMeta(displayMedicineText(med.generic), displayMedicineText(med.company), "AI confidence ${RxAudit.confidencePercentOf(med.confidence)}%"))
            } } }
            TextButton(onClick = { onDismiss(); onInspect(scan.createdByUid) }, enabled = scan.createdByUid.isNotBlank()) { Text("Inspect MPO") }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Close") }
        }
    }
    drug?.let { MedexQuickInfoSheet(vm, null, it.brand, it.generic) { drug = null } }
}

@Composable
private fun DuplicateStatusPill(approved: Boolean) {
    EnterpriseStatusPill(if (approved) "Duplicate · Approved" else "Duplicate", if (approved) Color(0xFFF1F5F9) else Color(0xFFFFEDD5), if (approved) Color(0xFF475569) else Color(0xFF9A3412))
}

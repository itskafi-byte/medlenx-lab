package com.medlenx.lab.ui.screens.asm

import androidx.compose.foundation.clickable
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

@Composable
fun SupervisorRxCard(rx: PrescriptionEntity, meds: List<ScannedMedicineEntity>, onClick: () -> Unit, onMedicine: (ScannedMedicineEntity) -> Unit) {
    EnterpriseCard(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(rx.doctorName.ifBlank { "Unknown doctor" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (rx.doctorSpecialty.isNotBlank()) Text(rx.doctorSpecialty, style = MaterialTheme.typography.bodySmall)
                }
                Text("${meds.size} Meds", style = MaterialTheme.typography.labelMedium)
                Icon(Icons.Filled.ChevronRight, contentDescription = "Inspect prescription")
            }
            Text(joinMeta(rx.creatorName, rx.territory, dateTime(rx.createdAt)), style = MaterialTheme.typography.bodySmall)
            androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                meds.take(4).forEach { med -> TextButton(onClick = { onMedicine(med) }, modifier = Modifier.weight(1f)) { Text(med.brandName.ifBlank { med.generic }, maxLines = 1) } }
            }
            if (meds.size > 4) Text("+${meds.size - 4} more", style = MaterialTheme.typography.labelSmall)
            EnterpriseStatusPill(verdict(rx.territoryVerdict), when (rx.territoryVerdict) { "IN_TERRITORY" -> Color(0xFFDCFCE7); "OFF_TERRITORY" -> Color(0xFFFEE2E2); else -> Color(0xFFF1F5F9) }, Color(0xFF334155))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AsmPrescriptionDetailSheet(vm: AsmDashboardViewModel, rx: PrescriptionEntity, ownCompany: String,
                               onDismiss: () -> Unit, onInspect: (String) -> Unit) {
    var meds by remember(rx.id) { mutableStateOf<List<ScannedMedicineEntity>>(emptyList()) }
    var drug by remember(rx.id) { mutableStateOf<ScannedMedicineEntity?>(null) }
    LaunchedEffect(rx.id, vm.uid) { meds = vm.graph.database.prescriptionDao().medicinesFor(vm.uid, rx.id) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color.White) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(rx.doctorName.ifBlank { "Unknown doctor" }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (rx.doctorSpecialty.isNotBlank()) Text(rx.doctorSpecialty, style = MaterialTheme.typography.bodyMedium)
            Text(dateTime(rx.createdAt), style = MaterialTheme.typography.bodySmall)
            val pillColor = when (rx.territoryVerdict) { "IN_TERRITORY" -> Color(0xFFDCFCE7); "OFF_TERRITORY" -> Color(0xFFFEE2E2); else -> Color(0xFFF1F5F9) }
            EnterpriseStatusPill(verdict(rx.territoryVerdict), pillColor, Color(0xFF334155))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(40.dp).background(Color(0xFFDBEAFE), CircleShape), contentAlignment = Alignment.Center) { Text(rx.creatorName.trim().firstOrNull()?.uppercase() ?: "?", fontWeight = FontWeight.Bold) }
                Column(Modifier.weight(1f)) { Text("Scanned by ${rx.creatorName.ifBlank { "Name unavailable" }}"); Text(joinMeta(rx.territory, rx.district, rx.upazila), style = MaterialTheme.typography.bodySmall) }
                TextButton(onClick = { onDismiss(); onInspect(rx.creatorUid) }, enabled = rx.creatorUid.isNotBlank()) { Text("Inspect MPO") }
            }
            val own = meds.count { ownCompany.isNotBlank() && MedicineMatcher.sameCompany(it.companyName, ownCompany) }
            val share = if (meds.isEmpty() || ownCompany.isBlank()) "Unavailable" else "${own * 100 / meds.size}%"
            Text("Total Medicines: ${meds.size}   |   Own: ${if (ownCompany.isBlank()) "—" else own}   |   Share: $share", style = MaterialTheme.typography.labelMedium)
            if (meds.isEmpty()) Text("No medicines available.")
            meds.forEach { med -> EnterpriseCard(Modifier.fillMaxWidth().clickable { drug = med }) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(med.brandName.ifBlank { med.generic.ifBlank { "Unidentified medicine" } }, fontWeight = FontWeight.Bold)
                Text(joinMeta(med.generic, med.companyName), style = MaterialTheme.typography.bodySmall)
                Text(joinMeta(med.dosageForm, med.strength, med.dosage), style = MaterialTheme.typography.bodySmall)
                val ownLabel = if (ownCompany.isBlank() || med.companyName.isNullOrBlank()) "Company unavailable" else if (MedicineMatcher.sameCompany(med.companyName, ownCompany)) "Own" else "Competitor"
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EnterpriseStatusPill(ownLabel, if (ownLabel == "Own") Color(0xFFDCFCE7) else Color(0xFFF1F5F9), Color(0xFF334155))
                    EnterpriseStatusPill("AI ${RxAudit.confidencePercentOf(med.confidenceScore)}%", Color(0xFFEFF6FF), Color(0xFF1E40AF))
                }
            } } }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Close") }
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
                Text(item.brandName, fontWeight = FontWeight.Bold)
                Text(joinMeta(item.generic, item.strength, item.form, item.company))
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
                Text(med.brand.ifBlank { med.generic.ifBlank { "Unidentified medicine" } }, fontWeight = FontWeight.Bold)
                Text(joinMeta(med.generic, med.company, "AI confidence ${RxAudit.confidencePercentOf(med.confidence)}%"))
            } } }
            TextButton(onClick = { onDismiss(); onInspect(scan.createdByUid) }, enabled = scan.createdByUid.isNotBlank()) { Text("Inspect MPO") }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Close") }
        }
    }
    drug?.let { MedexQuickInfoSheet(vm, null, it.brand, it.generic) { drug = null } }
}

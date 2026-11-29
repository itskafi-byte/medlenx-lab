package com.medlenx.lab.ui.screens.team

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.medlenx.lab.data.sync.TeamFeedState
import com.medlenx.lab.data.sync.TeamScan
import com.medlenx.lab.data.sync.TeamMedicine
import com.medlenx.lab.ui.screens.asm.joinMeta
import com.medlenx.lab.data.repo.RxAudit
import com.medlenx.lab.data.repo.MedicineMatcher
import com.medlenx.lab.ui.components.displayMedicineText
import com.medlenx.lab.ui.components.AuditMedicineChip
import com.medlenx.lab.ui.components.AuditFeedCard
import com.medlenx.lab.ui.components.MlxCard
import com.medlenx.lab.ui.theme.Mlx
import com.medlenx.lab.ui.theme.MlxType
import kotlinx.coroutines.flow.StateFlow
import android.text.format.DateUtils

@Composable
fun TeamFeed(feed: StateFlow<TeamFeedState>, onScan: ((TeamScan) -> Unit)? = null, onMedicine: ((TeamMedicine) -> Unit)? = null, ownCompany: String = "") {
    val state by feed.collectAsState()
    var selected by remember { mutableStateOf<TeamScan?>(null) }
    selected?.let { scan ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text("Prescription audit") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(joinMeta(scan.doctor, scan.specialty))
                    Text(joinMeta(scan.officer, scan.territory))
                    scan.medicines.forEach { med ->
                        Text(joinMeta(displayMedicineText(med.brand), displayMedicineText(med.generic), displayMedicineText(med.company), "${RxAudit.confidencePercentOf(med.confidence)}%"))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Close") } },
        )
    }
    MlxCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Live Team Activity", style = MlxType.CardTitle)
            if (state.message.isNotBlank()) Text(state.message, style = MlxType.BodySmall, color = Mlx.Text500)
            state.scans.forEach { scan ->
                val capture = scan.captureTimestamp
                val instant = capture ?: scan.timestamp
                val relative = instant?.let { DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() } ?: "Time unavailable"
                AuditFeedCard(
                    doctor = scan.doctor,
                    time = if (capture == null && scan.timestamp != null) "Uploaded $relative" else relative,
                    medicines = scan.medicines.map { AuditMedicineChip(it.brand.ifBlank { it.generic.ifBlank { "Unidentified medicine" } }, ownCompany.isNotBlank() && MedicineMatcher.sameCompany(it.company, ownCompany)) },
                    attribution = "Scanned by ${scan.officer.ifBlank { "Officer (name unavailable)" }}",
                    officerAvatarId = scan.avatarId,
                    fallbackName = scan.officer.takeIf { scan.avatarResolved && scan.createdByUid.isNotBlank() && it.isNotBlank() },
                    modifier = Modifier.fillMaxWidth().clickable { if (onScan != null) onScan(scan) else selected = scan },
                    onMedicine = onMedicine?.let { callback -> { index -> callback(scan.medicines[index]) } },
                    showChevron = onScan != null,
                    duplicate = scan.isDuplicate, duplicateApproved = scan.duplicateApproved,
                )
            }
        }
    }
}

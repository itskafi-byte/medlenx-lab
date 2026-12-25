package com.medlenx.lab.ui.screens.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import com.medlenx.lab.ui.components.EnterpriseCard
import com.medlenx.lab.ui.components.EnterpriseStatusPill
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material3.Switch
import androidx.compose.material3.AlertDialog
import com.medlenx.lab.data.remote.KeyStatus
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.medlenx.lab.data.local.AvatarStore
import com.medlenx.lab.ui.components.OfficerAvatar
import com.medlenx.lab.ui.components.CompanyBadge
import com.medlenx.lab.ui.components.MlxButton
import com.medlenx.lab.ui.components.MlxCard
import com.medlenx.lab.ui.components.MlxEmptyState
import com.medlenx.lab.ui.components.MlxErrorLine
import com.medlenx.lab.ui.components.MlxIconButton
import com.medlenx.lab.ui.components.MlxTextField
import com.medlenx.lab.ui.components.ProgressTrack
import com.medlenx.lab.ui.components.ButtonTone
import com.medlenx.lab.ui.theme.Mlx
import com.medlenx.lab.ui.theme.MlxD
import com.medlenx.lab.ui.theme.MlxType

/** `SettingsScreen` in `App.tsx:1974`. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    modifier: Modifier = Modifier,
    onOpenHelp: () -> Unit = {},
) {
    val keySlots by vm.keySlots.collectAsState()
    val selectedKeySlot by vm.selectedKeySlot.collectAsState()
    val keyAutoFailover by vm.keyAutoFailover.collectAsState()
    val member by vm.membership.collectAsState()
    val isAsm = member?.active == true && member?.role == com.medlenx.lab.data.model.UserRole.AM_ASM
    val teamFlow = remember(member?.uid, member?.companyId, isAsm) {
        if (isAsm && member != null) vm.fieldDao.team(member!!.uid, member!!.companyId)
        else kotlinx.coroutines.flow.flowOf(emptyList())
    }
    val team by teamFlow.collectAsState(initial = emptyList())
    val targetFlow = remember(member?.uid, member?.companyId, isAsm) {
        if (!isAsm && member != null) vm.fieldDao.targetsForMpo(member!!.uid, member!!.companyId)
        else kotlinx.coroutines.flow.flowOf(emptyList())
    }
    val allocations by targetFlow.collectAsState(initial = emptyList())
    val activeAllocation = allocations.firstOrNull { it.month == java.time.YearMonth.now().toString() && it.syncStatus == "UPLOADED" }
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.selectAvatar(uri)
    }
    var showAvatars by remember { mutableStateOf(false) }
    if (showAvatars) {
        AlertDialog(onDismissRequest = { showAvatars = false }, title = { Text("Choose an avatar") },
            text = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AvatarStore.ids.forEach { id ->
                        OfficerAvatar(imageUri = null, avatarId = id, size = 64.dp,
                            modifier = Modifier.border(if (vm.avatarId == id) 3.dp else 0.dp, Mlx.Brand600, androidx.compose.foundation.shape.CircleShape)
                                .clickable { vm.selectBuiltInAvatar(id); showAvatars = false })
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAvatars = false }) { Text("Close") } })
    }
    vm.purgeConfirmationCount?.let { count ->
        val detail = vm.purgeConfirmationSummary.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        AlertDialog(
            onDismissRequest = vm::cancelPurge,
            title = { Text("Clear Trapped Local Data?") },
            text = {
                Text(
                    "Permanently delete $count unrecoverable local audit(s)$detail and their unreferenced local photos? " +
                        "Only unrecoverable or legacy local items for your account / legacy_user are removed; other signed-in accounts on this device and all Firestore cloud records are never touched. This cannot be undone."
                )
            },
            confirmButton = { TextButton(onClick = vm::confirmPurge) { Text("Delete permanently") } },
            dismissButton = { TextButton(onClick = vm::cancelPurge) { Text("Cancel") } },
        )
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(MlxD.SectionGap),
    ) {
        MlxCard {
            Text("AI Key Pool (MedLenX VL)", style = MlxType.PanelTitle, color = Mlx.Text900)
            TextButton(onClick = { vm.selectKeySlot(0) }) {
                Text(if (selectedKeySlot == 0) "✓ Auto (Best)" else "Auto (Best)")
            }
            keySlots.forEach { slot ->
                val configured = slot.status != KeyStatus.UNCONFIGURED
                val (badge, color) = when (slot.status) {
                    KeyStatus.AVAILABLE -> "✓ Available" to Color(0xFF16803C)
                    KeyStatus.RATE_LIMITED -> "◷ Cooldown / 429" to Color(0xFFAD6800)
                    KeyStatus.EXPIRED -> "✕ Expired" to Color(0xFFB3261E)
                    KeyStatus.INVALID -> "✕ Invalid" to Color(0xFFB3261E)
                    KeyStatus.UNCONFIGURED -> "● Not set" to Color.Gray
                    KeyStatus.UNKNOWN -> "● Unknown" to Color.Gray
                }
                val balance = slot.limitRemaining?.let { "\$" + String.format(java.util.Locale.US, "%.2f", it) } ?: "—"
                val limit = slot.limit?.let { "\$" + String.format(java.util.Locale.US, "%.2f", it) } ?: "—"
                val daily = if (slot.dailyRemaining != null && slot.dailyLimit != null)
                    "${slot.dailyRemaining.toInt()} / ${slot.dailyLimit.toInt()} left" else "—"
                TextButton(onClick = { vm.selectKeySlot(slot.slotIndex) }, enabled = configured) {
                    Column(Modifier.fillMaxWidth()) {
                        Text((if (selectedKeySlot == slot.slotIndex) "✓ " else "") + "Slot ${slot.slotIndex}")
                        Text(badge, color = color, style = MlxType.Meta)
                        Text("Balance: $balance / $limit · Daily: $daily", style = MlxType.Meta)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Auto-failover", modifier = Modifier.weight(1f))
                Switch(checked = keyAutoFailover, onCheckedChange = vm::setKeyAutoFailover)
            }
            OutlinedButton(onClick = vm::refreshKeyAvailability, enabled = !vm.refreshingKeys) {
                Text(if (vm.refreshingKeys) "Refreshing…" else "Refresh Availability")
            }
            val lastChecked = keySlots.maxOfOrNull { it.lastCheckedEpochMs } ?: 0L
            Text(if (lastChecked == 0L) "Last checked: —" else "Last checked: " +
                java.text.DateFormat.getDateTimeInstance().format(java.util.Date(lastChecked)), style = MlxType.Meta)
        }
        MlxCard {
            Text(
                text = "Enterprise Settings & Officer Profile",
                style = MlxType.PanelTitle,
                color = Mlx.Text900,
            )
            Text(
                text = "Onboard your company, identity card and monthly brand targets. " +
                    "Vision-model hits on those brands become KPI progress automatically.",
                style = MlxType.BodySmall,
                color = Mlx.Text500,
                modifier = Modifier.padding(bottom = MlxD.Space4),
            )

            FieldLabel("Profile Avatar")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OfficerAvatar(imageUri = vm.avatarUri, avatarId = vm.avatarId, size = 56.dp,
                    modifier = Modifier.clickable { showAvatars = true })
                Column {
                    OutlinedButton(onClick = { showAvatars = true }) { Text("Choose avatar") }
                    TextButton(onClick = {
                        avatarPicker.launch(PickVisualMediaRequest.Builder()
                            .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly).build())
                    }) { Text("Use local photo") }
                }
            }
            Text("Built-in avatars sync to your team. Your own photo stays on this device; teammates see your selected built-in avatar.",
                style = MlxType.Meta, color = Mlx.Text500)
            if (vm.avatarSyncPending) Text("Saved locally; team avatar sync is pending.", style = MlxType.Meta, color = Mlx.Text500)
            Text("When an officer has no avatar, initials are generated on this device.",
                style = MlxType.Meta, color = Mlx.Text500)
            vm.avatarError?.let { MlxErrorLine(it) }
            Spacer(Modifier.height(MlxD.Space4))

            FieldLabel("Pharmaceutical Company")
            MlxTextField(
                value = vm.companyQuery,
                onValueChange = vm::onCompanyQuery,
                placeholder = "Search Square, Beximco, Incepta...",
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "Selected: ${vm.company.ifBlank { "—" }}",
                style = MlxType.BodySmall,
                color = Mlx.Text500,
                modifier = Modifier.padding(top = MlxD.Space1, bottom = MlxD.Space1),
            )
            if (vm.companyMatches.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Mlx.Surface)
                        .border(BorderStroke(1.dp, Mlx.Brand200), RoundedCornerShape(12.dp))
                        .verticalScroll(rememberScrollState()),
                ) {
                    vm.companyMatches.forEach { name ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { vm.selectCompany(name) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CompanyBadge(name = name, size = 20.dp)
                            Spacer(Modifier.width(MlxD.Space2))
                            Text(text = name, style = MlxType.BodySmall, color = Mlx.Text900)
                        }
                    }
                }
            }

            Spacer(Modifier.height(MlxD.Space4))

            // The export puts the two long labels on a full-width row; on a phone
            // every field is full width, so the grid collapses to a single column.
            FieldLabel("Employee ID")
            MlxTextField(
                value = vm.employeeId,
                onValueChange = vm::updateEmployeeId,
                placeholder = "MR001",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(MlxD.Space3))
            FieldLabel("Full Name")
            MlxTextField(
                value = vm.fullName,
                onValueChange = vm::updateFullName,
                placeholder = "Your name",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(MlxD.Space3))
            SettingsDropdown("Division", vm.division, vm.divisions, vm::updateDivision)
            Spacer(Modifier.height(MlxD.Space3))
            SettingsDropdown(
                "Designated Territory / Zone", vm.territory, vm.territories,
                vm::updateTerritory, enabled = vm.division.isNotBlank(),
                placeholder = if (vm.division.isBlank()) "Select a division first" else "Select a territory",
            )
            Spacer(Modifier.height(MlxD.Space3))
            SettingsDropdown("Assigned Product Portfolio", vm.portfolio, vm.portfolios, vm::updatePortfolio)
            Spacer(Modifier.height(MlxD.Space3))
            if (member?.active == true) {
                val verified = member!!
                EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth().background(Color(0xFFECFDF5), RoundedCornerShape(10.dp)).padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Filled.Verified, contentDescription = null, tint = Color(0xFF15803D), modifier = Modifier.size(18.dp))
                        Text("Admin-Verified Workspace", modifier = Modifier.weight(1f), style = MlxType.CardTitle)
                        EnterpriseStatusPill("Active", Color(0xFFDCFCE7), Color(0xFF166534))
                    }
                    Text("Workspace Access & Verification", style = MlxType.CardTitle)
                    Text(verified.role.label, style = MlxType.BodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkspaceValue("Verified Role", verified.role.shortLabel, Modifier.weight(1f))
                        WorkspaceValue("Company", verified.companyId, Modifier.weight(1f))
                    }
                    if (isAsm) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WorkspaceValue("Zone", verified.zone.ifBlank { "Not assigned" }, Modifier.weight(1f))
                            WorkspaceValue("District", verified.district.ifBlank { "Not assigned" }, Modifier.weight(1f))
                        }
                        Text("Assigned Team: ${team.count()} ${if (team.count() == 1) "MPO" else "MPOs"}", style = MlxType.BodySmall)
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WorkspaceValue("Assigned Supervisor", verified.managerName ?: verified.managerUid ?: "Not assigned", Modifier.weight(1f))
                            WorkspaceValue("Territory", verified.territory.ifBlank { "Not assigned" }, Modifier.weight(1f))
                        }
                    }
                    Text("Role and supervisor assignment are managed by your company admin.", style = MlxType.Meta, color = Mlx.Text500)
                } }
            } else {
                SettingsDropdown(label = "Role", value = vm.role, options = vm.roles,
                    onSelected = vm::updateRole, display = { vm.roleLabels[it] ?: it })
                Text("Awaiting server verification. Local role does not grant cloud access.", color = Mlx.Text500, style = MlxType.BodySmall)
            }
            if (!isAsm) {
                FieldLabel("Daily Scan Target")
                MlxTextField(value = vm.dailyTarget, onValueChange = vm::updateDailyTarget,
                    keyboardType = KeyboardType.Number, modifier = Modifier.fillMaxWidth())
                if (activeAllocation != null) Text("AM/ASM allocation: ${activeAllocation!!.dailyRxTarget} daily / ${activeAllocation!!.monthlyRxTarget} monthly", style = MlxType.BodySmall)
            }
            Spacer(Modifier.height(MlxD.Space4))

            if (!isAsm) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Monthly Brand Targets",
                    style = MlxType.SectionLabel,
                    color = Mlx.Text500,
                    modifier = Modifier.weight(1f),
                )
                MlxButton(
                    text = "Add brand",
                    onClick = vm::addBrand,
                    tone = ButtonTone.Outline,
                    icon = Icons.Filled.Add,
                )
            }
            Spacer(Modifier.height(MlxD.Space2))

            if (vm.targets.isEmpty()) {
                MlxEmptyState(
                    message = "No brand targets yet — add one and scanned hits become KPI progress.",
                    icon = Icons.Filled.Add,
                )
            } else {
                vm.targets.forEachIndexed { i, t ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(MlxD.Space2),
                    ) {
                        MlxTextField(
                            value = t.brand,
                            onValueChange = { vm.updateBrand(i, it, t.monthlyTarget) },
                            placeholder = "Brand",
                            modifier = Modifier.weight(2f),
                        )
                        MlxTextField(
                            value = if (t.monthlyTarget == 0) "" else t.monthlyTarget.toString(),
                            onValueChange = {
                                vm.updateBrand(i, t.brand, it.toIntOrNull() ?: 0)
                            },
                            placeholder = "Target",
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier.weight(1f),
                        )
                        MlxIconButton(
                            icon = Icons.Filled.Close,
                            contentDescription = "Remove ${t.brand.ifBlank { "brand target" }}",
                            onClick = { vm.removeBrand(i) },
                            tint = Mlx.Text400,
                        )
                    }
                    Spacer(Modifier.height(MlxD.Space2))
                    if (t.brand.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(t.brand, style = MlxType.BodySmall, fontWeight = FontWeight.SemiBold, color = Mlx.Text900)
                            Text(
                                "${t.captured} / ${t.monthlyTarget} · ${t.percent}%",
                                style = MlxType.BodySmall,
                                color = Mlx.Text500,
                            )
                        }
                        ProgressTrack(
                            progress = t.percent / 100f,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(MlxD.Space3))
                    }
                }
            }

            }
            Spacer(Modifier.height(MlxD.Space4))
            vm.error?.let { MlxErrorLine(it, Modifier.padding(bottom = MlxD.Space2)) }
            if (vm.saved) {
                Text(
                    text = "Officer card saved.",
                    style = MlxType.BodySmall,
                    color = Mlx.Ok600,
                    modifier = Modifier.padding(bottom = MlxD.Space2),
                )
            }
            MlxButton(
                text = "Save officer card",
                onClick = vm::save,
                icon = Icons.Filled.Save,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(MlxD.Space3))
            OutlinedButton(
                onClick = vm::signOut,
                enabled = vm.pendingUploads == 0 && !vm.signOutBusy && !vm.purgeBusy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
            ) {
                Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Sign out")
            }
            val pending = vm.pendingUploads
            if (pending == null) {
                Text("Checking pending uploads…", style = MlxType.BodySmall, color = Mlx.Text500)
            } else if (pending > 0) {
                Text("Sync in progress. Please wait for $pending pending scan or field records to upload before signing out.",
                    style = MlxType.BodySmall, color = Mlx.Warn600)
                if (vm.syncTrouble) {
                    Text("A scan sync attempt failed or has repeatedly retried. Check your connection. Clear Trapped Local Data removes eligible scans only, not field records.",
                        style = MlxType.BodySmall, color = MaterialTheme.colorScheme.error)
                }
                Text("Field records without a capture-time supervisor cannot be rerouted automatically; contact your administrator.",
                    style = MlxType.Footnote, color = Mlx.Text500)
            }
            if (vm.unroutableFormerManager > 0) Text("${vm.unroutableFormerManager} field records belong to a former supervisor and cannot be automatically rerouted. They remain on this device after sign-out; contact your administrator.", style = MlxType.BodySmall, color = Mlx.Warn600)
            vm.signOutError?.let { Text(it, style = MlxType.BodySmall, color = MaterialTheme.colorScheme.error) }
        }

        MlxCard {
            Row(verticalAlignment = Alignment.Top) {
                SettingsIconBadge(Icons.Filled.CloudSync)
                Spacer(Modifier.width(MlxD.Space2))
                Text(
                    text = if (isAsm) "Offline-first: team records and supervisory actions cache on-device and sync automatically when reconnected." else "Offline-first: scans cache on-device when the rural network drops, then sync on reconnect.",
                    style = MlxType.BodySmall,
                    color = Mlx.Text600,
                )
            }
            if (!isAsm && (vm.pendingApprovalCount > 0 || vm.approvalRetryMessage != null)) {
                if (vm.pendingApprovalCount > 0) {
                    if (vm.rejectedApprovals > 0) {
                        Text(
                            "${vm.rejectedApprovals} duplicate approval(s) were rejected and remain local. Fix access, then retry sync.",
                            style = MlxType.BodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text(
                            "Retry pending duplicate approval updates (${vm.pendingApprovalCount}) after correcting access or connectivity.",
                            style = MlxType.BodySmall,
                            color = Mlx.Text500,
                        )
                    }
                    OutlinedButton(onClick = vm::retryApprovalSync, enabled = !vm.retrySyncBusy) {
                        Text(if (vm.retrySyncBusy) "Syncing..." else "Retry Sync")
                    }
                }
                vm.approvalRetryMessage?.let { Text(it, style = MlxType.BodySmall, color = Mlx.Text600) }
            }
        }

        val summary = vm.trappedSummary
        if (summary.recoverableTotal > 0 || summary.unrecoverableTotal > 0 || vm.purgeMessage != null) {
            MlxCard {
                Text("Advanced", style = MlxType.CardTitle, color = Mlx.Text900)
                if (summary.recoverableTotal > 0) {
                    Text(
                        "Your Pending / Failed Audits: ${summary.recoverablePendingCount} pending, ${summary.recoverableFailedCount} failed, ${summary.pendingApprovalCount} approval update(s).",
                        style = MlxType.BodySmall,
                        color = Mlx.Text700,
                    )
                    OutlinedButton(onClick = vm::retryApprovalSync, enabled = !vm.retrySyncBusy && !vm.purgeBusy && !vm.signOutBusy) {
                        Text(if (vm.retrySyncBusy) "Syncing..." else "Sync & Reconcile Now")
                    }
                    vm.approvalRetryMessage?.let { Text(it, style = MlxType.BodySmall, color = Mlx.Text600) }
                }
                if (summary.unrecoverableTotal > 0) {
                    val reasons = buildList {
                        add("${summary.legacyUserCount} legacy_user")
                        add("${summary.localOnlyCount} local_only (unassigned supervisor)")
                        add("${summary.formerManagerCount} former_supervisor")
                        if (summary.unroutedOwnedCount > 0) add("${summary.unroutedOwnedCount} unrouted")
                        if (summary.unrecoverableRejectedCount > 0) add("${summary.unrecoverableRejectedCount} rejected")
                    }.joinToString(", ")
                    Text(
                        "Legacy / Former-Manager / Unassigned Local Records (${summary.unrecoverableTotal}): $reasons.",
                        style = MlxType.BodySmall,
                        color = Mlx.Text500,
                    )
                    Text(
                        "These records stay local on this device because they have no assigned capture-time supervisor, belong to pre-account legacy_user storage, or are tied to a former supervisor. Other signed-in accounts on this device are never counted or deleted here.",
                        style = MlxType.Footnote,
                        color = Mlx.Text500,
                    )
                    if (summary.canPurge) {
                        OutlinedButton(onClick = vm::preparePurge, enabled = !vm.purgeBusy && !vm.signOutBusy) {
                            Text("Clear Trapped Local Data")
                        }
                    }
                }
                vm.purgeMessage?.let { Text(it, style = MlxType.BodySmall, color = Mlx.Text600) }
            }
        }

        MlxCard(
            modifier = Modifier.clickable { onOpenHelp() },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingsIconBadge(Icons.Filled.MenuBook)
                Spacer(Modifier.width(MlxD.Space3))
                Column(Modifier.weight(1f)) {
                    Text("Help & Guide", style = MlxType.CardTitle, color = Mlx.Text900)
                    Text(
                        if (isAsm) "Team supervision guide, error escalation, BMDC reference" else "Scan guide, error escalation, BMDC reference",
                        style = MlxType.BodySmall,
                        color = Mlx.Text500,
                    )
                }
                androidx.compose.material3.Icon(
                    imageVector = Icons.Filled.ChevronRight,
                    contentDescription = null,
                    tint = Mlx.Text300,
                )
            }
        }
    }
}

@Composable
private fun WorkspaceValue(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) { Text(label, style = MlxType.Meta, color = Mlx.Text500); Text(value, style = MlxType.BodySmall, maxLines = 2) }
}

@Composable
private fun SettingsIconBadge(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Box(Modifier.size(36.dp).background(Color(0xFFEFF6FF), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = Mlx.Brand600, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        style = MlxType.FieldLabel,
        color = Mlx.Text500,
        modifier = Modifier.padding(bottom = MlxD.Space1),
    )
}

/** Keeps a previously saved custom value visible without silently replacing it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsDropdown(
    label: String,
    value: String,
    options: List<String>,
    onSelected: (String) -> Unit,
    enabled: Boolean = true,
    placeholder: String = "Select an option",
    display: (String) -> String = { it },
) {
    var expanded by remember { mutableStateOf(false) }
    val choices = if (value.isNotBlank() && value !in options) listOf(value) + options else options
    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { if (enabled) expanded = !expanded },
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = display(value), onValueChange = {}, readOnly = true, enabled = enabled,
            label = { Text(label) }, placeholder = { Text(placeholder) }, singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.menuAnchor().fillMaxWidth(),
        )
        this.ExposedDropdownMenu(
            expanded = expanded && enabled, onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 320.dp),
        ) {
            choices.forEach { item ->
                DropdownMenuItem(text = { Text(display(item)) }, onClick = {
                    onSelected(item)
                    expanded = false
                })
            }
        }
    }
}

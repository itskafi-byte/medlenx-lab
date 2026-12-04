package com.medlenx.lab.ui.screens.scan

import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Work
import androidx.compose.material.icons.rounded.TrackChanges
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material3.Button
import com.medlenx.lab.ui.components.PrimaryAction
import com.medlenx.lab.ui.components.SecondaryAction
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.medlenx.lab.R
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.medlenx.lab.data.local.DrillCountRow
import com.medlenx.lab.data.local.PrescriptionEntity
import com.medlenx.lab.data.local.UserCaptureFiles
import com.medlenx.lab.data.repo.PharmaHub
import com.medlenx.lab.ui.screens.analytics.RecentRxRow
import com.medlenx.lab.ui.screens.analytics.toRecentRxRows
import com.medlenx.lab.ui.screens.hub.HubViewModel
import com.medlenx.lab.ui.theme.Mlx
import com.medlenx.lab.ui.theme.MlxShape
import com.medlenx.lab.ui.theme.MlxType
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
fun ScanHome(
    vm: ScanViewModel,
    hubVm: HubViewModel,
    fieldVm: com.medlenx.lab.ui.screens.field.FieldWorkViewModel,
    onOpenField: () -> Unit,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onOpenAudit: (RecentRxRow) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenHub: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val membership by fieldVm.graph.deviceState.memberSession.collectAsState()
    val member = membership?.takeIf { it.uid == fieldVm.uid } ?: fieldVm.captureMember()
    val company = member?.companyId.orEmpty()
    val targetFlow = remember(fieldVm.uid, company) {
        if (company.isBlank()) kotlinx.coroutines.flow.flowOf(emptyList()) else fieldVm.dao.targetsForMpo(fieldVm.uid, company)
    }
    val allocations by targetFlow.collectAsState(initial = emptyList())
    val allocation = allocations.firstOrNull { it.month == java.time.YearMonth.now().toString() && it.syncStatus == "UPLOADED" && it.managerUid == member?.managerUid }
    val activeTarget = allocation?.dailyRxTarget ?: vm.dailyTarget
    val allocatedBrands = remember(allocation?.brandTargetsJson, vm.monthlyBrandCounts) {
        allocation?.brandTargetsJson?.let { raw -> runCatching {
            val json = org.json.JSONObject(raw)
            json.keys().asSequence().mapNotNull { name ->
                val amount = (json.opt(name) as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0 } ?: return@mapNotNull null
                DashboardBrandKpi(name, amount, vm.monthlyBrandCounts[name.trim().lowercase(java.util.Locale.ROOT)] ?: 0)
            }.sortedBy { it.brand.lowercase(java.util.Locale.ROOT) }.toList()
        }.getOrNull() }
    }
    val brandTargets = allocatedBrands ?: vm.monthlyBrandKpis
    var selected by remember { mutableStateOf<PrescriptionEntity?>(null) }
    vm.claimCompany?.let { company ->
        AlertDialog(
            onDismissRequest = { if (!vm.claimBusy) vm.cancelClaim() },
            title = { Text("Assign unassigned audits?") },
            text = { Text("Assign ${vm.claimCount} of your unassigned audits to $company and queue their results for team sync. Prescription photos stay on this device. This cannot automatically be rerouted later.") },
            confirmButton = {
                TextButton(onClick = vm::confirmClaim, enabled = !vm.claimBusy) { Text("Assign to $company & Sync") }
            },
            dismissButton = { TextButton(onClick = vm::cancelClaim, enabled = !vm.claimBusy) { Text("Cancel") } },
        )
    }
    selected?.let { rx ->
        val image = remember(rx.imagePath) { File(rx.imagePath) }
        val transform = remember(rx.id) { ViewerTransform() }
        Dialog(onDismissRequest = { selected = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxWidth().padding(16.dp).background(Mlx.Surface, MlxShape.Large).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Prescription ${rx.rxNo}", modifier = Modifier.weight(1f), style = MlxType.CardTitle)
                    IconButton(onClick = { selected = null }) { Icon(Icons.Filled.Close, "Close") }
                }
                if (rx.imagePath.isNotBlank() && image.isFile && UserCaptureFiles.ownsStored(context, vm.currentUid, image)) {
                    Box(Modifier.fillMaxWidth().height(300.dp)) {
                        PrescriptionImageViewer(imageUri = Uri.fromFile(image).toString(), transform = transform)
                    }
                    Text("Pinch or double-tap to zoom · Two fingers to pan", style = MlxType.Footnote)
                } else Text(
                    if (rx.restoreScanId != null) "Image not backed up to cloud. This restored summary contains only shared scan results."
                    else "This image is unavailable or requires legacy review.",
                    style = MlxType.BodySmall,
                )
                SecondaryAction(onClick = { selected = null; onOpenAudit(listOf(rx).toRecentRxRows().first()) },
                    modifier = Modifier.fillMaxWidth()) { Text("View saved audit") }
            }
        }
    }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val twoColumns = maxWidth >= 560.dp
        if (twoColumns) {
            Row(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    CaptureHero(onCamera, onGallery)
                    if (vm.online && vm.queuedScans > vm.brokenQueuedScans.size) {
                        PrimaryAction(onClick = vm::syncQueuedScans) { Text("Review queued scans (${vm.queuedScans - vm.brokenQueuedScans.size})") }
                    }
                    BrokenQueueCard(vm)
                    com.medlenx.lab.ui.screens.field.FieldProgressCard(fieldVm, onOpenField)
                    DailyTargetCard(vm, activeTarget, allocation?.monthlyRxTarget)
                    MonthlyBrandTargets(brandTargets)
                    TopDoctorsSummary(vm.weeklyTopDoctors)
                    ClaimAuditsCard(vm)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    RecentCaptures(vm.recentCaptures, vm.currentUid) { selected = it }
                    HubFeed(hubVm, onOpenUrl, onOpenHub)
                }
            }
        } else {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CaptureHero(onCamera, onGallery)
                if (vm.online && vm.queuedScans > vm.brokenQueuedScans.size) {
                    PrimaryAction(onClick = vm::syncQueuedScans) { Text("Review queued scans (${vm.queuedScans - vm.brokenQueuedScans.size})") }
                }
                BrokenQueueCard(vm)
                com.medlenx.lab.ui.screens.field.FieldProgressCard(fieldVm, onOpenField)
                DailyTargetCard(vm, activeTarget, allocation?.monthlyRxTarget)
                MonthlyBrandTargets(brandTargets)
                TopDoctorsSummary(vm.weeklyTopDoctors)
                ClaimAuditsCard(vm)
                RecentCaptures(vm.recentCaptures, vm.currentUid) { selected = it }
                HubFeed(hubVm, onOpenUrl, onOpenHub)
            }
        }
    }
}

@Composable
private fun BrokenQueueCard(vm: ScanViewModel) {
    val broken = vm.brokenQueuedScans
    if (broken.isEmpty()) return
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "${broken.size} queued capture(s) have a missing or unreadable photo",
                style = MlxType.CardTitle,
            )
            Text(
                text = "Newer valid queued captures remain available for review. You can discard broken queue entries individually.",
                style = MlxType.BodySmall,
                color = Mlx.Text500,
            )
            broken.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = File(row.imagePath).name.ifBlank { "Queued item #${row.id}" },
                        style = MlxType.BodySmall,
                        color = Mlx.Text700,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = { vm.discardBrokenQueuedScan(row.id) }) {
                        Text("Discard")
                    }
                }
            }
        }
    }
}

@Composable
private fun ClaimAuditsCard(vm: ScanViewModel) {
    if (vm.claimableAudits == 0 && vm.claimMessage == null) return
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (vm.claimableAudits > 0) {
                Text("You have ${vm.claimableAudits} unassigned offline scans.", style = MlxType.CardTitle)
                Text("Only scans assigned to this account can be claimed. Connect to verify your approved company.",
                    style = MlxType.BodySmall, color = Mlx.Text500)
                PrimaryAction(onClick = vm::prepareClaim, enabled = !vm.claimBusy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (vm.claimBusy) "Verifying…" else "Assign to company & Sync")
                }
            }
            vm.claimMessage?.let { Text(it, style = MlxType.BodySmall, color = Mlx.Text700) }
        }
    }
}

@Composable
private fun CaptureHero(onCamera: () -> Unit, onGallery: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().clip(MlxShape.Large)
            .background(Brush.linearGradient(listOf(Mlx.Brand900, Mlx.Brand800, Mlx.Brand700))),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            tint = Mlx.Cyan200.copy(alpha = 0.18f),
            modifier = Modifier.align(Alignment.TopEnd).size(120.dp),
        )
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("PRESCRIPTION WORKSPACE", style = MlxType.FieldLabel, color = Mlx.Cyan200)
            Text("New Prescription Audit", style = MlxType.HeroTitle, color = Color.White)
            Text("Capture a prescription to review its medicines.", style = MlxType.BodySmall, color = Color.White)
            Button(onClick = onCamera, modifier = Modifier.fillMaxWidth().height(60.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Mlx.Cyan200, contentColor = Mlx.Brand900)) {
                Icon(Icons.Rounded.CameraAlt, contentDescription = null)
                Text("  Open Camera", color = Mlx.Brand900, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onGallery, modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.8f)),
            ) {
                Icon(Icons.Filled.FolderOpen, contentDescription = null)
                Text("  Choose File", color = Color.White)
            }
        }
    }
}

@Composable
private fun DailyTargetCard(vm: ScanViewModel, target: Int, monthlyTarget: Int?) {
    val progress = (vm.todayCount.toFloat() / target.coerceAtLeast(1)).coerceIn(0f, 1f)
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(40.dp).background(Mlx.Ok100, MlxShape.Medium), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.TrackChanges, contentDescription = null, tint = Mlx.Ok500)
                }
                Column {
                    Text("Daily Target", style = MlxType.CardTitle)
                    Text("Today's scans", style = MlxType.Footnote, color = Mlx.Text500)
                }
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(vm.todayCount.toString(), style = MlxType.KpiValue.copy(fontSize = 38.sp, lineHeight = 44.sp))
                Text("/ $target", style = MlxType.CardTitle, color = Mlx.Text500, modifier = Modifier.padding(bottom = 5.dp))
            }
            Box(
                Modifier.fillMaxWidth().height(16.dp).clip(CircleShape).background(Mlx.Brand200)
                    .progressSemantics(progress),
            ) {
                Box(Modifier.fillMaxWidth(progress).height(16.dp).clip(CircleShape)
                    .background(Mlx.Cyan500))
            }
            Text(if (monthlyTarget != null) "AM/ASM allocation · monthly target $monthlyTarget" else "Your scans · change your target in Settings", style = MlxType.Footnote, color = Mlx.Text500)
        }
    }
}

@Composable
private fun MonthlyBrandTargets(rows: List<DashboardBrandKpi>?) {
    Surface(modifier = Modifier.fillMaxWidth(), shape = MlxShape.Medium,
        color = Color.White, shadowElevation = 2.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Monthly Brand Targets", style = MlxType.CardTitle)
            Text("Saved scans containing each brand · current month", style = MlxType.Footnote, color = Mlx.Text500)
            when {
                rows == null -> Text("Loading targets…", style = MlxType.BodySmall, color = Mlx.Text500)
                rows.isEmpty() -> Text("No brand targets yet. Add them in Settings.", style = MlxType.BodySmall, color = Mlx.Text500)
                else -> rows.forEach { row ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(row.brand, modifier = Modifier.weight(1f), style = MlxType.BodySmall,
                                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (row.target > 0) "${row.scans} / ${if (row.target % 1.0 == 0.0) row.target.toLong().toString() else row.target.toString()}" else "${row.scans} scans · no target",
                                style = MlxType.Meta, color = Mlx.Text500)
                        }
                        val progress = if (row.target > 0) (row.scans.toDouble() / row.target).toFloat().coerceIn(0f, 1f) else 0f
                        Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Mlx.Brand100)
                            .progressSemantics(progress)) {
                            Box(Modifier.fillMaxWidth(progress).height(8.dp).clip(CircleShape).background(Mlx.Cyan500))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopDoctorsSummary(rows: List<DrillCountRow>?) {
    Surface(modifier = Modifier.fillMaxWidth(), shape = MlxShape.Medium,
        color = Color.White, shadowElevation = 2.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Top Doctors (This Week)", style = MlxType.CardTitle)
            Text("Monday–Sunday · saved scans", style = MlxType.Footnote, color = Mlx.Text500)
            when {
                rows == null -> Text("Loading doctors…", style = MlxType.BodySmall, color = Mlx.Text500)
                rows.isEmpty() -> Text("No named doctors in this week's saved scans yet.", style = MlxType.BodySmall, color = Mlx.Text500)
                else -> rows.forEachIndexed { index, row ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(28.dp).background(Mlx.Brand100, CircleShape), contentAlignment = Alignment.Center) {
                            Text("${index + 1}", style = MlxType.MicroPill, color = Mlx.Brand700)
                        }
                        Text(row.name, modifier = Modifier.weight(1f), style = MlxType.BodySmall,
                            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${row.count} ${if (row.count == 1) "scan" else "scans"}", style = MlxType.Meta, color = Mlx.Text500)
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentCaptures(captures: List<PrescriptionEntity>, currentUid: String, onSelect: (PrescriptionEntity) -> Unit) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (isActive) { delay(60_000); now = System.currentTimeMillis() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Recent Captures", style = MlxType.CardTitle)
        if (captures.isEmpty()) {
            Surface(shape = MlxShape.Medium, color = Color.White, shadowElevation = 2.dp) {
                Text("Saved prescriptions will appear here.", modifier = Modifier.fillMaxWidth().padding(16.dp),
                    style = MlxType.BodySmall, color = Mlx.Text500)
            }
        } else captures.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { rx ->
                    Column(Modifier.weight(1f).clip(MlxShape.Medium).background(Color.White).clickable { onSelect(rx) }) {
                        Box(Modifier.fillMaxWidth().height(90.dp).background(Mlx.Brand100), contentAlignment = Alignment.Center) {
                            if (rx.imagePath.isNotBlank() && File(rx.imagePath).isFile && UserCaptureFiles.ownsStored(context, currentUid, File(rx.imagePath))) {
                                AsyncImage(model = File(rx.imagePath), contentDescription = "Prescription ${rx.rxNo}",
                                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else Icon(Icons.Filled.Image,
                                contentDescription = if (rx.restoreScanId != null) "Image not backed up to cloud" else "Image unavailable",
                                tint = Mlx.Text400, modifier = Modifier.size(28.dp))
                        }
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(rx.doctorName.ifBlank { "Unknown doctor" }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MlxType.BodySmall, fontWeight = FontWeight.SemiBold)
                            val relative = DateUtils.getRelativeTimeSpanString(rx.createdAt, now, DateUtils.MINUTE_IN_MILLIS).toString()
                            Text(if (rx.restoreScanId != null) "Cloud date · $relative" else relative,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MlxType.Footnote, color = Mlx.Text500)
                            // Recent Captures contains saved, verified audits. Upload
                            // PENDING is not the same thing as an audit in progress.
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = Mlx.Ok500, modifier = Modifier.size(13.dp))
                                Text("Processed", style = MlxType.Footnote, color = Mlx.Ok600, maxLines = 1)
                            }
                        }
                    }
                }
                if (row.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HubFeed(hubVm: HubViewModel, onOpenUrl: (String) -> Unit, onOpenHub: () -> Unit) {
    val news = hubVm.news?.items?.maxByOrNull { it.publishedAt }
    val dgda = hubVm.dgda()
    val alert = dgda.banned.firstOrNull()
    val job = hubVm.jobs?.jobs?.minByOrNull { it.postedDaysAgo }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Pharma Intelligence Hub", style = MlxType.CardTitle)
        if (news == null && alert == null && job == null) {
            Text("Hub information is loading.", style = MlxType.BodySmall, color = Mlx.Text500)
        }
        if (news != null) HubPreviewCard(
            "Industry News", if (news.live) "Live" else "Curated", news.title,
            if (news.url.isNotBlank()) "Read article" else "Open Hub", Mlx.Brand600, Icons.Filled.Public,
        ) { if (news.url.isNotBlank()) onOpenUrl(news.url) else onOpenHub() }
        if (alert != null) HubPreviewCard(
            "DGDA", "Demo snapshot ${dgda.updatedAt}", "${alert.brand}: ${alert.reason}",
            "DGDA website", Mlx.Danger, Icons.Filled.Shield,
        ) { onOpenUrl("https://dgda.gov.bd/") }
        if (job != null) HubPreviewCard(
            "Jobs", "Sample listing", "${job.title} · ${job.company}",
            "Career page", Mlx.Violet, Icons.Filled.Work,
        ) { onOpenUrl(PharmaHub.jobApplyUrl(job)) }
    }
}

@Composable
private fun HubPreviewCard(
    category: String, detail: String, title: String, action: String,
    accent: Color, icon: ImageVector, onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = MlxShape.Medium, color = Color.White, shadowElevation = 2.dp,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                Text(category, style = MlxType.Footnote.copy(fontWeight = FontWeight.Bold), color = Color.White,
                    modifier = Modifier.clip(CircleShape).background(accent).padding(horizontal = 10.dp, vertical = 4.dp))
            }
            Text(detail, style = MlxType.Footnote, color = Mlx.Text500, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(title, style = MlxType.BodySmall.copy(fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(action, style = MlxType.Footnote, color = Mlx.Brand600)
        }
    }
}

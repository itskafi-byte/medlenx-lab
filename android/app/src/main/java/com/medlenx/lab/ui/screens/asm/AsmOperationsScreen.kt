package com.medlenx.lab.ui.screens.asm

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import com.medlenx.lab.ui.components.EnterpriseCard
import com.medlenx.lab.ui.components.PrimaryAction
import org.json.JSONObject
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import com.medlenx.lab.data.local.AsmIssueEntity
import com.medlenx.lab.data.local.TeamMemberCacheEntity
import com.medlenx.lab.data.local.MpoTargetAllocationEntity
import java.time.LocalDate
import java.time.YearMonth

@Composable
private fun Choose(label: String, choices: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        choices.forEach { (id, name) -> FilterChip(selected = selected == id, onClick = { onSelect(id) }, label = { Text(name) }) }
    }
}
@Composable
private fun Input(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, modifier = Modifier.fillMaxWidth())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AsmOperationsScreen(vm: AsmDashboardViewModel, ops: AsmOpsViewModel, initialTab: Int, initialMpo: String) {
    val session by vm.membership.collectAsState()
    val company = vm.verifiedCompany()
    if (company == null || session == null) { Text("Verified supervisor membership required."); return }
    val uid = vm.uid
    val team by remember(uid, company) { vm.dao.team(uid, company) }.collectAsState(initial = emptyList())
    val targets by remember(uid, company) { vm.dao.targetsForManager(uid, company, "") }.collectAsState(initial = emptyList())
    val joints by remember(uid, company) { vm.dao.jointForManager(uid, company, "") }.collectAsState(initial = emptyList())
    val issues by remember(uid, company) { vm.dao.issuesForManager(uid, company, "") }.collectAsState(initial = emptyList())
    val meetings by remember(uid, company) { vm.dao.meetingsForManager(uid, company) }.collectAsState(initial = emptyList())
    val choices = team.map { it.uid to "${it.displayName} · ${it.territory}" }
    var tab by remember(initialTab, initialMpo) { mutableStateOf(initialTab.coerceIn(0, 3)) }
    var mpo by remember(initialMpo) { mutableStateOf(initialMpo) }
    if (mpo !in team.map { it.uid } && team.isNotEmpty() && mpo.isBlank()) mpo = team.first().uid
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Team Operations", style = MaterialTheme.typography.headlineSmall)
        ops.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Row(Modifier.fillMaxWidth().selectableGroup().background(Color(0xFFE2E8F0), RoundedCornerShape(12.dp)).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            listOf("Targets", "Co-travel", "Issues", "Meetings").forEachIndexed { i, label ->
                Box(Modifier.weight(1f).background(if (tab == i) Color.White else Color.Transparent, RoundedCornerShape(9.dp))
                    .selectable(selected = tab == i, role = Role.Tab, onClick = { tab = i }).heightIn(min = 48.dp).padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                    Text(label, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (tab == i) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        when (tab) {
            0 -> TargetEditor(team, choices, mpo, { mpo = it }, targets, ops)
            1 -> {
                Choose("Assigned MPO", choices, mpo) { mpo = it }
                var date by remember { mutableStateOf(LocalDate.now().toString()) }; var territory by remember(mpo) { mutableStateOf(team.firstOrNull { it.uid == mpo }?.territory.orEmpty()) }
                var doctors by remember { mutableStateOf("") }; var pitch by remember { mutableStateOf("3") }; var discipline by remember { mutableStateOf("3") }
                var notes by remember { mutableStateOf("") }; var actions by remember { mutableStateOf("") }
                Input(date, { date = it }, "Date (YYYY-MM-DD)"); Input(territory, { territory = it }, "Territory"); Input(doctors, { doctors = it }, "Doctors visited")
                Input(pitch, { pitch = it }, "Pitch skill rating (1–5)"); Input(discipline, { discipline = it }, "Field discipline rating (1–5)")
                Input(notes, { notes = it }, "Coaching notes"); Input(actions, { actions = it }, "Follow-up actions")
                PrimaryAction(onClick = { ops.joint(mpo, date, territory, doctors, pitch, discipline, notes, actions) }, modifier = Modifier.fillMaxWidth(), enabled = !ops.busy && mpo.isNotBlank()) { Text("Save co-travel") }
                joints.filter { it.mpoUid in team.map { person -> person.uid } }.take(20).forEach { Text("${it.date} · ${it.mpoName} · ${it.coachingNotes}") }
            }
            2 -> IssueEditor(ops, team, choices, issues)
            else -> {
                var title by remember { mutableStateOf("") }; var type by remember { mutableStateOf("WEEKLY") }; var date by remember { mutableStateOf(LocalDate.now().toString()) }
                var attendees by remember { mutableStateOf(emptySet<String>()) }; var launches by remember { mutableStateOf("") }; var materials by remember { mutableStateOf("") }; var notes by remember { mutableStateOf("") }
                Input(title, { title = it }, "Meeting title"); Choose("Type", listOf("WEEKLY" to "Weekly", "MONTHLY" to "Monthly"), type) { type = it }
                Input(date, { date = it }, "Date (YYYY-MM-DD)"); Text("Attendance")
                team.forEach { person -> Row { Checkbox(checked = person.uid in attendees, onCheckedChange = { checked -> attendees = if (checked) attendees + person.uid else attendees - person.uid }); Text(person.displayName) } }
                Input(launches, { launches = it }, "New product launches"); Input(materials, { materials = it }, "Promotional materials distributed"); Input(notes, { notes = it }, "Strategy notes")
                PrimaryAction(onClick = { ops.meeting(title, type, date, attendees, launches, materials, notes) }, modifier = Modifier.fillMaxWidth(), enabled = !ops.busy) { Text("Save meeting") }
                meetings.take(20).forEach { Text("${it.date} · ${it.meetingType} · ${it.title} · ${it.syncStatus}") }
            }
        }
    }
}

@Composable
private fun TargetEditor(team: List<TeamMemberCacheEntity>, choices: List<Pair<String, String>>, mpo: String,
                         onMpo: (String) -> Unit, targets: List<MpoTargetAllocationEntity>, ops: AsmOpsViewModel) {
    var month by remember { mutableStateOf(YearMonth.now().toString()) }
    var daily by remember { mutableStateOf("") }; var monthly by remember { mutableStateOf("") }; var brands by remember { mutableStateOf("{}") }
    var quotaDraft by remember(mpo, month) { mutableStateOf(false) }
    val current = targets.filter { it.month == YearMonth.now().toString() && it.mpoUid in team.map { person -> person.uid } }
    // Load a default selection when its existing allocation arrives, but do not
    // replace a form the manager has already started editing.
    LaunchedEffect(mpo, targets) {
        if (daily.isBlank() && monthly.isBlank() && brands == "{}" && !quotaDraft) {
            targets.firstOrNull { it.mpoUid == mpo && it.month == month }?.let { target ->
                daily = target.dailyRxTarget.toString(); monthly = target.monthlyRxTarget.toString(); brands = target.brandTargetsJson
            }
        }
    }
    Text("Combined current-month zone target: ${current.sumOf { it.monthlyRxTarget }}")
    team.forEach { person ->
        val target = current.firstOrNull { it.mpoUid == person.uid }
        EnterpriseCard(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("${person.displayName} · ${person.territory}", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${target?.dailyRxTarget ?: 0} daily · ${target?.monthlyRxTarget ?: 0} monthly", style = MaterialTheme.typography.bodySmall)
                }
                androidx.compose.material3.FilledTonalButton(onClick = {
                    onMpo(person.uid); month = YearMonth.now().toString()
                    daily = target?.dailyRxTarget?.toString().orEmpty(); monthly = target?.monthlyRxTarget?.toString().orEmpty()
                    brands = target?.brandTargetsJson ?: "{}"
                }) { Text("Edit") }
            }
        }
    }
    if (team.isEmpty()) Text("No assigned MPOs available.")
    EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Choose("Select MPO to allocate", choices, mpo) { selected ->
            onMpo(selected)
            val target = targets.firstOrNull { it.mpoUid == selected && it.month == month }
            daily = target?.dailyRxTarget?.toString().orEmpty(); monthly = target?.monthlyRxTarget?.toString().orEmpty()
            brands = target?.brandTargetsJson ?: "{}"
        }
        Input(month, { month = it }, "Month (YYYY-MM)"); Input(daily, { daily = it }, "Daily Rx target"); Input(monthly, { monthly = it }, "Monthly Rx target")
        BrandQuotaEditor(brands, "$mpo|$month", onChange = { brands = it }, onDraftChange = { quotaDraft = it })
        PrimaryAction(onClick = { ops.target(mpo, month, daily, monthly, brands) }, modifier = Modifier.fillMaxWidth(), enabled = !ops.busy && mpo.isNotBlank() && !quotaDraft) { Text("Save Target Allocation") }
    } }

}

/** Preserve the original JSON until the user explicitly edits or resets it. */
@Composable
private fun BrandQuotaEditor(raw: String, scopeKey: String, onChange: (String) -> Unit, onDraftChange: (Boolean) -> Unit) {
    var name by remember(scopeKey) { mutableStateOf("") }
    var quota by remember(scopeKey) { mutableStateOf("") }
    val parsed = remember(raw) { runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrNull() }
    Text("Brand Quotas", style = MaterialTheme.typography.titleSmall)
    if (parsed == null) {
        Text("Existing quotas could not be read. Reset only if you intend to replace them.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { onChange("{}") }) { Text("Reset unreadable quotas") }
        return
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = name, onValueChange = { name = it; onDraftChange(name.isNotBlank() || quota.isNotBlank()) }, label = { Text("Brand Name") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedTextField(value = quota, onValueChange = { quota = it; onDraftChange(name.isNotBlank() || quota.isNotBlank()) }, label = { Text("Monthly Quota") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
    }
    val number = quota.toDoubleOrNull()
    androidx.compose.material3.FilledTonalButton(onClick = {
        val next = JSONObject(raw.ifBlank { "{}" }); next.put(name.trim(), number); onChange(next.toString()); name = ""; quota = ""; onDraftChange(false)
    }, enabled = name.isNotBlank() && !parsed.has(name.trim()) && number != null && number.isFinite() && number >= 0) { Text("+ Add") }
    if (name.isNotBlank() || quota.isNotBlank()) Text("Add the quota or clear both fields before saving.", style = MaterialTheme.typography.bodySmall)
    if (name.isNotBlank() && parsed.has(name.trim())) Text("Remove the existing quota before replacing it.", style = MaterialTheme.typography.bodySmall)
    val keys = parsed.keys().asSequence().toList().sorted()
    keys.forEach { key ->
        AssistChip(onClick = { val next = JSONObject(raw); next.remove(key); onChange(next.toString()) },
            label = { Text("$key: ${parsed.opt(key)} ×", maxLines = 1, overflow = TextOverflow.Ellipsis) })
    }
}

@Composable
private fun IssueEditor(ops: AsmOpsViewModel, team: List<TeamMemberCacheEntity>, choices: List<Pair<String, String>>, issues: List<AsmIssueEntity>) {
    var editing by remember { mutableStateOf<AsmIssueEntity?>(null) }
    var filter by remember { mutableStateOf("ALL") }
    var categoryFilter by remember { mutableStateOf("ALL") }
    var mpo by remember(editing) { mutableStateOf(editing?.relatedMpoUid.orEmpty()) }; var category by remember(editing) { mutableStateOf(editing?.category ?: "KEY_ACCOUNT") }
    var title by remember(editing) { mutableStateOf(editing?.title.orEmpty()) }; var account by remember(editing) { mutableStateOf(editing?.accountOrDepotName.orEmpty()) }
    var details by remember(editing) { mutableStateOf(editing?.details.orEmpty()) }; var priority by remember(editing) { mutableStateOf(editing?.priority ?: "NORMAL") }; var status by remember(editing) { mutableStateOf(editing?.status ?: "OPEN") }
    Text(if (editing == null) "New issue" else "Edit issue")
    Choose("Related MPO (optional)", listOf("" to "None") + choices, mpo) { mpo = it }
    Choose("Category", listOf("KEY_ACCOUNT", "DISTRIBUTOR", "STOCK_SHORTAGE", "CREDIT_PAYMENT", "TERRITORY_DISPUTE").map { it to it.replace('_', ' ') }, category) { category = it }
    Input(title, { title = it }, "Title"); Input(account, { account = it }, "Account or depot"); Input(details, { details = it }, "Details")
    Choose("Priority", listOf("LOW", "NORMAL", "HIGH").map { it to it }, priority) { priority = it }
    Choose("Status", listOf("OPEN", "IN_PROGRESS", "RESOLVED").map { it to it.replace('_', ' ') }, status) { status = it }
    PrimaryAction(onClick = { ops.issue(editing, mpo, category, title, account, details, priority, status) }, modifier = Modifier.fillMaxWidth(), enabled = !ops.busy) { Text("Save issue") }
    if (editing != null) TextButton(onClick = { editing = null }) { Text("New issue") }
    Choose("Filter", listOf("ALL", "OPEN", "IN_PROGRESS", "RESOLVED").map { it to it.replace('_', ' ') }, filter) { filter = it }
    Choose("Filter category", listOf("ALL", "KEY_ACCOUNT", "DISTRIBUTOR", "STOCK_SHORTAGE", "CREDIT_PAYMENT", "TERRITORY_DISPUTE").map { it to it.replace('_', ' ') }, categoryFilter) { categoryFilter = it }
    issues.filter { (filter == "ALL" || it.status == filter) && (categoryFilter == "ALL" || it.category == categoryFilter) }.forEach { item -> EnterpriseCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
        Text("${item.title} · ${item.category} · ${item.status}")
        Text("${item.accountOrDepotName} · ${team.firstOrNull { it.uid == item.relatedMpoUid }?.displayName.orEmpty()}")
        TextButton(onClick = { editing = item }) { Text("Edit / resolve") }
    } } }
}

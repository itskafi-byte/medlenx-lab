package com.medlenx.lab.ui.screens.asm

import androidx.compose.foundation.horizontalScroll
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
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Team operations", style = MaterialTheme.typography.headlineSmall)
        ops.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        ScrollableTabRow(selectedTabIndex = tab) {
            listOf("Targets", "Co-travel", "Issues", "Meetings").forEachIndexed { i, label ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) })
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
                Button(onClick = { ops.joint(mpo, date, territory, doctors, pitch, discipline, notes, actions) }, enabled = !ops.busy && mpo.isNotBlank()) { Text("Save co-travel") }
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
                Button(onClick = { ops.meeting(title, type, date, attendees, launches, materials, notes) }, enabled = !ops.busy) { Text("Save meeting") }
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
    val current = targets.filter { it.month == YearMonth.now().toString() && it.mpoUid in team.map { person -> person.uid } }
    Text("Combined current-month zone target: ${current.sumOf { it.monthlyRxTarget }}")
    team.forEach { person ->
        val target = current.firstOrNull { it.mpoUid == person.uid }
        TextButton(onClick = {
            onMpo(person.uid); month = YearMonth.now().toString()
            daily = target?.dailyRxTarget?.toString().orEmpty(); monthly = target?.monthlyRxTarget?.toString().orEmpty()
            brands = target?.brandTargetsJson ?: "{}"
        }) { Text("${person.displayName} · ${target?.dailyRxTarget ?: 0} daily / ${target?.monthlyRxTarget ?: 0} monthly · Edit") }
    }
    if (team.isEmpty()) Text("No assigned MPOs available.")
    Choose("Select MPO to allocate", choices, mpo) { selected ->
        onMpo(selected)
        val target = targets.firstOrNull { it.mpoUid == selected && it.month == month }
        daily = target?.dailyRxTarget?.toString().orEmpty(); monthly = target?.monthlyRxTarget?.toString().orEmpty()
        brands = target?.brandTargetsJson ?: "{}"
    }
    Input(month, { month = it }, "Month (YYYY-MM)"); Input(daily, { daily = it }, "Daily Rx target"); Input(monthly, { monthly = it }, "Monthly Rx target")
    Input(brands, { brands = it }, "Brand quotas JSON, e.g. {\"Brand\": 10}")
    Button(onClick = { ops.target(mpo, month, daily, monthly, brands) }, enabled = !ops.busy && mpo.isNotBlank()) { Text("Save target allocation") }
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
    Button(onClick = { ops.issue(editing, mpo, category, title, account, details, priority, status) }, enabled = !ops.busy) { Text("Save issue") }
    if (editing != null) TextButton(onClick = { editing = null }) { Text("New issue") }
    Choose("Filter", listOf("ALL", "OPEN", "IN_PROGRESS", "RESOLVED").map { it to it.replace('_', ' ') }, filter) { filter = it }
    Choose("Filter category", listOf("ALL", "KEY_ACCOUNT", "DISTRIBUTOR", "STOCK_SHORTAGE", "CREDIT_PAYMENT", "TERRITORY_DISPUTE").map { it to it.replace('_', ' ') }, categoryFilter) { categoryFilter = it }
    issues.filter { (filter == "ALL" || it.status == filter) && (categoryFilter == "ALL" || it.category == categoryFilter) }.forEach { item -> Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
        Text("${item.title} · ${item.category} · ${item.status}")
        Text("${item.accountOrDepotName} · ${team.firstOrNull { it.uid == item.relatedMpoUid }?.displayName.orEmpty()}")
        TextButton(onClick = { editing = item }) { Text("Edit / resolve") }
    } } }
}

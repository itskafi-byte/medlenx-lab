package com.medlenx.lab.ui.screens.asm

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.google.firebase.auth.FirebaseAuth
import com.medlenx.lab.MedLenXApp
import com.medlenx.lab.data.local.AsmIssueEntity
import com.medlenx.lab.data.local.JointFieldworkEntity
import com.medlenx.lab.data.local.MpoTargetAllocationEntity
import com.medlenx.lab.data.local.TeamMeetingEntity
import com.medlenx.lab.data.model.TrustedMemberSession
import com.medlenx.lab.data.model.UserRole
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class AsmOpsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MedLenXApp
    private val graph = app.graph
    private val uid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    private val dao = graph.database.fieldWorkDao()
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    private fun verified(): TrustedMemberSession {
        val m = graph.deviceState.memberSession.value ?: error("Supervisor membership is not verified.")
        check(m.uid == uid && m.active && m.role == UserRole.AM_ASM && FirebaseAuth.getInstance().currentUser?.uid == uid)
        return m
    }
    private suspend fun assigned(m: TrustedMemberSession, mpo: String) =
        dao.assignedMember(uid, m.companyId, mpo) ?: error("MPO is not in your active assigned roster.")
    private fun save(action: suspend (TrustedMemberSession) -> Unit) {
        if (busy) return
        busy = true; message = null
        viewModelScope.launch {
            try {
                val member = verified()
                graph.database.withTransaction {
                    check(verified() == member)
                    action(member)
                    check(verified() == member)
                }
                graph.fieldSyncScheduler.enqueueNow(app, uid)
                message = "Saved and queued for sync."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "Could not save. Check your input." }
            finally { busy = false }
        }
    }
    fun target(mpo: String, month: String, daily: String, monthly: String, brandsJson: String) = save { m ->
        assigned(m, mpo)
        val period = YearMonth.parse(month).toString()
        val d = daily.toIntOrNull() ?: error("Enter a daily target.")
        val n = monthly.toIntOrNull() ?: error("Enter a monthly target.")
        require(d >= 0 && n >= 0) { "Targets must be non-negative." }
        val brands = JSONObject(brandsJson.ifBlank { "{}" })
        for (key in brands.keys()) { require(key.isNotBlank() && (brands.opt(key) as? Number)?.toDouble()?.let { it >= 0 && it.isFinite() } == true) { "Brand quotas must be non-negative numbers." } }
        val id = "${mpo}_${period}"
        val old = dao.targetById(id)
        check(old == null || (old.company == m.companyId && old.managerUid == uid && old.mpoUid == mpo)) { "This target ID belongs to another assignment." }
        dao.saveTarget(MpoTargetAllocationEntity(id, m.companyId, mpo, uid, period, d, n, brands.toString(), uid, System.currentTimeMillis(), "PENDING"))
    }
    fun joint(mpo: String, date: String, territory: String, doctors: String, pitch: String, discipline: String,
              notes: String, actions: String) = save { m ->
        val person = assigned(m, mpo); LocalDate.parse(date)
        val p = pitch.toIntOrNull(); val d = discipline.toIntOrNull()
        require(p != null && p in 1..5 && d != null && d in 1..5) { "Ratings must be from 1 to 5." }
        dao.saveJoint(JointFieldworkEntity(cloudId = UUID.randomUUID().toString(), company = m.companyId, managerUid = uid,
            mpoUid = mpo, mpoName = person.displayName, date = date, territory = territory.trim(), doctorsVisited = doctors.trim(),
            pitchRating = p, disciplineRating = d, coachingNotes = notes.trim(), actionItems = actions.trim(),
            createdAt = System.currentTimeMillis(), syncStatus = "PENDING"))
    }
    fun issue(existing: AsmIssueEntity?, mpo: String, category: String, title: String, account: String, details: String, priority: String, status: String) = save { m ->
        if (mpo.isNotBlank()) assigned(m, mpo)
        require(title.isNotBlank()) { "Enter an issue title." }
        require(category in listOf("KEY_ACCOUNT", "DISTRIBUTOR", "STOCK_SHORTAGE", "CREDIT_PAYMENT", "TERRITORY_DISPUTE"))
        require(status in listOf("OPEN", "IN_PROGRESS", "RESOLVED"))
        val now = System.currentTimeMillis()
        if (existing != null) {
            val current = dao.issueById(existing.id)
            check(current == existing && existing.company == m.companyId && existing.managerUid == uid) { "Issue changed; reopen it." }
        }
        dao.saveIssue(AsmIssueEntity(id = existing?.id ?: 0, cloudId = existing?.cloudId ?: UUID.randomUUID().toString(),
            company = m.companyId, managerUid = uid, relatedMpoUid = mpo, category = category, title = title.trim(),
            accountOrDepotName = account.trim(), details = details.trim(), priority = priority, status = status,
            createdAt = existing?.createdAt ?: now, updatedAt = now, syncStatus = "PENDING"))
    }
    fun meeting(title: String, type: String, date: String, attendees: Set<String>, launches: String, materials: String, notes: String) = save { m ->
        require(title.isNotBlank()) { "Enter a meeting title." }; LocalDate.parse(date)
        require(type in listOf("WEEKLY", "MONTHLY"))
        attendees.forEach { assigned(m, it) }
        dao.saveMeeting(TeamMeetingEntity(cloudId = UUID.randomUUID().toString(), company = m.companyId, managerUid = uid,
            title = title.trim(), meetingType = type, date = date, attendeeMpoUidsJson = JSONArray(attendees.sorted()).toString(),
            newProductLaunches = launches.trim(), promoMaterialsDistributed = materials.trim(), strategyNotes = notes.trim(),
            createdAt = System.currentTimeMillis(), syncStatus = "PENDING"))
    }
}
class AsmOpsViewModelFactory(private val app: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = AsmOpsViewModel(app) as T
}

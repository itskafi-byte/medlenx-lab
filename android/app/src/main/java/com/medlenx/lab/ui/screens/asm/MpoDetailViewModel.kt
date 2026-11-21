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
import com.medlenx.lab.data.local.DailyCallReportEntity
import com.medlenx.lab.data.model.UserRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MpoDetailViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MedLenXApp
    private val uid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    var message by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    fun review(report: DailyCallReportEntity, feedback: String) {
        if (busy) return
        busy = true; message = null
        viewModelScope.launch {
            try {
                val graph = app.graph
                val member = graph.deviceState.memberSession.value ?: error("Supervisor session unavailable.")
                check(member.uid == uid && member.active && member.role == UserRole.AM_ASM && FirebaseAuth.getInstance().currentUser?.uid == uid)
                val dao = graph.database.fieldWorkDao()
                graph.database.withTransaction {
                    check(FirebaseAuth.getInstance().currentUser?.uid == uid && graph.deviceState.memberSession.value == member)
                    check(dao.assignedMember(uid, member.companyId, report.userId) != null) { "MPO is no longer in the assigned roster." }
                    val current = dao.reportById(report.id) ?: error("Report no longer exists.")
                    check(current == report && current.company == member.companyId && current.managerUid == uid &&
                        current.status == "SUBMITTED" && current.syncStatus == "UPLOADED") { "Report changed or is not ready for review." }
                    dao.saveReport(current.copy(status = "REVIEWED", asmFeedback = feedback.trim(),
                        reviewedAt = System.currentTimeMillis(), syncStatus = "PENDING"))
                    check(FirebaseAuth.getInstance().currentUser?.uid == uid && graph.deviceState.memberSession.value == member)
                }
                graph.fieldSyncScheduler.enqueueNow(app, uid)
                message = "Review saved and queued for sync."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "Could not save review." }
            finally { busy = false }
        }
    }
}
class MpoDetailViewModelFactory(private val app: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = MpoDetailViewModel(app) as T
}

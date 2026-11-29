package com.medlenx.lab.ui.screens.asm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.work.WorkManager
import androidx.work.WorkInfo
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.google.firebase.auth.FirebaseAuth
import com.medlenx.lab.MedLenXApp
import com.medlenx.lab.data.model.UserRole

class AsmDashboardViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MedLenXApp
    val graph = app.graph
    val uid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    val dao = graph.database.fieldWorkDao()
    val membership = graph.deviceState.memberSession
    fun verifiedCompany(): String? = membership.value?.takeIf {
        it.uid == uid && it.active && it.role == UserRole.AM_ASM && FirebaseAuth.getInstance().currentUser?.uid == uid
    }?.companyId
    var refreshMessage by mutableStateOf<String?>(null)
        private set
    var refreshing by mutableStateOf(false)
        private set
    fun refresh() {
        if (refreshing || verifiedCompany() == null) return
        val id = graph.fieldSyncScheduler.enqueueNow(app, uid) ?: return
        refreshing = true
        refreshMessage = "Refreshing team data…"
        viewModelScope.launch {
            try {
                val result = WorkManager.getInstance(app).getWorkInfoByIdFlow(id).first { it != null && it.state.isFinished }
                refreshMessage = if (result?.state == WorkInfo.State.SUCCEEDED) "Team refresh completed." else "Team refresh failed; check connection and membership."
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { refreshMessage = "Could not track team refresh." }
            finally { refreshing = false }
        }
    }
}
class AsmDashboardViewModelFactory(private val app: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = AsmDashboardViewModel(app) as T
}

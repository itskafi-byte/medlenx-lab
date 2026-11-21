package com.medlenx.lab.ui.screens.asm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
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
    fun refresh() { if (verifiedCompany() != null) graph.fieldSyncScheduler.enqueueNow(app, uid) }
}
class AsmDashboardViewModelFactory(private val app: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = AsmDashboardViewModel(app) as T
}

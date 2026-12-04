package com.medlenx.lab.ui.screens.field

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
import com.medlenx.lab.data.local.DoctorVisitEntity
import com.medlenx.lab.data.local.PharmacyVisitEntity
import com.medlenx.lab.data.local.TeamMemberCacheEntity
import com.medlenx.lab.data.local.searchMedex
import com.medlenx.lab.data.model.TrustedMemberSession
import com.medlenx.lab.data.model.UserRole
import com.medlenx.lab.data.repo.MpoSyncRecovery
import com.medlenx.lab.data.sync.TrustedMembership
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class FieldWorkViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MedLenXApp
    val graph = app.graph
    val uid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    val dao = graph.database.fieldWorkDao()
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var gpsFix by mutableStateOf<com.medlenx.lab.data.model.GpsFix?>(null)
        private set
    private var cachedTeamRows by mutableStateOf<List<TeamMemberCacheEntity>>(emptyList())
    init {
        if (uid.isNotBlank() && uid != "legacy_user") {
            viewModelScope.launch { dao.observeCachedMembersForUid(uid).collect { cachedTeamRows = it } }
        }
    }
    fun refreshGps() {
        gpsFix = null
        viewModelScope.launch { gpsFix = fix() }
    }
    var doctorSuggestions by mutableStateOf<List<Pair<String, String>>>(emptyList())
        private set
    var brandSuggestions by mutableStateOf<List<String>>(emptyList())
        private set

    // The last verified snapshot is permitted for capture attribution offline,
    // but never authorizes upload. The worker rechecks the server independently.
    fun captureMember(): TrustedMemberSession? {
        if (FirebaseAuth.getInstance().currentUser?.uid != uid) return null
        return MpoSyncRecovery.resolveMpoMembership(
            activeUid = uid,
            session = graph.deviceState.memberSession.value,
            cachedSnapshot = TrustedMembership.cachedSnapshot(app, uid),
            teamCacheRows = cachedTeamRows,
        )
    }
    private suspend fun resolveMember(): TrustedMemberSession {
        stillSignedIn()
        val resolved = MpoSyncRecovery.resolveMpoMembership(
            activeUid = uid,
            session = graph.deviceState.memberSession.value ?: TrustedMembership.session.value,
            cachedSnapshot = TrustedMembership.cachedSnapshot(app, uid),
            teamCacheRows = dao.cachedMembersForUid(uid),
        )
        return resolved ?: error("An administrator-verified MPO membership is needed before recording field work.")
    }
    fun suggestDoctors(text: String) {
        viewModelScope.launch {
            doctorSuggestions = if (text.isBlank()) emptyList() else graph.database.doctorDao().all(uid)
                .filter { it.name.contains(text, ignoreCase = true) }.take(5).map { it.name to it.specialty }
        }
    }
    fun suggestBrands(text: String) {
        viewModelScope.launch {
            brandSuggestions = if (text.isBlank()) emptyList() else graph.database.medexDao().searchMedex(text, 8)
                .map { it.brandName }.distinct()
        }
    }
    private fun save(action: suspend () -> Unit, done: () -> Unit) {
        if (busy) return
        busy = true; message = null
        viewModelScope.launch {
            try { action(); done() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "Could not save. Please try again." }
            finally { busy = false }
        }
    }
    private fun stillSignedIn() = check(uid.isNotBlank() && FirebaseAuth.getInstance().currentUser?.uid == uid) { "Account changed; nothing was saved." }
    private suspend fun fix() = graph.locationRepository.lastKnownFix() ?: graph.locationRepository.currentFix()

    fun saveCall(name: String, specialty: String, session: String, brands: String, samples: String,
                 literature: Boolean, notes: String, done: () -> Unit) = save({
        require(name.isNotBlank()) { "Enter the doctor's name." }
        val m = resolveMember(); val gps = fix(); stillSignedIn()
        graph.database.withTransaction {
            stillSignedIn()
            dao.saveCall(DoctorVisitEntity(userId = uid, targetId = dao.nextImportedCallTargetId(), prescriptionId = 0,
                doctorName = name.trim(), mrId = m.employeeId, visitedAt = System.currentTimeMillis(), companyId = m.companyId,
                cloudId = UUID.randomUUID().toString(), managerUid = m.managerUid.orEmpty(), specialty = specialty.trim(),
                session = session, detailedBrands = brands.trim(), samplesDistributed = samples.trim(), literatureLeft = literature,
                competitorNotes = notes.trim(), lat = gps?.lat, lng = gps?.lng, syncStatus = if (m.managerUid.isNullOrBlank()) "LOCAL_ONLY" else "PENDING"))
            stillSignedIn()
        }
        if (!m.managerUid.isNullOrBlank()) graph.fieldSyncScheduler.enqueueNow(app, uid)
        if (m.managerUid.isNullOrBlank()) message = "Saved locally without a supervisor. This record cannot sync automatically; ask your administrator for help."
    }, done)

    fun savePharmacy(name: String, chemist: String, territory: String, district: String, stock: String, brands: String,
                     competitor: String, amount: String, notes: String, done: () -> Unit) = save({
        require(name.isNotBlank()) { "Enter the pharmacy name." }
        val order = if (amount.isBlank()) 0.0 else amount.toDoubleOrNull() ?: error("Enter a valid order amount.")
        require(order.isFinite() && order >= 0) { "Order amount must be non-negative." }
        val m = resolveMember(); val gps = fix(); stillSignedIn()
        graph.database.withTransaction {
            stillSignedIn()
            dao.savePharmacy(PharmacyVisitEntity(cloudId = UUID.randomUUID().toString(), userId = uid,
                managerUid = m.managerUid.orEmpty(), company = m.companyId, pharmacyName = name.trim(), chemistName = chemist.trim(),
                territory = territory.trim(), district = district.trim(), lat = gps?.lat, lng = gps?.lng, stockStatus = stock,
                outOfStockBrands = brands.trim(), fastMovingCompetitor = competitor.trim(), orderAmountBdt = order,
                notes = notes.trim(), visitedAt = System.currentTimeMillis(), syncStatus = if (m.managerUid.isNullOrBlank()) "LOCAL_ONLY" else "PENDING"))
            stillSignedIn()
        }
        if (!m.managerUid.isNullOrBlank()) graph.fieldSyncScheduler.enqueueNow(app, uid)
        if (m.managerUid.isNullOrBlank()) message = "Saved locally without a supervisor. This record cannot sync automatically; ask your administrator for help."
    }, done)

    fun submitReport(date: LocalDate, morning: Int, evening: Int, pharmacies: Int, scans: Int,
                     orders: Double, feedback: String) = save({
        val m = resolveMember(); stillSignedIn(); val id = "${uid}_${date}"
        graph.database.withTransaction {
            stillSignedIn()
            val old = dao.reportByCloud(m.companyId, id)
            require(old == null || (old.userId == uid && old.managerUid == m.managerUid.orEmpty() && old.status != "REVIEWED")) {
                "This report was reviewed or belongs to a different supervisor; it cannot be overwritten."
            }
            dao.saveReport(DailyCallReportEntity(id = old?.id ?: 0, cloudId = id, userId = uid,
                managerUid = old?.managerUid ?: m.managerUid.orEmpty(), company = m.companyId, reportDate = date.toString(),
                morningDoctorCalls = morning, eveningDoctorCalls = evening, pharmacyVisitsCount = pharmacies,
                rxScannedCount = scans, ordersBookedBdt = orders, marketFeedback = feedback.trim(), status = "SUBMITTED",
                asmFeedback = old?.asmFeedback.orEmpty(), submittedAt = System.currentTimeMillis(), reviewedAt = old?.reviewedAt,
                syncStatus = if (m.managerUid.isNullOrBlank()) "LOCAL_ONLY" else "PENDING"))
            stillSignedIn()
        }
        if (!m.managerUid.isNullOrBlank()) graph.fieldSyncScheduler.enqueueNow(app, uid)
        message = if (m.managerUid.isNullOrBlank()) "Saved locally without a supervisor. This report cannot sync automatically; ask your administrator for help." else "DCR saved and queued for sync."
    }, {})
}

class FieldWorkViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = FieldWorkViewModel(application) as T
}

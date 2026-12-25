package com.medlenx.lab.ui.screens.settings

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.room.withTransaction
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.medlenx.lab.MedLenXApp
import com.google.firebase.auth.FirebaseAuth
import com.medlenx.lab.data.local.AvatarStore
import com.medlenx.lab.data.sync.AvatarCloudSync
import com.medlenx.lab.data.local.BrandTargetEntity
import com.medlenx.lab.data.local.DailyTargetSettings
import com.medlenx.lab.data.local.UserCaptureFiles
import com.medlenx.lab.data.local.OfficerProfileEntity
import com.medlenx.lab.data.local.PrescriptionEntity
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import com.medlenx.lab.data.sync.ProfileCloudSync
import com.medlenx.lab.data.sync.UploadScheduling
import com.medlenx.lab.data.sync.TrustedMembership
import com.medlenx.lab.data.model.UserRole
import com.medlenx.lab.data.repo.FieldRouting
import com.medlenx.lab.data.repo.MpoSyncRecovery
import com.medlenx.lab.data.repo.ScopedTrappedSummary
import com.medlenx.lab.data.model.BdLocations
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Backs the Enterprise Settings & Officer Profile screen.
 *
 * Everything here is local: the profile row, the monthly brand targets and the
 * captured-count progress are all Room state, so saving works with no network.
 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as MedLenXApp
    private val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    private val profileDao = app.graph.profileDao

    private val keyMonitor = app.graph.keyMonitor
    val keySlots = keyMonitor.slots
    val selectedKeySlot = keyMonitor.selected
    val keyAutoFailover = keyMonitor.autoFailover
    var refreshingKeys by mutableStateOf(false)
        private set
    private var lastRefreshStarted = 0L
    fun selectKeySlot(slot: Int) = keyMonitor.select(slot)
    fun setKeyAutoFailover(enabled: Boolean) = keyMonitor.setAutoFailover(enabled)
    fun refreshKeyAvailability() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (refreshingKeys || (lastRefreshStarted != 0L && now - lastRefreshStarted < 2_000L)) return
        lastRefreshStarted = now
        refreshingKeys = true
        viewModelScope.launch {
            try { keyMonitor.refresh() }
            finally { refreshingKeys = false }
        }
    }

    private val targetPrefs = application.getSharedPreferences(DailyTargetSettings.PREFERENCES + "_" + UserCaptureFiles.key(currentUid), Context.MODE_PRIVATE)
    var dailyTarget by mutableStateOf(targetPrefs.getInt(DailyTargetSettings.KEY, DailyTargetSettings.DEFAULT).toString())
        private set
    // Picker access and the URI are retained on this device, separately for each UID.
    private val avatarPrefs = application.getSharedPreferences("officer_avatar_" + UserCaptureFiles.key(currentUid), Context.MODE_PRIVATE)
    var avatarUri by mutableStateOf(if (avatarPrefs.getBoolean("custom_active", true)) avatarPrefs.getString("uri", null) else null)
        private set
    var avatarId by mutableStateOf<String?>(null)
        private set
    var avatarSyncPending by mutableStateOf(false)
        private set
    var avatarError by mutableStateOf<String?>(null)
        private set

    fun selectAvatar(uri: Uri) {
        avatarError = null
        try {
            check(currentUid.isNotBlank() && FirebaseAuth.getInstance().currentUser?.uid == currentUid)
            require(uri.scheme == "content")
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            check(avatarPrefs.edit().putString("uri", uri.toString()).putBoolean("custom_active", true).commit())
            avatarUri = uri.toString()
        } catch (_: Exception) {
            avatarError = "Couldn't save this image. Please choose another photo."
        }
    }

    fun selectBuiltInAvatar(id: String) {
        if (!AvatarStore.valid(id) || FirebaseAuth.getInstance().currentUser?.uid != currentUid) return
        AvatarCloudSync.markEdited(currentUid)
        viewModelScope.launch {
            try {
                AvatarStore.select(app, currentUid, id)
                AvatarCloudSync.schedule(app, currentUid)
                check(avatarPrefs.edit().putBoolean("custom_active", false).commit())
                avatarUri = null
                avatarError = null
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { avatarError = "Could not save the avatar selection. Please try again." }
        }
    }

    private var editVersion = 0
    private var editing = false
    private fun changed() { editing = true; editVersion++ }
    fun updateDailyTarget(value: String) { if (value.length <= 4 && value.all { it.isDigit() }) { changed(); dailyTarget = value } }

    val membership = app.graph.deviceState.memberSession
    val fieldDao = app.graph.database.fieldWorkDao()
    val roles = com.medlenx.lab.data.model.UserRole.entries.map { it.code }
    val roleLabels = com.medlenx.lab.data.model.UserRole.entries.associate { it.code to it.label }
    val portfolios = listOf("Cardiology", "Gastroenterology", "Neuromedicine", "Diabetes", "Respiratory", "General Medicine")
    private var locations by mutableStateOf(BdLocations())
    val divisions: List<String> get() = locations.divisions.ifEmpty {
        listOf("Barishal", "Chattogram", "Dhaka", "Khulna", "Mymensingh", "Rajshahi", "Rangpur", "Sylhet")
    }
    val territories: List<String> get() = locations.districts.values
        .filter { it.division.equals(division, ignoreCase = true) }
        .flatMap { it.territories }.distinct().sorted()

    var company by mutableStateOf("")
        private set
    var employeeId by mutableStateOf("")
        private set
    var fullName by mutableStateOf("")
        private set
    var role by mutableStateOf(roles.first())
        private set
    var division by mutableStateOf("")
        private set
    var territory by mutableStateOf("")
        private set
    var portfolio by mutableStateOf("")
        private set

    /** Editable target rows; `captured` is filled from this month's scans. */
    var targets by mutableStateOf<List<TargetDraft>>(emptyList())
        private set
    private var capturedByBrand: Map<String, Int> = emptyMap()

    /** Company autocomplete source — the distinct companies in the bundled catalogue. */
    private var allCompanies by mutableStateOf<List<String>>(emptyList())
    var companyQuery by mutableStateOf("")
        private set

    val companyMatches: List<String>
        get() {
            val q = companyQuery.trim()
            // An empty query must mean no dropdown. Returning the first handful of
            // companies (`pool.take(8)`) kept the suggestion list permanently open
            // under the field, listing eight unrelated names before any typing.
            if (q.isEmpty()) return emptyList()
            return allCompanies.filter { it.contains(q, ignoreCase = true) }.take(8)
        }

    var unroutableFormerManager by mutableStateOf(0)
        private set
    var pendingUploads by mutableStateOf<Int?>(null)
        private set
    var approvalRetryMessage by mutableStateOf<String?>(null)
        private set
    var retrySyncBusy by mutableStateOf(false)
        private set
    var pendingApprovalCount by mutableStateOf(0)
        private set
    var rejectedApprovals by mutableStateOf(0)
        private set
    var trappedSummary by mutableStateOf(ScopedTrappedSummary())
        private set

    private suspend fun refreshRejectedApprovals() {
        if (currentUid.isBlank() || currentUid == "legacy_user") {
            pendingApprovalCount = 0
            rejectedApprovals = 0
            return
        }
        val prefs = app.getSharedPreferences("duplicate_approval_rejections", Context.MODE_PRIVATE)
        val rows = app.graph.database.prescriptionDao().pendingDuplicateApprovals(currentUid)
        pendingApprovalCount = rows.size
        rejectedApprovals = rows.count { rx ->
            prefs.getBoolean(UserCaptureFiles.key(currentUid + "|" + rx.companyId + "|" + rx.scanId), false)
        }
    }

    /**
     * Full end-to-end sync & reconciliation retry for the active MPO:
     * 1) Refresh TrustedMembership from server.
     * 2) Clear device-local approval-rejection markers for activeUid and reset retryable
     *    FAILED_REJECTED / blank-snapshot owned records.
     * 3) Trigger expedited one-time runs of UploadScanWorker and FieldSyncWorker.
     * 4) Observe completion and report actionable status feedback.
     */
    fun retryApprovalSync() {
        if (retrySyncBusy) return
        retrySyncBusy = true
        approvalRetryMessage = "Syncing..."
        viewModelScope.launch {
            try {
                check(currentUid.isNotBlank() && currentUid != "legacy_user" && FirebaseAuth.getInstance().currentUser?.uid == currentUid)
                if (!app.graph.networkObserver.isConnected()) {
                    approvalRetryMessage = "Offline — reconnect to the internet and tap Retry Sync."
                    return@launch
                }
                val db = app.graph.database
                val rxDao = db.prescriptionDao()
                rxDao.clearNonUploadedApprovalPending(currentUid)

                val verified = try {
                    TrustedMembership.refreshSession(app, currentUid)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    approvalRetryMessage = "Offline — could not reach server to verify membership."
                    return@launch
                }
                if (FirebaseAuth.getInstance().currentUser?.uid != currentUid) return@launch
                if (verified == null || !verified.active) {
                    approvalRetryMessage = "Permission denied by server rules — active company membership required."
                    return@launch
                }
                if (verified.role == UserRole.MPO && verified.managerUid.isNullOrBlank()) {
                    approvalRetryMessage = "No manager assigned — ask your company administrator to assign a supervisor."
                    return@launch
                }

                // Clear all approval-rejection suppression markers for activeUid.
                val prefs = app.getSharedPreferences("duplicate_approval_rejections", Context.MODE_PRIVATE)
                val prefix = UserCaptureFiles.key(currentUid + "|")
                val edit = prefs.edit()
                prefs.all.keys.filter { it.startsWith(prefix) }.forEach { edit.remove(it) }
                rxDao.pendingDuplicateApprovals(currentUid).forEach { rx ->
                    edit.remove(UserCaptureFiles.key(currentUid + "|" + rx.companyId + "|" + rx.scanId))
                }
                check(FirebaseAuth.getInstance().currentUser?.uid == currentUid)
                check(edit.commit())

                if (verified.role == UserRole.MPO && !verified.managerUid.isNullOrBlank()) {
                    db.withTransaction {
                        check(FirebaseAuth.getInstance().currentUser?.uid == currentUid)
                        for (candidate in rxDao.syncCandidates(currentUid)) {
                            val patch = MpoSyncRecovery.repairableScanPatch(currentUid, candidate, verified) { UUID.randomUUID().toString() }
                            if (patch != null) {
                                rxDao.repairOrResetOwnedScan(
                                    currentUid = currentUid,
                                    id = candidate.id,
                                    company = patch.companyId,
                                    manager = patch.managerUid,
                                    creatorName = patch.creatorName,
                                    creatorTerritory = patch.creatorTerritory,
                                    scanId = patch.scanId,
                                )
                            }
                        }
                        for (c in fieldDao.mpoSyncCandidateCalls(currentUid)) {
                            if (MpoSyncRecovery.canRepairDoctorCall(currentUid, c, verified)) {
                                fieldDao.saveCall(c.copy(
                                    companyId = verified.companyId,
                                    managerUid = verified.managerUid,
                                    cloudId = c.cloudId.ifBlank { UUID.randomUUID().toString() },
                                    syncStatus = "PENDING",
                                ))
                            }
                        }
                        for (v in fieldDao.mpoSyncCandidatePharmacies(currentUid)) {
                            if (MpoSyncRecovery.canRepairPharmacyVisit(currentUid, v, verified)) {
                                fieldDao.savePharmacy(v.copy(
                                    company = verified.companyId,
                                    managerUid = verified.managerUid,
                                    cloudId = v.cloudId.ifBlank { UUID.randomUUID().toString() },
                                    syncStatus = "PENDING",
                                ))
                            }
                        }
                        for (r in fieldDao.mpoSyncCandidateReports(currentUid)) {
                            if (MpoSyncRecovery.canRepairDailyReport(currentUid, r, verified)) {
                                fieldDao.saveReport(r.copy(
                                    company = verified.companyId,
                                    managerUid = verified.managerUid,
                                    cloudId = r.cloudId.ifBlank { "${currentUid}_${r.reportDate}" },
                                    syncStatus = "PENDING",
                                ))
                            }
                        }
                    }
                }

                val uploadId = if (verified.role == UserRole.MPO) UploadScheduling.enqueueExpedited(app, currentUid) else null
                val fieldId = app.graph.fieldSyncScheduler.enqueueExpedited(app, currentUid)
                val manager = WorkManager.getInstance(app)

                suspend fun awaitWork(id: UUID?): WorkInfo.State? {
                    if (id == null) return WorkInfo.State.SUCCEEDED
                    var result: WorkInfo.State? = null
                    repeat(60) {
                        val info = manager.getWorkInfoByIdFlow(id).first()
                        if (info == null || info.state.isFinished) {
                            result = info?.state
                            return result
                        }
                        delay(250)
                    }
                    return result
                }

                val uploadState = awaitWork(uploadId)
                val fieldState = awaitWork(fieldId)
                refreshRejectedApprovals()

                val postSummary = MpoSyncRecovery.classifyAuditsForSettings(
                    activeUid = currentUid,
                    rows = rxDao.scopedNonUploadedAudits(currentUid) + rxDao.pendingDuplicateApprovals(currentUid),
                    verified = verified,
                )
                val remainingField = fieldDao.pendingFieldCount(currentUid) -
                    (if (verified.role == UserRole.MPO && !verified.managerUid.isNullOrBlank()) {
                        fieldDao.formerManagerPendingCount(currentUid, verified.companyId, verified.managerUid)
                    } else 0)

                approvalRetryMessage = when {
                    !app.graph.networkObserver.isConnected() -> "Offline — reconnect to finish syncing."
                    rejectedApprovals > 0 || postSummary.recoverableFailedCount > 0 || uploadState == WorkInfo.State.FAILED || fieldState == WorkInfo.State.FAILED ->
                        "Permission denied by server rules — verify your role and supervisor assignment."
                    postSummary.recoverableTotal == 0 && remainingField <= 0 ->
                        "All records synced"
                    else ->
                        "Sync queued (${postSummary.recoverableTotal + remainingField.coerceAtLeast(0)} item(s) waiting for network/worker)."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                approvalRetryMessage = if (!app.graph.networkObserver.isConnected()) {
                    "Offline — reconnect to the internet and tap Retry Sync."
                } else {
                    "Could not complete sync retry. Please try again."
                }
            } finally {
                retrySyncBusy = false
            }
        }
    }

    var syncTrouble by mutableStateOf(false)
        private set
    var signOutBusy by mutableStateOf(false)
        private set
    var signOutError by mutableStateOf<String?>(null)
        private set

    var trappedCount by mutableStateOf(0)
        private set
    var purgeConfirmationCount by mutableStateOf<Int?>(null)
        private set
    var purgeConfirmationSummary by mutableStateOf("")
        private set
    var purgeBusy by mutableStateOf(false)
        private set
    var purgeMessage by mutableStateOf<String?>(null)
        private set
    private var purgeSnapshot: List<PrescriptionEntity> = emptyList()

    fun preparePurge() {
        if (purgeBusy || signOutBusy) return
        purgeBusy = true
        purgeMessage = null
        viewModelScope.launch {
            try {
                check(currentUid.isNotBlank() && currentUid != "legacy_user" && FirebaseAuth.getInstance().currentUser?.uid == currentUid)
                val verified = TrustedMembership.verifiedMpoCaptureSnapshot(app, currentUid)
                    ?: TrustedMembership.session.value?.takeIf { it.uid == currentUid && it.active }
                val rows = app.graph.database.prescriptionDao().trappedAudits(currentUid)
                val classified = MpoSyncRecovery.classifyAuditsForSettings(currentUid, rows, verified)
                val allowedIds = classified.purgeableIds.toSet()
                purgeSnapshot = rows.filter { it.id in allowedIds }
                if (purgeSnapshot.isNotEmpty()) {
                    val parts = buildList {
                        if (classified.legacyUserCount > 0) add("${classified.legacyUserCount} legacy_user")
                        if (classified.localOnlyCount > 0) add("${classified.localOnlyCount} local-only (no supervisor)")
                        if (classified.formerManagerCount > 0) add("${classified.formerManagerCount} former-supervisor")
                        if (classified.unroutedOwnedCount > 0) add("${classified.unroutedOwnedCount} unrouted")
                        if (classified.unrecoverableRejectedCount > 0) add("${classified.unrecoverableRejectedCount} rejected")
                    }
                    purgeConfirmationSummary = parts.joinToString(", ")
                    purgeConfirmationCount = purgeSnapshot.size
                } else {
                    purgeMessage = "No unrecoverable local audits require cleanup."
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { purgeMessage = "Could not check trapped local data." }
            finally { purgeBusy = false }
        }
    }

    fun cancelPurge() {
        purgeConfirmationCount = null
        purgeConfirmationSummary = ""
        purgeSnapshot = emptyList()
    }

    fun confirmPurge() {
        if (purgeBusy || signOutBusy || purgeConfirmationCount == null) return
        val confirmedIds = purgeSnapshot.map { it.id }.toSet()
        cancelPurge()
        purgeBusy = true
        purgeMessage = null
        viewModelScope.launch {
            var deleted: List<PrescriptionEntity>? = null
            try {
                val db = app.graph.database
                val verified = TrustedMembership.verifiedMpoCaptureSnapshot(app, currentUid)
                    ?: TrustedMembership.session.value?.takeIf { it.uid == currentUid && it.active }
                deleted = db.withTransaction {
                    check(FirebaseAuth.getInstance().currentUser?.uid == currentUid && currentUid.isNotBlank() && currentUid != "legacy_user")
                    val currentRows = db.prescriptionDao().trappedAudits(currentUid)
                    val stillPurgeable = MpoSyncRecovery.classifyAuditsForSettings(currentUid, currentRows, verified).purgeableIds.toSet()
                    val rows = currentRows.filter { it.id in confirmedIds && it.id in stillPurgeable }
                    rows.chunked(500).forEach { chunk ->
                        val ids = chunk.map { it.id }
                        db.prescriptionDao().deleteMedicinesForAudits(ids)
                        db.prescriptionDao().deleteVisitsForAudits(ids)
                        check(db.prescriptionDao().deleteTrappedAudits(currentUid, ids) == ids.size)
                    }
                    rows
                }
                // Once committed, finish cleanup even if the Settings screen is closed.
                val rows = deleted
                val result = withContext(NonCancellable + Dispatchers.IO) { db.withTransaction {
                    // Hold Room's writer lock while checking references and deleting,
                    // so another database writer cannot add a reference in between.
                    val paths = db.prescriptionDao().allReferencedImagePaths() + db.queueDao().allReferencedImagePaths()
                    val references = paths.filter { it.isNotBlank() }.map { File(it).canonicalFile }.toSet()
                    var removed = 0
                    var retained = 0
                    rows.mapNotNull { row ->
                        if (row.imagePath.isBlank()) null else row to row.imagePath
                    }.distinctBy { it.second }.forEach { (row, path) ->
                        try {
                            val raw = File(path)
                            val file = raw.canonicalFile
                            val legacy = row.userId == "legacy_user"
                            val parents = if (legacy) listOf(
                                File(app.filesDir, "prescriptions/legacy_user").canonicalFile,
                                File(app.filesDir, "rx").canonicalFile,
                            ) else listOf(UserCaptureFiles.stored(app, row.userId).canonicalFile)
                            if (!raw.isAbsolute || file.parentFile !in parents || file in references) {
                                retained++
                            } else if (file.exists()) {
                                if (file.isFile && file.delete()) removed++ else retained++
                            }
                        } catch (_: Exception) { retained++ }
                    }
                    removed to retained
                } }
                purgeMessage = "Deleted ${rows.size} local audits and ${result.first} photos." +
                    if (result.second > 0) " ${result.second} photo paths were retained or could not be deleted (shared, unsafe, or inaccessible)." else ""
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                purgeMessage = if (deleted == null) "Could not clear trapped local data; no audits were deleted."
                    else "Deleted ${deleted.size} local audits, but photo cleanup could not be completed."
            } finally { purgeBusy = false }
        }
    }

    /** Fail closed if the count is not loaded or changes before the click. */
    fun signOut() {
        if (signOutBusy || purgeBusy || pendingUploads == null || pendingUploads != 0) return
        signOutBusy = true
        signOutError = null
        viewModelScope.launch {
            try {
                app.graph.database.withTransaction {
                    check(FirebaseAuth.getInstance().currentUser?.uid == currentUid && currentUid.isNotBlank())
                    val member = MpoSyncRecovery.resolveMpoMembership(
                        activeUid = currentUid,
                        session = TrustedMembership.session.value,
                        cachedSnapshot = TrustedMembership.cachedSnapshot(app, currentUid),
                        teamCacheRows = fieldDao.cachedMembersForUid(currentUid),
                    ) ?: TrustedMembership.session.value?.takeIf { it.uid == currentUid && it.active }
                        ?: TrustedMembership.cachedSnapshot(app, currentUid)
                    val manager = member?.managerUid?.takeIf { it.isNotBlank() }
                    val formerField = if (member?.role == UserRole.MPO && manager != null) {
                        fieldDao.formerManagerPendingCount(currentUid, member.companyId, manager)
                    } else 0
                    val activeScanPending = MpoSyncRecovery.classifyAuditsForSettings(
                        activeUid = currentUid,
                        rows = app.graph.database.prescriptionDao().scopedNonUploadedAudits(currentUid),
                        verified = member,
                    ).recoverablePendingCount
                    val activeFieldPending = (fieldDao.pendingFieldCount(currentUid) - formerField).coerceAtLeast(0)
                    val count = activeScanPending + activeFieldPending
                    if (count > 0) {
                        signOutError = "Sync in progress. Please wait for $count pending scan or field records to upload before signing out."
                    } else {
                        // Auth may have changed while the database query was running.
                        check(FirebaseAuth.getInstance().currentUser?.uid == currentUid)
                        // Local audits and photos are deliberately retained.
                        FirebaseAuth.getInstance().signOut()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                signOutError = "Could not verify pending uploads. Sign-out was not completed."
            } finally {
                signOutBusy = false
            }
        }
    }

    var saved by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun updateEmployeeId(v: String) { changed(); employeeId = v }
    fun updateFullName(v: String) { changed(); fullName = v }
    fun updateDivision(v: String) {
        if (division != v) { changed(); division = v; territory = "" }
    }
    fun updateTerritory(v: String) { changed(); territory = v }
    fun updatePortfolio(v: String) { changed(); portfolio = v }

    fun onCompanyQuery(q: String) {
        companyQuery = q
    }

    fun selectCompany(name: String) {
        changed()
        company = name
        companyQuery = ""
    }

    fun updateRole(r: String) {
        changed()
        role = if (r in roles) r else roles.first()
    }

    fun addBrand() {
        changed()
        targets = targets + TargetDraft(brand = "", monthlyTarget = 0, captured = 0)
    }

    fun updateBrand(index: Int, brand: String, monthlyTarget: Int) {
        changed()
        targets = targets.mapIndexed { i, t ->
            if (i == index) t.copy(brand = brand, monthlyTarget = monthlyTarget,
                captured = capturedByBrand[brand.lowercase()] ?: 0) else t
        }
    }

    fun removeBrand(index: Int) {
        changed()
        targets = targets.filterIndexed { i, _ -> i != index }
    }

    fun load() {
        viewModelScope.launch {
            runCatching {
                locations = app.graph.locationRepository.locations()
                allCompanies = app.graph.database.medexDao().companies()
                val profile = profileDao.current(currentUid)
                val loadedTargets = profileDao.observeTargets(currentUid).first()
                // A restore must not replace edits already being typed on this screen.
                if (!editing && FirebaseAuth.getInstance().currentUser?.uid == currentUid) {
                    profile?.let { p ->
                        company = p.company
                        employeeId = p.employeeId
                        fullName = p.fullName
                        role = com.medlenx.lab.data.model.UserRole.fromCode(p.role).code
                        division = p.division
                        territory = p.territory
                        portfolio = p.portfolio
                    }
                    targets = loadedTargets.map { t ->
                        TargetDraft(t.brand, t.target, capturedByBrand[t.brand.lowercase()] ?: 0)
                    }
                    dailyTarget = targetPrefs.getInt(DailyTargetSettings.KEY, DailyTargetSettings.DEFAULT).toString()
                }
            }.onFailure { error = it.message ?: "Could not load settings" }
        }
    }

    fun save() {
        viewModelScope.launch {
            error = null
            saved = false
            val target = dailyTarget.toIntOrNull()
            if (target == null || target <= 0) {
                error = "Enter a daily scan target greater than zero."
                return@launch
            }
            val profile = OfficerProfileEntity(currentUid, company, employeeId, fullName, role, division, territory, portfolio)
            val rows = targets.filter { it.brand.isNotBlank() }
                .map { BrandTargetEntity(userId = currentUid, brand = it.brand, target = it.monthlyTarget) }
            if (listOf(company, employeeId, fullName, role, division, territory, portfolio).any { it.length > 500 } ||
                rows.size > 100 || rows.any { it.brand.length > 500 || it.target < 0 }) {
                error = "Use at most 100 targets, non-negative target values, and text up to 500 characters."
                return@launch
            }
            val version = editVersion
            try {
                ProfileCloudSync.save(app, profile, rows, target)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = e.message ?: "Could not save the officer card"
                return@launch
            }
            if (editVersion == version) editing = false
            saved = true
            load()
        }
    }

    init {
        viewModelScope.launch { AvatarStore.observe(app, currentUid).collect { avatarId = it } }
        viewModelScope.launch { AvatarStore.observePending(app, currentUid).collect { avatarSyncPending = it } }
        viewModelScope.launch {
            var month: java.time.YearMonth? = null
            var counter: Job? = null
            while (isActive) {
                val now = java.time.YearMonth.now()
                if (month != now) {
                    month = now
                    counter?.cancel()
                    val zone = java.time.ZoneId.systemDefault()
                    val start = now.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val end = now.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    counter = launch {
                        app.graph.database.prescriptionDao().observeBrandCapturedRows(currentUid, start, end).collect { rows ->
                            capturedByBrand = rows.associate { it.brand.lowercase() to it.captured }
                            targets = targets.map { it.copy(captured = capturedByBrand[it.brand.lowercase()] ?: 0) }
                        }
                    }
                }
                delay(30_000)
            }
        }
        viewModelScope.launch {
            val manager = WorkManager.getInstance(app)
            // Unique periodic work also observes jobs created before per-user tags
            // were added; one-shot jobs created from now on carry the same tag.
            combine(
                manager.getWorkInfosByTagFlow(UploadScheduling.workTag(currentUid)),
                manager.getWorkInfosForUniqueWorkFlow(UploadScheduling.periodicName(currentUid)),
            ) { tagged, periodic ->
                (tagged + periodic).any { info ->
                    info.state == WorkInfo.State.FAILED ||
                        ((info.state == WorkInfo.State.ENQUEUED || info.state == WorkInfo.State.RUNNING) &&
                            info.runAttemptCount >= 2)
                }
            }.collect { syncTrouble = it; refreshRejectedApprovals() }
        }
        viewModelScope.launch {
            combine(
                app.graph.database.prescriptionDao().observeScopedLocalAudits(currentUid),
                app.graph.database.fieldWorkDao().observePendingFieldCount(currentUid),
                app.graph.database.fieldWorkDao().observePendingMpoRoutes(currentUid),
                app.graph.database.fieldWorkDao().observeCachedMembersForUid(currentUid),
                TrustedMembership.session,
            ) { localAudits, field, routes, cachedTeamRows, session ->
                val member = MpoSyncRecovery.resolveMpoMembership(
                    activeUid = currentUid,
                    session = session,
                    cachedSnapshot = TrustedMembership.cachedSnapshot(app, currentUid),
                    teamCacheRows = cachedTeamRows,
                ) ?: session?.takeIf { it.uid == currentUid && it.active }
                    ?: TrustedMembership.cachedSnapshot(app, currentUid)
                val summary = MpoSyncRecovery.classifyAuditsForSettings(currentUid, localAudits, member)
                val manager = member?.managerUid?.takeIf { it.isNotBlank() }
                val formerField = if (member?.role == UserRole.MPO && manager != null) {
                    routes.count { FieldRouting.formerManager(it.company, it.managerUid, member.companyId, manager) }
                } else 0
                val activeFieldPending = (field - formerField).coerceAtLeast(0)
                Triple(summary, summary.recoverablePendingCount + activeFieldPending, formerField + summary.formerManagerCount)
            }.collect { (summary, pending, former) ->
                trappedSummary = summary
                trappedCount = summary.unrecoverableTotal
                pendingApprovalCount = summary.pendingApprovalCount
                pendingUploads = pending
                unroutableFormerManager = former
                refreshRejectedApprovals()
            }
        }
        viewModelScope.launch { ProfileCloudSync.restored.collect { if (it == currentUid && !editing) load() } }
        viewModelScope.launch { ProfileCloudSync.errors.collect { if (it.first == currentUid) error = it.second } }
        load()
    }
}

data class TargetDraft(val brand: String, val monthlyTarget: Int, val captured: Int) {
    val percent: Int
        get() = if (monthlyTarget <= 0) 0 else (captured * 100 / monthlyTarget).coerceAtMost(999)
}

class SettingsViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        SettingsViewModel(application) as T
}

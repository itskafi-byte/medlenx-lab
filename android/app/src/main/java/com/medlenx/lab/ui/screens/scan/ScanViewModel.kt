package com.medlenx.lab.ui.screens.scan

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.widget.Toast
import androidx.room.withTransaction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.medlenx.lab.MedLenXApp
import com.google.firebase.auth.FirebaseAuth
import com.medlenx.lab.data.local.UserCaptureFiles
import com.medlenx.lab.data.sync.TrustedMembership
import com.medlenx.lab.data.sync.UploadScheduling
import com.medlenx.lab.data.local.DailyTargetSettings
import com.medlenx.lab.data.local.DrillCountRow
import com.medlenx.lab.data.local.ErrorReportEntity
import com.medlenx.lab.data.local.OfficerProfileEntity
import com.medlenx.lab.data.local.PrescriptionEntity
import com.medlenx.lab.data.local.PrescriptionHashRow
import com.medlenx.lab.data.local.QueuedScanEntity
import com.medlenx.lab.data.local.TeamMemberCacheEntity
import com.medlenx.lab.data.model.EnrichedMedicine
import com.medlenx.lab.data.model.GpsFix
import com.medlenx.lab.data.model.GpsSource
import com.medlenx.lab.data.model.MatchType
import com.medlenx.lab.data.model.MedexProduct
import com.medlenx.lab.data.model.VlScanResult
import com.medlenx.lab.data.repo.MedicineEnricher
import com.medlenx.lab.data.repo.MedicineNameSanitizer
import com.medlenx.lab.data.repo.MpoSyncRecovery
import com.medlenx.lab.data.repo.PrescriptionFingerprint
import com.medlenx.lab.data.repo.QueuedReplaySelection
import com.medlenx.lab.data.repo.DuplicateDetector
import com.medlenx.lab.data.model.UserRole
import com.medlenx.lab.data.repo.MedicineMatcher
import com.medlenx.lab.data.repo.Intelligence
import com.medlenx.lab.data.repo.PHash
import com.medlenx.lab.data.repo.RxAudit
import com.medlenx.lab.ui.components.CompanyVerification
import com.medlenx.lab.data.repo.ScanProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

data class DashboardBrandKpi(val brand: String, val target: Double, val scans: Int)

/** Where the capture pipeline currently is. */
enum class ScanPhase {
    Empty, Ready, Scanning, Done, Failed, NeedsKey,

    /** Step 4: the three verification panels and the saved receipt. */
    VerifyDoctor, VerifyMedicines, VerifyGps, Saved,
}

data class ScanUiState(
    val phase: ScanPhase = ScanPhase.Empty,
    val imageUri: String? = null,
    val imageFile: File? = null,
    val progress: Float = 0f,
    val progressText: String = "",
    val progressIndeterminate: Boolean = true,
    val revealedMedicines: Int = 0,
    val error: String? = null,
    val result: VlScanResult? = null,
    val geo: GeoStripState = GeoStripState(),

    /**
     * Catalogue-resolved medicines. Populated by [MedicineEnricher] when the read
     * completes; the raw VL result stays untouched above.
     */
    val enriched: List<EnrichedMedicine> = emptyList(),

    /** Editable copies made when the read completes; the VL result stays untouched. */
    val doctor: DoctorVerification = DoctorVerification(),
    val cards: List<MedicineCardData> = emptyList(),
    val selectedMedicine: Int = 0,
    val brandSuggestions: List<MedexProduct> = emptyList(),
    val receipt: SavedReceipt? = null,
    val savedPrescriptionId: Long? = null,
    val capturedBitmap: Bitmap? = null,
    val duplicateMatch: PrescriptionEntity? = null,
    val duplicateChecking: Boolean = false,
    val duplicateCheckError: String? = null,
    val queuedId: Long? = null,

    /** True when the current capture is parked in the offline queue awaiting a replay. */
    val parked: Boolean = false,
)

private data class DuplicateReviewSnapshot(
    val phase: ScanPhase, val doctor: String, val prescriptionDate: String,
    val medicines: List<PrescriptionFingerprint.Medicine>, val bitmap: Bitmap?, val revision: Int,
)

/**
 * Drives the capture -> read pipeline.
 *
 * Step 3 covers capture, the viewer and the GPS pin. The verification form that
 * consumes [ScanUiState.result] is Step 4, so `Done` currently surfaces the raw
 * read rather than the doctor/medicine editing surface.
 */
class ScanViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as MedLenXApp
    private val scanRepository = app.graph.scanRepository
    private val locationRepository = app.graph.locationRepository
    private val prescriptionDao = app.graph.database.prescriptionDao()
    private val deviceState = app.graph.deviceState
    private val networkObserver = app.graph.networkObserver
    val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()

    private val targetPrefs = application.getSharedPreferences(DailyTargetSettings.PREFERENCES + "_" + UserCaptureFiles.key(currentUid), Context.MODE_PRIVATE)
    var dailyTarget by mutableStateOf(targetPrefs.getInt(DailyTargetSettings.KEY, DailyTargetSettings.DEFAULT))
        private set
    var claimableAudits by mutableStateOf(0)
        private set
    var claimCompany by mutableStateOf<String?>(null)
        private set
    var claimCount by mutableStateOf(0)
        private set
    private var claimIds: Set<Long> = emptySet()
    var claimBusy by mutableStateOf(false)
        private set
    var claimMessage by mutableStateOf<String?>(null)
        private set
    var pendingUploads by mutableStateOf(0)
        private set
    var unroutableUploads by mutableStateOf(0)
        private set
    var todayCount by mutableStateOf(0)
        private set
    // Null means the Room flows have not emitted yet; empty means no data.
    var monthlyBrandKpis by mutableStateOf<List<DashboardBrandKpi>?>(null)
        private set
    var monthlyBrandCounts by mutableStateOf<Map<String, Int>>(emptyMap())
        private set
    var weeklyTopDoctors by mutableStateOf<List<DrillCountRow>?>(null)
        private set
    var recentCaptures by mutableStateOf<List<PrescriptionEntity>>(emptyList())
        private set
    var brokenQueuedScans by mutableStateOf<List<QueuedScanEntity>>(emptyList())
        private set
    private var cachedTeamRows by mutableStateOf<List<TeamMemberCacheEntity>>(emptyList())
    private val targetListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == DailyTargetSettings.KEY) dailyTarget = prefs.getInt(key, DailyTargetSettings.DEFAULT)
    }

    /** Header-chip state, surfaced so the scan tab can render the offline queue banner. */
    val online: Boolean get() = deviceState.online
    val queuedScans: Int get() = deviceState.queuedScans

    var state by mutableStateOf(ScanUiState())
        private set

    /**
     * The signed-in officer. Drives the Rx Audit header (rep code) and decides
     * which catalogue brands count as "own pharma" rather than competitors.
     *
     * This is the authoritative source for the officer's company. `deviceState
     * .companyName` only reflects whatever the last scan header happened to show
     * and stays null until then.
     */
    var officerProfile by mutableStateOf<OfficerProfileEntity?>(null)
        private set

    /** True while a save round-trip is in flight, so a second tap cannot double-insert. */
    private var scanJob: Job? = null
    private var geoJob: Job? = null
    private var duplicateReviewRevision by mutableIntStateOf(0)
    private var geoRevision = 0
    private var manualGeoRevision = 0
    private val manuallyEditedGeo = mutableSetOf<String>()
    var locationPermissionAsked = false
    var saving by mutableStateOf(false)
        private set

    /**
     * Rx numbers this scan duplicates, for the audit drawer's fraud note.
     *
     * Empty for a first-time capture. A visual or content match is a review signal,
     * not proof that the physical prescription is identical.
     */
    var duplicateOfRxIds by mutableStateOf<List<String>>(emptyList())
        private set

    init {
        targetPrefs.registerOnSharedPreferenceChangeListener(targetListener)
        viewModelScope.launch {
            snapshotFlow {
                DuplicateReviewSnapshot(state.phase, state.doctor.name, state.doctor.prescriptionDate,
                    state.cards.map { PrescriptionFingerprint.Medicine(it.brand, it.ingredient, it.medexProductId.orEmpty()) },
                    state.capturedBitmap, duplicateReviewRevision)
            }.distinctUntilChanged().collectLatest { snapshot ->
                if (snapshot.phase !in listOf(ScanPhase.VerifyDoctor, ScanPhase.VerifyMedicines, ScanPhase.VerifyGps)) return@collectLatest
                state = state.copy(duplicateChecking = true, duplicateMatch = null, duplicateCheckError = null)
                try {
                    val hash = withContext(Dispatchers.Default) { snapshot.bitmap?.let { PHash.compute(it) }.orEmpty() }
                    check(hash.isNotBlank()) { "Could not check the image for duplicates." }
                    val draft = PrescriptionFingerprint.Scan("__new_capture__", currentUid, snapshot.doctor, snapshot.medicines,
                        System.currentTimeMillis(), snapshot.prescriptionDate.trim().takeIf { it.isNotEmpty() })
                    val match = scanRepository.findLocalDuplicate(currentUid, draft, hash)
                    check(FirebaseAuth.getInstance().currentUser?.uid == currentUid) { "Account changed." }
                    state = state.copy(duplicateChecking = false, duplicateMatch = match, duplicateCheckError = null)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { state = state.copy(duplicateChecking = false, duplicateMatch = null, duplicateCheckError = e.message ?: "Duplicate check failed.") }
            }
        }
        viewModelScope.launch { prescriptionDao.observeRecent(currentUid, 4).collect { recentCaptures = it } }
        viewModelScope.launch { prescriptionDao.observePendingUploads(currentUid).collect { pendingUploads = it } }
        viewModelScope.launch { prescriptionDao.observeClaimableAudits(currentUid).collect { claimableAudits = it } }
        viewModelScope.launch { prescriptionDao.observeUnroutableUploads(currentUid).collect { unroutableUploads = it } }
        if (currentUid.isNotBlank() && currentUid != "legacy_user") {
            viewModelScope.launch {
                app.graph.database.fieldWorkDao().observeCachedMembersForUid(currentUid).collect { cachedTeamRows = it }
            }
            viewModelScope.launch {
                app.graph.database.queueDao().observeAll(currentUid).collect { rows ->
                    brokenQueuedScans = withContext(Dispatchers.IO) {
                        rows.filter { row -> row.imagePath.isBlank() || !File(row.imagePath).let { it.isFile && it.length() > 0L } }
                    }
                }
            }
        }
        viewModelScope.launch {
            var day: java.time.LocalDate? = null
            var counter: Job? = null
            while (isActive) {
                val now = java.time.LocalDate.now()
                if (day != now) {
                    day = now
                    counter?.cancel()
                    val zone = java.time.ZoneId.systemDefault()
                    val start = now.atStartOfDay(zone).toInstant().toEpochMilli()
                    val end = now.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    counter = launch { prescriptionDao.observeCountBetween(currentUid, start, end).collect { todayCount = it } }
                }
                delay(30_000)
            }
        }
        viewModelScope.launch {
            var monthKey: Pair<YearMonth, ZoneId>? = null
            var weekKey: Pair<LocalDate, ZoneId>? = null
            var monthJob: Job? = null
            var weekJob: Job? = null
            while (isActive) {
                val zone = ZoneId.systemDefault()
                val now = LocalDate.now(zone)
                val month = YearMonth.from(now) to zone
                val weekStart = now.minusDays((now.dayOfWeek.value - 1).toLong())
                val week = weekStart to zone
                if (month != monthKey) {
                    monthKey = month
                    monthJob?.cancel()
                    monthlyBrandKpis = null
                    val start = month.first.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val end = month.first.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    monthJob = launch {
                        combine(app.graph.profileDao.observeTargets(currentUid),
                            prescriptionDao.observeDashboardBrandScans(currentUid, start, end)) { targets, counts ->
                            val byBrand = counts.associate { it.brand.trim().lowercase(Locale.ROOT) to it.captured }
                            monthlyBrandCounts = byBrand
                            targets.filter { it.brand.isNotBlank() }.map { target ->
                                DashboardBrandKpi(target.brand, target.target.toDouble(),
                                    byBrand[target.brand.trim().lowercase(Locale.ROOT)] ?: 0)
                            }.sortedWith(compareByDescending<DashboardBrandKpi> { it.scans }
                                .thenBy { it.brand.lowercase(Locale.ROOT) }).take(3)
                        }.collect { monthlyBrandKpis = it }
                    }
                }
                if (week != weekKey) {
                    weekKey = week
                    weekJob?.cancel()
                    weeklyTopDoctors = null
                    val start = weekStart.atStartOfDay(zone).toInstant().toEpochMilli()
                    val end = weekStart.plusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
                    weekJob = launch {
                        prescriptionDao.observeWeeklyDoctorSnapshots(currentUid, start, end)
                            .collect { snapshots ->
                                weeklyTopDoctors = com.medlenx.lab.data.repo.DoctorGrouping.summarize(snapshots.map { it.name to it.specialty })
                                    .take(3).map { row -> com.medlenx.lab.data.local.DrillCountRow(listOf(row.name, row.specialty).filter { it.isNotBlank() }.joinToString(" · "), row.count) }
                            }
                    }
                }
                // Rebind at local week/month or time-zone boundaries, even without DB writes.
                delay(30_000)
            }
        }
        viewModelScope.launch {
            // Loads the district/upazila/territory cascade and the geo centroids.
            locationRepository.locations()
            locationRepository.geo()
        }
        viewModelScope.launch {
            // Separate launch: `observe()` never completes, so collecting it in the
            // same coroutine would stop the location cascade from ever being reached.
            app.graph.profileDao.observe(currentUid).collect {
                officerProfile = it
                if (state.geo.lat != null) autoGps() else reverify(null)
            }
        }
        viewModelScope.launch {
            deviceState.memberSession.collect {
                geoRevision++ // Discard a verdict computed for an earlier membership.
                reverify(null)
            }
        }
        viewModelScope.launch {
            // Also separate, and also never completes. This is what makes the header's
            // "N queued ... they will sync when you reconnect" an actual promise rather
            // than a label: every time connectivity comes back, replay a parked capture.
            snapshotFlow { deviceState.online }
                .distinctUntilChanged()
                .collect { isOnline -> if (isOnline) syncQueuedScans() }
        }
    }

    /** Fetch a fresh server-approved company before offering explicit assignment. */
    fun prepareClaim() {
        if (claimBusy) return
        claimBusy = true
        claimMessage = null
        viewModelScope.launch {
            try {
                check(FirebaseAuth.getInstance().currentUser?.uid == currentUid)
                val company = TrustedMembership.refresh(getApplication<Application>(), currentUid)
                if (company == null) {
                    claimMessage = "Your company membership must be approved by an administrator."
                } else {
                    claimIds = prescriptionDao.claimableAudits(currentUid).map { it.id }.toSet()
                    claimCount = claimIds.size
                    if (claimIds.isEmpty()) claimMessage = "No unassigned scans remain."
                    else claimCompany = company
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                claimMessage = "Connect to the internet to verify your company before assigning scans."
            } finally {
                claimBusy = false
            }
        }
    }

    fun cancelClaim() { claimCompany = null; claimIds = emptySet(); claimCount = 0 }

    fun confirmClaim() {
        val chosen = claimCompany ?: return
        if (claimBusy) return
        claimBusy = true
        claimMessage = null
        viewModelScope.launch {
            try {
                check(FirebaseAuth.getInstance().currentUser?.uid == currentUid)
                val session = TrustedMembership.refreshSession(getApplication<Application>(), currentUid)
                check(session != null && session.active && session.role == UserRole.MPO && session.companyId == chosen) {
                    "Your company membership changed. Verify again before assigning scans."
                }
                val managerUid = session.managerUid.orEmpty()
                val assigned = app.graph.database.withTransaction {
                    check(FirebaseAuth.getInstance().currentUser?.uid == currentUid)
                    prescriptionDao.claimableAudits(currentUid).filter { it.id in claimIds }.sumOf { rx ->
                        prescriptionDao.assignAudit(
                            currentUid = currentUid,
                            id = rx.id,
                            company = chosen,
                            managerUid = managerUid,
                            creatorName = session.displayName,
                            creatorTerritory = session.territory,
                            newScanId = java.util.UUID.randomUUID().toString(),
                        )
                    }
                }
                cancelClaim()
                if (assigned > 0) {
                    if (managerUid.isBlank()) {
                        claimMessage = "$assigned scans assigned to $chosen locally. A supervisor must be assigned before cloud sync."
                    } else {
                        val scheduled = runCatching { UploadScheduling.start(getApplication<Application>(), currentUid) }.isSuccess
                        claimMessage = if (scheduled) "$assigned scans assigned to $chosen and queued for sync."
                            else "$assigned scans assigned locally. Reopen the app to retry scheduling sync."
                    }
                } else claimMessage = "No unassigned scans remain."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                cancelClaim()
                claimMessage = e.message ?: "Could not assign scans. Check your connection and try again."
            } finally {
                claimBusy = false
            }
        }
    }

    fun districtNames() = locationRepository.districtNames()
    fun upazilasFor(district: String) = locationRepository.upazilasFor(district)
    fun territoriesFor(district: String) = locationRepository.territoriesFor(district)
    fun specialties() = locationRepository.specialties()

    /** Copies the picked image into app storage so the path stays valid after the picker closes. */
    fun onImagePicked(uri: Uri) {
        geoJob?.cancel()
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = UserCaptureFiles.stored(getApplication(), uid).apply { check(mkdirs() || isDirectory) }
                    val target = File(dir, "rx_${java.util.UUID.randomUUID()}.jpg")
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                    target.takeIf { it.exists() && it.length() > 0 }
                }.getOrNull()
            }
            if (FirebaseAuth.getInstance().currentUser?.uid != uid) {
                return@launch
            }
            if (file == null) {
                state = state.copy(phase = ScanPhase.Failed, error = "Could not read that image")
                return@launch
            }
            val bitmap = withContext(Dispatchers.IO) { decodeOriented(file) }
            if (FirebaseAuth.getInstance().currentUser?.uid != uid || uid != currentUid) return@launch
            if (bitmap == null) {
                state = state.copy(phase = ScanPhase.Failed, error = "Could not decode that image")
                return@launch
            }
            state = state.copy(
                phase = ScanPhase.Ready,
                capturedBitmap = bitmap,
                imageUri = Uri.fromFile(file).toString(),
                imageFile = file,
                error = null,
                result = null,
                progress = 0f,
                progressText = "",
            )
            autoGps(file)
        }
    }

    /** Persist the oriented, full-resolution capture for review and offline replay. */
    fun onCameraCaptured(bitmap: Bitmap, expectedUid: String) {
        if (expectedUid != currentUid || FirebaseAuth.getInstance().currentUser?.uid != expectedUid || state.phase != ScanPhase.Empty) return
        geoJob?.cancel()
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = UserCaptureFiles.stored(getApplication(), expectedUid).apply { check(mkdirs() || isDirectory) }
                    File(dir, "rx_${java.util.UUID.randomUUID()}.jpg").apply {
                        outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
                    }
                }.getOrNull()
            }
            if (FirebaseAuth.getInstance().currentUser?.uid != expectedUid || state.phase != ScanPhase.Empty) return@launch
            if (file == null) {
                state = state.copy(phase = ScanPhase.Failed, error = "Could not save the camera image")
            } else {
                state = state.copy(phase = ScanPhase.Ready, imageUri = Uri.fromFile(file).toString(), imageFile = file,
                    error = null, result = null, capturedBitmap = bitmap, progress = 0f, progressText = "")
                autoGps(file)
            }
        }
    }

    private fun decodeOriented(file: File): Bitmap? = runCatching {
        val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return null
        val exif = ExifInterface(file.absolutePath)
        val matrix = Matrix().apply {
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
            }
        }
        if (matrix.isIdentity) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            .also { if (it !== bitmap) bitmap.recycle() }
    }.getOrNull()

    /** Send one full prescription image to MedLenX VL. */
    fun analyze() {
        val file = state.imageFile ?: return
        val bitmap = state.capturedBitmap ?: return
        if (state.phase != ScanPhase.Ready || scanJob?.isActive == true || FirebaseAuth.getInstance().currentUser?.uid != currentUid) return

        scanJob = viewModelScope.launch {
            val outcome: ScanProgress = if (!networkObserver.isConnected()) {
                ScanProgress.QueuedOffline
            } else {
                state = state.copy(
                    phase = ScanPhase.Scanning,
                    progress = 0f,
                    progressIndeterminate = true,
                    progressText = "Preparing image…",
                    revealedMedicines = 0,
                    result = null,
                    cards = emptyList(),
                    error = null,
                    parked = false,
                )
                state = state.copy(progressText = "Waiting for AI response…")
                scanRepository.scan(bitmap)
            }
            if (FirebaseAuth.getInstance().currentUser?.uid != currentUid || state.phase != ScanPhase.Scanning && outcome !is ScanProgress.QueuedOffline) return@launch
            when (outcome) {
                is ScanProgress.Done -> try {
                    enterVerification(outcome.result)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    state = state.copy(phase = ScanPhase.Failed, error = e.message ?: "Could not prepare the scan for review")
                }
                is ScanProgress.Failed ->
                    if (!networkObserver.isConnected()) parkForReplay(file, outcome.message)
                    else state = state.copy(phase = ScanPhase.Ready, error = outcome.message)
                ScanProgress.QueuedOffline -> {
                    parkForReplay(file)
                    if (state.parked && FirebaseAuth.getInstance().currentUser?.uid == currentUid) {
                        Toast.makeText(getApplication<Application>(), "Device offline. Scan saved to queue.", Toast.LENGTH_SHORT).show()
                    }
                }
                ScanProgress.NeedsApiKey -> state = state.copy(phase = ScanPhase.NeedsKey)
                else -> Unit
            }
        }
    }

    /**
     * Parks the current capture for replay instead of losing it.
     *
     * Deliberately not [ScanPhase.Failed]: that panel has no way back, and the capture is
     * still perfectly good - only the network is missing. Staying on [ScanPhase.Ready]
     * keeps the viewer, the GPS strip and the confirmation button for retry.
     * Reconnecting reopens queued scans for review, never sending them automatically.
     */
    private suspend fun parkForReplay(file: File, failureMessage: String? = null) {
        val parked = try {
            val queuedId = state.queuedId
            if (queuedId == null) {
                val id = scanRepository.queueForLater(currentUid, file.absolutePath, "")
                state = state.copy(queuedId = id)
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        state = state.copy(
            phase = ScanPhase.Ready,
            parked = parked,
            progress = 0f,
            progressText = "",
            error = if (parked) failureMessage else "Offline, and the capture could not be queued" +
                (failureMessage?.let { ": $it" } ?: ""),
        )
    }

    /**
     * Opens the oldest parked capture for confirmation after reconnecting.
     *
     * Only ever runs from [ScanPhase.Empty] - genuinely idle, with no capture in hand.
     * `Ready` is deliberately excluded even when nothing is parked: at that point the
     * officer has picked an image and is about to analyse it, and a connectivity blip
     * must not swap the viewer to a different prescription underneath them. Rows that
     * cannot be read remain queued rather than being discarded.
     */
    fun syncQueuedScans() {
        if (!deviceState.online) return
        if (state.phase != ScanPhase.Empty) return
        viewModelScope.launch {
            val rows = scanRepository.pendingQueue(currentUid)
            val decoded = mutableMapOf<Long, Pair<File, Bitmap>>()
            val selection = withContext(Dispatchers.IO) {
                MpoSyncRecovery.selectQueuedReplay(rows) { row ->
                    val file = File(row.imagePath)
                    val bitmap = if (row.imagePath.isNotBlank() && file.isFile && file.length() > 0L) decodeOriented(file) else null
                    if (bitmap != null) decoded[row.id] = file to bitmap
                    bitmap != null
                }
            }
            when (selection) {
                is QueuedReplaySelection.Open -> {
                    val pair = decoded[selection.row.id]
                    if (pair != null && state.phase == ScanPhase.Empty && FirebaseAuth.getInstance().currentUser?.uid == currentUid) {
                        replayQueued(selection.row, pair.first, pair.second)
                    }
                }
                QueuedReplaySelection.Empty, is QueuedReplaySelection.AllBroken -> Unit
            }
        }
    }

    fun discardBrokenQueuedScan(id: Long) {
        viewModelScope.launch {
            runCatching { scanRepository.removeQueued(currentUid, id) }
        }
    }

    /** Reopen parked images for explicit confirmation, including pre-locator legacy rows. */
    private suspend fun replayQueued(row: QueuedScanEntity, file: File = File(row.imagePath), preDecoded: Bitmap? = null): Boolean {
        val bitmap = preDecoded ?: withContext(Dispatchers.IO) { decodeOriented(file) } ?: return false
        if (state.phase != ScanPhase.Empty || FirebaseAuth.getInstance().currentUser?.uid != currentUid) return false
        state = state.copy(phase = ScanPhase.Ready, imageUri = Uri.fromFile(file).toString(), imageFile = file,
            capturedBitmap = bitmap, queuedId = row.id, parked = true, error = null)
        autoGps(file)
        return false // keep queue row until a verified save succeeds
    }

    /**
     * Seeds the verification panels from a completed read.
     *
     * The VL result is kept verbatim in [ScanUiState.result] for provenance; the doctor
     * and medicine copies here are the editable ones the panels bind to.
     */
    private suspend fun enterVerification(result: VlScanResult) {
        val d = result.doctor
        val animated = state.phase == ScanPhase.Scanning
        if (animated) {
            // The provider returns one complete JSON response, not a stream of
            // detections. Only now can real doctor data appear in the skeleton.
            state = state.copy(result = result, progressIndeterminate = false,
                progress = 0.5f, progressText = "Cross-referencing drug database…")
        }
        // Enrich first, then build the cards from the enriched list.
        //
        // The cards used to be built from `result.medicines` -- the raw vision read --
        // while the catalogue-resolved output went only to `enriched`, which feeds the
        // Rx Audit. So the panel the officer actually edits never saw the catalogue:
        // company stayed whatever the model guessed (usually blank) and there was no
        // pack photo, because only the enriched record carries one. That is why a
        // detected medicine showed a name with no image, and why the image appeared
        // only after picking a suggestion by hand.
        val enrichedMedicines = MedicineEnricher.enrich(
            medicines = result.medicines,
            index = scanRepository.medexIndex(),
            regulatory = app.graph.regulatoryRepository.data(),
            // Own-company basis for the substitution engine. Blank when no
            // officer profile is saved, which makes genericSubstitution
            // return null rather than guessing a manufacturer.
            // Resolved, not raw: with a blank own company the enrichment computes no
            // substitution pick at all, and the web's resolver never returns blank.
            ownCompany = MedicineMatcher.resolveOwnCompany(officerProfile?.company).name,
        )
        val medicineCards = enrichedMedicines.map { it.toCardData() }
        if (animated) {
            state = state.copy(cards = medicineCards, progress = 0.85f,
                progressText = "Preparing results for review…")
            // Brief reveal of real rows only; bound the delay for long lists.
            val count = medicineCards.size
            val interval = if (count == 0) 0L else (400L / count).coerceIn(5L, 65L)
            for (i in 1..count) {
                delay(interval)
                state = state.copy(revealedMedicines = i, progress = 0.85f + 0.14f * i / count)
            }
            state = state.copy(progress = 1f, progressText = "Read complete")
            delay(120)
        }
        state = state.copy(
            phase = ScanPhase.VerifyDoctor,
            progress = 1f,
            progressText = "Read complete",
            result = result,
            doctor = DoctorVerification(
                prescriptionDate = result.prescriptionDate,
                name = d.name,
                nameConfidence = 0,
                bmdcNo = d.bmdcNo,
                bmdcConfidence = 0,
                qualifications = d.qualifications,
                qualificationsConfidence = 0,
                hospitalChamber = d.hospital.ifBlank { d.chamber },
                hospitalConfidence = 0,
                specialty = d.specialty,
                district = d.district.ifBlank { state.geo.district },
                upazila = d.upazila.ifBlank { state.geo.upazila },
                territory = d.territory.ifBlank { state.geo.territory },
            ),
            cards = medicineCards,
            enriched = enrichedMedicines,
        )
    }

    // ---- verification navigation ------------------------------------------

    fun onDoctorChange(next: DoctorVerification) {
        state = state.copy(doctor = next)
    }

    /** Changing district clears upazila and territory, exactly as the web does. */
    fun onDistrictChange(district: String) {
        state = state.copy(doctor = state.doctor.copy(district = district, upazila = "", territory = ""))
    }

    fun gotoMedicines() { state = state.copy(phase = ScanPhase.VerifyMedicines) }
    fun gotoGps() { state = state.copy(phase = ScanPhase.VerifyGps) }
    fun backToDoctor() { state = state.copy(phase = ScanPhase.VerifyDoctor) }
    fun backToMedicines() { state = state.copy(phase = ScanPhase.VerifyMedicines) }

    /**
     * Folds the officer's card edits back into the VL read before it is persisted.
     *
     * A field is only overwritten when it differs from what [toCardData] originally showed,
     * so an untouched row round-trips unchanged. `dosageNormalized` is the field that wins
     * downstream (`ScannedMedicineEntity.dosage` prefers it), so a dosage edit has to land
     * there rather than on the raw `dosage`.
     */
    private fun mergeEdits(result: VlScanResult, cards: List<MedicineCardData>): VlScanResult {
        if (cards.isEmpty() || result.medicines.isEmpty()) return result
        val medicines = result.medicines.mapIndexed { index, med ->
            val card = cards.getOrNull(index) ?: return@mapIndexed med
            val shown = med.toCardData()
            med.copy(
                brandName = MedicineNameSanitizer.cleanBrand(if (card.brand != shown.brand) card.brand else med.brandName),
                dosageNormalized = if (card.dosage != shown.dosage) {
                    card.dosage
                } else {
                    med.dosageNormalized
                },
                // The same rule for the fields a catalogue pick rewrites. Without
                // these four lines every correction made through "N other matches for
                // this brand" - and, before it, through the name autocomplete and
                // "verify against MedEx" - stopped at the card and was thrown away on
                // save. Folding them back is what makes the officer's pick survive the
                // re-enrichment below, because `pickVariant` re-resolves on
                // brand + strength + dosage form and so lands on the variant that was
                // chosen; the pack photo follows from that same re-resolution and
                // needs no line of its own.
                strength = if (card.strength != shown.strength) card.strength else med.strength,
                type = if (card.type != shown.type) card.type else med.type,
                company = if (card.company != shown.company) card.company else med.company,
                genericName = if (card.ingredient != shown.ingredient) {
                    card.ingredient
                } else {
                    med.genericName
                },
            )
        }
        return result.copy(medicines = medicines)
    }

    fun onBrandChange(index: Int, brand: String) {
        updateCard(index) {
            if (it.brand == brand) it else it.copy(
                brand = brand, ingredient = "", company = "", strength = "", type = "",
                companyVerification = CompanyVerification.None, packImage = null, medexProductId = null,
                alternatives = emptyList(), catalogueNote = null, matchType = null, substitution = null,
            )
        }
        refreshSubstitution(index)
        state = state.copy(selectedMedicine = index)
        refreshSuggestions(index, brand)
    }

    fun selectMedicine(index: Int) {
        suggestionJob?.cancel()
        state = state.copy(selectedMedicine = index, brandSuggestions = emptyList())
    }

    /**
     * Applies a chosen catalogue product to the card.
     *
     * It fills every field the catalogue knows, not just the brand: choosing a
     * suggestion used to change nothing visible, because the tile the officer is
     * looking at is the pack photo, and the photo was not part of the update.
     */
    fun pickSuggestion(index: Int, product: MedexProduct) {
        updateCard(index) {
            it.copy(
                medexProductId = product.id.takeIf { id -> id.isNotBlank() },
                brand = product.brandName,
                ingredient = product.generic.ifBlank { product.ingredient },
                company = product.company,
                strength = product.strength.ifBlank { it.strength },
                type = product.form.ifBlank { product.type }.ifBlank { it.type },
                packImage = product.packImage?.takeIf { url -> url.isNotBlank() }
                    ?: product.imageUrl,
            )
        }
        updateCard(index) { it.copy(substitution = null) }
        refreshSubstitution(index)
        suggestionJob?.cancel()
        state = state.copy(brandSuggestions = emptyList())
    }

    /**
     * Applies one of the other catalogue variants of the same brand.
     *
     * The brand was never in question; the strength, the dosage form and sometimes the
     * manufacturer were. The web calls this "N other matches for this brand"
     * (`index.html:1909`) and installs it on any brand with more than one catalogue
     * entry, matching what `MedicineEnricher` puts in
     * [MedicineCardData.alternatives].
     *
     * The selected catalogue ID is carried through the review card and re-enrichment,
     * so two variants with identical strength and form cannot override the user's pick.
     *
     * The `alternatives` list itself is deliberately left alone. The web's array is
     * whatever the last enrichment computed, so the variant just chosen stays listed
     * and can be swapped back; recomputing here would be a divergence, not a fix.
     */
    fun applyAlternative(index: Int, product: MedexProduct) {
        updateCard(index) {
            it.copy(
                medexProductId = product.id.takeIf { id -> id.isNotBlank() },
                // The brand is not touched, because the web's handler does not touch it
                // either (`index.html:3312`): every entry in this list is a variant *of
                // the brand already on the card*, so rewriting the name could only
                // replace the officer's own text with a catalogue spelling of the same
                // thing.
                //
                // `company` is replaced rather than merged, again as the web does
                // (`med.company = btn.dataset.company || ''`). A variant the officer
                // picked is the authority on its own manufacturer, and a blank one means
                // this row has none - not that the previous row's name should stand in.
                // The badge follows the new value, so a blank company reads as
                // "Company not identified" rather than as a verified empty one.
                company = product.company,
                companyVerification = if (product.company.isNotBlank()) {
                    CompanyVerification.Verified
                } else {
                    CompanyVerification.None
                },
                ingredient = product.generic.ifBlank { product.ingredient },
                strength = product.strength.ifBlank { it.strength },
                // The web reads the catalogue's `type` first (`data-type` on the button),
                // so that field leads here too rather than `form`.
                type = product.type.ifBlank { product.form }.ifBlank { it.type },
                // Only overwritten when the chosen variant actually has a photo, which
                // is the web's `if(btn.dataset.image)`. Assigning unconditionally would
                // blank the pack shot for every variant the catalogue has no image for.
                packImage = (product.packImage?.takeIf { url -> url.isNotBlank() }
                    ?: product.imageUrl?.takeIf { url -> url.isNotBlank() })
                    ?: it.packImage,
                // A hand-picked variant is no longer a guess, and the catalogue-note
                // strip under it would now be describing a product the officer just
                // rejected by hand. The web clears `company_conflict` for the same
                // reason.
                catalogueNote = null,
            )
        }
        updateCard(index) { it.copy(substitution = null) }
        refreshSubstitution(index)
        suggestionJob?.cancel()
        state = state.copy(brandSuggestions = emptyList())
    }

    /**
     * Re-runs the MedEx lookup for one card and applies whatever the catalogue says.
     *
     * A card's company comes from the catalogue resolution done at read time, but the
     * officer retypes the brand afterwards and a retyped brand was never re-resolved.
     * Correct "Napa" into "Napa Extra" and the manufacturer stayed whatever the first
     * pass had decided, because nothing looked at the field again. This makes the
     * re-check explicit instead of something that happens exactly once, at scan time.
     */
    fun verifyAgainstMedex(index: Int) {
        val card = state.cards.getOrNull(index) ?: return
        val brand = card.brand.trim()
        if (brand.isBlank()) {
            showToast("Enter a brand name before checking MedEx.")
            return
        }
        viewModelScope.launch {
            val catalogue = runCatching { scanRepository.medexIndex() }.getOrNull()
            if (catalogue == null) {
                showToast("Catalogue is still loading - try again in a moment.")
                return@launch
            }
            val outcome = runCatching {
                val m = catalogue.match(MedicineNameSanitizer.cleanBrand(brand), card.strength, card.type)
                m to catalogue.pickVariant(m.variants, card.strength, card.type)
            }.getOrNull()
            // Bound to locals rather than relying on a smart cast that has to hold
            // across the lambda below: a lookup that throws and one that finds
            // nothing are the same thing to the officer, so they report the same way.
            val match = outcome?.first
            val pick = outcome?.second
            if (match == null || pick == null) {
                showToast("No MedEx match for \"$brand\".")
                return@launch
            }
            if (state.cards.getOrNull(index)?.brand?.trim() != brand) return@launch
            updateCard(index) {
                it.copy(
                    medexProductId = pick.id.takeIf { id -> id.isNotBlank() },
                    brand = pick.brandName,
                    ingredient = pick.generic.ifBlank { pick.ingredient },
                    company = pick.company,
                    strength = pick.strength.ifBlank { it.strength },
                    type = pick.form.ifBlank { pick.type }.ifBlank { it.type },
                    packImage = pick.packImage?.takeIf { url -> url.isNotBlank() }
                        ?: pick.imageUrl,
                    companyVerification = if (pick.company.isBlank()) {
                        CompanyVerification.None
                    } else {
                        CompanyVerification.Verified
                    },
                    matchType = if (match.exact) {
                        MatchType.Exact.label
                    } else {
                        MatchType.Fuzzy.label
                    },
                    // Only worth a note when the catalogue resolved the typed brand to
                    // a different product; otherwise it is noise on every card.
                    catalogueNote = if (!pick.brandName.equals(brand, ignoreCase = true)) {
                        "Re-checked against MedEx - \"$brand\" resolved to ${pick.brandName}."
                    } else {
                        null
                    },
                )
            }
            updateCard(index) { it.copy(substitution = null) }
            refreshSubstitution(index)
            showToast(
                if (pick.company.isBlank()) "Matched ${pick.brandName}."
                else "Matched ${pick.brandName} - ${pick.company}.",
            )
        }
    }

    /**
     * Queues a misread for the retraining set.
     *
     * `detectedBrand` is what the model originally read and `correction` is what sits
     * in the brand field now, so the row records the difference rather than just
     * registering a complaint. It is still worth capturing when the officer has
     * changed nothing: a confidently wrong read is precisely what the pipeline needs
     * to see, and "the model was sure and still wrong" is unrecoverable from a row
     * that only stores the correction.
     *
     * The cropped image slice that `main.py` stores alongside it is not captured yet —
     * see agent/findings/2026-09-19-full-scan.md.
     */
    fun reportMisId(index: Int) {
        val card = state.cards.getOrNull(index) ?: return
        val asRead = state.result?.medicines
            ?.getOrNull(index)?.brandName
            ?.trim()
            .orEmpty()
        viewModelScope.launch {
            val row = ErrorReportEntity(
                userId = currentUid,
                detectedBrand = asRead.ifBlank { card.brand.trim() },
                correction = card.brand.trim(),
                notes = buildList {
                    card.lineRef?.takeIf { it.isNotBlank() }?.let { add(it) }
                    add("confidence ${card.confidencePct}%")
                    card.company.takeIf { it.isNotBlank() }?.let { add(it) }
                }.joinToString(" - "),
                raw = card.rawText.orEmpty(),
                createdAt = System.currentTimeMillis(),
            )
            val queued = runCatching { app.graph.database.rsmDao().reportError(row) }.isSuccess
            showToast(
                if (queued) "Queued for training."
                else "Could not queue the report - try again.",
            )
        }
    }

    /**
     * Records a conversion win — the "Mark as won" button on a substitution card.
     *
     * The web sends this down the *same* training-queue endpoint as a mis-read, with
     * the brand and company unchanged and only `notes` marking it out as a conversion
     * (`index.html:1786`, `queueTrainingItem(...)` with `'Marked as won conversion on
     * substitution pitch'`). So this writes the same row shape as [reportMisId] for the
     * same reason: one queue, distinguished by its note, rather than a second table
     * that would drift from the first.
     *
     * The row is therefore not a correction, and must not be read as one. `detectedBrand`
     * and `correction` are deliberately equal here — nothing was mis-read — and the note
     * is what makes the row mean "this pitch landed". That is also why the brief's
     * "flags the conversion in the MPO's weekly performance records" is not what happens:
     * the web keeps no such record, and inventing one would put a number in a report
     * that nothing else agrees with.
     */
    fun markConversionWon(index: Int) {
        val card = state.cards.getOrNull(index) ?: return
        val substitution = card.substitution ?: return
        val asRead = state.result?.medicines
            ?.getOrNull(index)?.brandName
            ?.trim()
            .orEmpty()
        viewModelScope.launch {
            val row = ErrorReportEntity(
                userId = currentUid,
                detectedBrand = asRead.ifBlank { card.brand.trim() },
                correction = card.brand.trim(),
                notes = buildList {
                    // Lead with the marker: it is the only thing separating this row
                    // from a mis-read in the same table.
                    add(CONVERSION_WON_NOTE)
                    card.lineRef?.takeIf { it.isNotBlank() }?.let { add(it) }
                    add("confidence ${card.confidencePct}%")
                    add("pitched ${substitution.ownBrand.brandName}")
                }.joinToString(" - "),
                raw = card.rawText.orEmpty(),
                createdAt = System.currentTimeMillis(),
            )
            val queued = runCatching { app.graph.database.rsmDao().reportError(row) }.isSuccess
            showToast(
                if (queued) "Logged as a conversion win - queued for learning."
                else "Could not log the conversion - try again.",
            )
        }
    }

    /**
     * Transient confirmation, kept in the ViewModel so both handlers can report
     * without threading a callback back through the screen.
     *
     * Uses the Application context rather than an Activity one, so a toast fired
     * from a coroutine cannot outlive and leak the screen that started it. Safe from
     * [viewModelScope], which dispatches on the main thread.
     */
    private fun showToast(message: String) {
        android.widget.Toast.makeText(app, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    companion object {
        /**
         * The `notes` prefix that marks a row in `error_reports` as a conversion win
         * rather than a mis-read. Same string the web sends (`index.html:1788`).
         */
        const val CONVERSION_WON_NOTE = "Marked as won conversion on substitution pitch"
    }

    /**
     * Guards against overlapping lookups.
     *
     * Every keystroke used to launch its own unguarded coroutine. The first lookup
     * blocks on the catalogue import, so later keystrokes finished first and were then
     * overwritten by stale earlier results -- suggestions that appeared and vanished
     * depending on typing speed. One job at a time, and a result is only published if
     * it still matches what is in the field.
     */
    private var suggestionJob: Job? = null

    private fun refreshSuggestions(index: Int, brand: String) {
        suggestionJob?.cancel()
        val input = brand.trim()
        val q = MedicineNameSanitizer.cleanBrand(input)
        if (q.length < 2) {
            state = state.copy(brandSuggestions = emptyList())
            return
        }
        suggestionJob = viewModelScope.launch {
            // runCatching, not a bare call: this coroutine has no parent to report
            // to, so an exception here would kill it silently and the officer would
            // see a brand field that simply never suggests anything, with no error
            // anywhere. A failed lookup degrades to "no suggestions", not to a
            // dead collector.
            val matches = runCatching {
                scanRepository.medexIndex().all
                    .asSequence()
                    .filter { it.brandName.contains(q, ignoreCase = true) }
                    // Rank, don't just take the first four. The catalogue is in
                    // insertion order, so an unranked take(4) surfaces whatever
                    // happens to sit earliest in the file — for a common prefix
                    // that is a short generic token, not the brand being typed.
                    // Prefix matches first, then the tightest name wins.
                    .sortedWith(
                        compareBy<MedexProduct> {
                            if (it.brandName.startsWith(q, ignoreCase = true)) 0 else 1
                        }.thenBy { it.brandName.length },
                    )
                    .take(4)
                    .toList()
            }.getOrDefault(emptyList())

            // Drop stale results: if the officer has typed since this lookup began,
            // a newer one is already in flight and this list is out of date.
            if (!isActive) return@launch
            if (state.cards.getOrNull(index)?.brand?.trim() == input) {
                state = state.copy(brandSuggestions = matches)
            }
        }
    }

    private val substitutionJobs = mutableMapOf<Int, Job>()

    /** Recompute only for an exact catalogue brand; never reuse the old generic. */
    private fun refreshSubstitution(index: Int) {
        substitutionJobs.remove(index)?.cancel()
        val card = state.cards.getOrNull(index) ?: return
        val scan = state.result ?: return
        val company = MedicineMatcher.resolveOwnCompany(officerProfile?.company).name
        substitutionJobs[index] = viewModelScope.launch {
            val resolved = try { withContext(Dispatchers.Default) {
                val catalogue = scanRepository.medexIndex()
                val variants = catalogue.exact(card.brand.trim())
                val product = catalogue.pickVariant(variants, card.strength, card.type)
                if (product == null) null else product to Intelligence.genericSubstitution(
                    data = app.graph.regulatoryRepository.data(),
                    detectedBrand = product.brandName,
                    detectedCompany = card.company.ifBlank { product.company },
                    detectedGeneric = card.ingredient.ifBlank { product.generic.ifBlank { product.ingredient } },
                    detectedStrength = card.strength.ifBlank { product.strength },
                    detectedType = card.type.ifBlank { product.type.ifBlank { product.form } },
                    detectedImageUrl = card.packImage ?: product.packImage ?: product.imageUrl,
                    ownCompany = company,
                    medex = catalogue,
                )
            } } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            val current = state.cards.getOrNull(index)
            if (state.result === scan && current != null && current.brand == card.brand &&
                current.ingredient == card.ingredient && current.company == card.company &&
                current.strength == card.strength && current.type == card.type
            ) updateCard(index) {
                if (resolved == null) it.copy(substitution = null)
                else if (it.ingredient.isNotBlank() || it.company.isNotBlank()) {
                    it.copy(substitution = resolved.second)
                } else {
                    val product = resolved.first
                    it.copy(
                        medexProductId = product.id.takeIf { id -> id.isNotBlank() },
                        ingredient = product.generic.ifBlank { product.ingredient },
                        company = product.company,
                        companyVerification = if (product.company.isBlank()) CompanyVerification.None else CompanyVerification.Verified,
                        strength = product.strength, type = product.type.ifBlank { product.form },
                        packImage = product.packImage ?: product.imageUrl,
                        substitution = resolved.second,
                    )
                }
            }
        }
    }

    fun onDosageChange(index: Int, dosage: String) = updateCard(index) { it.copy(dosage = dosage) }

    private inline fun updateCard(index: Int, transform: (MedicineCardData) -> MedicineCardData) {
        if (index !in state.cards.indices) return
        state = state.copy(cards = state.cards.toMutableList().also { it[index] = transform(it[index]) })
    }

    /**
     * Persists the verified prescription, then shows the receipt.
     *
     * Port of the backend's `save_prescription`. Two things happen in order:
     *
     *  1. The captured image is perceptually hashed and compared against every
     *     stored hash, so re-uploading the same physical Rx is recorded as a
     *     duplicate rather than counted twice as target credit
     *     (`find_duplicate_prescription`).
     *  2. The header row and its itemised medicines are written by
     *     [com.medlenx.lab.data.repo.ScanRepository.saveVerified].
     *
     * The Rx number comes from the inserted primary key. The Figma export hardcodes
     * "A-128"; the web app has no Rx-number column at all, so any stable identifier
     * is a divergence - a real one beats a fake constant that repeats on every scan.
     */
    fun save() {
        val result = state.result
        if (result == null) {
            state = state.copy(error = "Nothing to save - the read did not complete")
            return
        }
        if (saving) return
        if (state.duplicateChecking || state.duplicateCheckError != null) {
            state = state.copy(error = "Wait for the duplicate check to complete before saving.")
            return
        }
        val reviewedDuplicateId = state.duplicateMatch?.id
        val reviewedDuplicateRxNo = state.duplicateMatch?.rxNo
        state = state.copy(error = null)
        // Captured up front: the coroutine below must not read mutable Compose state
        // after `state` has been reassigned.
        val doctor = state.doctor
        val geo = state.geo
        val imageFile = state.imageFile
        val orientedBitmap = state.capturedBitmap
        val profile = officerProfile
        val cards = state.cards
        saving = true
        viewModelScope.launch {
            runCatching {
                // The verification panels let the officer correct a brand or a dosage, and
                // those edits land in `cards` only - `result` keeps the raw VL read. Folding
                // them back first means the database stores what was actually signed off.
                val corrected = mergeEdits(result, cards)
                // Re-enrich the corrected read so the audit columns and the Rx Audit screen
                // describe the same medicines the officer approved.
                // Do not persist a selected ID alongside stale enrichment if re-matching fails.
                val audit = MedicineEnricher.enrich(
                        medicines = corrected.medicines,
                        index = scanRepository.medexIndex(),
                        regulatory = app.graph.regulatoryRepository.data(),
                        ownCompany = MedicineMatcher.resolveOwnCompany(profile?.company).name,
                        preferredIds = cards.map { it.medexProductId },
                    )
                state = state.copy(enriched = audit)
                // Use the oriented bitmap seen by the officer, including gallery EXIF rotation.
                // Do not silently save a scan whose image could not be hashed.
                val hash = withContext(Dispatchers.Default) {
                    orientedBitmap?.let { PHash.compute(it) }.orEmpty()
                }
                check(hash.isNotBlank()) { "Could not hash the prescription image. Return to the photo and try again." }
                val repId = profile?.employeeId?.takeIf { it.isNotBlank() } ?: DEFAULT_MR_ID
                val savedPrescriptionId = scanRepository.saveVerified(
                    prescription = PrescriptionEntity(
                        rxNo = "", // assigned from the auto-incremented ID in the save transaction
                        imagePath = imageFile?.absolutePath.orEmpty(),
                        imageHash = hash,
                        prescriptionDate = doctor.prescriptionDate.trim().takeIf { it.isNotEmpty() },
                        doctorName = doctor.name,
                        doctorBmdcNo = doctor.bmdcNo,
                        doctorSpecialty = doctor.specialty,
                        chamber = doctor.hospitalChamber,
                        district = geo.district.ifBlank { doctor.district },
                        upazila = geo.upazila.ifBlank { doctor.upazila },
                        territory = geo.territory.ifBlank { doctor.territory },
                        prescriptionSource = doctor.source.label,
                        // saveVerified re-derives these two from its own arguments;
                        // passing the real values keeps the entity self-consistent.
                        totalMedicines = corrected.medicines.size,
                        mrId = repId,
                        duplicateOf = null,
                        geoDistrict = geo.pinnedDistrict,
                        territoryVerdict = if (geo.offTerritory) "OFF_TERRITORY" else if (geo.verdictReason == "Within assigned territory") "IN_TERRITORY" else "UNKNOWN",
                        offTerritory = geo.offTerritory,
                        territoryNote = geo.verdictReason.takeIf { it.isNotBlank() },
                        lat = geo.lat,
                        lng = geo.lng,
                        createdAt = System.currentTimeMillis(),
                    ),
                    result = corrected,
                    mrId = repId,
                    ownCompany = MedicineMatcher.resolveOwnCompany(profile?.company).name,
                    expectedUid = currentUid,
                    enriched = audit,
                    expectedDuplicateId = reviewedDuplicateId,
                )
                // Keep the queue until the verified transaction succeeds. If removal
                // fails, retain the row rather than misreporting the committed save.
                val queuedId = state.queuedId
                val removedQueue = if (queuedId == null) true else if (FirebaseAuth.getInstance().currentUser?.uid == currentUid) {
                    try { scanRepository.removeQueued(currentUid, queuedId); true }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { false }
                } else false
                val rxNo = "RX-$savedPrescriptionId"
                duplicateOfRxIds = reviewedDuplicateRxNo?.let { listOf(it) }.orEmpty()
                state = state.copy(
                    phase = ScanPhase.Saved,
                    queuedId = if (removedQueue) null else queuedId,
                    parked = !removedQueue,
                    savedPrescriptionId = savedPrescriptionId,
                    receipt = SavedReceipt(
                        rxNumber = rxNo,
                        medicineCount = corrected.medicines.size,
                        territory = geo.territory.ifBlank { doctor.territory },
                        repCode = repId,
                    ),
                )
            }.onFailure { e ->
                // Deliberately NOT ScanPhase.Failed. That screen has no way back, and
                // the officer's whole verified prescription is still on this panel -
                // a failed insert should be retryable, not a dead end that discards it.
                state = state.copy(
                    error = e.message ?: "Could not save the prescription",
                )
                duplicateReviewRevision++
            }
            saving = false
        }
    }

    /** Resets to the empty state so the rep can capture the next prescription. */
    fun clearDuplicateAlert() { duplicateOfRxIds = emptyList() }

    fun scanAnother() { clear() }

    /** Prefer the server-verified membership snapshot for attribution, not editable profile defaults. */
    private fun assignedTerritory(): String {
        val member = MpoSyncRecovery.resolveMpoMembership(
            activeUid = currentUid,
            session = deviceState.memberSession.value,
            cachedSnapshot = TrustedMembership.cachedSnapshot(getApplication(), currentUid),
            teamCacheRows = cachedTeamRows,
        )
        return member?.territory?.takeIf { it.isNotBlank() } ?: officerProfile?.territory.orEmpty()
    }

    /** Automatic detection prefers photo metadata; manual refresh always requests a fresh fix. */
    fun autoGps(file: File? = state.imageFile) = requestGps(file, force = false)
    fun pinGps() = requestGps(state.imageFile, force = true)

    private fun requestGps(file: File?, force: Boolean) {
        geoJob?.cancel()
        val revisionAtStart = manualGeoRevision
        geoJob = viewModelScope.launch {
            val fix = if (force) locationRepository.currentFix()
                else file?.let { locationRepository.exifFix(it) }
                    ?: locationRepository.lastKnownFix() ?: locationRepository.currentFix()
            if (FirebaseAuth.getInstance().currentUser?.uid != currentUid || state.imageFile != file) return@launch
            android.util.Log.d("MedLenXGeo", "capture source=${fix?.source ?: "none"} coordinatesPresent=${fix != null}")
            if (fix == null) {
                if (force) state = state.copy(geo = state.geo.copy(resolutionWarning = "Fresh location unavailable — check permission and GPS, then try again"))
                return@launch
            }
            val resolved = locationRepository.resolveAddressFromGps(fix, networkObserver.isConnected(), assignedTerritory())
            if (FirebaseAuth.getInstance().currentUser?.uid != currentUid || state.imageFile != file) return@launch
            val geo = state.geo
            val forceAllowed = force && manualGeoRevision == revisionAtStart
            fun choose(name: String, old: String, candidate: String): String = when {
                forceAllowed -> candidate
                name in manuallyEditedGeo -> old
                else -> candidate
            }
            val district = choose("district", geo.district, resolved.district)
            // Never fill dependent fields from a different district than the user's selection.
            val compatible = district.isNotBlank() && district == resolved.district
            val upazila = choose("upazila", geo.upazila, if (compatible) resolved.upazila else "")
            val territory = choose("territory", geo.territory, if (compatible) resolved.territory else "")
            if (forceAllowed) manuallyEditedGeo.clear()
            geoRevision++
            state = state.copy(geo = geo.copy(lat = fix.lat, lng = fix.lng, pinSource = fix.source,
                district = district, upazila = upazila, territory = territory, resolutionWarning =
                    if (resolved.district.isNotBlank() && !compatible) "GPS district differs from the manually selected district; verify location." else resolved.warning))
            reverify(fix)
        }
    }

    /** Re-geofences after the officer edits the location fields. */
    fun onGeoChange(upazila: String? = null, district: String? = null, territory: String? = null) {
        val geo = state.geo
        val districtChanged = district != null && district != geo.district
        if (districtChanged) manuallyEditedGeo.addAll(listOf("district", "upazila", "territory"))
        if (upazila != null && upazila != geo.upazila) manuallyEditedGeo.add("upazila")
        if (territory != null && territory != geo.territory) manuallyEditedGeo.add("territory")
        val next = geo.copy(
            district = district ?: geo.district,
            upazila = if (districtChanged) "" else upazila ?: geo.upazila,
            territory = if (districtChanged) "" else territory ?: geo.territory,
        )
        if (next == geo) return
        manualGeoRevision++
        geoRevision++
        state = state.copy(geo = next)
        viewModelScope.launch { reverify(null) }
    }

    private suspend fun reverify(fix: GpsFix?) {
        val geo = state.geo
        val revision = geoRevision
        if (geo.lat == null && geo.district.isBlank() && geo.territory.isBlank()) return
        val verdict = locationRepository.verdict(
            officerTerritory = assignedTerritory(),
            scanTerritory = geo.territory,
            scanDistrict = geo.district,
            fix = fix ?: geo.lat?.let { lat -> geo.lng?.let { GpsFix(lat, it, geo.pinSource ?: GpsSource.Device) } },
        )
        if (revision != geoRevision || FirebaseAuth.getInstance().currentUser?.uid != currentUid) return
        val verdictLabel = if (verdict.offTerritory) "OFF_TERRITORY" else if (verdict.reason == "Within assigned territory") "IN_TERRITORY" else "UNKNOWN"
        android.util.Log.d("MedLenXGeo", "resolvedDistrict=${verdict.gpsDistrict.ifBlank { "unknown" }} verdict=$verdictLabel coordinatesPresent=${geo.lat != null && geo.lng != null}")
        state = state.copy(geo = state.geo.copy(offTerritory = verdict.offTerritory,
            verdictReason = verdict.reason, pinnedDistrict = verdict.gpsDistrict))
    }

    override fun onCleared() {
        geoJob?.cancel()
        targetPrefs.unregisterOnSharedPreferenceChangeListener(targetListener)
        super.onCleared()
    }

    fun clear() {
        geoJob?.cancel()
        geoRevision++
        manualGeoRevision++
        manuallyEditedGeo.clear()
        scanJob?.cancel()
        scanJob = null
        substitutionJobs.values.forEach { it.cancel() }
        substitutionJobs.clear()
        val wasReviewingQueue = state.queuedId != null
        state = ScanUiState()
        duplicateOfRxIds = emptyList()
        // Nothing re-emits on `snapshotFlow { online }` unless the network actually
        // changes, so finishing a scan is the other moment to offer up the next
        // parked capture. One at a time: it still has to pass verification.
        if (!wasReviewingQueue) syncQueuedScans()
    }

}

/** `save_prescription`'s own default when no officer profile has been saved. */
private const val DEFAULT_MR_ID = "MR001"

/**
 * Supplies the Application to [ScanViewModel]. Manual rather than Hilt for the same
 * reason as AppGraph — see data/config/AppGraph.kt.
 */
class ScanViewModelFactory(
    private val application: Application,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(ScanViewModel::class.java)) {
            return ScanViewModel(application) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}

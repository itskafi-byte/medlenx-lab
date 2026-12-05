package com.medlenx.lab.ui.screens.team

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.medlenx.lab.MedLenXApp
import com.google.firebase.auth.FirebaseAuth
import com.medlenx.lab.data.local.DoctorTargetRow
import com.medlenx.lab.data.local.DoctorTierRow
import com.medlenx.lab.data.local.DoctorVisitRow
import com.medlenx.lab.data.local.OffTerritoryRow
import com.medlenx.lab.data.local.OfficerProfileEntity
import com.medlenx.lab.data.local.StewardshipRow
import com.medlenx.lab.data.repo.BrandTarget
import com.medlenx.lab.data.repo.Centroid
import com.medlenx.lab.data.repo.GeoRegion
import com.medlenx.lab.data.repo.RsmTrends
import com.medlenx.lab.data.repo.ScanPoint
import com.medlenx.lab.data.repo.TargetProgress
import com.medlenx.lab.data.repo.TeamMetrics
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import com.medlenx.lab.data.sync.TeamFeedRepository
import com.medlenx.lab.data.sync.TeamFeedState
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException

/**
 * Backs the Territory Manager / RSM command screen.
 *
 * Everything here is an aggregate over *this device's* audits. The web app runs
 * the same queries server-side across a 50+ MPO team; a standalone build can only
 * see the scans it took itself, so the hero reports one officer rather than a
 * team roster. The numbers are real, just narrower.
 */
class TeamViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as MedLenXApp
    private val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    private val prescriptionDao = app.graph.database.prescriptionDao()
    val teamFeed = TeamFeedRepository.observe(application, currentUid)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TeamFeedState())

    /** `get_doctor_tiers(days=30)`. */
    private val days = 30
    private val windowMillis = days * 24L * 60 * 60 * 1000

    var officerProfile by mutableStateOf<OfficerProfileEntity?>(null)
        private set

    /**
     * The company the tiering SQL actually matched on, captured at query time.
     *
     * Exposing `officerProfile?.company` instead would let the header disagree
     * with the rows below it while a profile change is in flight.
     */
    var ownCompanyUsed by mutableStateOf("")
        private set

    /** Raw DAO rows; the tier filter is applied on top without re-querying. */
    private var tierRows by mutableStateOf<List<DoctorTierRow>>(emptyList())
    private var stewardshipRows by mutableStateOf<List<StewardshipRow>>(emptyList())

    /** Guards against re-running the aggregates when the company is unchanged. */
    private var lastOwnCompany: String? = null
    private var haveLoadedOnce = false

    var tierFilter by mutableStateOf("")
        private set

    var loaded by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /**
     * `get_doctor_tiers`. Own-brand matching uses the first token of the officer's
     * company, so `LIKE '%token%'` has to be built here rather than in the query.
     */
    val tiering get() = TeamMetrics.doctorTiers(
        rows = tierRows,
        ownCompany = ownCompanyUsed,
        days = days,
        tier = tierFilter,
    )

    /** `get_stewardship_summary`. */
    val stewardship get() = TeamMetrics.stewardshipSummary(
        rows = stewardshipRows,
        days = days,
        limit = 100,
    )

    /** `get_scan_points`, after the district-centroid fallback has been applied. */
    var scanPoints by mutableStateOf<List<ScanPoint>>(emptyList())
        private set

    /** `get_rsm_trends` for this officer. */
    var trends by mutableStateOf<RsmTrends?>(null)
        private set

    /** `get_target_progress` for the current calendar month. */
    var targetProgress by mutableStateOf<TargetProgress?>(null)
        private set

    /** `get_geo_heatmap` — the SoV map's regions. */
    var geoRegions by mutableStateOf<List<GeoRegion>>(emptyList())
        private set

    /** `find_off_territory_audits`. */
    var offTerritory by mutableStateOf<List<OffTerritoryRow>>(emptyList())
        private set

    var doctorTargets by mutableStateOf<List<DoctorTargetRow>>(emptyList())
        private set
    var visitLog by mutableStateOf<List<DoctorVisitRow>>(emptyList())
        private set

    /** TeamMap's SoV / density-cluster toggle. */
    var mapMode by mutableStateOf(MapMode.SOV)
        private set

    fun updateMapMode(mode: MapMode) {
        mapMode = mode
    }

    /** Removes an RSM doctor detailing target and reloads the tracker. */
    fun removeDoctorTarget(targetId: Long) {
        viewModelScope.launch {
            runCatching { app.graph.profileDao.deleteDoctorTarget(currentUid, targetId) }
                .onFailure { error = it.message ?: "Could not remove the target" }
            load()
        }
    }

    fun updateTierFilter(tier: String) {
        tierFilter = tier
    }

    private var loadJob: Job? = null

    fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            error = null
            runCatching {
                val since = System.currentTimeMillis() - windowMillis
                // Read the profile here rather than from `officerProfile`: the
                // Flow collection below has not necessarily emitted yet when
                // `init` kicks off the first load, and reading the stale field
                // would silently tier every brand against the Python default
                // company instead of the officer's own.
                val rawCompany = app.graph.profileDao.current(currentUid)?.company
                val resolvedOwn = com.medlenx.lab.data.repo.MedicineMatcher.resolveOwnCompany(rawCompany)
                val ownCompany = if (resolvedOwn.confirmed) {
                    app.graph.database.manufacturerAliasDao().canonicalFor(resolvedOwn.name) ?: resolvedOwn.name
                } else ""
                ownCompanyUsed = ownCompany
                // A blank or wildcard-only company must never become LIKE '%%'.
                val ownToken = ownCompany.split(" ").first()
                    .replace("%", "")
                    .replace("_", "")
                    .trim { !it.isLetterOrDigit() }
                tierRows = prescriptionDao.doctorTierRows(currentUid,
                    since = since,
                    ownLike = if (ownToken.isBlank()) "" else "%$ownToken%",
                    minRx = 1,
                    limit = 200,
                )
                stewardshipRows = prescriptionDao.stewardshipRows(currentUid, since = since)

                val centroids = app.graph.locationRepository.geo().districts
                    .mapValues { Centroid(it.value.lat, it.value.lng) }
                // Same `%token%` own-brand matcher the tiering query above uses.
                val ownLike = if (ownToken.isBlank()) "" else "%$ownToken%"
                geoRegions = TeamMetrics.geoHeatmap(
                    rows = prescriptionDao.geoRegionRows(currentUid, since = since, ownLike = ownLike),
                    centroids = centroids,
                )
                scanPoints = TeamMetrics.scanPoints(
                    rows = prescriptionDao.scanPointRows(currentUid, since = since, limit = 2000),
                    centroids = centroids,
                )
                trends = TeamMetrics.rsmTrends(
                    rows = prescriptionDao.trendRows(currentUid, since = since),
                    ownCompany = ownCompany,
                    days = days,
                    baseMillis = since,
                )
                offTerritory = prescriptionDao.offTerritoryRows(currentUid, since = since, limit = 50)

                // `get_target_progress` measures the calendar month, not a rolling
                // 30 days, so it gets its own boundary.
                val monthDate = LocalDate.now().withDayOfMonth(1)
                val monthStart = monthDate.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                val nextMonth = monthDate.plusMonths(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                // Locale.US: this string is printed ("Remaining 40 · 2026-09"), and the
                // formatter's DecimalStyle would otherwise take Bengali digits from the
                // default locale.
                val month = monthDate
                    .format(DateTimeFormatter.ofPattern("yyyy-MM", Locale.US))
                targetProgress = TeamMetrics.targetProgress(
                    targets = app.graph.profileDao.observeTargets(currentUid).first()
                        .map { BrandTarget(it.brand, it.target) },
                    captured = prescriptionDao.observeBrandCapturedRows(currentUid, since = monthStart, until = nextMonth).first(),
                    month = month,
                )
                doctorTargets = app.graph.profileDao.doctorTargetRows(currentUid)
                visitLog = app.graph.profileDao.recentVisits(currentUid, limit = 20)
            }.onFailure { e ->
                if (e is CancellationException) throw e
                error = e.message ?: "Could not load team aggregates"
            }
            loaded = true
        }
    }

    init {
        viewModelScope.launch {
            app.graph.profileDao.observe(currentUid).collect { profile ->
                officerProfile = profile
                // The own-brand token feeds the tiering SQL, so changing the
                // company on the Settings screen has to re-run the aggregates.
                // `haveLoadedOnce` matters: on a fresh install the first emission
                // is null, and null != null would skip the load entirely.
                if (!haveLoadedOnce || profile?.company != lastOwnCompany) {
                    haveLoadedOnce = true
                    lastOwnCompany = profile?.company
                    load()
                }
            }
        }
    }
}

class TeamViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        TeamViewModel(application) as T
}

/** TeamMap's two clustering modes, matching the web app's segmented control. */
enum class MapMode(val label: String) {
    SOV("SoV"),
    DENSITY("Density clusters"),
}

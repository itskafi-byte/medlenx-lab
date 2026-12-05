package com.medlenx.lab.ui.screens.analytics

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.medlenx.lab.data.repo.MedicineMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import com.medlenx.lab.MedLenXApp
import com.google.firebase.auth.FirebaseAuth
import com.medlenx.lab.data.export.ExportDocuments
import com.medlenx.lab.data.local.FilterOptions
import com.medlenx.lab.data.local.FilterState
import com.medlenx.lab.data.local.AuditFeedEvent
import com.medlenx.lab.data.local.DoctorBrandCount
import com.medlenx.lab.data.local.PrescriptionEntity
import com.medlenx.lab.data.repo.AnalyticsMetrics
import com.medlenx.lab.data.repo.CompanySlice
import com.medlenx.lab.data.repo.DashboardKpis
import com.medlenx.lab.data.repo.DoctorLeader
import com.medlenx.lab.data.repo.DoctorIntelligence
import com.medlenx.lab.data.repo.DoctorGrouping
import com.medlenx.lab.data.repo.CompanyAliases
import com.medlenx.lab.data.local.DoctorPrescriptionCompanyCount
import com.medlenx.lab.data.repo.Intelligence
import com.medlenx.lab.data.repo.MedexIndex
import com.medlenx.lab.data.repo.MostPrescribed
import com.medlenx.lab.data.repo.RxAudit
import com.medlenx.lab.ui.screens.rx.classBreakdownOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

/**
 * Backs the Analytics dashboard.
 *
 * Until now this screen rendered the Figma export's hardcoded arrays
 * (`AnalyticsData.kt`); it now reads the on-device aggregates ported from
 * `get_dashboard_kpis`, `get_most_prescribed_medicines`, `get_company_share`
 * and `get_top_doctor_prescribers`.
 *
 * Every aggregate runs through [FilterState] — the global filter bar's district /
 * territory / specialty / MR / source dimensions and its day window, matching the
 * web's `filterQuery()` and `_filter_sql` (`database.py:1408`). A null dimension
 * contributes no clause; the day window sets the `since` bound, and the
 * comparison period is the equally long window immediately before it
 * (`prevStart = since - span`, :334).
 */
class AnalyticsViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as MedLenXApp
    private val prescriptionDao = app.graph.database.prescriptionDao()
    private val currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    fun exportUid(): String = currentUid
    /** Manager workspace is distinct from personal analytics and requires a verified session. */
    fun verifiedTeamCompany(): String? = app.graph.deviceState.memberSession.value?.takeIf {
        it.uid == currentUid && it.active && it.role == com.medlenx.lab.data.model.UserRole.AM_ASM &&
            FirebaseAuth.getInstance().currentUser?.uid == currentUid
    }?.companyId
    fun scopedTeamAudits(company: String, mpo: String?) = prescriptionDao.observeScopedTeamAudits(currentUid, company, mpo)

    /** The global filter bar's dimensions. Null dimensions contribute no clause. */
    var filters by mutableStateOf(FilterState.None)
        private set

    var filterOptions by mutableStateOf(FilterOptions(emptyList(), emptyList(), emptyList(), emptyList()))
        private set

    /** Widget C page size, matching `get_top_doctor_prescribers(limit=10)`. */
    private val pageSize = 10

    var kpis by mutableStateOf<DashboardKpis?>(null)
        private set
    var mostPrescribed by mutableStateOf<List<MostPrescribed>>(emptyList())
        private set
    var companyShare by mutableStateOf<List<CompanySlice>>(emptyList())
        private set

    /** Widget D — generic vs brand matrix by specialty. */
    var specialtyComparison by mutableStateOf<List<SpecialtyComparison>>(emptyList())
        private set
    var specialtyCompanyConfigured by mutableStateOf(false)
        private set
    var currentCompanyName by mutableStateOf("")
        private set
    var leaderSearch by mutableStateOf("")
        private set
    var leaderSpecialty by mutableStateOf("")
        private set
    var leaderSort by mutableStateOf(LeaderSort.DEFEND)
        private set
    var expandedLeader by mutableStateOf<DoctorLeaderRow?>(null)
        private set
    var leaderMedicines by mutableStateOf<List<DoctorBrandCount>>(emptyList())
        private set
    var leaderMedicinesLoading by mutableStateOf(false)
        private set
    var leaderMedicinesError by mutableStateOf<String?>(null)
        private set
    private var leaderDetailJob: Job? = null
    private fun resetLeader() {
        leaderDetailJob?.cancel()
        expandedLeader = null
        leaderMedicines = emptyList()
        leaderMedicinesError = null
        leaderMedicinesLoading = false
        leaderOffset = 0
        loadLeaderPage()
    }
    fun updateLeaderSearch(value: String) { leaderSearch = value; resetLeader() }
    fun updateLeaderSpecialty(value: String) { leaderSpecialty = value; resetLeader() }
    fun updateLeaderSort(value: LeaderSort) { if (leaderSort != value) { leaderSort = value; resetLeader() } }
    fun toggleLeader(row: DoctorLeaderRow) {
        if (expandedLeader?.groupKey == row.groupKey && expandedLeader != null) {
            leaderDetailJob?.cancel(); expandedLeader = null; leaderMedicinesLoading = false; return
        }
        leaderDetailJob?.cancel()
        expandedLeader = row
        leaderMedicines = emptyList()
        leaderMedicinesError = null
        leaderMedicinesLoading = true
        val f = filters
        val period = leaderPeriod
        leaderDetailJob = viewModelScope.launch {
            try {
                val aliases = app.graph.database.manufacturerAliasDao().allAliases().associate { it.aliasString.trim().lowercase(java.util.Locale.ROOT) to it.canonicalCompanyId }
                val events = prescriptionDao.doctorLeaderEvents(currentUid, period.startMillis(),
                    f.district, f.territory, f.specialty, f.mrId, f.source)
                    .filter { DoctorGrouping.matches(it.prescription.doctorName, row.groupKey) }
                leaderMedicines = events.flatMap { it.medicines }.groupBy {
                    (it.brandName.trim().ifBlank { "Unidentified medicine" } to CompanyAliases.canonical(it.companyName, aliases))
                }.map { (key, meds) -> DoctorBrandCount(key.first, key.second, meds.size) }
                    .sortedWith(compareByDescending<DoctorBrandCount> { it.count }.thenBy { it.brand.lowercase() }.thenBy { it.company.lowercase() })
                leaderMedicinesLoading = false
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { leaderMedicinesError = e.message ?: "Could not load medicines"; leaderMedicinesLoading = false }
        }
    }

    var leaderPeriod by mutableStateOf(LeaderPeriod.THIS_MONTH)
        private set
    private var leaderJob: Job? = null
    fun updateLeaderPeriod(period: LeaderPeriod) {
        if (period == leaderPeriod) return
        leaderPeriod = period
        resetLeader()
    }
    var leaders by mutableStateOf<List<DoctorLeader>>(emptyList())
        private set

    /** Total matching doctors, so the pagination caption is real rather than "1–3 of 42". */
    var leaderLoading by mutableStateOf(false)
        private set
    var leaderError by mutableStateOf<String?>(null)
        private set
    var leaderTotal by mutableIntStateOf(0)
        private set
    var leaderOffset by mutableIntStateOf(0)
        private set

    var livePage by mutableStateOf<List<AuditFeedEvent>>(emptyList())
        private set
    private val livePageSize = 25
    var liveOffset by mutableIntStateOf(0)
        private set
    var liveTotal by mutableIntStateOf(0)
        private set
    val livePageLabel: String
        get() = if (liveTotal == 0) "No saved scans yet"
        else "${liveOffset + 1}–${minOf(liveOffset + livePageSize, liveTotal)} of $liveTotal scans"

    var selectedDoctor by mutableStateOf<DoctorLeaderRow?>(null)
        private set
    fun selectDoctor(row: DoctorLeaderRow?) {
        selectedDoctor = row
        chamberFilter = ChamberFilter.ALL
        liveOffset = 0
    }

    var chamberFilter by mutableStateOf(ChamberFilter.ALL)
        private set
    fun updateChamberFilter(filter: ChamberFilter) {
        chamberFilter = filter
        liveOffset = 0
    }
    val canLivePrev: Boolean get() = liveOffset > 0
    val canLiveNext: Boolean get() = liveOffset + livePageSize < liveTotal
    fun pageLiveScans(forward: Boolean) {
        val next = if (forward) liveOffset + livePageSize else liveOffset - livePageSize
        if (next >= 0 && next < liveTotal) liveOffset = next
    }
    var recentPrescriptions by mutableStateOf<List<PrescriptionEntity>>(emptyList())
        private set

    /**
     * The Prescription Audit Summary for a tapped Recent Prescriptions row, or null
     * when the drawer is closed.
     *
     * The web build renders the row with a "tap for item breakdown" caption but never
     * passes its own `onSelect` prop, so the tap is inert there; the drawer it would
     * have opened is the one this loads. One pass assembles the whole payload the way
     * `GET /api/prescriptions/{id}` does (`main.py:928`), because the drawer's pill
     * counts, its clinical strip and its footer share all have to describe the same
     * list of items.
     */
    var breakdown by mutableStateOf<RxAuditDrawer?>(null)
        private set

    /** True while the drawer's payload is loading, so the sheet can show its spinner. */
    var breakdownLoading by mutableStateOf(false)
        private set

    /**
     * Why the drawer has nothing to show, or null when it does.
     *
     * Kept separate from [error] because the drawer renders it *inside itself*: the
     * sheet is already open by the time the load can fail, so pushing the message into
     * the screen's error line would leave the user looking at a closed drawer and no
     * explanation. The web does the same thing with a toast before closing
     * (`index.html:2784`).
     */
    var breakdownError by mutableStateOf<String?>(null)
        private set

    /** The in-flight audit load, so a second tap cannot leave two loads racing. */
    private var auditLoadJob: Job? = null

    fun showBreakdown(row: RecentRxRow) {
        // Tapping the same row twice, or two rows in quick succession, used to start a
        // second load that raced the first: whichever finished last set `breakdown`, so
        // the drawer could settle on the prescription the user tapped first. The older
        // load is cancelled instead.
        auditLoadJob?.cancel()
        breakdownLoading = true
        breakdownError = null
        auditLoadJob = viewModelScope.launch {
            try {
                // Off the main thread. `loadDrawer` resolves a generic substitution for
                // every item, and each one searches the 25K-row catalogue and the DGDA
                // gazette; on `Dispatchers.Main` a 14-item prescription blocked the UI
                // long enough to look like a hang.
                val loaded = withContext(Dispatchers.Default) { loadDrawer(row.id) }
                breakdown = loaded
                if (loaded == null) {
                    breakdownError = "Could not load the audit summary for ${row.doctor}'s " +
                        "prescription. The items may not have been stored."
                }
            } catch (cancelled: CancellationException) {
                // The drawer was dismissed, or another row was opened: this load's result
                // is no longer wanted. Rethrown rather than swallowed, so the scope sees
                // the cancellation - `runCatching` here would have caught it as a failure
                // and gone on to publish a stale `breakdown`.
                throw cancelled
            } catch (failure: Throwable) {
                breakdown = null
                breakdownError = failure.message
                    ?: "Could not load the audit summary for ${row.doctor}'s prescription."
            } finally {
                // Only if this is still the current load: a cancelled job must not clear
                // the flag the load that replaced it has just set, and a failed one must
                // never leave the drawer spinning on "Loading audit breakdown...".
                if (auditLoadJob === currentCoroutineContext()[Job]) breakdownLoading = false
            }
        }
    }

    fun markBreakdownApproved(id: Long) {
        breakdown = breakdown?.let { current ->
            if (current.prescription.id == id) current.copy(prescription = current.prescription.copy(duplicateApproved = true)) else current
        }
    }

    fun dismissBreakdown() {
        auditLoadJob?.cancel()
        auditLoadJob = null
        breakdown = null
        breakdownLoading = false
        breakdownError = null
    }

    /**
     * [block]'s result, or null if it failed - but a cancellation is rethrown.
     *
     * `runCatching` catches `Throwable`, which includes `CancellationException`, and a
     * swallowed cancellation is not a failure: the coroutine keeps running, reports
     * success to its parent, and its caller carries on as if the work had finished.
     * Every failure-swallowing call in [loadDrawer] went through `runCatching`.
     */
    private suspend fun <T> failureAsNull(block: suspend () -> T): T? =
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            null
        }

    /**
     * Assembles the drawer payload.
     *
     * Every field the drawer shows either comes from storage or is derived here, never
     * from the UI: [RxAudit.lineOf] normalises the confidence and folds `type`/`form`,
     * and the portfolio matches are computed now for rows saved before substitutions
     * existed - which is exactly what the web does when `sub` is missing from
     * `medicines_json` (`main.py:969`).
     *
     * The own-company test is the loose matcher, not the entity's stored `isOwn`: the
     * web recomputes `is_own` from the saved company (`main.py:947`) so that the row
     * badge and the footer share below it can never disagree.
     */
    private suspend fun loadDrawer(prescriptionId: Long): RxAuditDrawer? {
        val prescription = prescriptionDao.byId(currentUid, prescriptionId) ?: return null
        val rows = failureAsNull { prescriptionDao.medicinesFor(currentUid, prescriptionId) }
            .orEmpty()
        // No assumed company: a missing profile must not produce portfolio matches.
        val own = MedicineMatcher.resolveOwnCompany(app.graph.profileDao.current(currentUid)?.company)
        val ownCompany = app.graph.database.manufacturerAliasDao().canonicalFor(own.name) ?: own.name
        val lines = rows.map { RxAudit.lineOf(it) }

        // Only fetched when there is something to pitch; a drawer opened on an
        // empty prescription should not pay for the 25K-row catalogue.
        val portfolios = if (ownCompany.isBlank()) {
            List(lines.size) { null }
        } else {
            val index = failureAsNull { app.graph.scanRepository.medexIndex() }
            val regulatory = app.graph.regulatoryRepository.data()
            lines.mapIndexed { i, line ->
                val company = line.company.orEmpty()
                if (line.generic.isBlank() || RxAudit.sameCompanyLoose(company, ownCompany)) {
                    null
                } else {
                    failureAsNull {
                        Intelligence.genericSubstitution(
                            data = regulatory,
                            detectedBrand = line.brand,
                            detectedCompany = company,
                            detectedGeneric = line.generic,
                            detectedStrength = line.strength,
                            detectedType = line.type,
                            detectedImageUrl = rows.getOrNull(i)?.imageUrl,
                            ownCompany = ownCompany,
                            // The index itself, not its flat row list: `MedexIndex`
                            // carries the company keys and the normalised generic blobs
                            // pre-computed, which is what makes this loop affordable.
                            medex = index ?: MedexIndex(),
                        )
                    }
                }
            }
        }

        return RxAuditDrawer(
            prescription = prescription,
            lines = lines,
            portfolios = portfolios,
            ownCompany = ownCompany,
            ownCompanyConfirmed = own.confirmed,
            marketShare = RxAudit.buildMarketShare(lines, ownCompany),
            // The web groups on `therapeutic_class`, which the saved row carries from
            // the scan-time enrichment; a blank one folds into "Other" exactly as the
            // web's classBreakdown does.
            slices = classBreakdownOf(rows.map { it.therapeuticClass }),
            duplicateOf = prescription.duplicateOf?.let { original ->
                failureAsNull { prescriptionDao.byId(currentUid, original) }
            },
        )
    }

    private var loadJob: Job? = null
    var loaded by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    val leaderPageLabel: String
        get() {
            if (leaderTotal == 0) return "No doctors yet"
            val from = leaderOffset + 1
            val to = minOf(leaderOffset + pageSize, leaderTotal)
            return "$from–$to of $leaderTotal"
        }

    val canPagePrev: Boolean get() = leaderOffset > 0
    val canPageNext: Boolean get() = leaderOffset + pageSize < leaderTotal

    fun pageLeaders(forward: Boolean) {
        val next = if (forward) leaderOffset + pageSize else leaderOffset - pageSize
        if (next < 0 || next >= leaderTotal) return
        leaderDetailJob?.cancel()
        expandedLeader = null
        leaderOffset = next
        loadLeaderPage()
    }

    fun updateFilters(next: FilterState) {
        filters = next
        leaderOffset = 0
        leaderJob?.cancel()
        leaderDetailJob?.cancel()
        expandedLeader = null
        load()
    }

    fun clearFilters() = updateFilters(FilterState.None)

    /**
     * The window the current `days` filter selects, in millis.
     *
     * Shared with [load] so the drill-down and the dashboard cannot drift onto
     * different windows: a null `days` is "all time", which the Python gets by
     * emitting no clause, and which here means a span reaching back to the epoch.
     */
    private fun filterSpan(): Long =
        (filters.days?.let { it * 24L * 60 * 60 * 1000 } ?: System.currentTimeMillis())

    /**
     * The CSV payload for the dashboard's Export button — the web's
     * `/api/export/recent-medicines.csv`.
     *
     * Suspends and runs the row-building on [Dispatchers.Default]: the query
     * itself hops off the main thread inside Room, but assembling up to
     * [EXPORT_LIMIT] rows into one string would otherwise land back on it.
     */
    suspend fun buildExportCsv(): String = withContext(Dispatchers.Default) {
        val f = filters
        ExportDocuments.recentMedicinesCsv(
            prescriptionDao.recentMedicineExportRows(currentUid,
                since = System.currentTimeMillis() - filterSpan(),
                limit = EXPORT_LIMIT,
                district = f.district,
                territory = f.territory,
                specialty = f.specialty,
                mrId = f.mrId,
                source = f.source,
            ),
        )
    }

    /** The open drill-down, or null when the modal is closed. */
    var drilldown by mutableStateOf<Drilldown?>(null)
        private set

    var drilldownLoading by mutableStateOf(false)
        private set

    fun closeDrilldown() {
        drillJob?.cancel()
        drillJob = null
        drilldownLoading = false
        drilldown = null
    }

    /**
     * A donut slice (or its legend row) was tapped.
     *
     * Runs on its own job rather than inside [load] so opening a drill-down
     * cannot interleave with a dashboard refresh, and so a slow drill-down is
     * cancelled by closing the modal instead of landing into a closed one.
     */
    fun openCompanyDrilldown(company: String) {
        if (company.isBlank()) return
        openDrilldown { f, since ->
            val generics = prescriptionDao.companyGenerics(currentUid,
                company, since, COMPANY_DRILL_LIMIT,
                f.district, f.territory, f.specialty, f.mrId, f.source,
            )
            Drilldown.Company(
                company = company,
                // Both totals, so the dialog can show the true count and still
                // explain where the web's smaller figure comes from.
                totalItems = prescriptionDao.companyItemCount(currentUid,
                    company, since, f.district, f.territory, f.specialty, f.mrId, f.source,
                ),
                identifiedTotal = prescriptionDao.companyShareRows(currentUid, since, f.district, f.territory, f.specialty, f.mrId, f.source).sumOf { it.count },
                topGenericItems = generics.sumOf { it.count },
                generics = generics,
                brands = prescriptionDao.companyBrands(currentUid,
                    company, since, COMPANY_DRILL_LIMIT,
                    f.district, f.territory, f.specialty, f.mrId, f.source,
                ),
                doctors = prescriptionDao.companyDoctors(currentUid,
                    company, since, COMPANY_DRILL_LIMIT,
                    f.district, f.territory, f.specialty, f.mrId, f.source,
                ),
            )
        }
    }

    /**
     * The donut's "Others" slice was tapped.
     *
     * Nothing is queried: the bucket's members are already on the slice, put
     * there by `AnalyticsMetrics.companyShare` when it collapsed them. Opening it
     * is presentation, not retrieval, so it does not go through [openDrilldown]
     * and cannot fail.
     */
    fun openOthersDrilldown(members: List<String>) {
        drillJob?.cancel()
        drillJob = null
        drilldownLoading = false
        drilldown = Drilldown.Bucket(label = "Others", members = members)
    }

    /** A bar in chart A was tapped. */
    fun openBrandDrilldown(brand: String) {
        if (brand.isBlank()) return
        openDrilldown { f, since ->
            Drilldown.Brand(
                brand = brand,
                identifiedCount = prescriptionDao.brandIdentifiedCount(currentUid, brand, since, f.district, f.territory, f.specialty, f.mrId, f.source),
                identifiedTotal = prescriptionDao.itemCountSince(currentUid, since, f.district, f.territory, f.specialty, f.mrId, f.source),
                doctors = prescriptionDao.brandDoctors(currentUid,
                    brand, since, BRAND_DOCTOR_LIMIT,
                    f.district, f.territory, f.specialty, f.mrId, f.source,
                ),
            )
        }
    }

    private var drillJob: kotlinx.coroutines.Job? = null

    /**
     * `filters` is read inside the coroutine rather than passed in, so the modal
     * always reflects the filter bar as it stands when it is opened.
     */
    private inline fun openDrilldown(
        crossinline fetch: suspend (FilterState, Long) -> Drilldown,
    ) {
        drillJob?.cancel()
        drilldown = null
        drilldownLoading = true
        drillJob = viewModelScope.launch {
            val result = runCatching { fetch(filters, System.currentTimeMillis() - filterSpan()) }
            drilldownLoading = false
            result
                .onSuccess { drilldown = it }
                .onFailure { e -> error = e.message ?: "Could not load the drill-down" }
        }
    }

    init {
        // Without this the dashboard is empty until the user opens the FilterSheet
        // and applies a filter, because `load()` is otherwise only called from
        // `updateFilters`.
        load()
        viewModelScope.launch {
            app.graph.profileDao.observe(currentUid).collect {
                val resolved = MedicineMatcher.resolveOwnCompany(it?.company)
                currentCompanyName = if (resolved.confirmed) {
                    app.graph.database.manufacturerAliasDao().canonicalFor(resolved.name) ?: resolved.name
                } else ""
            }
        }
        viewModelScope.launch {
            prescriptionDao.observeRecent(currentUid, 8).collect { recentPrescriptions = it }
        }
        viewModelScope.launch {
            var feedJob: Job? = null
            snapshotFlow { Triple(chamberFilter, liveOffset, selectedDoctor) }.collect { (filter, offset, doctor) ->
                feedJob?.cancel()
                livePage = emptyList()
                feedJob = launch {
                    if (doctor == null) {
                        combine(prescriptionDao.observeAuditFeed(currentUid, filter.name, livePageSize, offset, false, null),
                            prescriptionDao.observeAuditFeedCount(currentUid, filter.name, false, null)) { events, count -> events to count }
                            .collect { (events, count) ->
                                liveTotal = count
                                if (offset > 0 && offset >= count) liveOffset = if (count == 0) 0 else ((count - 1) / livePageSize) * livePageSize
                                else livePage = events
                            }
                    } else {
                        prescriptionDao.observeGroupedDoctorAudit(currentUid, filter.name).collect { events ->
                            val matching = events.filter { DoctorGrouping.matches(it.prescription.doctorName, doctor.groupKey) }
                            liveTotal = matching.size
                            if (offset > 0 && offset >= matching.size) liveOffset = if (matching.isEmpty()) 0 else ((matching.size - 1) / livePageSize) * livePageSize
                            else livePage = matching.drop(offset).take(livePageSize)
                        }
                    }
                }
            }
        }
    }

    fun load() {
        loadJob?.cancel()
        loaded = false
        loadJob = viewModelScope.launch {
            error = null
            runCatching {
                val f = filters
                filterOptions = FilterOptions(
                    districts = prescriptionDao.filterDistricts(currentUid),
                    territories = prescriptionDao.filterTerritories(currentUid),
                    specialties = prescriptionDao.filterSpecialties(currentUid),
                    mrIds = prescriptionDao.filterMrIds(currentUid),
                )
                val now = System.currentTimeMillis()
                val span = filterSpan()
                val since = now - span
                val prevStart = since - span
                val profileCompany = app.graph.profileDao.current(currentUid)?.company
                val resolvedOwn = MedicineMatcher.resolveOwnCompany(profileCompany)
                val ownCompany = if (resolvedOwn.confirmed) {
                    app.graph.database.manufacturerAliasDao().canonicalFor(resolvedOwn.name) ?: resolvedOwn.name
                } else ""
                val itemsTotal = prescriptionDao.itemCountSince(currentUid, since, f.district, f.territory, f.specialty, f.mrId, f.source)
                kpis = AnalyticsMetrics.dashboardKpis(
                    totalToday = prescriptionDao.prescriptionCountSince(currentUid, startOfToday(), f.district, f.territory, f.specialty, f.mrId, f.source),
                    totalWeek = prescriptionDao.prescriptionCountSince(currentUid, now - 7L * 24 * 60 * 60 * 1000, f.district, f.territory, f.specialty, f.mrId, f.source),
                    totalMonth = prescriptionDao.prescriptionCountSince(currentUid, now - 30L * 24 * 60 * 60 * 1000, f.district, f.territory, f.specialty, f.mrId, f.source),
                    totalAll = prescriptionDao.prescriptionCountAll(currentUid, f.district, f.territory, f.specialty, f.mrId, f.source),
                    scansCur = prescriptionDao.prescriptionCountSince(currentUid, since, f.district, f.territory, f.specialty, f.mrId, f.source),
                    scansPrev = prescriptionDao.prescriptionCountBetween(currentUid, prevStart, since, f.district, f.territory, f.specialty, f.mrId, f.source),
                    itemsTotal = itemsTotal,
                    ownCount = prescriptionDao.ownItemCountSince(currentUid, since, ownCompany, f.district, f.territory, f.specialty, f.mrId, f.source),
                    prevItems = prescriptionDao.itemCountBetween(currentUid, prevStart, since, f.district, f.territory, f.specialty, f.mrId, f.source),
                    prevOwn = prescriptionDao.ownItemCountBetween(currentUid, prevStart, since, ownCompany, f.district, f.territory, f.specialty, f.mrId, f.source),
                    topBrand = prescriptionDao.topBrandRow(currentUid, since, f.district, f.territory, f.specialty, f.mrId, f.source),
                    activeDoctors = prescriptionDao.activeDoctorCount(currentUid, since, f.district, f.territory, f.specialty, f.mrId, f.source),
                    totalDoctors = prescriptionDao.allDoctorCount(currentUid, f.district, f.territory, f.specialty, f.mrId, f.source),
                    ownCompanyName = ownCompany,
                )

                val companyRows = prescriptionDao.companyShareRows(currentUid, since = since, district = f.district, territory = f.territory, specialty = f.specialty, mrId = f.mrId, source = f.source)
                mostPrescribed = AnalyticsMetrics.mostPrescribed(
                    prescriptionDao.mostPrescribedRows(currentUid, since = since, limit = 8, district = f.district, territory = f.territory, specialty = f.specialty, mrId = f.mrId, source = f.source),
                    identifiedTotal = companyRows.sumOf { it.count },
                )
                companyShare = AnalyticsMetrics.companyShare(companyRows)
                specialtyCompanyConfigured = ownCompany.isNotBlank()
                val specialtyRows = prescriptionDao.specialtyCompanyCounts(currentUid, since,
                    f.district, f.territory, f.specialty, f.mrId, f.source)
                specialtyComparison = if (!specialtyCompanyConfigured) emptyList() else specialtyRows
                    .groupBy { it.specialty }.map { (specialty, entries) ->
                        SpecialtyComparison(specialty,
                            entries.filter { MedicineMatcher.sameCompany(it.company, ownCompany) }.sumOf { it.count },
                            entries.filterNot { MedicineMatcher.sameCompany(it.company, ownCompany) }.sumOf { it.count })
                    }
                loadLeaderPage()

            }.onFailure { e ->
                if (e is CancellationException) throw e
                error = e.message ?: "Could not load analytics"
            }
            loaded = true
        }
    }

    private fun loadLeaderPage() {
        leaderJob?.cancel()
        leaderLoading = true
        leaderError = null
        leaderDetailJob?.cancel()
        expandedLeader = null
        leaderMedicines = emptyList()
        leaderMedicinesLoading = false
        leaderMedicinesError = null
        leaders = emptyList()
        leaderTotal = 0
        val period = leaderPeriod
        val f = filters
        val requestedOffset = leaderOffset
        val search = leaderSearch.trim()
        val specialty = leaderSpecialty
        val sort = leaderSort
        leaderJob = viewModelScope.launch {
            try {
                val since = period.startMillis()
                val profileCompany = app.graph.profileDao.current(currentUid)?.company
                val resolvedOwn = MedicineMatcher.resolveOwnCompany(profileCompany)
                val ownCompany = if (resolvedOwn.confirmed) {
                    app.graph.database.manufacturerAliasDao().canonicalFor(resolvedOwn.name) ?: resolvedOwn.name
                } else ""
                val events = prescriptionDao.doctorLeaderEvents(currentUid, since, f.district, f.territory, f.specialty, f.mrId, f.source)
                val aliases = app.graph.database.manufacturerAliasDao().allAliases().associate { it.aliasString.trim().lowercase(java.util.Locale.ROOT) to it.canonicalCompanyId }
                val grouped = DoctorGrouping.group(events.map { event ->
                    DoctorGrouping.Snapshot(event.prescription.doctorName, event.prescription.doctorSpecialty, event.prescription.doctorId, event)
                }).filter { group ->
                    (specialty.isBlank() || group.specialty.equals(specialty, ignoreCase = true)) &&
                        (search.isBlank() || group.snapshots.any { it.name.contains(search, ignoreCase = true) })
                }
                val all = withContext(Dispatchers.Default) {
                    grouped.map { group ->
                        val rows = group.snapshots.map { it.value }
                        val meds = rows.flatMap { it.medicines }
                        fun own(name: String?) = ownCompany.isNotBlank() && CompanyAliases.canonical(name, aliases).equals(ownCompany.trim(), ignoreCase = true)
                        val matchRx = if (ownCompany.isBlank()) null else rows.count { e -> e.medicines.any { own(it.companyName) } }
                        val first = rows.first().prescription
                        val leader = DoctorLeader(
                            doctorId = null, doctorIds = group.doctorIds, groupKey = group.key,
                            doctorName = group.name, chamber = first.chamber.ifBlank { "N/A" }, specialty = group.specialty.ifBlank { "General" },
                            district = first.district, territory = first.territory, prescriptions = rows.size,
                            brandMatchRx = matchRx, volumeOwn = meds.count { own(it.companyName) },
                            volumeCompetitor = meds.count { !own(it.companyName) }, total = meds.size,
                            conversionRate = if (rows.isEmpty()) 0.0 else (matchRx ?: 0) * 100.0 / rows.size,
                        )
                        val intelligence = rows.flatMap { event ->
                            if (event.medicines.isEmpty()) listOf(DoctorPrescriptionCompanyCount(null, event.prescription.id, "", 0))
                            else event.medicines.groupingBy { CompanyAliases.canonical(it.companyName, aliases) }.eachCount().map { (company, count) ->
                                DoctorPrescriptionCompanyCount(null, event.prescription.id, company, count)
                            }
                        }
                        DoctorIntelligence.enrich(listOf(leader), intelligence, ownCompany).single()
                    }.sortedWith(compareByDescending<DoctorLeader> {
                        if (sort == LeaderSort.ATTACK) it.topCompetitorSharePct ?: 0f else (it.brandMatchRx ?: 0).toFloat()
                    }.thenByDescending { it.prescriptions }.thenBy { it.groupKey })
                }
                val total = all.size
                val offset = if (requestedOffset >= total) 0 else requestedOffset
                leaderOffset = offset
                leaderTotal = total
                leaders = all.drop(offset).take(pageSize)
                leaderLoading = false
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { leaderLoading = false; leaderError = e.message ?: "Could not load the leaderboard" }
        }
    }

    private fun startOfToday(): Long =
        java.time.LocalDate.now()
            .atStartOfDay(java.time.ZoneId.systemDefault())
            .toInstant().toEpochMilli()
}

class AnalyticsViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        AnalyticsViewModel(application) as T
}

/**
 * The web's two limits, kept distinct.
 *
 * `/api/dashboard/company-drilldown` defaults to `limit=10` and
 * `/api/dashboard/brand-doctors` to `limit=15`. They were briefly unified on 15
 * for layout reasons, which quietly changed what the company modal showed against
 * the web; they are the endpoint defaults again.
 */
private const val COMPANY_DRILL_LIMIT = 10
private const val BRAND_DOCTOR_LIMIT = 15

/** The web's `limit=5000` default on `/api/export/recent-medicines.csv`. */
private const val EXPORT_LIMIT = 5000

/** Calendar periods in the user's local time zone, independent of the global date filter. */
enum class LeaderPeriod(val title: String) {
    THIS_WEEK("This Week"), THIS_MONTH("This Month"), ALL_TIME("All Time");
    fun startMillis(): Long {
        val today = java.time.LocalDate.now()
        val start = when (this) {
            THIS_WEEK -> today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
            THIS_MONTH -> today.withDayOfMonth(1)
            ALL_TIME -> return 0L
        }
        return start.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
}

enum class LeaderSort(val title: String) {
    DEFEND("Volume (Defend)"), ATTACK("Opportunity (Attack)")
}

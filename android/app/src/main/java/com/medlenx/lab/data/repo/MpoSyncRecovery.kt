package com.medlenx.lab.data.repo

import com.medlenx.lab.data.local.DailyCallReportEntity
import com.medlenx.lab.data.local.DoctorVisitEntity
import com.medlenx.lab.data.local.PharmacyVisitEntity
import com.medlenx.lab.data.local.PrescriptionEntity
import com.medlenx.lab.data.local.QueuedScanEntity
import com.medlenx.lab.data.local.TeamMemberCacheEntity
import com.medlenx.lab.data.model.TrustedMemberSession
import com.medlenx.lab.data.model.UserRole

data class CaptureAttribution(
    val companyId: String,
    val managerUid: String,
    val creatorName: String,
    val creatorTerritory: String,
    val employeeId: String,
    val hasVerifiedMpoMembership: Boolean,
) {
    val fieldSyncStatus: String
        get() = if (hasVerifiedMpoMembership && companyId.isNotBlank() && managerUid.isNotBlank()) "PENDING" else "LOCAL_ONLY"

    val scanSyncStatus: String
        get() = if (hasVerifiedMpoMembership && companyId.isNotBlank() && managerUid.isNotBlank()) "PENDING" else "LOCAL_ONLY"
}

data class RoutingRepairPatch(
    val companyId: String,
    val managerUid: String,
    val creatorName: String,
    val creatorTerritory: String,
    val scanId: String,
)

data class ScopedTrappedSummary(
    val recoverablePendingCount: Int = 0,
    val recoverableFailedCount: Int = 0,
    val pendingApprovalCount: Int = 0,
    val legacyUserCount: Int = 0,
    val localOnlyCount: Int = 0,
    val formerManagerCount: Int = 0,
    val unroutedOwnedCount: Int = 0,
    val unrecoverableRejectedCount: Int = 0,
    val purgeableIds: List<Long> = emptyList(),
) {
    val recoverableTotal: Int
        get() = recoverablePendingCount + recoverableFailedCount + pendingApprovalCount

    val unrecoverableTotal: Int
        get() = legacyUserCount + localOnlyCount + formerManagerCount + unroutedOwnedCount + unrecoverableRejectedCount

    val canPurge: Boolean
        get() = purgeableIds.isNotEmpty()
}

sealed interface QueuedReplaySelection {
    data object Empty : QueuedReplaySelection
    data class Open(val row: QueuedScanEntity) : QueuedReplaySelection
    data class AllBroken(val brokenRows: List<QueuedScanEntity>) : QueuedReplaySelection
}

/**
 * Pure, account-scoped routing, reconciliation, and trapped-data rules for MPO records.
 *
 * Security invariants enforced here:
 * - Never guess or cross-pollinate another account's membership.
 * - Never silently reassign `legacy_user` records.
 * - Never reroute records stamped with a different company or former `managerUid`.
 * - Never count or purge another signed-in account's unsynced local data.
 */
object MpoSyncRecovery {

    fun isValidPathSegment(raw: String?): Boolean {
        val v = raw?.trim().orEmpty()
        return v.isNotEmpty() && '/' !in v && v != "." && v != ".."
    }

    /**
     * Resolves verified MPO membership for [activeUid] in priority order:
     * 1. Live in-memory [session] for [activeUid].
     * 2. Per-UID verified [cachedSnapshot] saved by `TrustedMembership.refreshSession`.
     * 3. Exact-UID active row in `team_members_cache` (only when non-ambiguous).
     */
    fun resolveMpoMembership(
        activeUid: String,
        session: TrustedMemberSession?,
        cachedSnapshot: TrustedMemberSession?,
        teamCacheRows: List<TeamMemberCacheEntity> = emptyList(),
    ): TrustedMemberSession? {
        if (activeUid.isBlank() || activeUid == "legacy_user") return null
        val live = session?.takeIf {
            it.uid == activeUid && it.active && it.role == UserRole.MPO && isValidPathSegment(it.companyId)
        }
        if (live != null) return live

        val cached = cachedSnapshot?.takeIf {
            it.uid == activeUid && it.active && it.role == UserRole.MPO && isValidPathSegment(it.companyId)
        }
        if (cached != null) return cached

        val matchingRows = teamCacheRows.filter {
            it.uid == activeUid && it.active && isValidPathSegment(it.company) && it.displayName.isNotBlank()
        }
        val distinctRoutes = matchingRows.map { it.company.trim() to it.managerUid.trim() }.distinct()
        if (distinctRoutes.size != 1) return null
        val row = matchingRows.first()
        val manager = row.managerUid.trim().takeIf { isValidPathSegment(it) }
        return TrustedMemberSession(
            uid = activeUid,
            companyId = row.company.trim(),
            role = UserRole.MPO,
            managerUid = manager,
            managerName = null,
            zone = "",
            district = row.district,
            territory = row.territory,
            displayName = row.displayName,
            employeeId = row.employeeId,
            active = true,
        )
    }

    fun resolveCaptureAttribution(
        activeUid: String,
        session: TrustedMemberSession?,
        cachedSnapshot: TrustedMemberSession?,
        teamCacheRows: List<TeamMemberCacheEntity> = emptyList(),
    ): CaptureAttribution {
        val verified = resolveMpoMembership(activeUid, session, cachedSnapshot, teamCacheRows)
            ?: return CaptureAttribution(
                companyId = "",
                managerUid = "",
                creatorName = "",
                creatorTerritory = "",
                employeeId = "",
                hasVerifiedMpoMembership = false,
            )
        return CaptureAttribution(
            companyId = verified.companyId.trim(),
            managerUid = verified.managerUid?.trim().takeIf { isValidPathSegment(it) }.orEmpty(),
            creatorName = verified.displayName.trim(),
            creatorTerritory = verified.territory.trim(),
            employeeId = verified.employeeId.trim(),
            hasVerifiedMpoMembership = true,
        )
    }

    fun shouldQueueDuplicateApproval(
        activeUid: String,
        rx: PrescriptionEntity,
        targetApproved: Boolean = true,
    ): Boolean {
        if (activeUid.isBlank() || activeUid == "legacy_user") return false
        if (rx.userId != activeUid) return false
        if (rx.creatorUid.isNotBlank() && rx.creatorUid != activeUid) return false
        if (!rx.isDuplicate || rx.duplicateApproved == targetApproved) return false
        return rx.syncStatus == "UPLOADED" && rx.scanId.isNotBlank() && rx.creatorUid == activeUid
    }

    fun pendingApprovalAfterUpload(localApproved: Boolean, cloudApproved: Boolean): Boolean =
        localApproved != cloudApproved

    /**
     * Repairs missing capture-time routing on a scan strictly owned by [activeUid],
     * never touching `legacy_user`, another UID, another company, or a former supervisor.
     */
    fun repairableScanPatch(
        activeUid: String,
        rx: PrescriptionEntity,
        verified: TrustedMemberSession?,
        generatedScanId: () -> String,
    ): RoutingRepairPatch? {
        if (activeUid.isBlank() || activeUid == "legacy_user") return null
        if (verified == null || verified.uid != activeUid || !verified.active || verified.role != UserRole.MPO) return null
        val company = verified.companyId.trim()
        val manager = verified.managerUid?.trim().orEmpty()
        if (!isValidPathSegment(company) || !isValidPathSegment(manager)) return null

        if (rx.userId != activeUid) return null
        if (rx.creatorUid.isNotBlank() && rx.creatorUid != activeUid) return null
        if (rx.restoreScanId != null) return null
        if (rx.syncStatus !in setOf("PENDING", "FAILED_REJECTED")) return null

        val rowCompany = rx.companyId.trim()
        val rowManager = rx.managerUid.trim()
        if (rowCompany.isNotEmpty() && rowCompany != company) return null
        if (rowManager.isNotEmpty() && rowManager != manager) return null

        val scanId = rx.scanId.trim().ifEmpty { generatedScanId() }
        val needsRouting = rowCompany.isEmpty() || rowManager.isEmpty() || rx.scanId.isBlank() ||
            rx.creatorUid.isBlank() || rx.creatorName.isBlank()
        val canRetryFailed = rx.syncStatus == "FAILED_REJECTED" && rowCompany == company && rowManager == manager
        if (!needsRouting && !canRetryFailed) return null

        return RoutingRepairPatch(
            companyId = company,
            managerUid = manager,
            creatorName = rx.creatorName.ifBlank { verified.displayName },
            creatorTerritory = rx.creatorTerritory.ifBlank { verified.territory },
            scanId = scanId,
        )
    }

    fun canRepairDoctorCall(activeUid: String, row: DoctorVisitEntity, verified: TrustedMemberSession?): Boolean {
        val m = verifiedMpoWithManager(activeUid, verified) ?: return false
        if (row.userId != activeUid || row.prescriptionId != 0L) return false
        if (row.syncStatus !in setOf("PENDING", "FAILED_REJECTED")) return false
        if (row.companyId.isNotBlank() && row.companyId != m.companyId) return false
        if (row.managerUid.isNotBlank() && row.managerUid != m.managerUid) return false
        return row.companyId.isBlank() || row.managerUid.isBlank() || row.cloudId.isBlank() || row.syncStatus == "FAILED_REJECTED"
    }

    fun canRepairPharmacyVisit(activeUid: String, row: PharmacyVisitEntity, verified: TrustedMemberSession?): Boolean {
        val m = verifiedMpoWithManager(activeUid, verified) ?: return false
        if (row.userId != activeUid) return false
        if (row.syncStatus !in setOf("PENDING", "FAILED_REJECTED")) return false
        if (row.company.isNotBlank() && row.company != m.companyId) return false
        if (row.managerUid.isNotBlank() && row.managerUid != m.managerUid) return false
        return row.company.isBlank() || row.managerUid.isBlank() || row.cloudId.isBlank() || row.syncStatus == "FAILED_REJECTED"
    }

    fun canRepairDailyReport(activeUid: String, row: DailyCallReportEntity, verified: TrustedMemberSession?): Boolean {
        val m = verifiedMpoWithManager(activeUid, verified) ?: return false
        if (row.userId != activeUid || row.status == "REVIEWED") return false
        if (row.syncStatus !in setOf("PENDING", "FAILED_REJECTED")) return false
        if (row.company.isNotBlank() && row.company != m.companyId) return false
        if (row.managerUid.isNotBlank() && row.managerUid != m.managerUid) return false
        val expectedId = "${activeUid}_${row.reportDate}"
        if (row.cloudId.isNotBlank() && row.cloudId != expectedId) return false
        return row.company.isBlank() || row.managerUid.isBlank() || row.cloudId.isBlank() || row.syncStatus == "FAILED_REJECTED"
    }

    private fun verifiedMpoWithManager(activeUid: String, verified: TrustedMemberSession?): TrustedMemberSession? {
        if (activeUid.isBlank() || activeUid == "legacy_user") return null
        if (verified == null || verified.uid != activeUid || !verified.active || verified.role != UserRole.MPO) return null
        if (!isValidPathSegment(verified.companyId) || !isValidPathSegment(verified.managerUid)) return null
        return verified
    }

    /**
     * Classifies local prescriptions for Settings without ever including another
     * signed-in user's records or already-uploaded records.
     */
    fun classifyAuditsForSettings(
        activeUid: String,
        rows: List<PrescriptionEntity>,
        verified: TrustedMemberSession?,
    ): ScopedTrappedSummary {
        if (activeUid.isBlank() || activeUid == "legacy_user") return ScopedTrappedSummary()
        val verifiedMpo = verified?.takeIf { it.uid == activeUid && it.active && it.role == UserRole.MPO }
        val verifiedCompany = verifiedMpo?.companyId?.trim().orEmpty()
        val verifiedManager = verifiedMpo?.managerUid?.trim().takeIf { isValidPathSegment(it) }

        var recoverablePending = 0
        var recoverableFailed = 0
        var pendingApprovals = 0
        var legacyCount = 0
        var localOnlyCount = 0
        var formerManagerCount = 0
        var unroutedOwnedCount = 0
        var unrecoverableRejectedCount = 0
        val purgeable = mutableListOf<Long>()

        for (rx in rows) {
            if (rx.userId == "legacy_user") {
                if (rx.syncStatus != "UPLOADED") {
                    legacyCount++
                    purgeable.add(rx.id)
                }
                continue
            }
            // Strict tenant & account isolation: ignore any other user's rows completely.
            if (rx.userId != activeUid) continue

            if (rx.syncStatus == "UPLOADED") {
                if (rx.duplicateApprovalPending && rx.creatorUid == activeUid && rx.scanId.isNotBlank()) {
                    pendingApprovals++
                }
                continue
            }

            if (rx.syncStatus == "LOCAL_ONLY") {
                localOnlyCount++
                purgeable.add(rx.id)
                continue
            }

            if (rx.syncStatus !in setOf("PENDING", "FAILED_REJECTED")) continue

            val rowCompany = rx.companyId.trim()
            val rowManager = rx.managerUid.trim()
            val hasDiffCompany = verifiedCompany.isNotEmpty() && rowCompany.isNotEmpty() && rowCompany != verifiedCompany
            val hasFormerManager = rowManager.isNotEmpty() && (
                (verifiedCompany.isNotEmpty() && rowCompany == verifiedCompany && verifiedManager != null && rowManager != verifiedManager) ||
                    (verifiedCompany.isNotEmpty() && rowCompany == verifiedCompany && verifiedManager == null)
                )

            if (hasDiffCompany || hasFormerManager) {
                formerManagerCount++
                purgeable.add(rx.id)
                continue
            }

            val routableNow = rowCompany.isNotEmpty() && rowManager.isNotEmpty() && rx.scanId.isNotBlank() &&
                (verifiedMpo == null || (rowCompany == verifiedCompany && rowManager == verifiedManager))
            val repairableNow = verifiedMpo != null && verifiedManager != null &&
                (rowCompany.isEmpty() || rowCompany == verifiedCompany) &&
                (rowManager.isEmpty() || rowManager == verifiedManager) &&
                (rx.creatorUid.isBlank() || rx.creatorUid == activeUid) &&
                rx.restoreScanId == null

            if (routableNow || repairableNow) {
                if (rx.syncStatus == "PENDING") recoverablePending++ else recoverableFailed++
            } else if (rowCompany.isEmpty() || rowManager.isEmpty() || rx.scanId.isBlank()) {
                unroutedOwnedCount++
                purgeable.add(rx.id)
            } else {
                unrecoverableRejectedCount++
                purgeable.add(rx.id)
            }
        }

        return ScopedTrappedSummary(
            recoverablePendingCount = recoverablePending,
            recoverableFailedCount = recoverableFailed,
            pendingApprovalCount = pendingApprovals,
            legacyUserCount = legacyCount,
            localOnlyCount = localOnlyCount,
            formerManagerCount = formerManagerCount,
            unroutedOwnedCount = unroutedOwnedCount,
            unrecoverableRejectedCount = unrecoverableRejectedCount,
            purgeableIds = purgeable,
        )
    }

    /**
     * Selects the oldest readable queued capture so a missing/corrupt older photo
     * never blocks newer offline captures behind it.
     */
    fun selectQueuedReplay(
        rows: List<QueuedScanEntity>,
        isReadable: (QueuedScanEntity) -> Boolean,
    ): QueuedReplaySelection {
        if (rows.isEmpty()) return QueuedReplaySelection.Empty
        val broken = mutableListOf<QueuedScanEntity>()
        for (row in rows) {
            if (isReadable(row)) return QueuedReplaySelection.Open(row)
            broken.add(row)
        }
        return QueuedReplaySelection.AllBroken(broken)
    }
}

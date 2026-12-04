package com.medlenx.lab.data.repo

import com.medlenx.lab.data.local.PrescriptionEntity
import com.medlenx.lab.data.local.QueuedScanEntity
import com.medlenx.lab.data.local.TeamMemberCacheEntity
import com.medlenx.lab.data.model.TrustedMemberSession
import com.medlenx.lab.data.model.UserRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MpoSyncRecoveryTest {

    private fun baseRx(
        id: Long = 1L,
        userId: String = "mpo-1",
        creatorUid: String = "mpo-1",
        companyId: String = "acme",
        managerUid: String = "asm-1",
        scanId: String = "11111111-1111-4111-8111-111111111111",
        syncStatus: String = "PENDING",
        isDuplicate: Boolean = true,
        duplicateApproved: Boolean = false,
        duplicateApprovalPending: Boolean = false,
        restoreScanId: String? = null,
    ) = PrescriptionEntity(
        id = id,
        userId = userId,
        creatorUid = creatorUid,
        companyId = companyId,
        managerUid = managerUid,
        scanId = scanId,
        restoreScanId = restoreScanId,
        syncStatus = syncStatus,
        rxNo = "RX-$id",
        imagePath = "/data/rx_$id.jpg",
        imageHash = "abcd1234",
        doctorName = "Dr. Rahman",
        doctorBmdcNo = "A-1234",
        doctorSpecialty = "Medicine",
        chamber = "City Chamber",
        district = "Dhaka",
        upazila = "Dhanmondi",
        territory = "Dhaka South",
        prescriptionSource = "Chamber",
        totalMedicines = 2,
        mrId = "MR-10",
        duplicateOf = if (isDuplicate) 99L else null,
        isDuplicate = isDuplicate,
        duplicateApproved = duplicateApproved,
        duplicateApprovalPending = duplicateApprovalPending,
        offTerritory = false,
        territoryNote = null,
        lat = null,
        lng = null,
        createdAt = 1_700_000_000_000L,
    )

    private val verifiedMpo = TrustedMemberSession(
        uid = "mpo-1",
        companyId = "acme",
        role = UserRole.MPO,
        managerUid = "asm-1",
        managerName = "ASM One",
        zone = "Zone A",
        district = "Dhaka",
        territory = "Dhaka South",
        displayName = "Officer One",
        employeeId = "EMP-01",
        active = true,
    )

    @Test
    fun togglingDuplicateApprovalOnPendingScanDoesNotLeavePendingTrapAfterUpload() {
        val pendingDup = baseRx(syncStatus = "PENDING", isDuplicate = true, duplicateApproved = false)

        // Toggling duplicate approval before upload must NOT set duplicateApprovalPending = 1.
        assertFalse(MpoSyncRecovery.shouldQueueDuplicateApproval("mpo-1", pendingDup, targetApproved = true))
        assertFalse(MpoSyncRecovery.shouldQueueDuplicateApproval("mpo-1", pendingDup.copy(syncStatus = "LOCAL_ONLY"), targetApproved = true))
        assertFalse(MpoSyncRecovery.shouldQueueDuplicateApproval("mpo-1", pendingDup.copy(syncStatus = "FAILED_REJECTED"), targetApproved = true))

        // Only an already-UPLOADED scan owned by activeUid queues an owner approval update.
        val uploadedDup = pendingDup.copy(syncStatus = "UPLOADED")
        assertTrue(MpoSyncRecovery.shouldQueueDuplicateApproval("mpo-1", uploadedDup, targetApproved = true))

        // Once UploadScanWorker uploads the approved PENDING scan, cloudApproved == localApproved -> pending flag is 0.
        assertFalse(MpoSyncRecovery.pendingApprovalAfterUpload(localApproved = true, cloudApproved = true))
        assertTrue(MpoSyncRecovery.pendingApprovalAfterUpload(localApproved = true, cloudApproved = false))
    }

    @Test
    fun offlineMpoSaveUsesCachedVerifiedMembershipSnapshotAndMarksLocalOnlyOnlyWithoutSupervisor() {
        // 1) Fallback to cachedSnapshot when live session is null (offline / pre-refresh race).
        val fromPrefsCache = MpoSyncRecovery.resolveCaptureAttribution(
            activeUid = "mpo-1",
            session = null,
            cachedSnapshot = verifiedMpo,
            teamCacheRows = emptyList(),
        )
        assertEquals("acme", fromPrefsCache.companyId)
        assertEquals("asm-1", fromPrefsCache.managerUid)
        assertEquals("Officer One", fromPrefsCache.creatorName)
        assertEquals("Dhaka South", fromPrefsCache.creatorTerritory)
        assertEquals("PENDING", fromPrefsCache.scanSyncStatus)
        assertEquals("PENDING", fromPrefsCache.fieldSyncStatus)

        // 2) Fallback to exact-UID team_members_cache when SharedPreferences snapshot is absent, ignoring other UIDs.
        val teamRows = listOf(
            TeamMemberCacheEntity(
                uid = "other-mpo",
                company = "wrong-co",
                managerUid = "wrong-mgr",
                displayName = "Wrong User",
                employeeId = "E-99",
                territory = "Wrong",
                district = "Wrong",
                avatarId = "",
                dailyRxTarget = 10,
                active = true,
                lastActiveAt = 100L,
            ),
            TeamMemberCacheEntity(
                uid = "mpo-1",
                company = "acme",
                managerUid = "asm-1",
                displayName = "Officer One",
                employeeId = "EMP-01",
                territory = "Dhaka South",
                district = "Dhaka",
                avatarId = "",
                dailyRxTarget = 12,
                active = true,
                lastActiveAt = 200L,
            ),
        )
        val fromRoomCache = MpoSyncRecovery.resolveCaptureAttribution(
            activeUid = "mpo-1",
            session = null,
            cachedSnapshot = null,
            teamCacheRows = teamRows,
        )
        assertEquals("acme", fromRoomCache.companyId)
        assertEquals("asm-1", fromRoomCache.managerUid)
        assertEquals("Officer One", fromRoomCache.creatorName)
        assertEquals("Dhaka South", fromRoomCache.creatorTerritory)
        assertEquals("PENDING", fromRoomCache.scanSyncStatus)
        assertEquals("PENDING", fromRoomCache.fieldSyncStatus)

        // 3) Unassigned MPO (managerUid == null) -> LOCAL_ONLY.
        val unassigned = MpoSyncRecovery.resolveCaptureAttribution(
            activeUid = "mpo-1",
            session = verifiedMpo.copy(managerUid = null),
            cachedSnapshot = null,
            teamCacheRows = emptyList(),
        )
        assertEquals("acme", unassigned.companyId)
        assertEquals("", unassigned.managerUid)
        assertEquals("LOCAL_ONLY", unassigned.scanSyncStatus)
        assertEquals("LOCAL_ONLY", unassigned.fieldSyncStatus)
    }

    @Test
    fun repairsBlankSnapshotOwnedByActiveUidWhileRefusingLegacyOtherUidOrFormerSupervisor() {
        val blankOwned = baseRx(id = 10L, companyId = "", managerUid = "", scanId = "", syncStatus = "PENDING")
        val patch = MpoSyncRecovery.repairableScanPatch("mpo-1", blankOwned, verifiedMpo) { "generated-uuid" }
        assertNotNull(patch)
        assertEquals("acme", patch!!.companyId)
        assertEquals("asm-1", patch.managerUid)
        assertEquals("Officer One", patch.creatorName)
        assertEquals("Dhaka South", patch.creatorTerritory)
        assertEquals("generated-uuid", patch.scanId)

        // Refuse legacy_user
        val legacyRow = blankOwned.copy(id = 11L, userId = "legacy_user", creatorUid = "")
        assertNull(MpoSyncRecovery.repairableScanPatch("mpo-1", legacyRow, verifiedMpo) { "uuid" })

        // Refuse another UID's scan
        val otherUidRow = blankOwned.copy(id = 12L, userId = "mpo-2", creatorUid = "mpo-2")
        assertNull(MpoSyncRecovery.repairableScanPatch("mpo-1", otherUidRow, verifiedMpo) { "uuid" })

        // Refuse scan stamped with a former supervisor
        val formerSupervisorRow = baseRx(id = 13L, companyId = "acme", managerUid = "former-asm", syncStatus = "FAILED_REJECTED")
        assertNull(MpoSyncRecovery.repairableScanPatch("mpo-1", formerSupervisorRow, verifiedMpo) { "uuid" })

        // Refuse scan stamped with a different company
        val otherCompanyRow = baseRx(id = 14L, companyId = "other-co", managerUid = "", syncStatus = "PENDING")
        assertNull(MpoSyncRecovery.repairableScanPatch("mpo-1", otherCompanyRow, verifiedMpo) { "uuid" })
    }

    @Test
    fun settingsTrappedSummaryScopesActiveUserExcludesOtherUidsAndUploadedRows() {
        val rows = listOf(
            // Already UPLOADED clean row -> ignored
            baseRx(id = 1L, syncStatus = "UPLOADED", duplicateApprovalPending = false),
            // UPLOADED with pending approval -> recoverable approval update, NOT trapped/purgeable
            baseRx(id = 2L, syncStatus = "UPLOADED", duplicateApprovalPending = true),
            // Active user's routable PENDING -> recoverable, NOT purgeable
            baseRx(id = 3L, syncStatus = "PENDING"),
            // Active user's retryable FAILED_REJECTED -> recoverable, NOT purgeable
            baseRx(id = 4L, syncStatus = "FAILED_REJECTED"),
            // Former supervisor -> unrecoverable & purgeable
            baseRx(id = 5L, managerUid = "old-asm", syncStatus = "FAILED_REJECTED"),
            // LOCAL_ONLY -> unrecoverable & purgeable
            baseRx(id = 6L, managerUid = "", syncStatus = "LOCAL_ONLY"),
            // legacy_user -> unrecoverable & purgeable
            baseRx(id = 7L, userId = "legacy_user", creatorUid = "", companyId = "", managerUid = "", syncStatus = "LOCAL_ONLY"),
            // legacy_user UPLOADED -> ignored
            baseRx(id = 8L, userId = "legacy_user", creatorUid = "", syncStatus = "UPLOADED"),
            // Other signed-in user's unsynced records -> strictly excluded from counts & purgeableIds!
            baseRx(id = 9L, userId = "mpo-other", creatorUid = "mpo-other", syncStatus = "PENDING"),
            baseRx(id = 10L, userId = "mpo-other", creatorUid = "mpo-other", syncStatus = "LOCAL_ONLY"),
        )

        val summary = MpoSyncRecovery.classifyAuditsForSettings("mpo-1", rows, verifiedMpo)
        assertEquals(1, summary.recoverablePendingCount)
        assertEquals(1, summary.recoverableFailedCount)
        assertEquals(1, summary.pendingApprovalCount)
        assertEquals(3, summary.recoverableTotal)

        assertEquals(1, summary.legacyUserCount)
        assertEquals(1, summary.localOnlyCount)
        assertEquals(1, summary.formerManagerCount)
        assertEquals(3, summary.unrecoverableTotal)
        assertEquals(listOf(5L, 6L, 7L), summary.purgeableIds)
    }

    @Test
    fun brokenQueuedScanDoesNotBlockNewerReadableCaptures() {
        val brokenOld = QueuedScanEntity(id = 1L, userId = "mpo-1", imagePath = "/missing/old.jpg", payload = "", createdAt = 100L)
        val validNew = QueuedScanEntity(id = 2L, userId = "mpo-1", imagePath = "/valid/new.jpg", payload = "", createdAt = 200L)

        val picked = MpoSyncRecovery.selectQueuedReplay(listOf(brokenOld, validNew)) { it.id == 2L }
        assertTrue(picked is QueuedReplaySelection.Open)
        assertEquals(2L, (picked as QueuedReplaySelection.Open).row.id)

        val allBroken = MpoSyncRecovery.selectQueuedReplay(listOf(brokenOld)) { false }
        assertTrue(allBroken is QueuedReplaySelection.AllBroken)
        assertEquals(listOf(1L), (allBroken as QueuedReplaySelection.AllBroken).brokenRows.map { it.id })
    }
}

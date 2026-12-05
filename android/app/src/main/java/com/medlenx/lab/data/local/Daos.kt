package com.medlenx.lab.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * The doctor identity table.
 *
 * Small and write-once-per-new-doctor: a scan resolves its doctor by
 * [identityKey] and only inserts when nothing matches.
 */
@Dao
interface DoctorDao {

    @Query("SELECT COUNT(*) FROM doctors WHERE user_id = :currentUid")
    suspend fun count(currentUid: String): Int

    @Query("SELECT id FROM doctors WHERE user_id = :currentUid AND identity_key = :key LIMIT 1")
    suspend fun idFor(currentUid: String, key: String): Long?

    @Query("SELECT * FROM doctors WHERE user_id = :currentUid AND identity_key = :key LIMIT 1")
    suspend fun byKey(currentUid: String, key: String): DoctorEntity?

    @Update
    suspend fun update(doctor: DoctorEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoring(doctor: DoctorEntity): Long

    @Query("SELECT * FROM doctors WHERE user_id = :currentUid ORDER BY name")
    suspend fun all(currentUid: String): List<DoctorEntity>
}

@Dao
interface MedexDao {
    @Query("SELECT * FROM medex_products WHERE id = :id LIMIT 1")
    suspend fun byId(id: String): MedexEntity?

    @Query("SELECT * FROM medex_products WHERE generic = :generic COLLATE NOCASE LIMIT 10")
    suspend fun byGenericExact(generic: String): List<MedexEntity>

    @Query("SELECT COUNT(DISTINCT generic) FROM medex_products")
    fun observeGenericCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM medex_products")
    suspend fun count(): Int

    // Updates existing rows rather than SQLite REPLACE, which can bypass delete
    // triggers and leave stale terms in the external-content FTS index.
    @Upsert
    suspend fun insertAll(rows: List<MedexEntity>)

    @Query("SELECT * FROM medex_products WHERE brand_name = :brand COLLATE NOCASE")
    suspend fun byBrandExact(brand: String): List<MedexEntity>

    @Query(
        "SELECT medex_products.* FROM medex_products JOIN medex_fts " +
            "ON medex_products.rowid = medex_fts.rowid " +
            "WHERE medex_fts MATCH :expression LIMIT :limit",
    )
    suspend fun searchFts(expression: String, limit: Int): List<MedexEntity>

    @Query("SELECT * FROM medex_products WHERE company = :company LIMIT :limit")
    suspend fun byCompany(company: String, limit: Int = 24): List<MedexEntity>

    /**
     * The whole catalogue, for building the in-memory matcher index.
     *
     * 25k rows is a few MB and is read once per process; MedicineMatcher needs every
     * brand key to do fuzzy lookup, so there is no narrower query that serves it.
     */
    @Query("SELECT * FROM medex_products")
    suspend fun all(): List<MedexEntity>

    @Query("SELECT DISTINCT company FROM medex_products WHERE company != '' ORDER BY company")
    suspend fun companies(): List<String>

    @Query("SELECT DISTINCT type FROM medex_products WHERE type != '' ORDER BY type")
    suspend fun forms(): List<String>
}

// Reuse the tokenizer expression across typeahead calls. FTS4 prefix indexes
// accelerate 2-, 3- and 4-character prefixes without changing matching semantics.
private val medexQueryTokens = Regex("[\\p{L}\\p{M}\\p{N}]+")

/** Safely translate user text to an AND of quoted FTS token prefixes. */
internal fun medexMatchExpression(query: String): String =
    medexQueryTokens.findAll(query)
        .joinToString(" ") { "\"${it.value}*\"" }

suspend fun MedexDao.searchMedex(q: String, limit: Int = 24): List<MedexEntity> {
    val expression = medexMatchExpression(q)
    if (expression.isEmpty() || limit <= 0) return emptyList()
    return searchFts(expression, limit)
}

@Dao
interface PrescriptionDao {
    /** All locally present owned hashes remain eligible; the content matcher applies its own time window. */
    @Transaction
    @Query("""SELECT p.* FROM prescriptions p WHERE p.user_id = :uid AND (p.creator_uid = :uid OR p.creator_uid = '')
        AND (p.image_hash IS NOT NULL OR p.created_at >= :since OR (:prescriptionDate != '' AND p.prescription_date = :prescriptionDate))
        ORDER BY p.created_at ASC, p.id ASC""")
    suspend fun duplicateCandidates(uid: String, since: Long, prescriptionDate: String): List<AuditFeedEvent>

    @Query("SELECT * FROM prescriptions WHERE user_id = :uid AND creator_uid = :uid AND sync_status = 'UPLOADED' AND duplicate_approval_pending = 1 AND scan_id != '' ORDER BY id ASC")
    suspend fun pendingDuplicateApprovals(uid: String): List<PrescriptionEntity>

    @Query("SELECT * FROM prescriptions WHERE user_id = :uid AND creator_uid = :uid AND sync_status = 'UPLOADED' AND duplicate_approval_pending = 1 AND scan_id != '' ORDER BY id ASC")
    fun observePendingDuplicateApprovals(uid: String): Flow<List<PrescriptionEntity>>

    @Query("UPDATE prescriptions SET duplicate_approval_pending = 0 WHERE user_id = :uid AND sync_status != 'UPLOADED' AND duplicate_approval_pending = 1")
    suspend fun clearNonUploadedApprovalPending(uid: String): Int

    @Query("UPDATE prescriptions SET duplicate_approval_pending = 0 WHERE user_id = :uid AND creator_uid = :uid AND company_id = :company AND id = :id AND scan_id = :scanId AND sync_status = 'UPLOADED' AND duplicate_approval_pending = 1 AND duplicate_approved = :approved")
    suspend fun finishDuplicateApproval(uid: String, company: String, id: Long, scanId: String, approved: Boolean): Int

    @Query("""UPDATE prescriptions SET
        image_hash = COALESCE(NULLIF(:imageHash, ''), image_hash),
        content_fingerprint = CASE WHEN :fingerprint != '' THEN :fingerprint ELSE content_fingerprint END,
        is_duplicate = CASE WHEN :isDuplicate = 1 THEN 1 ELSE is_duplicate END,
        duplicate_of_scan_id = COALESCE(NULLIF(:originalScanId, ''), duplicate_of_scan_id),
        duplicate_approved = CASE WHEN :supervisor = 0 AND duplicate_approval_pending = 1 OR :approved IS NULL THEN duplicate_approved ELSE :approved END,
        duplicate_approval_pending = CASE WHEN :supervisor = 1 OR (:approved IS NOT NULL AND duplicate_approved = :approved) THEN 0 ELSE duplicate_approval_pending END
        WHERE user_id = :uid AND company_id = :company AND scan_id = :scanId AND creator_uid = :creator AND sync_status = 'UPLOADED'""")
    suspend fun updateCloudDuplicate(uid: String, company: String, scanId: String, creator: String,
        imageHash: String, fingerprint: String, isDuplicate: Boolean, originalScanId: String?, approved: Boolean?, supervisor: Boolean): Int

    @Transaction
    @Query("""SELECT p.* FROM prescriptions p WHERE p.user_id = :uid AND p.company_id = :company
        AND (:manager IS NULL OR (p.manager_uid = :manager AND p.sync_status = 'UPLOADED'))
        AND (:owner IS NULL OR p.creator_uid = :owner OR (p.creator_uid = '' AND p.user_id = :owner))
        ORDER BY p.created_at ASC, p.id ASC""")
    suspend fun historicalDuplicateEvents(uid: String, company: String, manager: String?, owner: String?): List<AuditFeedEvent>

    @Query("""UPDATE prescriptions SET is_duplicate = 1, duplicate_of = :originalId, duplicate_of_scan_id = :originalScanId
        WHERE user_id = :uid AND company_id = :company AND id = :id AND is_duplicate = 0""")
    suspend fun markHistoricalDuplicate(uid: String, company: String, id: Long, originalId: Long, originalScanId: String?): Int

    @Query("SELECT * FROM prescriptions WHERE user_id = :uid AND company_id = :company AND (creator_uid = :uid OR (manager_uid = :uid AND sync_status = 'UPLOADED'))")
    fun observeFeedDuplicateRows(uid: String, company: String): Flow<List<PrescriptionEntity>>

    @Query("SELECT * FROM prescriptions WHERE user_id = :uid AND company_id = :company AND scan_id = :scanId AND creator_uid = :creator LIMIT 1")
    suspend fun findScopedScan(uid: String, company: String, scanId: String, creator: String): PrescriptionEntity?

    /** Full supervisor analytics snapshot; active roster and both workspaces are mandatory. */
    @Transaction
    @Query("""SELECT p.* FROM prescriptions p WHERE p.user_id = :manager AND p.company_id = :company
        AND p.manager_uid = :manager AND p.sync_status = 'UPLOADED'
        AND (:mpo IS NULL OR p.creator_uid = :mpo)
        AND EXISTS (SELECT 1 FROM team_members_cache t WHERE t.uid = p.creator_uid
            AND t.company = :company AND t.manager_uid = :manager AND t.active = 1)
        ORDER BY p.created_at DESC, p.id DESC""")
    fun observeScopedTeamAudits(manager: String, company: String, mpo: String?): Flow<List<AuditFeedEvent>>

    @Query("SELECT COUNT(*) FROM prescriptions WHERE user_id = :uid AND (creator_uid = '' OR creator_uid = :uid) AND company_id = :company AND created_at >= :start AND created_at < :end AND (is_duplicate = 0 OR duplicate_approved = 1)")
    fun observeFieldScanCount(uid: String, company: String, start: Long, end: Long): Flow<Int>


    @Insert
    suspend fun insert(p: PrescriptionEntity): Long

    @Upsert
    suspend fun upsert(p: PrescriptionEntity)

    @Query("SELECT COUNT(*) FROM prescriptions WHERE user_id = :currentUid AND scan_id = :scanId")
    suspend fun countByScanId(currentUid: String, scanId: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRestored(p: PrescriptionEntity): Long

    @Query("""UPDATE prescriptions SET lat = COALESCE(:lat, lat), lng = COALESCE(:lng, lng),
        geo_district = COALESCE(:geoDistrict, geo_district), district = COALESCE(:geoDistrict, district),
        upazila = COALESCE(:upazila, upazila), territory_verdict = COALESCE(:verdict, territory_verdict),
        off_territory = CASE WHEN :verdict = 'OFF_TERRITORY' THEN 1 WHEN :verdict = 'IN_TERRITORY' THEN 0 ELSE off_territory END
        WHERE user_id = :currentUid AND company_id = :company AND scan_id = :scanId AND restore_scan_id = :scanId AND sync_status = 'UPLOADED'""")
    suspend fun updateRestoredGeo(currentUid: String, company: String, scanId: String, lat: Double?, lng: Double?, geoDistrict: String?, upazila: String?, verdict: String?)

    @Query("UPDATE prescriptions SET created_at = :capturedAt WHERE user_id = :currentUid AND company_id = :company AND scan_id = :scanId AND restore_scan_id = :scanId AND sync_status = 'UPLOADED' AND created_at != :capturedAt")
    suspend fun updateRestoredCaptureTime(currentUid: String, company: String, scanId: String, capturedAt: Long): Int

    @Query("UPDATE prescriptions SET prescription_date = :date WHERE user_id = :currentUid AND company_id = :company AND scan_id = :scanId AND restore_scan_id = :scanId AND sync_status = 'UPLOADED' AND (prescription_date IS NULL OR prescription_date = '')")
    suspend fun updateRestoredPrescriptionDate(currentUid: String, company: String, scanId: String, date: String): Int

    @Query("UPDATE scanned_medicines SET medex_product_id = :productId WHERE line_number = :lineNumber AND brand_name = :brand AND medex_product_id IS NULL AND prescription_id IN (SELECT p.id FROM prescriptions p WHERE p.user_id = :currentUid AND p.company_id = :company AND p.scan_id = :scanId AND p.restore_scan_id = :scanId AND p.sync_status = 'UPLOADED')")
    suspend fun updateRestoredProductId(currentUid: String, company: String, scanId: String, lineNumber: Int, brand: String, productId: String): Int

    @Query("SELECT p.* FROM prescriptions p WHERE p.user_id = :currentUid AND p.company_id = :company AND p.sync_status = 'UPLOADED' AND p.restore_scan_id IS NULL AND p.metadata_synced = 0 AND p.id > :afterId AND p.scan_id != '' AND (p.prescription_date IS NOT NULL OR EXISTS (SELECT 1 FROM scanned_medicines sm WHERE sm.prescription_id = p.id AND sm.medex_product_id IS NOT NULL)) ORDER BY p.id LIMIT 100")
    suspend fun metadataBackfillCandidates(currentUid: String, company: String, afterId: Long): List<PrescriptionEntity>

    @Query("UPDATE prescriptions SET metadata_synced = 1 WHERE user_id = :currentUid AND company_id = :company AND id = :id AND scan_id = :scanId AND sync_status = 'UPLOADED'")
    suspend fun markMetadataSynced(currentUid: String, company: String, id: Long, scanId: String): Int

    /** Used only while quarantining a legacy root-level image on this device. */
    @Query("UPDATE prescriptions SET image_path = :newPath WHERE image_path = :oldPath")
    suspend fun relocateLegacyImage(oldPath: String, newPath: String)

    @Query("UPDATE prescriptions SET sync_status = 'UPLOADED', duplicate_approval_pending = CASE WHEN duplicate_approved != :uploadedApproved THEN 1 ELSE 0 END WHERE id = :id AND user_id = :currentUid AND company_id = :company AND scan_id = :scanId AND sync_status IN ('PENDING', 'FAILED_REJECTED')")
    suspend fun markUploaded(currentUid: String, id: Long, company: String, scanId: String, uploadedApproved: Boolean): Int

    /** Strictly scoped to the active account + legacy_user; never counts or exposes other signed-in accounts. */
    @Query("SELECT * FROM prescriptions WHERE (user_id = :currentUid AND (sync_status IN ('LOCAL_ONLY', 'PENDING', 'FAILED_REJECTED') OR (sync_status = 'UPLOADED' AND duplicate_approval_pending = 1 AND creator_uid = :currentUid AND scan_id != ''))) OR (user_id = 'legacy_user' AND sync_status != 'UPLOADED') ORDER BY id")
    fun observeScopedLocalAudits(currentUid: String): Flow<List<PrescriptionEntity>>

    @Query("SELECT * FROM prescriptions WHERE (user_id = :currentUid AND sync_status IN ('LOCAL_ONLY', 'PENDING', 'FAILED_REJECTED')) OR (user_id = 'legacy_user' AND sync_status != 'UPLOADED') ORDER BY id")
    suspend fun scopedNonUploadedAudits(currentUid: String): List<PrescriptionEntity>

    @Query("SELECT COUNT(*) FROM prescriptions WHERE (user_id = :currentUid AND sync_status IN ('LOCAL_ONLY', 'PENDING', 'FAILED_REJECTED')) OR (user_id = 'legacy_user' AND sync_status != 'UPLOADED')")
    fun observeTrappedCount(currentUid: String): Flow<Int>

    @Query("SELECT * FROM prescriptions WHERE (user_id = :currentUid AND sync_status IN ('LOCAL_ONLY', 'PENDING', 'FAILED_REJECTED')) OR (user_id = 'legacy_user' AND sync_status != 'UPLOADED') ORDER BY id")
    suspend fun trappedAudits(currentUid: String): List<PrescriptionEntity>

    @Query("DELETE FROM scanned_medicines WHERE prescription_id IN (:ids)")
    suspend fun deleteMedicinesForAudits(ids: List<Long>)

    @Query("DELETE FROM doctor_visits WHERE prescription_id IN (:ids)")
    suspend fun deleteVisitsForAudits(ids: List<Long>)

    @Query("DELETE FROM prescriptions WHERE id IN (:ids) AND ((user_id = :currentUid AND sync_status IN ('LOCAL_ONLY', 'PENDING', 'FAILED_REJECTED')) OR (user_id = 'legacy_user' AND sync_status != 'UPLOADED'))")
    suspend fun deleteTrappedAudits(currentUid: String, ids: List<Long>): Int

    @Query("SELECT image_path FROM prescriptions WHERE image_path != ''")
    suspend fun allReferencedImagePaths(): List<String>

    @Query("UPDATE prescriptions SET sync_status = 'FAILED_REJECTED', duplicate_approval_pending = 0 WHERE id = :id AND user_id = :currentUid AND company_id = :company AND scan_id = :scanId AND sync_status = 'PENDING'")
    suspend fun markRejected(currentUid: String, id: Long, company: String, scanId: String): Int

    /** Repair missing routing snapshot or retry a transient rejection for the signed-in owner's own scan only. */
    @Query("UPDATE prescriptions SET company_id = :company, manager_uid = :manager, creator_uid = CASE WHEN creator_uid = '' THEN :currentUid ELSE creator_uid END, creator_name = CASE WHEN creator_name = '' THEN :creatorName ELSE creator_name END, creator_territory = CASE WHEN creator_territory = '' THEN :creatorTerritory ELSE creator_territory END, scan_id = :scanId, sync_status = 'PENDING', duplicate_approval_pending = 0 WHERE id = :id AND user_id = :currentUid AND user_id != 'legacy_user' AND (creator_uid = '' OR creator_uid = :currentUid) AND restore_scan_id IS NULL AND (company_id = '' OR company_id = :company) AND (manager_uid = '' OR manager_uid = :manager) AND sync_status IN ('PENDING', 'FAILED_REJECTED')")
    suspend fun repairOrResetOwnedScan(currentUid: String, id: Long, company: String, manager: String, creatorName: String, creatorTerritory: String, scanId: String): Int

    @Query("SELECT * FROM prescriptions WHERE user_id = :currentUid AND user_id != 'legacy_user' AND (creator_uid = '' OR creator_uid = :currentUid) AND restore_scan_id IS NULL AND sync_status IN ('PENDING', 'FAILED_REJECTED') ORDER BY id ASC")
    suspend fun syncCandidates(currentUid: String): List<PrescriptionEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addDeletedScanTombstone(tombstone: DeletedScanTombstone)

    @Query("SELECT COUNT(*) FROM deleted_scan_tombstones WHERE user_id = :currentUid AND company_id = :company AND scan_id = :scanId")
    suspend fun isDeletedScan(currentUid: String, company: String, scanId: String): Int

    /** Only the creator may queue an approval update; pulled supervisor copies never do. */
    @Query("UPDATE prescriptions SET duplicate_approved = 1, duplicate_approval_pending = CASE WHEN sync_status = 'UPLOADED' AND creator_uid = :currentUid AND scan_id != '' THEN 1 ELSE 0 END WHERE user_id = :currentUid AND (creator_uid = :currentUid OR creator_uid = '') AND id = :id AND is_duplicate = 1 AND duplicate_approved = 0")
    suspend fun approveDuplicateForTesting(currentUid: String, id: Long): Int

    @Query("DELETE FROM scanned_medicines WHERE prescription_id = :id AND EXISTS (SELECT 1 FROM prescriptions p WHERE p.id = :id AND p.user_id = :currentUid)")
    suspend fun deleteOwnedMedicines(currentUid: String, id: Long)

    @Query("DELETE FROM doctor_visits WHERE prescription_id = :id AND user_id = :currentUid")
    suspend fun deleteOwnedVisits(currentUid: String, id: Long)

    @Query("DELETE FROM prescriptions WHERE id = :id AND user_id = :currentUid")
    suspend fun deleteOwnedPrescription(currentUid: String, id: Long): Int

    /** Pending new audits only; historical scans are intentionally not uploaded. */
    @Query("SELECT * FROM prescriptions WHERE user_id = :currentUid AND sync_status = 'PENDING' ORDER BY id ASC")
    suspend fun pendingUploads(currentUid: String): List<PrescriptionEntity>

    @Query("SELECT COUNT(*) FROM prescriptions WHERE user_id = :currentUid AND sync_status = 'PENDING'")
    fun observePendingUploads(currentUid: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM prescriptions WHERE user_id = :currentUid AND sync_status = 'PENDING'")
    suspend fun pendingUploadCount(currentUid: String): Int

    // Only routable outbox entries can block soft sign-out. Blank snapshots are
    // still retained locally and never gain a guessed tenant or supervisor.
    @Query("SELECT COUNT(*) FROM prescriptions WHERE user_id = :currentUid AND sync_status = 'PENDING' AND TRIM(company_id) != '' AND TRIM(manager_uid) != '' AND TRIM(scan_id) != ''")
    fun observeRoutablePendingCount(currentUid: String): Flow<Int>
    @Query("SELECT COUNT(*) FROM prescriptions WHERE user_id = :currentUid AND sync_status = 'PENDING' AND TRIM(company_id) != '' AND TRIM(manager_uid) != '' AND TRIM(scan_id) != ''")
    suspend fun routablePendingCount(currentUid: String): Int

    /** Only this account's unassigned audits are eligible; never re-route a stamped upload. */
    @Query("SELECT * FROM prescriptions WHERE user_id = :currentUid AND company_id = '' AND sync_status IN ('LOCAL_ONLY', 'PENDING') ORDER BY id")
    suspend fun claimableAudits(currentUid: String): List<PrescriptionEntity>

    @Query("SELECT COUNT(*) FROM prescriptions WHERE user_id = :currentUid AND company_id = '' AND sync_status IN ('LOCAL_ONLY', 'PENDING')")
    fun observeClaimableAudits(currentUid: String): Flow<Int>

    @Query("UPDATE prescriptions SET company_id = :company, manager_uid = CASE WHEN manager_uid = '' THEN :managerUid ELSE manager_uid END, creator_uid = CASE WHEN creator_uid = '' THEN :currentUid ELSE creator_uid END, creator_name = CASE WHEN creator_name = '' THEN :creatorName ELSE creator_name END, creator_territory = CASE WHEN creator_territory = '' THEN :creatorTerritory ELSE creator_territory END, sync_status = CASE WHEN TRIM(:managerUid) = '' AND TRIM(manager_uid) = '' THEN 'LOCAL_ONLY' ELSE 'PENDING' END, scan_id = CASE WHEN scan_id = '' THEN :newScanId ELSE scan_id END WHERE id = :id AND user_id = :currentUid AND company_id = '' AND sync_status IN ('LOCAL_ONLY', 'PENDING')")
    suspend fun assignAudit(currentUid: String, id: Long, company: String, managerUid: String, creatorName: String, creatorTerritory: String, newScanId: String): Int

    @Query("SELECT COUNT(*) FROM prescriptions WHERE user_id = :currentUid AND sync_status = 'PENDING' AND company_id = ''")
    fun observeUnroutableUploads(currentUid: String): Flow<Int>

    @Query("SELECT * FROM prescriptions WHERE user_id = :currentUid AND (creator_uid = '' OR creator_uid = :currentUid) ORDER BY created_at DESC LIMIT :limit")
    fun observeRecent(currentUid: String, limit: Int = 10): Flow<List<PrescriptionEntity>>

    @Query("SELECT COUNT(*) FROM prescriptions WHERE user_id = :currentUid AND (creator_uid = '' OR creator_uid = :currentUid) AND created_at >= :start AND created_at < :end AND (is_duplicate = 0 OR duplicate_approved = 1)")
    fun observeCountBetween(currentUid: String, start: Long, end: Long): Flow<Int>

    @Query("SELECT * FROM prescriptions WHERE user_id = :currentUid AND id = :id")
    suspend fun byId(currentUid: String, id: Long): PrescriptionEntity?

    @Query("SELECT * FROM prescriptions WHERE user_id = :currentUid AND id = :id LIMIT 1")
    fun observeById(currentUid: String, id: Long): Flow<PrescriptionEntity?>

    @Query("SELECT * FROM prescriptions WHERE user_id = :currentUid AND image_hash = :hash AND id != :excludeId LIMIT 1")
    suspend fun findByHash(currentUid: String, hash: String, excludeId: Long = -1): PrescriptionEntity?

    /**
     * Scanned items joined to their prescription, for the TRIPS portfolio
     * aggregate - the on-device equivalent of the backend's
     * `prescribed_medicines JOIN prescriptions`.
     *
     * Returns a projection rather than entities because the aggregate only needs
     * five columns and the join spans two tables.
     */
    @Query(
        """
        SELECT sm.generic AS generic,
               sm.brand_name AS brandName,
               p.territory AS territory,
               p.district AS district,
               p.created_at AS createdAt
        FROM scanned_medicines sm
        INNER JOIN prescriptions p ON sm.prescription_id = p.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since
        """
    )
    suspend fun scannedSince(currentUid: String, since: Long): List<ScannedItemRow>

    /**
     * Per-doctor prescribing volumes for the tiering matrix — `get_doctor_tiers`
     * (database.py:2361).
     *
     * Grouped by `p.doctor_id` and reading specialty / district / territory from
     * the joined `doctors` row, which is what the web does. It grouped by name
     * before the doctors table existed, and two doctors sharing a name were one
     * row here and two on the web.
     *
     * Own-brand items are matched on the first token of the officer's company,
     * exactly as `get_doctor_tiers` does with `company_name LIKE '%token%'`.
     *
     * The web's `d.*` columns are refreshed on every save, so they carry the
     * doctor's current profile rather than the first one ever recorded.
     */
    @Query(
        """
        SELECT p.doctor_name AS doctorName,
               IFNULL(p.doctor_specialty, '') AS specialty,
               IFNULL(p.district, '') AS district,
               IFNULL(p.territory, '') AS territory,
               COUNT(DISTINCT p.id) AS rx,
               COUNT(sm.id) AS items,
               IFNULL(SUM(CASE WHEN sm.company_name LIKE :ownLike THEN 1 ELSE 0 END), 0) AS ownItems
        FROM prescriptions p
        LEFT JOIN doctors d ON p.doctor_id = d.id
        LEFT JOIN scanned_medicines sm ON sm.prescription_id = p.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since AND IFNULL(p.doctor_name, '') != ''
        GROUP BY p.doctor_id
        HAVING rx >= :minRx
        ORDER BY rx DESC
        LIMIT :limit
        """
    )
    suspend fun doctorTierRows(currentUid: String,
        since: Long,
        ownLike: String,
        minRx: Int,
        limit: Int,
    ): List<DoctorTierRow>

    /** One row per scanned item, for the antibiotic stewardship aggregate. */
    @Query(
        """
        SELECT p.id AS prescriptionId,
               p.doctor_name AS doctorName,
               IFNULL(p.doctor_specialty, '') AS specialty,
               IFNULL(p.district, '') AS district,
               sm.generic AS generic,
               sm.brand_name AS brandName
        FROM scanned_medicines sm
        INNER JOIN prescriptions p ON sm.prescription_id = p.id
        LEFT JOIN doctors d ON p.doctor_id = d.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since AND IFNULL(p.doctor_name, '') != ''
        """
    )
    suspend fun stewardshipRows(currentUid: String, since: Long): List<StewardshipRow>

    /**
     * `find_off_territory_audits`: geofence failures, newest first.
     *
     * Reads `doctor_specialty` off the prescription row, and so does the backend
     * (`database.py:1782`). This is the one place the web displays the captured
     * value rather than the joined one, and it is deliberate here too: the audit
     * is a record of a scan as it happened, and showing a specialty later
     * corrected on the doctor's profile would misreport what was recorded.
     */
    @Query(
        """
        SELECT id, created_at AS createdAt, mr_id AS mrId,
               doctor_name AS doctorName, doctor_specialty AS doctorSpecialty,
               upazila, district, territory, lat, lng,
               territory_note AS territoryNote, total_medicines AS totalMedicines
        FROM prescriptions
        WHERE user_id = :currentUid AND (creator_uid = '' OR creator_uid = :currentUid) AND off_territory = 1 AND created_at >= :since
        ORDER BY created_at DESC
        LIMIT :limit
        """
    )
    suspend fun offTerritoryRows(currentUid: String, since: Long, limit: Int): List<OffTerritoryRow>

    /** `get_scan_points`: point-level scan locations for the density map. */
    @Query(
        """
        SELECT p.id AS id, p.created_at AS createdAt, p.mr_id AS mrId,
               p.doctor_name AS doctorName, p.district AS district,
               p.territory AS territory, p.lat AS lat, p.lng AS lng,
               p.off_territory AS offTerritory, CASE WHEN p.duplicate_approved = 1 THEN NULL ELSE p.duplicate_of END AS duplicateOf,
               (SELECT COUNT(*) FROM scanned_medicines sm
                 WHERE sm.prescription_id = p.id) AS items
        FROM prescriptions p
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND p.created_at >= :since
        ORDER BY p.id DESC
        LIMIT :limit
        """
    )
    suspend fun scanPointRows(currentUid: String, since: Long, limit: Int): List<ScanPointRow>

    /** `get_rsm_trends`: one row per scanned item with its captured company. */
    @Query(
        """
        SELECT p.created_at AS createdAt, sm.company_name AS companyName
        FROM prescriptions p
        LEFT JOIN scanned_medicines sm ON sm.prescription_id = p.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since
        """
    )
    suspend fun trendRows(currentUid: String, since: Long): List<TrendItemRow>

    /**
     * `get_target_progress`: this calendar month's captured count per brand.
     *
     * Grouped case-insensitively to match the Python's `brand_name = ? COLLATE
     * NOCASE`; the caller looks rows up by lowercased target brand.
     */
    @Query(
        """
        SELECT sm.brand_name AS brand, COUNT(*) AS captured
        FROM scanned_medicines sm
        INNER JOIN prescriptions p ON sm.prescription_id = p.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since AND p.created_at < :until
        GROUP BY sm.brand_name COLLATE NOCASE
        """
    )
    fun observeBrandCapturedRows(currentUid: String, since: Long, until: Long): Flow<List<BrandCapturedRow>>

    /** Dashboard counts prescriptions, not duplicate medicine lines within one scan. */
    @Query(
        """
        SELECT TRIM(sm.brand_name) AS brand, COUNT(DISTINCT p.id) AS captured
        FROM scanned_medicines sm
        INNER JOIN prescriptions p ON sm.prescription_id = p.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since AND p.created_at < :until
          AND TRIM(sm.brand_name) != ''
        GROUP BY TRIM(sm.brand_name) COLLATE NOCASE
        """
    )
    fun observeDashboardBrandScans(currentUid: String, since: Long, until: Long): Flow<List<BrandCapturedRow>>

    @Query("""SELECT p.doctor_name AS name, p.doctor_specialty AS specialty FROM prescriptions p
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid)
          AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since AND p.created_at < :until
          AND TRIM(IFNULL(p.doctor_name, '')) != '' ORDER BY p.created_at DESC, p.id DESC""")
    fun observeWeeklyDoctorSnapshots(currentUid: String, since: Long, until: Long): Flow<List<DoctorNameSnapshot>>

    /** One saved prescription is one scan; unnamed doctors are not ranked. */
    @Query(
        """
        SELECT TRIM(p.doctor_name) AS name, COUNT(*) AS count
        FROM prescriptions p
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since AND p.created_at < :until
          AND TRIM(IFNULL(p.doctor_name, '')) != ''
        GROUP BY TRIM(p.doctor_name) COLLATE NOCASE
        ORDER BY count DESC, name COLLATE NOCASE ASC
        LIMIT 3
        """
    )
    fun observeDashboardTopDoctors(currentUid: String, since: Long, until: Long): Flow<List<DrillCountRow>>

    /**
     * `get_geo_heatmap`: prescriptions aggregated by district + upazila with the
     * own/competitor split, for the territory penetration map.
     */
    @Query(
        """
        SELECT p.district AS district, p.upazila AS upazila, p.territory AS territory,
               p.lat AS lat, p.lng AS lng,
               COUNT(DISTINCT p.id) AS rx,
               COUNT(sm.id) AS items,
               IFNULL(SUM(CASE WHEN sm.company_name LIKE :ownLike THEN 1 ELSE 0 END), 0) AS ownItems
        FROM prescriptions p
        LEFT JOIN scanned_medicines sm ON sm.prescription_id = p.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since AND IFNULL(p.district, '') != ''
        GROUP BY p.district, p.upazila
        ORDER BY items DESC
        """
    )
    suspend fun geoRegionRows(currentUid: String, since: Long, ownLike: String): List<GeoRegionRow>

    // ---- Analytics aggregates ------------------------------------------

    @Query(
        // `p.id`, not `id`: joining `doctors` puts a second `id` in scope and
        // SQLite rejects an unqualified one as ambiguous.
        "SELECT COUNT(DISTINCT p.id) FROM prescriptions p " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id " +
            "WHERE p.created_at >= :since" + RX_FILTER_SQL
    )
    suspend fun prescriptionCountSince(currentUid: String,
        since: Long,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): Int

    @Query(
        "SELECT COUNT(DISTINCT p.id) FROM prescriptions p " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id " +
            "WHERE p.created_at >= :from AND p.created_at < :to" + RX_FILTER_SQL
    )
    suspend fun prescriptionCountBetween(currentUid: String,
        from: Long,
        to: Long,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): Int

    @Query("SELECT COUNT(DISTINCT p.id) FROM prescriptions p " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id WHERE 1=1" + RX_FILTER_SQL)
    suspend fun prescriptionCountAll(currentUid: String,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): Int

    @Query(
        "SELECT COUNT(*) FROM scanned_medicines sm " +
            "INNER JOIN prescriptions p ON sm.prescription_id = p.id " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id " +
            "WHERE TRIM(IFNULL(sm.company_name, '')) != '' AND sm.company_name NOT LIKE '%Unknown%' AND sm.company_name NOT LIKE '%Live search failed%' AND p.created_at >= :since" + RX_FILTER_SQL
    )
    suspend fun itemCountSince(currentUid: String,
        since: Long,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): Int

    @Query(
        "SELECT COUNT(*) FROM scanned_medicines sm " +
            "INNER JOIN prescriptions p ON sm.prescription_id = p.id " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id " +
            "WHERE COALESCE((SELECT canonical_company_id FROM manufacturer_aliases WHERE alias_string = TRIM(sm.company_name) COLLATE NOCASE LIMIT 1), TRIM(sm.company_name)) = TRIM(:ownLike) COLLATE NOCASE AND TRIM(IFNULL(sm.company_name, '')) != '' AND sm.company_name NOT LIKE '%Unknown%' AND sm.company_name NOT LIKE '%Live search failed%' AND p.created_at >= :since" + RX_FILTER_SQL
    )
    suspend fun ownItemCountSince(currentUid: String,
        since: Long,
        ownLike: String,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): Int

    @Query(
        "SELECT COUNT(*) FROM scanned_medicines sm " +
            "INNER JOIN prescriptions p ON sm.prescription_id = p.id " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id " +
            "WHERE COALESCE((SELECT canonical_company_id FROM manufacturer_aliases WHERE alias_string = TRIM(sm.company_name) COLLATE NOCASE LIMIT 1), TRIM(sm.company_name)) = TRIM(:ownLike) COLLATE NOCASE AND TRIM(IFNULL(sm.company_name, '')) != '' AND sm.company_name NOT LIKE '%Unknown%' AND sm.company_name NOT LIKE '%Live search failed%' " +
            "AND p.created_at >= :from AND p.created_at < :to" + RX_FILTER_SQL
    )
    suspend fun ownItemCountBetween(currentUid: String,
        from: Long,
        to: Long,
        ownLike: String,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): Int

    @Query(
        "SELECT COUNT(*) FROM scanned_medicines sm " +
            "INNER JOIN prescriptions p ON sm.prescription_id = p.id " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id " +
            "WHERE TRIM(IFNULL(sm.company_name, '')) != '' AND sm.company_name NOT LIKE '%Unknown%' AND sm.company_name NOT LIKE '%Live search failed%' AND p.created_at >= :from AND p.created_at < :to" + RX_FILTER_SQL
    )
    suspend fun itemCountBetween(currentUid: String,
        from: Long,
        to: Long,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): Int

    @Query(
        "SELECT sm.brand_name AS brandName, CASE WHEN COUNT(DISTINCT COALESCE((SELECT canonical_company_id FROM manufacturer_aliases WHERE alias_string = TRIM(sm.company_name) COLLATE NOCASE LIMIT 1), TRIM(sm.company_name)) COLLATE NOCASE) = 1 THEN MIN(COALESCE((SELECT canonical_company_id FROM manufacturer_aliases WHERE alias_string = TRIM(sm.company_name) COLLATE NOCASE LIMIT 1), TRIM(sm.company_name))) ELSE '' END AS companyName, COUNT(*) AS count " +
            "FROM scanned_medicines sm " +
            "INNER JOIN prescriptions p ON sm.prescription_id = p.id " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id " +
            "WHERE TRIM(IFNULL(sm.brand_name, '')) != '' AND TRIM(IFNULL(sm.company_name, '')) != '' AND sm.company_name NOT LIKE '%Unknown%' AND sm.company_name NOT LIKE '%Live search failed%' AND p.created_at >= :since " +
            RX_FILTER_SQL +
            " GROUP BY sm.brand_name ORDER BY count DESC LIMIT 1"
    )
    suspend fun topBrandRow(currentUid: String,
        since: Long,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): TopBrandRow?

    @Query(
        "SELECT COUNT(DISTINCT p.doctor_name) FROM prescriptions p " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id " +
            "WHERE p.created_at >= :since AND IFNULL(p.doctor_name, '') != ''" + RX_FILTER_SQL
    )
    suspend fun activeDoctorCount(currentUid: String,
        since: Long,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): Int

    @Query(
        "SELECT COUNT(DISTINCT p.doctor_name) FROM prescriptions p " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id " +
            "WHERE IFNULL(p.doctor_name, '') != ''" + RX_FILTER_SQL
    )
    suspend fun allDoctorCount(currentUid: String,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): Int

    // ─── Drill-down (web: get_company_drilldown / get_brand_doctors) ───────────
    //
    // These three mirror database.py:1166-1195. They reuse RX_FILTER_SQL, which is
    // what makes the drill-down inherit the filter bar's dimensions for free: the
    // web passes the same district / territory / specialty / mr_id / days into
    // `_filter_sql`, so the two cannot drift.

    /**
     * Every captured item for one company in the current filter.
     *
     * Android-only: the web has no such query, because it reports the sum of the
     * top-`limit` generic counts and calls that the total (database.py:1197).
     * That number understates the company as soon as it has more distinct
     * generics than the limit, so this gives the label something true to say and
     * the two figures are shown together rather than one replacing the other.
     */
    @Query(
        "SELECT COUNT(*) FROM scanned_medicines sm " +
            "INNER JOIN prescriptions p ON sm.prescription_id = p.id " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id " +
            "WHERE COALESCE((SELECT canonical_company_id FROM manufacturer_aliases WHERE alias_string = TRIM(sm.company_name) COLLATE NOCASE LIMIT 1), TRIM(sm.company_name)) = TRIM(:company) COLLATE NOCASE AND p.created_at >= :since" + RX_FILTER_SQL
    )
    suspend fun companyItemCount(currentUid: String,
        company: String,
        since: Long,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): Int

    /** Top generics for one company — the web's `generics` array. */
    @Query(
        "SELECT CASE WHEN IFNULL(sm.generic, '') = '' THEN 'Unspecified' ELSE sm.generic END AS name, " +
            "COUNT(*) AS count " +
            "FROM scanned_medicines sm " +
            "INNER JOIN prescriptions p ON sm.prescription_id = p.id " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id " +
            "WHERE COALESCE((SELECT canonical_company_id FROM manufacturer_aliases WHERE alias_string = TRIM(sm.company_name) COLLATE NOCASE LIMIT 1), TRIM(sm.company_name)) = TRIM(:company) COLLATE NOCASE AND p.created_at >= :since" + RX_FILTER_SQL +
            // The CASE is repeated rather than aliased: SQLite resolves an output
            // alias in GROUP BY, but Room's compile-time validator parses the
            // statement against the entity schema and may not, and there is no
            // compiler here to find out. Spelled out, `name` is only ever an
            // output label.
            " GROUP BY CASE WHEN IFNULL(sm.generic, '') = '' THEN 'Unspecified' " +
            "ELSE sm.generic END ORDER BY count DESC LIMIT :limit"
    )
    suspend fun companyGenerics(currentUid: String,
        company: String,
        since: Long,
        limit: Int,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): List<DrillCountRow>

    /** Top brands for one company — the web's `brands` array. */
    @Query(
        "SELECT CASE WHEN IFNULL(sm.brand_name, '') = '' THEN 'Unspecified' ELSE sm.brand_name END AS name, " +
            "COUNT(*) AS count " +
            "FROM scanned_medicines sm " +
            "INNER JOIN prescriptions p ON sm.prescription_id = p.id " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id " +
            "WHERE COALESCE((SELECT canonical_company_id FROM manufacturer_aliases WHERE alias_string = TRIM(sm.company_name) COLLATE NOCASE LIMIT 1), TRIM(sm.company_name)) = TRIM(:company) COLLATE NOCASE AND p.created_at >= :since" + RX_FILTER_SQL +
            " GROUP BY CASE WHEN IFNULL(sm.brand_name, '') = '' THEN 'Unspecified' " +
            "ELSE sm.brand_name END ORDER BY count DESC LIMIT :limit"
    )
    suspend fun companyBrands(currentUid: String,
        company: String,
        since: Long,
        limit: Int,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): List<DrillCountRow>

    /**
     * Top prescribing doctors for one company — the web's `doctors` array.
     *
     * Blank doctor names are excluded rather than grouped into one "Unknown"
     * bucket, matching the web's `IFNULL(p.doctor_name,'')!=''` guard: an
     * unnamed prescription is not a doctor who prescribed.
     */
    @Query(
        "SELECT p.doctor_name AS name, COUNT(*) AS count " +
            "FROM scanned_medicines sm " +
            "INNER JOIN prescriptions p ON sm.prescription_id = p.id " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id " +
            "WHERE COALESCE((SELECT canonical_company_id FROM manufacturer_aliases WHERE alias_string = TRIM(sm.company_name) COLLATE NOCASE LIMIT 1), TRIM(sm.company_name)) = TRIM(:company) COLLATE NOCASE AND p.created_at >= :since " +
            "AND IFNULL(p.doctor_name, '') != ''" + RX_FILTER_SQL +
            " GROUP BY p.doctor_name ORDER BY count DESC LIMIT :limit"
    )
    suspend fun companyDoctors(currentUid: String,
        company: String,
        since: Long,
        limit: Int,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): List<DrillCountRow>

    /** Brand detail uses the same identified-company population as the bar chart. */
    @Query("SELECT COUNT(*) FROM scanned_medicines sm INNER JOIN prescriptions p ON sm.prescription_id = p.id " +
        "LEFT JOIN doctors d ON p.doctor_id = d.id WHERE sm.brand_name = :brand " +
        "AND TRIM(IFNULL(sm.company_name, '')) != '' AND sm.company_name NOT LIKE '%Unknown%' AND sm.company_name NOT LIKE '%Live search failed%' " +
        "AND p.created_at >= :since" + RX_FILTER_SQL)
    suspend fun brandIdentifiedCount(currentUid: String, brand: String, since: Long, district: String?, territory: String?,
        specialty: String?, mrId: String?, source: String?): Int

    /**
     * Which doctors prescribed a brand — `get_brand_doctors` (database.py:1209).
     *
     * Grouped by `p.doctor_id`, the web's own key. This is the reason the
     * `doctors` table exists: grouping by name merged two doctors who share one
     * into a single row.
     *
     * Two details copied from the web deliberately rather than improved on:
     *
     * - `p.doctor_name` is selected alongside `GROUP BY p.doctor_id`, so it is a
     *   bare column and SQLite returns an arbitrary row's value for the group.
     *   The web does exactly this; the name shown is the one the doctor was
     *   labelled with on whichever visit SQLite picked. Reading the name from the
     *   joined `doctors` row would be tidier and would *not* be the same output.
     * - NULL `doctor_id` groups together, because SQLite treats nulls as equal in
     *   GROUP BY — so every unattributable prescription becomes one "Unknown"
     *   row, which is what the web's null `doctor_id` does too.
     *
     * `lastSeen` is `MAX(p.created_at)`, the web's "Times" column.
     */
    @Query(
        "SELECT CASE WHEN IFNULL(p.doctor_name, '') = '' THEN 'Unknown' ELSE p.doctor_name END AS doctorName, " +
            "CASE WHEN IFNULL(p.doctor_specialty, '') = '' THEN 'General' ELSE p.doctor_specialty END AS specialty, " +
            "CASE WHEN IFNULL(p.chamber, '') = '' THEN 'N/A' ELSE p.chamber END AS chamber, " +
            "COUNT(*) AS count, MAX(p.created_at) AS lastSeen " +
            "FROM scanned_medicines sm " +
            "INNER JOIN prescriptions p ON sm.prescription_id = p.id " +
            "LEFT JOIN doctors d ON p.doctor_id = d.id " +
            "WHERE sm.brand_name = :brand AND TRIM(IFNULL(sm.company_name, '')) != '' AND sm.company_name NOT LIKE '%Unknown%' AND sm.company_name NOT LIKE '%Live search failed%' AND p.created_at >= :since" + RX_FILTER_SQL +
            " GROUP BY p.doctor_id ORDER BY count DESC LIMIT :limit"
    )
    suspend fun brandDoctors(currentUid: String,
        brand: String,
        since: Long,
        limit: Int,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): List<BrandDoctorRow>

    /**
     * Rows behind the web's `/api/export/recent-medicines.csv` (main.py:840).
     *
     * `companyVerified` is a Boolean onto an INTEGER column, which Room maps
     * directly; no converter is involved. Ordered newest-first so a truncated
     * export keeps the most recent work, matching the web's
     * `get_recent_scanned_medicines` ordering.
     *
     * The filter clauses are spelled out here instead of appending
     * [RX_FILTER_SQL], because this is the one endpoint the web backs with the
     * denormalised `recent_scanned_medicines` row rather than with a join.
     * `get_recent_scanned_medicines` filters its own `district` / `territory` /
     * `specialty` columns -- the values written at scan time -- so the specialty
     * here is `p.doctor_specialty`, not the joined `p.doctor_specialty`. Filtering on the
     * doctor's current profile would select rows whose printed specialty
     * disagrees with the filter that selected them, and would export a scan as a
     * specialty it did not record.
     *
     * `p.district`, `p.territory` and `p.mr_id` are already the captured values,
     * so only the specialty differs from the shared fragment.
     *
     * **`source` is applied here and not on the web.** The web's export button
     * sends `source=` (`index.html:2265`) and `/api/export/recent-medicines.csv`
     * never declares the parameter, so Flask drops it and a source-filtered
     * dashboard exports every source with no error. See
     * `agent/findings/2026-09-26-web-export-source.md`. Android honours the filter
     * it is showing rather than reproducing that; the missing web parameter is
     * logged to be fixed at the source instead.
     */
    @Query(
        "SELECT p.created_at AS createdAt, p.mr_id AS mrId, p.doctor_name AS doctorName, " +
            "p.doctor_specialty AS doctorSpecialty, sm.brand_name AS brandName, " +
            "sm.generic AS generic, sm.company_name AS companyName, " +
            "sm.dosage_form AS dosageForm, sm.strength AS strength, sm.dosage AS dosage, " +
            "sm.confidence_score AS confidenceScore, " +
            "sm.company_verified AS companyVerified, p.district AS district, " +
            "p.upazila AS upazila, p.territory AS territory, p.id AS prescriptionId " +
            "FROM scanned_medicines sm " +
            "INNER JOIN prescriptions p ON sm.prescription_id = p.id " +
            "WHERE p.created_at >= :since" + RX_FILTER_SQL_SNAPSHOT +
            " ORDER BY p.created_at DESC, sm.id DESC LIMIT :limit"
    )
    suspend fun recentMedicineExportRows(currentUid: String,
        since: Long,
        limit: Int,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): List<RecentMedicineRow>

    @Query("""
        SELECT p.created_at AS createdAt, p.doctor_name AS doctorName,
               IFNULL(p.doctor_specialty, '') AS specialty,
               COALESCE(NULLIF(sm.brand_name, ''), sm.generic, '') AS medicine,
               IFNULL(sm.company_name, '') AS manufacturer
        FROM prescriptions p LEFT JOIN scanned_medicines sm ON sm.prescription_id = p.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1)
        ORDER BY p.created_at DESC, p.id DESC, sm.line_number ASC
    """)
    suspend fun scanExportRows(currentUid: String): List<ScanExportRow>

    /** Widget A: most prescribed brands. */
    @Query(
        """
        SELECT sm.brand_name AS brandName, MIN(sm.generic) AS generic,
               CASE WHEN COUNT(DISTINCT COALESCE((SELECT canonical_company_id FROM manufacturer_aliases WHERE alias_string = TRIM(sm.company_name) COLLATE NOCASE LIMIT 1), TRIM(sm.company_name)) COLLATE NOCASE) = 1 THEN MIN(COALESCE((SELECT canonical_company_id FROM manufacturer_aliases WHERE alias_string = TRIM(sm.company_name) COLLATE NOCASE LIMIT 1), TRIM(sm.company_name))) ELSE '' END AS companyName, COUNT(*) AS captureCount
        FROM scanned_medicines sm
        INNER JOIN prescriptions p ON sm.prescription_id = p.id
        LEFT JOIN doctors d ON p.doctor_id = d.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since
          AND TRIM(IFNULL(sm.company_name, '')) != '' AND sm.company_name NOT LIKE '%Unknown%' AND sm.company_name NOT LIKE '%Live search failed%' AND TRIM(IFNULL(sm.brand_name, '')) != ''
          AND (:district IS NULL OR :district = '' OR p.district = :district)
          AND (:territory IS NULL OR :territory = '' OR p.territory = :territory)
          AND (:specialty IS NULL OR :specialty = '' OR p.doctor_specialty = :specialty)
          AND (:mrId IS NULL OR :mrId = '' OR p.mr_id = :mrId)
          AND (:source IS NULL OR :source = '' OR p.prescription_source = :source)
        GROUP BY sm.brand_name
        ORDER BY captureCount DESC
        LIMIT :limit
        """
    )
    suspend fun mostPrescribedRows(currentUid: String,
        since: Long,
        limit: Int,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): List<MostPrescribedRow>

    /** Widget B: company share of voice, before the Others bucket is formed. */
    @Query(
        """
        SELECT COALESCE((SELECT canonical_company_id FROM manufacturer_aliases WHERE alias_string = TRIM(sm.company_name) COLLATE NOCASE LIMIT 1), TRIM(sm.company_name)) AS companyName, COUNT(*) AS count
        FROM scanned_medicines sm
        INNER JOIN prescriptions p ON sm.prescription_id = p.id
        LEFT JOIN doctors d ON p.doctor_id = d.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND TRIM(IFNULL(sm.company_name, '')) != ''
          AND sm.company_name NOT LIKE '%Unknown%'
          AND sm.company_name NOT LIKE '%Live search failed%'
          AND p.created_at >= :since
          AND (:district IS NULL OR :district = '' OR p.district = :district)
          AND (:territory IS NULL OR :territory = '' OR p.territory = :territory)
          AND (:specialty IS NULL OR :specialty = '' OR p.doctor_specialty = :specialty)
          AND (:mrId IS NULL OR :mrId = '' OR p.mr_id = :mrId)
          AND (:source IS NULL OR :source = '' OR p.prescription_source = :source)
        GROUP BY COALESCE((SELECT canonical_company_id FROM manufacturer_aliases WHERE alias_string = TRIM(sm.company_name) COLLATE NOCASE LIMIT 1), TRIM(sm.company_name)) COLLATE NOCASE
        ORDER BY count DESC
        """
    )
    suspend fun companyShareRows(currentUid: String,
        since: Long,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): List<CompanyShareRow>

    /** Fetch eligible scoped snapshots before name grouping and pagination. */
    @Transaction
    @Query("""SELECT p.* FROM prescriptions p
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid)
          AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since
          AND (:district IS NULL OR :district = '' OR p.district = :district)
          AND (:territory IS NULL OR :territory = '' OR p.territory = :territory)
          AND (:specialty IS NULL OR :specialty = '' OR p.doctor_specialty = :specialty)
          AND (:mrId IS NULL OR :mrId = '' OR p.mr_id = :mrId)
          AND (:source IS NULL OR :source = '' OR p.prescription_source = :source)
        ORDER BY p.created_at DESC, p.id DESC""")
    suspend fun doctorLeaderEvents(currentUid: String, since: Long, district: String?, territory: String?, specialty: String?,
        mrId: String?, source: String?): List<AuditFeedEvent>

    /** Inclusive audit history; filtering by normalized name happens after account scoping. */
    @Transaction
    @Query("""SELECT p.* FROM prescriptions p
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid)
          AND (:chamber = 'ALL' OR (:chamber = 'HOSPITAL' AND IFNULL(p.prescription_source, '') LIKE '%hospital%')
            OR (:chamber = 'PRIVATE' AND IFNULL(p.prescription_source, '') NOT LIKE '%hospital%'))
        ORDER BY p.created_at DESC, p.id DESC""")
    fun observeGroupedDoctorAudit(currentUid: String, chamber: String): Flow<List<AuditFeedEvent>>

    /** Strategy ordering is computed across the filtered population before pagination. */
    @Query("""
        WITH filtered AS (
            SELECT p.* FROM prescriptions p
            WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since
              AND (:specialtyFilter = '' OR p.doctor_specialty = :specialtyFilter COLLATE NOCASE)
          AND (:searchQuery = '' OR IFNULL(p.doctor_name, '') LIKE '%' || :searchQuery || '%')
          AND (:district IS NULL OR :district = '' OR p.district = :district)
              AND (:territory IS NULL OR :territory = '' OR p.territory = :territory)
              AND (:specialty IS NULL OR :specialty = '' OR p.doctor_specialty = :specialty)
              AND (:mrId IS NULL OR :mrId = '' OR p.mr_id = :mrId)
              AND (:source IS NULL OR :source = '' OR p.prescription_source = :source)
        ), rx_totals AS (
            SELECT f.id AS rxId, f.doctor_id AS doctorId, COUNT(sm.id) AS itemCount
            FROM filtered f LEFT JOIN scanned_medicines sm ON sm.prescription_id = f.id GROUP BY f.id
        ), competitor_counts AS (
            SELECT f.doctor_id AS doctorId, TRIM(sm.company_name) AS company, COUNT(*) AS itemCount
            FROM filtered f JOIN scanned_medicines sm ON sm.prescription_id = f.id
            WHERE TRIM(:ownCompany) != '' AND TRIM(IFNULL(sm.company_name, '')) != ''
              AND TRIM(sm.company_name) != TRIM(:ownCompany) COLLATE NOCASE
              AND LOWER(TRIM(sm.company_name)) NOT IN ('unknown', 'n/a', 'none', 'live search failed')
            GROUP BY f.doctor_id, TRIM(sm.company_name) COLLATE NOCASE
        )
        SELECT f.doctor_name AS doctorName, IFNULL(f.chamber, '') AS chamber,
               IFNULL(f.doctor_specialty, '') AS specialty,
               IFNULL(f.district, '') AS district, IFNULL(f.territory, '') AS territory,
               COUNT(DISTINCT f.id) AS prescriptions,
               SUM(CASE WHEN sm.id IS NOT NULL THEN 1 ELSE 0 END) AS totalMeds,
               IFNULL(SUM(CASE WHEN sm.company_name LIKE :ownLike THEN 1 ELSE 0 END), 0) AS ownMeds,
               CASE WHEN TRIM(:ownCompany) = '' THEN NULL ELSE
                   COUNT(DISTINCT CASE WHEN TRIM(IFNULL(sm.company_name, '')) = TRIM(:ownCompany) COLLATE NOCASE THEN f.id END)
               END AS brandMatchRx, f.doctor_id AS doctorId,
               (SELECT AVG(1.0 * (SELECT COUNT(*) FROM scanned_medicines c
                    WHERE c.prescription_id = rt.rxId AND TRIM(IFNULL(c.company_name, '')) =
                        (SELECT cc.company FROM competitor_counts cc WHERE cc.doctorId IS f.doctor_id
                         ORDER BY cc.itemCount DESC, cc.company COLLATE NOCASE ASC LIMIT 1) COLLATE NOCASE) / rt.itemCount)
                FROM rx_totals rt WHERE rt.doctorId IS f.doctor_id AND rt.itemCount > 0) AS attackShare
        FROM filtered f LEFT JOIN scanned_medicines sm ON sm.prescription_id = f.id
        GROUP BY f.doctor_id
        ORDER BY CASE WHEN :sortMode = 'ATTACK' THEN IFNULL(attackShare, 0.0) END DESC,
                 CASE WHEN :sortMode = 'DEFEND' THEN IFNULL(brandMatchRx, 0) END DESC,
                 prescriptions DESC, IFNULL(f.doctor_name, '') COLLATE NOCASE ASC, f.doctor_id ASC
        LIMIT :limit OFFSET :offset
    """)
    suspend fun doctorLeaderRows(currentUid: String, since: Long, ownLike: String, ownCompany: String,
        limit: Int, offset: Int, district: String?, territory: String?, specialty: String?, mrId: String?,
        source: String?, searchQuery: String, specialtyFilter: String, sortMode: String): List<DoctorLeaderRow2>

    /** Medicine counts per prescription and company for the displayed doctor page. */
    @Query("""
        SELECT p.doctor_id AS doctorId, p.id AS prescriptionId,
               IFNULL(sm.company_name, '') AS company, COUNT(sm.id) AS medicineCount
        FROM prescriptions p LEFT JOIN scanned_medicines sm ON sm.prescription_id = p.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since
          AND (p.doctor_id IN (:doctorIds) OR (:includeUnassigned = 1 AND p.doctor_id IS NULL))
          AND (:specialtyFilter = '' OR p.doctor_specialty = :specialtyFilter COLLATE NOCASE)
          AND (:searchQuery = '' OR IFNULL(p.doctor_name, '') LIKE '%' || :searchQuery || '%')
          AND (:district IS NULL OR :district = '' OR p.district = :district)
          AND (:territory IS NULL OR :territory = '' OR p.territory = :territory)
          AND (:specialty IS NULL OR :specialty = '' OR p.doctor_specialty = :specialty)
          AND (:mrId IS NULL OR :mrId = '' OR p.mr_id = :mrId)
          AND (:source IS NULL OR :source = '' OR p.prescription_source = :source)
        GROUP BY p.id, IFNULL(sm.company_name, '') COLLATE NOCASE
    """)
    suspend fun doctorLeaderIntelligence(currentUid: String, since: Long, doctorIds: List<Long>,
        includeUnassigned: Boolean, district: String?, territory: String?, specialty: String?,
        mrId: String?, source: String?, searchQuery: String, specialtyFilter: String): List<DoctorPrescriptionCompanyCount>

    @Query("""
        SELECT COUNT(*) FROM (SELECT p.doctor_id FROM prescriptions p
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since
          AND (:specialtyFilter = '' OR p.doctor_specialty = :specialtyFilter COLLATE NOCASE)
          AND (:searchQuery = '' OR IFNULL(p.doctor_name, '') LIKE '%' || :searchQuery || '%')
          AND (:district IS NULL OR :district = '' OR p.district = :district)
          AND (:territory IS NULL OR :territory = '' OR p.territory = :territory)
          AND (:specialty IS NULL OR :specialty = '' OR p.doctor_specialty = :specialty)
          AND (:mrId IS NULL OR :mrId = '' OR p.mr_id = :mrId)
          AND (:source IS NULL OR :source = '' OR p.prescription_source = :source)
        GROUP BY p.doctor_id)
    """)
    suspend fun doctorLeaderTotal(currentUid: String, since: Long, district: String?, territory: String?,
        specialty: String?, mrId: String?, source: String?, searchQuery: String, specialtyFilter: String): Int

    /** Medicine drill-down uses the same account, period and filters as the selected row. */
    @Query("""
        SELECT CASE WHEN TRIM(IFNULL(sm.brand_name, '')) = '' THEN 'Unidentified medicine' ELSE TRIM(sm.brand_name) END AS brand,
               IFNULL(sm.company_name, '') AS company, COUNT(*) AS count
        FROM prescriptions p JOIN scanned_medicines sm ON sm.prescription_id = p.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.doctor_id IS :doctorId AND p.created_at >= :since
          AND (:specialtyFilter = '' OR p.doctor_specialty = :specialtyFilter COLLATE NOCASE)
          AND (:searchQuery = '' OR IFNULL(p.doctor_name, '') LIKE '%' || :searchQuery || '%')
          AND (:district IS NULL OR :district = '' OR p.district = :district)
          AND (:territory IS NULL OR :territory = '' OR p.territory = :territory)
          AND (:specialty IS NULL OR :specialty = '' OR p.doctor_specialty = :specialty)
          AND (:mrId IS NULL OR :mrId = '' OR p.mr_id = :mrId)
          AND (:source IS NULL OR :source = '' OR p.prescription_source = :source)
        GROUP BY TRIM(sm.brand_name) COLLATE NOCASE, TRIM(IFNULL(sm.company_name, '')) COLLATE NOCASE
        ORDER BY count DESC, brand COLLATE NOCASE ASC, company COLLATE NOCASE ASC
    """)
    suspend fun doctorLeaderMedicines(currentUid: String, doctorId: Long?, since: Long, district: String?,
        territory: String?, specialty: String?, mrId: String?, source: String?, searchQuery: String,
        specialtyFilter: String): List<DoctorBrandCount>

    /**
     * The Live Recent Scans feed: newest scanned item first, with its Rx context.
     *
     * `doctor_specialty` is the prescription's own value, matching the backend's
     * feed, which reads the denormalised `recent_scanned_medicines` row written
     * at scan time (`database.py:1329`). The feed reports what was captured.
     */
    @Query(
        """
        SELECT p.created_at AS createdAt,
               IFNULL(p.prescription_source, '') AS prescriptionSource,
               p.doctor_name AS doctorName,
               IFNULL(p.doctor_specialty, '') AS doctorSpecialty,
               IFNULL(p.district, '') AS district, IFNULL(p.upazila, '') AS upazila,
               sm.brand_name AS brandName, sm.company_name AS companyName,
               sm.company_verified AS companyVerified,
               sm.confidence_score AS confidenceScore
        FROM scanned_medicines sm
        INNER JOIN prescriptions p ON sm.prescription_id = p.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid)
        ORDER BY p.created_at DESC, sm.id DESC
        LIMIT :limit
        """
    )
    suspend fun liveScanRows(currentUid: String, limit: Int): List<LiveScanFeedRow>

    /** Page parent prescriptions before loading medicines, including empty and legacy scans. */
    @Transaction
    @Query("""
        SELECT p.* FROM prescriptions p
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid)
          AND (:doctorSelected = 0 OR p.doctor_id IS :doctorId)
          AND (:chamber = 'ALL' OR (:chamber = 'HOSPITAL' AND IFNULL(p.prescription_source, '') LIKE '%hospital%')
               OR (:chamber = 'PRIVATE' AND IFNULL(p.prescription_source, '') NOT LIKE '%hospital%'))
        ORDER BY p.created_at DESC, p.id DESC LIMIT :limit OFFSET :offset
    """)
    fun observeAuditFeed(currentUid: String, chamber: String, limit: Int, offset: Int, doctorSelected: Boolean, doctorId: Long?): Flow<List<AuditFeedEvent>>

    @Query("""
        SELECT COUNT(*) FROM prescriptions p
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid)
          AND (:doctorSelected = 0 OR p.doctor_id IS :doctorId)
          AND (:chamber = 'ALL' OR (:chamber = 'HOSPITAL' AND IFNULL(p.prescription_source, '') LIKE '%hospital%')
               OR (:chamber = 'PRIVATE' AND IFNULL(p.prescription_source, '') NOT LIKE '%hospital%'))
    """)
    fun observeAuditFeedCount(currentUid: String, chamber: String, doctorSelected: Boolean, doctorId: Long?): Flow<Int>

    @Query("""
        SELECT p.doctor_specialty AS specialty, IFNULL(sm.company_name, '') AS company, COUNT(*) AS count
        FROM scanned_medicines sm INNER JOIN prescriptions p ON sm.prescription_id = p.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND p.created_at >= :since AND IFNULL(p.doctor_specialty, '') != ''
          AND (:district IS NULL OR :district = '' OR p.district = :district)
          AND (:territory IS NULL OR :territory = '' OR p.territory = :territory)
          AND (:specialty IS NULL OR :specialty = '' OR p.doctor_specialty = :specialty)
          AND (:mrId IS NULL OR :mrId = '' OR p.mr_id = :mrId)
          AND (:source IS NULL OR :source = '' OR p.prescription_source = :source)
        GROUP BY p.doctor_specialty, IFNULL(sm.company_name, '')
        ORDER BY p.doctor_specialty
    """)
    suspend fun specialtyCompanyCounts(currentUid: String, since: Long, district: String?, territory: String?,
        specialty: String?, mrId: String?, source: String?): List<SpecialtyCompanyCount>

    /** Widget D: generic counts by the specialty captured with this user's scan. */
    @Query(
        """
        SELECT IFNULL(p.doctor_specialty, '') AS specialty,
               sm.generic AS generic,
               COUNT(*) AS count
        FROM scanned_medicines sm
        INNER JOIN prescriptions p ON sm.prescription_id = p.id
        LEFT JOIN doctors d ON p.doctor_id = d.id
        WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND (p.is_duplicate = 0 OR p.duplicate_approved = 1) AND sm.generic != '' AND IFNULL(p.doctor_specialty, '') != ''
          AND (:district IS NULL OR :district = '' OR p.district = :district)
          AND (:territory IS NULL OR :territory = '' OR p.territory = :territory)
          AND (:specialty IS NULL OR :specialty = '' OR p.doctor_specialty = :specialty)
          AND (:mrId IS NULL OR :mrId = '' OR p.mr_id = :mrId)
          AND (:source IS NULL OR :source = '' OR p.prescription_source = :source)
        GROUP BY p.doctor_specialty, sm.generic
        ORDER BY p.doctor_specialty, count DESC
        """
    )
    suspend fun genericMatrixRows(currentUid: String,
        district: String?,
        territory: String?,
        specialty: String?,
        mrId: String?,
        source: String?,
    ): List<GenericMatrixRow>

    /** `get_filter_options`: distinct values actually present in the data. */
    @Query(
        "SELECT DISTINCT district FROM prescriptions " +
            "WHERE user_id = :currentUid AND (creator_uid = '' OR creator_uid = :currentUid) AND IFNULL(district, '') != '' ORDER BY district"
    )
    suspend fun filterDistricts(currentUid: String): List<String>

    @Query(
        "SELECT DISTINCT territory FROM prescriptions " +
            "WHERE user_id = :currentUid AND (creator_uid = '' OR creator_uid = :currentUid) AND IFNULL(territory, '') != '' ORDER BY territory"
    )
    suspend fun filterTerritories(currentUid: String): List<String>

    /** Specialty options come only from this user's prescription snapshots. */
    @Query(
        "SELECT DISTINCT p.doctor_specialty FROM prescriptions p " +
            "WHERE p.user_id = :currentUid AND (p.creator_uid = '' OR p.creator_uid = :currentUid) AND IFNULL(p.doctor_specialty, '') != '' ORDER BY p.doctor_specialty"
    )
    suspend fun filterSpecialties(currentUid: String): List<String>

    @Query(
        "SELECT DISTINCT mr_id FROM prescriptions " +
            "WHERE user_id = :currentUid AND (creator_uid = '' OR creator_uid = :currentUid) AND IFNULL(mr_id, '') != '' ORDER BY mr_id"
    )
    suspend fun filterMrIds(currentUid: String): List<String>

    @Insert
    suspend fun insertMedicines(rows: List<ScannedMedicineEntity>)

    @Query("SELECT sm.* FROM scanned_medicines sm INNER JOIN prescriptions p ON sm.prescription_id = p.id WHERE p.user_id = :currentUid AND p.id = :prescriptionId ORDER BY sm.line_number")
    suspend fun medicinesFor(currentUid: String, prescriptionId: Long): List<ScannedMedicineEntity>

    /** Live Recent Scans feed — every individual medicine detected, newest first. */
    @Query(
        "SELECT sm.* FROM scanned_medicines sm INNER JOIN prescriptions p ON sm.prescription_id = p.id WHERE p.user_id = :currentUid ORDER BY sm.id DESC LIMIT :limit OFFSET :offset",
    )
    suspend fun recentMedicines(currentUid: String, limit: Int, offset: Int): List<ScannedMedicineEntity>

    @Query("SELECT COUNT(*) FROM scanned_medicines sm INNER JOIN prescriptions p ON sm.prescription_id = p.id WHERE p.user_id = :currentUid")
    suspend fun medicineCount(currentUid: String): Int

    @Query("UPDATE prescriptions SET rx_no = :rxNo WHERE id = :id AND user_id = :currentUid")
    suspend fun setRxNumber(currentUid: String, id: Long, rxNo: String)

    /**
     * Every stored perceptual hash, oldest first — the duplicate scan's input.
     *
     * Matches `find_duplicate_prescription`'s own predicate and ordering:
     * `WHERE image_phash IS NOT NULL AND image_phash != '' ORDER BY id ASC`.
     * The ordering matters because a tie on Hamming distance keeps the earliest
     * row, which is what the backend's `dist < best_dist` strict comparison does.
     */
    @Query(
        "SELECT id, rx_no AS rxNo, image_hash AS imageHash FROM prescriptions " +
            "WHERE user_id = :currentUid AND image_hash IS NOT NULL AND image_hash != '' ORDER BY id ASC",
    )
    suspend fun hashRows(currentUid: String): List<PrescriptionHashRow>
}

@Dao
interface QueueDao {
    @Query("SELECT image_path FROM queued_scans WHERE image_path != ''")
    suspend fun allReferencedImagePaths(): List<String>

    @Query("UPDATE queued_scans SET image_path = :newPath WHERE image_path = :oldPath")
    suspend fun relocateLegacyImage(oldPath: String, newPath: String)

    @Insert
    suspend fun enqueue(row: QueuedScanEntity): Long

    @Query("SELECT * FROM queued_scans WHERE user_id = :currentUid ORDER BY created_at ASC")
    fun observeAll(currentUid: String): Flow<List<QueuedScanEntity>>

    @Query("SELECT COUNT(*) FROM queued_scans WHERE user_id = :currentUid")
    fun observeCount(currentUid: String): Flow<Int>

    @Query("DELETE FROM queued_scans WHERE user_id = :currentUid AND id = :id")
    suspend fun remove(currentUid: String, id: Long)

    @Query("UPDATE queued_scans SET payload = :payload WHERE user_id = :currentUid AND id = :id")
    suspend fun updatePayload(currentUid: String, id: Long, payload: String)

    @Query("UPDATE queued_scans SET attempts = attempts + 1 WHERE user_id = :currentUid AND id = :id")
    suspend fun markAttempt(currentUid: String, id: Long)
}

@Dao
interface ProfileDao {
    @Upsert
    suspend fun save(profile: OfficerProfileEntity)

    @Query("SELECT * FROM officer_profile WHERE user_id = :currentUid")
    fun observe(currentUid: String): Flow<OfficerProfileEntity?>

    @Query("SELECT * FROM officer_profile WHERE user_id = :currentUid")
    suspend fun current(currentUid: String): OfficerProfileEntity?

    @Query("SELECT * FROM brand_targets WHERE user_id = :currentUid ORDER BY brand")
    fun observeTargets(currentUid: String): Flow<List<BrandTargetEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveTargets(targets: List<BrandTargetEntity>)

    @Query("DELETE FROM brand_targets WHERE user_id = :currentUid")
    suspend fun clearTargets(currentUid: String)

    /** RSM-attached doctor detailing targets with their auto-logged visit counts. */
    @Query(
        """
        SELECT t.id AS targetId, t.doctor_name AS doctorName, t.specialty AS specialty,
               t.monthly_target AS monthlyTarget,
               (SELECT COUNT(*) FROM doctor_visits v JOIN prescriptions p ON p.id = v.prescription_id AND p.user_id = v.user_id WHERE v.target_id = t.id AND v.user_id = :currentUid AND (p.is_duplicate = 0 OR p.duplicate_approved = 1)) AS visits
        FROM doctor_targets t
        WHERE t.user_id = :currentUid
        ORDER BY t.doctor_name
        """
    )
    suspend fun doctorTargetRows(currentUid: String): List<DoctorTargetRow>

    /** Auto-logged visits, newest first, with the Rx that produced each one. */
    @Query(
        """
        SELECT v.doctor_name AS doctorName, v.mr_id AS mrId,
               v.visited_at AS visitedAt, IFNULL(p.rx_no, '') AS rxNo
        FROM doctor_visits v
        LEFT JOIN prescriptions p ON p.id = v.prescription_id AND p.user_id = :currentUid
        WHERE v.user_id = :currentUid
        ORDER BY v.visited_at DESC
        LIMIT :limit
        """
    )
    suspend fun recentVisits(currentUid: String, limit: Int): List<DoctorVisitRow>

    @Query("DELETE FROM doctor_targets WHERE user_id = :currentUid AND id = :targetId")
    suspend fun deleteDoctorTarget(currentUid: String, targetId: Long)
}

@Dao
interface RsmDao {
    @Query("SELECT * FROM doctor_targets WHERE user_id = :currentUid ORDER BY mpo_name, doctor_name")
    fun observeTargets(currentUid: String): Flow<List<DoctorTargetEntity>>

    @Insert
    suspend fun addTarget(target: DoctorTargetEntity): Long

    @Query("DELETE FROM doctor_targets WHERE user_id = :currentUid AND id = :id")
    suspend fun removeTarget(currentUid: String, id: Long)

    @Query("SELECT * FROM doctor_targets WHERE user_id = :currentUid AND doctor_name = :doctor COLLATE NOCASE")
    suspend fun targetsForDoctor(currentUid: String, doctor: String): List<DoctorTargetEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun logVisit(visit: DoctorVisitEntity): Long

    @Query("SELECT * FROM doctor_visits WHERE user_id = :currentUid AND target_id = :targetId")
    suspend fun visitsFor(currentUid: String, targetId: Long): List<DoctorVisitEntity>

    @Query("SELECT * FROM doctor_visits WHERE user_id = :currentUid ORDER BY visited_at DESC LIMIT :limit")
    suspend fun recentVisits(currentUid: String, limit: Int = 25): List<DoctorVisitEntity>

    @Insert
    suspend fun reportError(row: ErrorReportEntity): Long

    @Query("SELECT * FROM error_reports WHERE user_id = :currentUid ORDER BY created_at DESC")
    fun observeErrors(currentUid: String): Flow<List<ErrorReportEntity>>
}

@Dao
interface ManufacturerAliasDao {
    @Query("SELECT DISTINCT canonical_company_id FROM manufacturer_aliases ORDER BY canonical_company_id COLLATE NOCASE")
    suspend fun canonicalCompanies(): List<String>

    @Query("SELECT * FROM manufacturer_aliases")
    suspend fun allAliases(): List<ManufacturerAlias>

    // Exact equality is intentional: LIKE would interpret OCR '%' and '_' as wildcards.
    @Query("SELECT canonical_company_id FROM manufacturer_aliases WHERE alias_string = TRIM(:name) COLLATE NOCASE LIMIT 1")
    suspend fun canonicalFor(name: String): String?
}

/** Local field records: callers must additionally check server-verified membership. */
@Dao
interface FieldWorkDao {
    @Query("""SELECT d.company_id AS company, d.manager_uid AS managerUid FROM doctor_visits d
        WHERE d.user_id = :uid AND d.sync_status = 'PENDING' AND TRIM(d.company_id) != '' AND TRIM(d.manager_uid) != '' AND TRIM(d.cloud_id) != ''
        UNION ALL SELECT p.company AS company, p.manager_uid AS managerUid FROM pharmacy_visits p
        WHERE p.user_id = :uid AND p.sync_status = 'PENDING' AND TRIM(p.company) != '' AND TRIM(p.manager_uid) != '' AND TRIM(p.cloud_id) != ''
        UNION ALL SELECT r.company AS company, r.manager_uid AS managerUid FROM daily_call_reports r
        WHERE r.user_id = :uid AND r.sync_status = 'PENDING' AND TRIM(r.company) != '' AND TRIM(r.manager_uid) != '' AND TRIM(r.cloud_id) != ''""")
    fun observePendingMpoRoutes(uid: String): Flow<List<PendingFieldRoute>>

    @Query("""SELECT
        (SELECT COUNT(*) FROM doctor_visits d WHERE d.user_id = :uid AND d.sync_status = 'PENDING' AND d.company_id = :company AND TRIM(d.cloud_id) != '' AND TRIM(d.manager_uid) != '' AND d.manager_uid != :manager) +
        (SELECT COUNT(*) FROM pharmacy_visits p WHERE p.user_id = :uid AND p.sync_status = 'PENDING' AND p.company = :company AND TRIM(p.cloud_id) != '' AND TRIM(p.manager_uid) != '' AND p.manager_uid != :manager) +
        (SELECT COUNT(*) FROM daily_call_reports r WHERE r.user_id = :uid AND r.sync_status = 'PENDING' AND r.company = :company AND TRIM(r.cloud_id) != '' AND TRIM(r.manager_uid) != '' AND r.manager_uid != :manager)""")
    suspend fun formerManagerPendingCount(uid: String, company: String, manager: String): Int

    @Query("""SELECT
        (SELECT COUNT(*) FROM doctor_visits d WHERE d.user_id = :uid AND TRIM(d.manager_uid) != '' AND TRIM(d.company_id) != '' AND TRIM(d.cloud_id) != '' AND d.sync_status = 'PENDING') +
        (SELECT COUNT(*) FROM pharmacy_visits p WHERE p.user_id = :uid AND TRIM(p.manager_uid) != '' AND TRIM(p.company) != '' AND TRIM(p.cloud_id) != '' AND p.sync_status = 'PENDING') +
        (SELECT COUNT(*) FROM daily_call_reports r WHERE TRIM(r.manager_uid) != '' AND TRIM(r.company) != '' AND TRIM(r.cloud_id) != '' AND r.sync_status = 'PENDING' AND (r.user_id = :uid OR (r.manager_uid = :uid AND r.status = 'REVIEWED'))) +
        (SELECT COUNT(*) FROM mpo_target_allocations t WHERE t.manager_uid = :uid AND TRIM(t.company) != '' AND TRIM(t.id) != '' AND t.sync_status = 'PENDING') +
        (SELECT COUNT(*) FROM joint_fieldwork j WHERE j.manager_uid = :uid AND TRIM(j.company) != '' AND TRIM(j.cloud_id) != '' AND j.sync_status = 'PENDING') +
        (SELECT COUNT(*) FROM asm_issues i WHERE i.manager_uid = :uid AND TRIM(i.company) != '' AND TRIM(i.cloud_id) != '' AND i.sync_status = 'PENDING') +
        (SELECT COUNT(*) FROM team_meetings m WHERE m.manager_uid = :uid AND TRIM(m.company) != '' AND TRIM(m.cloud_id) != '' AND m.sync_status = 'PENDING')""")
    fun observePendingFieldCount(uid: String): Flow<Int>
    @Query("""SELECT
        (SELECT COUNT(*) FROM doctor_visits d WHERE d.user_id = :uid AND TRIM(d.manager_uid) != '' AND TRIM(d.company_id) != '' AND TRIM(d.cloud_id) != '' AND d.sync_status = 'PENDING') +
        (SELECT COUNT(*) FROM pharmacy_visits p WHERE p.user_id = :uid AND TRIM(p.manager_uid) != '' AND TRIM(p.company) != '' AND TRIM(p.cloud_id) != '' AND p.sync_status = 'PENDING') +
        (SELECT COUNT(*) FROM daily_call_reports r WHERE TRIM(r.manager_uid) != '' AND TRIM(r.company) != '' AND TRIM(r.cloud_id) != '' AND r.sync_status = 'PENDING' AND (r.user_id = :uid OR (r.manager_uid = :uid AND r.status = 'REVIEWED'))) +
        (SELECT COUNT(*) FROM mpo_target_allocations t WHERE t.manager_uid = :uid AND TRIM(t.company) != '' AND TRIM(t.id) != '' AND t.sync_status = 'PENDING') +
        (SELECT COUNT(*) FROM joint_fieldwork j WHERE j.manager_uid = :uid AND TRIM(j.company) != '' AND TRIM(j.cloud_id) != '' AND j.sync_status = 'PENDING') +
        (SELECT COUNT(*) FROM asm_issues i WHERE i.manager_uid = :uid AND TRIM(i.company) != '' AND TRIM(i.cloud_id) != '' AND i.sync_status = 'PENDING') +
        (SELECT COUNT(*) FROM team_meetings m WHERE m.manager_uid = :uid AND TRIM(m.company) != '' AND TRIM(m.cloud_id) != '' AND m.sync_status = 'PENDING')""")
    suspend fun pendingFieldCount(uid: String): Int

    // Pending work is selected using capture-time tenant and owner snapshots.
    // The worker must also compare the manager against fresh server membership.
    @Query("SELECT * FROM doctor_visits WHERE user_id = :uid AND company_id = :company AND sync_status = 'PENDING' ORDER BY id")
    suspend fun pendingCalls(uid: String, company: String): List<DoctorVisitEntity>
    @Query("SELECT * FROM pharmacy_visits WHERE user_id = :uid AND company = :company AND sync_status = 'PENDING' ORDER BY id")
    suspend fun pendingPharmacies(uid: String, company: String): List<PharmacyVisitEntity>
    @Query("SELECT * FROM daily_call_reports WHERE user_id = :uid AND company = :company AND sync_status = 'PENDING' ORDER BY id")
    suspend fun pendingMpoReports(uid: String, company: String): List<DailyCallReportEntity>
    @Query("SELECT * FROM daily_call_reports WHERE manager_uid = :uid AND company = :company AND status = 'REVIEWED' AND sync_status = 'PENDING' ORDER BY id")
    suspend fun pendingReviews(uid: String, company: String): List<DailyCallReportEntity>
    @Query("SELECT * FROM mpo_target_allocations WHERE manager_uid = :uid AND company = :company AND sync_status = 'PENDING' ORDER BY id")
    suspend fun pendingTargets(uid: String, company: String): List<MpoTargetAllocationEntity>
    @Query("SELECT * FROM joint_fieldwork WHERE manager_uid = :uid AND company = :company AND sync_status = 'PENDING' ORDER BY id")
    suspend fun pendingJoint(uid: String, company: String): List<JointFieldworkEntity>
    @Query("SELECT * FROM asm_issues WHERE manager_uid = :uid AND company = :company AND sync_status = 'PENDING' ORDER BY id")
    suspend fun pendingIssues(uid: String, company: String): List<AsmIssueEntity>
    @Query("SELECT * FROM team_meetings WHERE manager_uid = :uid AND company = :company AND sync_status = 'PENDING' ORDER BY id")
    suspend fun pendingMeetings(uid: String, company: String): List<TeamMeetingEntity>

    // Imported calls have no local target or prescription. Reserve a negative
    // target key so the legacy (target_id, prescription_id) index stays unique.
    @Query("SELECT COALESCE(MIN(target_id), 0) - 1 FROM doctor_visits WHERE target_id < 0")
    suspend fun nextImportedCallTargetId(): Long
    @Upsert suspend fun saveCall(row: DoctorVisitEntity): Long
    @Query("SELECT * FROM doctor_visits WHERE id = :id") suspend fun callById(id: Long): DoctorVisitEntity?
    @Query("SELECT * FROM pharmacy_visits WHERE id = :id") suspend fun pharmacyById(id: Long): PharmacyVisitEntity?
    @Query("SELECT * FROM daily_call_reports WHERE id = :id") suspend fun reportById(id: Long): DailyCallReportEntity?
    @Query("SELECT * FROM mpo_target_allocations WHERE id = :id") suspend fun targetById(id: String): MpoTargetAllocationEntity?
    @Query("SELECT * FROM joint_fieldwork WHERE id = :id") suspend fun jointById(id: Long): JointFieldworkEntity?
    @Query("SELECT * FROM asm_issues WHERE id = :id") suspend fun issueById(id: Long): AsmIssueEntity?
    @Query("SELECT * FROM team_meetings WHERE id = :id") suspend fun meetingById(id: Long): TeamMeetingEntity?
    @Query("SELECT * FROM daily_call_reports WHERE company = :company AND cloud_id = :cloudId LIMIT 1")
    suspend fun reportByCloud(company: String, cloudId: String): DailyCallReportEntity?
    @Query("SELECT * FROM doctor_visits WHERE company_id = :company AND cloud_id = :cloudId LIMIT 1")
    suspend fun callByCloud(company: String, cloudId: String): DoctorVisitEntity?
    @Query("SELECT * FROM pharmacy_visits WHERE company = :company AND cloud_id = :cloudId LIMIT 1")
    suspend fun pharmacyByCloud(company: String, cloudId: String): PharmacyVisitEntity?
    @Query("SELECT * FROM joint_fieldwork WHERE company = :company AND cloud_id = :cloudId LIMIT 1")
    suspend fun jointByCloud(company: String, cloudId: String): JointFieldworkEntity?
    @Query("SELECT * FROM asm_issues WHERE company = :company AND cloud_id = :cloudId LIMIT 1")
    suspend fun issueByCloud(company: String, cloudId: String): AsmIssueEntity?
    @Query("SELECT * FROM team_meetings WHERE company = :company AND cloud_id = :cloudId LIMIT 1")
    suspend fun meetingByCloud(company: String, cloudId: String): TeamMeetingEntity?
    @Upsert suspend fun savePharmacy(row: PharmacyVisitEntity): Long
    @Upsert suspend fun saveReport(row: DailyCallReportEntity): Long
    @Upsert suspend fun saveTarget(row: MpoTargetAllocationEntity)
    @Upsert suspend fun saveJoint(row: JointFieldworkEntity): Long
    @Upsert suspend fun saveIssue(row: AsmIssueEntity): Long
    @Upsert suspend fun saveMeeting(row: TeamMeetingEntity): Long
    @Query("SELECT * FROM team_members_cache WHERE uid = :mpo AND company = :company AND manager_uid = :manager AND active = 1 LIMIT 1")
    suspend fun assignedMember(manager: String, company: String, mpo: String): TeamMemberCacheEntity?
    @Query("SELECT * FROM team_members_cache WHERE uid = :uid AND active = 1 ORDER BY last_active_at DESC")
    suspend fun cachedMembersForUid(uid: String): List<TeamMemberCacheEntity>
    @Query("SELECT * FROM team_members_cache WHERE uid = :uid AND active = 1 ORDER BY last_active_at DESC")
    fun observeCachedMembersForUid(uid: String): Flow<List<TeamMemberCacheEntity>>
    @Query("SELECT * FROM doctor_visits WHERE user_id = :uid AND prescription_id = 0 AND sync_status IN ('PENDING', 'FAILED_REJECTED') ORDER BY id")
    suspend fun mpoSyncCandidateCalls(uid: String): List<DoctorVisitEntity>
    @Query("SELECT * FROM pharmacy_visits WHERE user_id = :uid AND sync_status IN ('PENDING', 'FAILED_REJECTED') ORDER BY id")
    suspend fun mpoSyncCandidatePharmacies(uid: String): List<PharmacyVisitEntity>
    @Query("SELECT * FROM daily_call_reports WHERE user_id = :uid AND status != 'REVIEWED' AND sync_status IN ('PENDING', 'FAILED_REJECTED') ORDER BY id")
    suspend fun mpoSyncCandidateReports(uid: String): List<DailyCallReportEntity>
    @Upsert suspend fun saveTeamMember(row: TeamMemberCacheEntity)
    @Upsert suspend fun saveTeamMembers(rows: List<TeamMemberCacheEntity>)
    @Query("DELETE FROM team_members_cache WHERE company = :company AND manager_uid = :manager")
    suspend fun clearTeam(company: String, manager: String)

    @Query("SELECT * FROM pharmacy_visits WHERE user_id = :uid AND company = :company ORDER BY visited_at DESC")
    fun pharmacyForMpo(uid: String, company: String): Flow<List<PharmacyVisitEntity>>
    @Query("SELECT * FROM pharmacy_visits WHERE manager_uid = :manager AND company = :company AND (:mpo = '' OR user_id = :mpo) ORDER BY visited_at DESC")
    fun pharmacyForManager(manager: String, company: String, mpo: String): Flow<List<PharmacyVisitEntity>>
    @Query("SELECT * FROM daily_call_reports WHERE user_id = :uid AND company = :company ORDER BY report_date DESC")
    fun reportsForMpo(uid: String, company: String): Flow<List<DailyCallReportEntity>>
    @Query("SELECT * FROM daily_call_reports WHERE manager_uid = :manager AND company = :company AND (:mpo = '' OR user_id = :mpo) ORDER BY report_date DESC")
    fun reportsForManager(manager: String, company: String, mpo: String): Flow<List<DailyCallReportEntity>>
    @Query("SELECT * FROM mpo_target_allocations WHERE mpo_uid = :uid AND company = :company ORDER BY month DESC")
    fun targetsForMpo(uid: String, company: String): Flow<List<MpoTargetAllocationEntity>>
    @Query("SELECT * FROM mpo_target_allocations WHERE manager_uid = :manager AND company = :company AND (:mpo = '' OR mpo_uid = :mpo) ORDER BY month DESC")
    fun targetsForManager(manager: String, company: String, mpo: String): Flow<List<MpoTargetAllocationEntity>>
    @Query("SELECT * FROM team_members_cache WHERE manager_uid = :manager AND company = :company AND active = 1 ORDER BY display_name")
    fun team(manager: String, company: String): Flow<List<TeamMemberCacheEntity>>
    @Query("SELECT * FROM joint_fieldwork WHERE manager_uid = :manager AND company = :company AND (:mpo = '' OR mpo_uid = :mpo) ORDER BY created_at DESC")
    fun jointForManager(manager: String, company: String, mpo: String): Flow<List<JointFieldworkEntity>>
    @Query("SELECT * FROM asm_issues WHERE manager_uid = :manager AND company = :company AND (:mpo = '' OR related_mpo_uid = :mpo) ORDER BY updated_at DESC")
    fun issuesForManager(manager: String, company: String, mpo: String): Flow<List<AsmIssueEntity>>
    @Query("SELECT * FROM team_meetings WHERE manager_uid = :manager AND company = :company ORDER BY created_at DESC")
    fun meetingsForManager(manager: String, company: String): Flow<List<TeamMeetingEntity>>
    @Query("SELECT * FROM doctor_visits WHERE user_id = :uid AND company_id = :company ORDER BY visited_at DESC")
    fun callsForMpo(uid: String, company: String): Flow<List<DoctorVisitEntity>>
    @Query("SELECT * FROM doctor_visits WHERE manager_uid = :manager AND company_id = :company AND (:mpo = '' OR user_id = :mpo) ORDER BY visited_at DESC")
    fun callsForManager(manager: String, company: String, mpo: String): Flow<List<DoctorVisitEntity>>
    @Query("SELECT * FROM prescriptions WHERE user_id = :manager AND company_id = :company AND manager_uid = :manager AND (:mpo = '' OR creator_uid = :mpo) ORDER BY created_at DESC")
    fun scansForManager(company: String, manager: String, mpo: String): Flow<List<PrescriptionEntity>>
}

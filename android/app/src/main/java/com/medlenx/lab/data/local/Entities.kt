package com.medlenx.lab.data.local

import androidx.room.Embedded
import androidx.room.Relation
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.PrimaryKey

/**
 * MedEx catalogue row, imported once from the bundled data/medex_full.json
 * (a top-level array of 25,105 DGDA-registered SKUs).
 *
 * Indexed on brand and company because the matcher and the Share-of-Voice rollups
 * both look up by those keys on every scan.
 */
@Entity(
    tableName = "medex_products",
    indices = [
        Index("brand_name"),
        Index("company"),
        Index("generic"),
        Index("type"),
    ],
)
data class MedexEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "brand_name") val brandName: String,
    val generic: String,
    val strength: String,
    val form: String,
    val type: String,
    val company: String,
    val ingredient: String,
    val category: String,
    @ColumnInfo(name = "image_url") val imageUrl: String?,
    @ColumnInfo(name = "pack_image") val packImage: String?,
    val url: String?,
)

/** FTS4 external-content index. Room maintains it with content-sync triggers. */
@Fts4(contentEntity = MedexEntity::class, tokenizer = FtsOptions.TOKENIZER_PORTER, prefix = [2, 3, 4])
@Entity(tableName = "medex_fts")
data class MedexFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Int,
    @ColumnInfo(name = "brand_name") val brandName: String,
    val generic: String,
    val company: String,
    val type: String,
)

/**
 * A doctor, with the identity `prescriptions.doctor_id` points at.
 *
 * The web has this table; Android did not, because the doctor is denormalised
 * onto the prescription and there was nothing to join. That worked until the
 * brand drill-down needed to group prescriptions *by doctor* the way the web
 * does: without a surrogate key the only available identity was the name, and
 * two doctors sharing one collapsed into a single row.
 *
 * [identityKey] is the natural key — see [DoctorIdentity] for the rule and why it
 * is computed in Kotlin rather than in SQL.
 */
@Entity(
    tableName = "doctors",
    indices = [
        Index(value = ["identity_key"], unique = true),
        Index("name"),
    ],
)
data class DoctorEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "user_id", defaultValue = "'legacy_user'") val userId: String = "legacy_user",
    @ColumnInfo(name = "identity_key") val identityKey: String,
    val name: String,
    val specialty: String,
    val chamber: String,
    val district: String,
    val territory: String,
    val upazila: String,
    @ColumnInfo(name = "bmdc_no") val bmdcNo: String,
)

/** One verified prescription scan. */
@Entity(
    tableName = "prescriptions",
    indices = [Index("created_at"), Index("mr_id"), Index("doctor_name"),
        Index(value = ["user_id", "scan_id"]),
        Index(value = ["user_id", "restore_scan_id"], unique = true)],
)
data class PrescriptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    // Existing rows remain unassigned until a deliberate migration; this field
    // alone does not isolate the many other queries and related tables.
    @ColumnInfo(name = "user_id", defaultValue = "'legacy_user'") val userId: String = "legacy_user",
    // Historical rows remain local-only; only newly verified scans enter the outbox.
    @ColumnInfo(name = "scan_id", defaultValue = "''") val scanId: String = "",
    // Nullable so historical empty scan IDs never conflict. Restored rows mirror
    // their non-empty scan UUID here for a per-user uniqueness constraint.
    @ColumnInfo(name = "restore_scan_id") val restoreScanId: String? = null,
    @ColumnInfo(name = "company_id", defaultValue = "''") val companyId: String = "",
    @ColumnInfo(name = "manager_uid", defaultValue = "''") val managerUid: String = "",
    @ColumnInfo(name = "creator_uid", defaultValue = "''") val creatorUid: String = "",
    @ColumnInfo(name = "creator_name", defaultValue = "''") val creatorName: String = "",
    @ColumnInfo(name = "creator_territory", defaultValue = "''") val creatorTerritory: String = "",
    @ColumnInfo(name = "geo_district", defaultValue = "''") val geoDistrict: String = "",
    @ColumnInfo(name = "territory_verdict", defaultValue = "'UNKNOWN'") val territoryVerdict: String = "UNKNOWN",
    @ColumnInfo(name = "sync_status", defaultValue = "'LOCAL_ONLY'") val syncStatus: String = "LOCAL_ONLY",
    @ColumnInfo(name = "rx_no") val rxNo: String,
    @ColumnInfo(name = "image_path") val imagePath: String,
    @ColumnInfo(name = "image_hash") val imageHash: String?,
    @ColumnInfo(name = "prescription_date") val prescriptionDate: String? = null,
    @ColumnInfo(name = "metadata_synced", defaultValue = "0") val metadataSynced: Boolean = false,
    @ColumnInfo(name = "doctor_name") val doctorName: String,
    @ColumnInfo(name = "doctor_bmdc_no") val doctorBmdcNo: String,
    /**
     * The [DoctorEntity] this prescription is attributed to.
     *
     * Nullable, and not a `@ForeignKey`: the doctor is resolved on save and the
     * column may be null for rows the v1→v2 migration could not attribute, so a
     * constraint would reject them. The web's `LEFT JOIN doctors` tolerates the
     * same gap, and the drill-down groups those rows together exactly as the web
     * groups its own null `doctor_id`s.
     */
    @ColumnInfo(name = "doctor_id") val doctorId: Long? = null,
    @ColumnInfo(name = "doctor_specialty") val doctorSpecialty: String,
    val chamber: String,
    val district: String,
    val upazila: String,
    val territory: String,
    @ColumnInfo(name = "prescription_source") val prescriptionSource: String,
    @ColumnInfo(name = "total_medicines") val totalMedicines: Int,
    @ColumnInfo(name = "mr_id") val mrId: String,
    @ColumnInfo(name = "duplicate_of") val duplicateOf: Long?,
    @ColumnInfo(name = "is_duplicate", defaultValue = "0") val isDuplicate: Boolean = false,
    @ColumnInfo(name = "duplicate_approved", defaultValue = "0") val duplicateApproved: Boolean = false,
    @ColumnInfo(name = "content_fingerprint", defaultValue = "''") val contentFingerprint: String = "",
    @ColumnInfo(name = "duplicate_of_scan_id") val duplicateOfScanId: String? = null,
    @ColumnInfo(name = "duplicate_approval_pending", defaultValue = "0") val duplicateApprovalPending: Boolean = false,
    @ColumnInfo(name = "off_territory") val offTerritory: Boolean,
    @ColumnInfo(name = "territory_note") val territoryNote: String?,
    val lat: Double?,
    val lng: Double?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/** Itemised medicine row — powers the Live Recent Scans feed and Rx audit drawer. */
@Entity(
    tableName = "scanned_medicines",
    indices = [Index("prescription_id"), Index("brand_name"), Index("company_name")],
)
data class ScannedMedicineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "prescription_id") val prescriptionId: Long,
    @ColumnInfo(name = "line_number") val lineNumber: Int,
    @ColumnInfo(name = "medex_product_id") val medexProductId: String? = null,
    @ColumnInfo(name = "brand_name") val brandName: String,
    val generic: String,
    val strength: String,
    @ColumnInfo(name = "dosage_form") val dosageForm: String,
    val dosage: String,
    val raw: String,
    @ColumnInfo(name = "company_name") val companyName: String?,
    @ColumnInfo(name = "raw_company_name") val rawCompanyName: String? = null,
    @ColumnInfo(name = "company_verified") val companyVerified: Boolean,
    @ColumnInfo(name = "is_own") val isOwn: Boolean,
    @ColumnInfo(name = "confidence_score") val confidenceScore: Double,
    @ColumnInfo(name = "image_url") val imageUrl: String?,
    @ColumnInfo(name = "match_type") val matchType: String,
    @ColumnInfo(name = "is_antibiotic") val isAntibiotic: Boolean,
    @ColumnInfo(name = "broad_spectrum") val broadSpectrum: Boolean,
    @ColumnInfo(name = "therapeutic_class") val therapeuticClass: String?,
    @ColumnInfo(name = "neml_listed") val nemlListed: Boolean,
    @ColumnInfo(name = "dgda_flagged") val dgdaFlagged: Boolean,
    @ColumnInfo(name = "trips_watch") val tripsWatch: Boolean,
)

/**
 * Offline-first queue. Scans captured while the rural network is down are stored
 * here and replayed when connectivity returns — the native equivalent of the web
 * app's IndexedDB queue and `POST /api/offline/sync`.
 */
@Entity(tableName = "queued_scans")
data class QueuedScanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "user_id", defaultValue = "'legacy_user'") val userId: String = "legacy_user",
    @ColumnInfo(name = "image_path") val imagePath: String,
    val payload: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    val attempts: Int = 0,
)

/** Officer card — company, identity, territory, portfolio. */
@Entity(tableName = "officer_profile")
data class OfficerProfileEntity(
    @PrimaryKey @ColumnInfo(name = "user_id") val userId: String,
    val company: String,
    @ColumnInfo(name = "employee_id") val employeeId: String,
    @ColumnInfo(name = "full_name") val fullName: String,
    val role: String,
    val division: String,
    val territory: String,
    val portfolio: String,
    @ColumnInfo(name = "manager_uid", defaultValue = "''") val managerUid: String = "",
    @ColumnInfo(name = "manager_name", defaultValue = "''") val managerName: String = "",
    @ColumnInfo(name = "zone", defaultValue = "''") val zone: String = "",
)

/** Monthly brand target; vision-model hits on these brands become KPI progress. */
@Entity(tableName = "brand_targets")
data class BrandTargetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "user_id", defaultValue = "'legacy_user'") val userId: String = "legacy_user",
    val brand: String,
    val target: Int,
)

/** RSM-attached doctor detailing target. Visits auto-log from matching scans. */
@Entity(tableName = "doctor_targets")
data class DoctorTargetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "user_id", defaultValue = "'legacy_user'") val userId: String = "legacy_user",
    @ColumnInfo(name = "mpo_id") val mpoId: String,
    @ColumnInfo(name = "mpo_name") val mpoName: String,
    @ColumnInfo(name = "doctor_name") val doctorName: String,
    val specialty: String,
    @ColumnInfo(name = "monthly_target") val monthlyTarget: Int,
)

/** Auto-logged visit, deduped per prescription so double-scans never count twice. */
@Entity(
    tableName = "doctor_visits",
    indices = [Index(value = ["target_id", "prescription_id"], unique = true)],
)
data class DoctorVisitEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "user_id", defaultValue = "'legacy_user'") val userId: String = "legacy_user",
    @ColumnInfo(name = "target_id") val targetId: Long,
    @ColumnInfo(name = "prescription_id") val prescriptionId: Long,
    @ColumnInfo(name = "doctor_name") val doctorName: String,
    @ColumnInfo(name = "mr_id") val mrId: String,
    @ColumnInfo(name = "visited_at") val visitedAt: Long,
    @ColumnInfo(name = "company_id", defaultValue = "''") val companyId: String = "",
    @ColumnInfo(name = "cloud_id", defaultValue = "''") val cloudId: String = "",
    @ColumnInfo(name = "manager_uid", defaultValue = "''") val managerUid: String = "",
    @ColumnInfo(name = "specialty", defaultValue = "''") val specialty: String = "",
    @ColumnInfo(name = "session", defaultValue = "''") val session: String = "",
    @ColumnInfo(name = "detailed_brands", defaultValue = "''") val detailedBrands: String = "",
    @ColumnInfo(name = "samples_distributed", defaultValue = "''") val samplesDistributed: String = "",
    @ColumnInfo(name = "literature_left", defaultValue = "0") val literatureLeft: Boolean = false,
    @ColumnInfo(name = "competitor_notes", defaultValue = "''") val competitorNotes: String = "",
    val lat: Double? = null,
    val lng: Double? = null,
    @ColumnInfo(name = "sync_status", defaultValue = "'LOCAL_ONLY'") val syncStatus: String = "LOCAL_ONLY",
)

/** Misidentification reports queued for the handwriting retraining pipeline. */
@Entity(tableName = "error_reports")
data class ErrorReportEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "user_id", defaultValue = "'legacy_user'") val userId: String = "legacy_user",
    @ColumnInfo(name = "detected_brand") val detectedBrand: String,
    val correction: String,
    val notes: String,
    val raw: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * Projection for [PrescriptionDao.scannedSince].
 *
 * Not an `@Entity`: it exists only to carry the five columns the TRIPS
 * aggregate reads across the scanned-medicine / prescription join.
 */
data class ScannedItemRow(
    val generic: String,
    val brandName: String,
    val territory: String,
    val district: String,
    val createdAt: Long,
)

/**
 * Projection for [PrescriptionDao.doctorTierRows].
 *
 * The aggregation itself is the GROUP BY; tier classification, SoV and the
 * at-risk flag are computed in [com.medlenx.lab.data.repo.TeamMetrics] so they
 * stay testable without a database.
 */
data class DoctorTierRow(
    val doctorName: String,
    val specialty: String,
    val district: String,
    val territory: String,
    val rx: Int,
    val items: Int,
    val ownItems: Int,
)

/** Projection for [PrescriptionDao.stewardshipRows]: one row per scanned item. */
data class StewardshipRow(
    val prescriptionId: Long,
    val doctorName: String,
    val specialty: String,
    val district: String,
    val generic: String,
    val brandName: String,
)

/** Projection for [PrescriptionDao.offTerritoryRows] — `find_off_territory_audits`. */
data class OffTerritoryRow(
    val id: Long,
    val createdAt: Long,
    val mrId: String,
    val doctorName: String,
    val doctorSpecialty: String,
    val upazila: String,
    val district: String,
    val territory: String,
    val lat: Double?,
    val lng: Double?,
    val territoryNote: String?,
    val totalMedicines: Int,
)

/** Projection for [PrescriptionDao.scanPointRows] — `get_scan_points`. */
data class ScanPointRow(
    val id: Long,
    val createdAt: Long,
    val mrId: String,
    val doctorName: String,
    val district: String,
    val territory: String,
    val lat: Double?,
    val lng: Double?,
    val offTerritory: Boolean,
    val duplicateOf: Long?,
    val items: Int,
)

/** Projection for [PrescriptionDao.observeBrandCapturedRows] — `get_target_progress`. */
data class BrandCapturedRow(val brand: String, val captured: Int)

/** Projection for [PrescriptionDao.trendRows] — `get_rsm_trends`. */
data class TrendItemRow(val createdAt: Long, val companyName: String?)

/** Projection for [ProfileDao.doctorTargetRows] — doctor detailing tracker. */
data class DoctorTargetRow(
    val targetId: Long,
    val doctorName: String,
    val specialty: String,
    val monthlyTarget: Int,
    val visits: Int,
)

/** Parent identity is the local prescription ID, including legacy blank scan IDs. */
data class AuditFeedEvent(
    @Embedded val prescription: PrescriptionEntity,
    @Relation(parentColumn = "id", entityColumn = "prescription_id")
    val medicines: List<ScannedMedicineEntity>,
)

data class SpecialtyCompanyCount(val specialty: String, val company: String, val count: Int)

/** Projection for [PrescriptionDao.liveScanRows] — the Live Recent Scans feed. */
data class LiveScanFeedRow(
    val createdAt: Long,
    val prescriptionSource: String,
    val doctorName: String,
    val doctorSpecialty: String,
    val district: String,
    val upazila: String,
    val brandName: String,
    val companyName: String?,
    val companyVerified: Boolean,
    val confidenceScore: Double,
)

/**
 * Projection for [PrescriptionDao.recentMedicineExportRows].
 *
 * The column set is `main.py:853`'s `cols` list, in that order, because the CSV
 * it becomes is the file a field rep hands to a reporting channel: a header
 * whose names or order differ from the web's would be a different file, not a
 * portable one.
 */
data class RecentMedicineRow(
    val createdAt: Long,
    val mrId: String,
    val doctorName: String,
    val doctorSpecialty: String,
    val brandName: String,
    val generic: String,
    val companyName: String?,
    val dosageForm: String,
    val strength: String,
    val dosage: String,
    val confidenceScore: Double,
    val companyVerified: Boolean,
    val district: String,
    val upazila: String,
    val territory: String,
    val prescriptionId: Long,
)

/** Projection for [PrescriptionDao.genericMatrixRows] — widget D. */
data class GenericMatrixRow(val specialty: String, val generic: String, val count: Int)

/**
 * Projection for [PrescriptionDao.hashRows] — the perceptual-hash duplicate scan.
 *
 * Mirrors the row shape `find_duplicate_prescription` selects: it only needs the
 * id to link `duplicate_of`, the Rx number for the fraud note, and the hash.
 */
data class PrescriptionHashRow(
    val id: Long,
    val rxNo: String,
    val imageHash: String?,
)

/** Projection for [PrescriptionDao.mostPrescribedRows] — widget A. */
data class MostPrescribedRow(
    val brandName: String,
    val generic: String,
    val companyName: String?,
    val captureCount: Int,
)

/** Projection for [PrescriptionDao.companyShareRows] — widget B. */
data class CompanyShareRow(val companyName: String, val count: Int)

/** Projection for [PrescriptionDao.doctorLeaderRows] — widget C. */
data class DoctorLeaderRow2(
    val doctorName: String,
    val chamber: String,
    val specialty: String,
    val district: String,
    val territory: String,
    val prescriptions: Int,
    val totalMeds: Int,
    val ownMeds: Int,
    val brandMatchRx: Int?,
    val doctorId: Long?,
    val attackShare: Double?,
)

data class DoctorBrandCount(val brand: String, val company: String, val count: Int)

data class DoctorPrescriptionCompanyCount(
    val doctorId: Long?,
    val prescriptionId: Long,
    val company: String,
    val medicineCount: Int,
)

/** Projection for [PrescriptionDao.topBrandRow]. */
data class TopBrandRow(val brandName: String, val companyName: String?, val count: Int)

/**
 * A name/count pair from a drill-down group-by — `get_company_drilldown`'s
 * `generics` / `brands` / `doctors` arrays (database.py:1167-1195).
 *
 * The web returns a different key per array (`generic` vs `brand_name` vs
 * `doctor_name`); one projection covers all three because they are the same
 * two columns grouped differently.
 */
data class DrillCountRow(val name: String, val count: Int)

/**
 * One doctor from the brand drill-down — `get_brand_doctors` (database.py:1218).
 *
 * `lastSeen` is nullable because `MAX()` over an empty group is NULL even though
 * `created_at` is NOT NULL, and Room reads a nullable column type safely either
 * way. The web's defaults for specialty and chamber ("General" / "N/A") are
 * applied in SQL so a blank never reaches the table.
 */
data class BrandDoctorRow(
    val doctorName: String,
    val specialty: String,
    val chamber: String,
    val count: Int,
    val lastSeen: Long?,
)

/** Projection for [PrescriptionDao.geoRegionRows] — `get_geo_heatmap`. */
data class GeoRegionRow(
    val district: String,
    val upazila: String,
    val territory: String,
    val lat: Double?,
    val lng: Double?,
    val rx: Int,
    val items: Int,
    val ownItems: Int,
)

/** Projection for [ProfileDao.recentVisits] — the auto-logged detailing visit feed. */
data class DoctorVisitRow(
    val doctorName: String,
    val mrId: String,
    val visitedAt: Long,
    val rxNo: String,
)

/** UID-scoped export row; scans without medicines remain represented. */
data class ScanExportRow(
    val createdAt: Long,
    val doctorName: String,
    val specialty: String,
    val medicine: String,
    val manufacturer: String,
)

@Entity(tableName = "manufacturer_aliases")
data class ManufacturerAlias(
    @PrimaryKey @ColumnInfo(name = "alias_string", collate = ColumnInfo.NOCASE) val aliasString: String,
    @ColumnInfo(name = "canonical_company_id") val canonicalCompanyId: String,
)

/** Device-local marker to stop a deleted cloud scan being restored to this account. */
@Entity(tableName = "deleted_scan_tombstones", primaryKeys = ["user_id", "company_id", "scan_id"])
data class DeletedScanTombstone(
    @ColumnInfo(name = "user_id") val userId: String,
    @ColumnInfo(name = "company_id") val companyId: String,
    @ColumnInfo(name = "scan_id") val scanId: String,
)


/** Field and supervisor records. Access must be scoped by the verified account. */
@Entity(tableName = "pharmacy_visits")
data class PharmacyVisitEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "cloud_id") val cloudId: String,
    @ColumnInfo(name = "user_id") val userId: String,
    @ColumnInfo(name = "manager_uid") val managerUid: String,
    @ColumnInfo(name = "company") val company: String,
    @ColumnInfo(name = "pharmacy_name") val pharmacyName: String,
    @ColumnInfo(name = "chemist_name") val chemistName: String,
    @ColumnInfo(name = "territory") val territory: String,
    @ColumnInfo(name = "district") val district: String,
    @ColumnInfo(name = "lat") val lat: Double?,
    @ColumnInfo(name = "lng") val lng: Double?,
    @ColumnInfo(name = "stock_status") val stockStatus: String,
    @ColumnInfo(name = "out_of_stock_brands") val outOfStockBrands: String,
    @ColumnInfo(name = "fast_moving_competitor") val fastMovingCompetitor: String,
    @ColumnInfo(name = "order_amount_bdt") val orderAmountBdt: Double,
    @ColumnInfo(name = "notes") val notes: String,
    @ColumnInfo(name = "visited_at") val visitedAt: Long,
    @ColumnInfo(name = "sync_status") val syncStatus: String,
)

@Entity(tableName = "daily_call_reports")
data class DailyCallReportEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "cloud_id") val cloudId: String,
    @ColumnInfo(name = "user_id") val userId: String,
    @ColumnInfo(name = "manager_uid") val managerUid: String,
    @ColumnInfo(name = "company") val company: String,
    @ColumnInfo(name = "report_date") val reportDate: String,
    @ColumnInfo(name = "morning_doctor_calls") val morningDoctorCalls: Int,
    @ColumnInfo(name = "evening_doctor_calls") val eveningDoctorCalls: Int,
    @ColumnInfo(name = "pharmacy_visits_count") val pharmacyVisitsCount: Int,
    @ColumnInfo(name = "rx_scanned_count") val rxScannedCount: Int,
    @ColumnInfo(name = "orders_booked_bdt") val ordersBookedBdt: Double,
    @ColumnInfo(name = "market_feedback") val marketFeedback: String,
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "asm_feedback") val asmFeedback: String,
    @ColumnInfo(name = "submitted_at") val submittedAt: Long?,
    @ColumnInfo(name = "reviewed_at") val reviewedAt: Long?,
    @ColumnInfo(name = "sync_status") val syncStatus: String,
)

@Entity(tableName = "mpo_target_allocations")
data class MpoTargetAllocationEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "company") val company: String,
    @ColumnInfo(name = "mpo_uid") val mpoUid: String,
    @ColumnInfo(name = "manager_uid") val managerUid: String,
    @ColumnInfo(name = "month") val month: String,
    @ColumnInfo(name = "daily_rx_target") val dailyRxTarget: Int,
    @ColumnInfo(name = "monthly_rx_target") val monthlyRxTarget: Int,
    @ColumnInfo(name = "brand_targets_json") val brandTargetsJson: String,
    @ColumnInfo(name = "updated_by") val updatedBy: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "sync_status") val syncStatus: String,
)

@Entity(tableName = "joint_fieldwork")
data class JointFieldworkEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "cloud_id") val cloudId: String,
    @ColumnInfo(name = "company") val company: String,
    @ColumnInfo(name = "manager_uid") val managerUid: String,
    @ColumnInfo(name = "mpo_uid") val mpoUid: String,
    @ColumnInfo(name = "mpo_name") val mpoName: String,
    @ColumnInfo(name = "date") val date: String,
    @ColumnInfo(name = "territory") val territory: String,
    @ColumnInfo(name = "doctors_visited") val doctorsVisited: String,
    @ColumnInfo(name = "pitch_rating") val pitchRating: Int,
    @ColumnInfo(name = "discipline_rating") val disciplineRating: Int,
    @ColumnInfo(name = "coaching_notes") val coachingNotes: String,
    @ColumnInfo(name = "action_items") val actionItems: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "sync_status") val syncStatus: String,
)

@Entity(tableName = "asm_issues")
data class AsmIssueEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "cloud_id") val cloudId: String,
    @ColumnInfo(name = "company") val company: String,
    @ColumnInfo(name = "manager_uid") val managerUid: String,
    @ColumnInfo(name = "related_mpo_uid") val relatedMpoUid: String,
    @ColumnInfo(name = "category") val category: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "account_or_depot_name") val accountOrDepotName: String,
    @ColumnInfo(name = "details") val details: String,
    @ColumnInfo(name = "priority") val priority: String,
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "sync_status") val syncStatus: String,
)

@Entity(tableName = "team_meetings")
data class TeamMeetingEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "cloud_id") val cloudId: String,
    @ColumnInfo(name = "company") val company: String,
    @ColumnInfo(name = "manager_uid") val managerUid: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "meeting_type") val meetingType: String,
    @ColumnInfo(name = "date") val date: String,
    @ColumnInfo(name = "attendee_mpo_uids_json") val attendeeMpoUidsJson: String,
    @ColumnInfo(name = "new_product_launches") val newProductLaunches: String,
    @ColumnInfo(name = "promo_materials_distributed") val promoMaterialsDistributed: String,
    @ColumnInfo(name = "strategy_notes") val strategyNotes: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "sync_status") val syncStatus: String,
)

@Entity(tableName = "team_members_cache", primaryKeys = ["uid", "company", "manager_uid"])
data class TeamMemberCacheEntity(
    @ColumnInfo(name = "uid") val uid: String,
    @ColumnInfo(name = "company") val company: String,
    @ColumnInfo(name = "manager_uid") val managerUid: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "employee_id") val employeeId: String,
    @ColumnInfo(name = "territory") val territory: String,
    @ColumnInfo(name = "district") val district: String,
    @ColumnInfo(name = "avatar_id") val avatarId: String,
    @ColumnInfo(name = "daily_rx_target") val dailyRxTarget: Int,
    @ColumnInfo(name = "active") val active: Boolean,
    @ColumnInfo(name = "last_active_at") val lastActiveAt: Long?,
)

/** Capture-time attribution of an unsent MPO field record. */
data class PendingFieldRoute(val company: String, val managerUid: String)

/** Doctor snapshot for grouping without merging accounts or loading medicine rows. */
data class DoctorNameSnapshot(val name: String, val specialty: String)

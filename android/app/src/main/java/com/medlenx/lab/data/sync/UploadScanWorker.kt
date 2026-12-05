package com.medlenx.lab.data.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.medlenx.lab.data.local.MedLenXDatabase
import com.medlenx.lab.data.local.UserCaptureFiles
import com.medlenx.lab.data.model.UserRole
import com.medlenx.lab.data.repo.MpoSyncRecovery
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/** Durable Room rows are authoritative; this work request is only a wake-up signal. */
class UploadScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val uid = inputData.getString("uid")?.takeIf { it.isNotBlank() } ?: return Result.failure()
        val app = TrustedMembership.firebase(applicationContext) ?: return Result.retry()
        val auth = FirebaseAuth.getInstance(app)
        if (auth.currentUser?.uid != uid) return Result.success() // Dormant until this UID signs in again.
        try {
            val dao = MedLenXDatabase.get(applicationContext).prescriptionDao()
            dao.clearNonUploadedApprovalPending(uid)
            val membership = TrustedMembership.refreshSession(applicationContext, uid)
            val company = membership?.companyId
            if (auth.currentUser?.uid != uid) return Result.success()
            // An absent/invalid role may be corrected by an administrator. Preserve
            // pending data rather than permanently rejecting it before provisioning.
            if (company == null) return Result.retry()
            if (membership?.role != UserRole.MPO) return Result.failure()
            val firestore = FirebaseFirestore.getInstance(app)
            val member = firestore.collection("companies").document(company).collection("members").document(uid)
                .get(Source.SERVER).await()
            val name = member.getString("displayName").orEmpty()
            if (member.getBoolean("active") != true || name.isBlank()) return Result.retry()
            val approvalRejections = applicationContext.getSharedPreferences("duplicate_approval_rejections", Context.MODE_PRIVATE)
            if (!membership.managerUid.isNullOrBlank()) {
                for (candidate in dao.syncCandidates(uid)) {
                    if (auth.currentUser?.uid != uid) return Result.success()
                    val needsSnapshotRepair = candidate.companyId.isBlank() || candidate.managerUid.isBlank() || candidate.scanId.isBlank()
                    val existingOnCloud = if (!needsSnapshotRepair && candidate.syncStatus == "FAILED_REJECTED" && candidate.companyId == company) {
                        runCatching {
                            val doc = firestore.collection("companies").document(company)
                                .collection("team_scans").document(candidate.scanId).get(Source.SERVER).await()
                            doc.takeIf { it.exists() && it.getString("createdByUid") == uid }
                        }.getOrNull()
                    } else null
                    if (existingOnCloud != null) {
                        val cloudApproved = existingOnCloud.getBoolean("duplicateApproved") == true
                        dao.markUploaded(uid, candidate.id, company, candidate.scanId, cloudApproved)
                        if (cloudApproved == candidate.duplicateApproved) {
                            approvalRejections.edit().remove(UserCaptureFiles.key(uid + "|" + company + "|" + candidate.scanId)).apply()
                        }
                        continue
                    }
                    if (needsSnapshotRepair) {
                        val patch = MpoSyncRecovery.repairableScanPatch(uid, candidate, membership) { UUID.randomUUID().toString() }
                        if (patch != null) {
                            dao.repairOrResetOwnedScan(uid, candidate.id, patch.companyId, patch.managerUid, patch.creatorName, patch.creatorTerritory, patch.scanId)
                        }
                    }
                }
            }
            val pending = dao.pendingUploads(uid)
            var rejected = false
            for (rx in pending) {
                if (auth.currentUser?.uid != uid) return Result.success()
                val doc = if (rx.companyId == company && rx.scanId.isNotBlank()) {
                    firestore.collection("companies").document(rx.companyId).collection("team_scans").document(rx.scanId)
                } else null
                // Before failing or rejecting, reconcile if this exact owner's scan is already on Firestore.
                if (doc != null) {
                    val already = runCatching { doc.get(Source.SERVER).await() }.getOrNull()
                    if (already != null && already.exists()) {
                        if (already.getString("createdByUid") == uid && already.getString("scanId") == rx.scanId &&
                            already.getString("managerUid") == rx.managerUid &&
                            already.getString("doctorName") == ScanCloudFields.boundedText(rx.doctorName, 200) &&
                            already.getString("doctorSpecialty") == ScanCloudFields.boundedText(rx.doctorSpecialty, 200) &&
                            already.getString("territory") == ScanCloudFields.boundedText(rx.territory, 200)
                        ) {
                            val cloudApproved = already.getBoolean("duplicateApproved") == true
                            dao.markUploaded(uid, rx.id, rx.companyId, rx.scanId, cloudApproved)
                            if (cloudApproved == rx.duplicateApproved) {
                                approvalRejections.edit().remove(UserCaptureFiles.key(uid + "|" + rx.companyId + "|" + rx.scanId)).apply()
                            }
                            continue
                        }
                    }
                }
                // An empty snapshot when no manager is assigned stays pending/unrouted without rejection.
                if (rx.companyId.isBlank() || rx.managerUid.isBlank()) continue
                // A later reassignment must never silently reroute an old offline capture.
                if (rx.companyId != company || rx.scanId.isBlank() || rx.managerUid != membership.managerUid) {
                    dao.markRejected(uid, rx.id, rx.companyId, rx.scanId)
                    rejected = true
                    continue
                }
                try {
                    val targetDoc = checkNotNull(doc)
                    val localMedicines = dao.medicinesFor(uid, rx.id).take(100)
                    val medicines = localMedicines.map(ScanCloudFields::medicineMap)
                    val doctorName = ScanCloudFields.boundedText(rx.doctorName, 200)
                    val doctorSpecialty = ScanCloudFields.boundedText(rx.doctorSpecialty, 200)
                    val territory = ScanCloudFields.boundedText(rx.territory, 200)
                    val creatorName = ScanCloudFields.boundedText(rx.creatorName.ifBlank { name }, 200)
                    val creatorTerritory = ScanCloudFields.boundedText(rx.creatorTerritory.ifBlank { membership.territory }, 200)
                    val rawDate = ScanCloudFields.boundedRawDate(rx.prescriptionDate)
                    val existing = targetDoc.get(Source.SERVER).await()
                    if (existing.exists()) {
                        // An ACK may have been lost. Reconcile instead of updating.
                        if (existing.getString("createdByUid") != uid || existing.getString("scanId") != rx.scanId ||
                            existing.getString("managerUid") != rx.managerUid ||
                            existing.getString("doctorName") != doctorName ||
                            existing.getString("doctorSpecialty") != doctorSpecialty ||
                            existing.getString("territory") != territory || !ScanCloudFields.sameMedicines(existing.get("medicines"), localMedicines) ||
                            !ScanCloudFields.compatibleMetadata(existing, rawDate, localMedicines) || !ScanCloudFields.compatibleGeo(existing, rx) ||
                            (existing.contains("captureTimestamp") &&
                                (existing.get("captureTimestamp") as? Timestamp)?.toDate()?.time != rx.createdAt)) {
                            return Result.failure()
                        }
                    } else {
                        if (auth.currentUser?.uid != uid) return Result.success()
                        targetDoc.set(mapOf(
                            "scanId" to rx.scanId,
                            "doctorName" to doctorName,
                            "doctorSpecialty" to doctorSpecialty,
                            "territory" to territory,
                            "medicines" to medicines,
                            "prescription_date" to ScanCloudFields.timestamp(rx.prescriptionDate),
                            "prescription_date_raw" to rawDate,
                            "scannedBy" to name,
                            "createdByUid" to uid,
                            "creatorRole" to "MPO",
                            "managerUid" to rx.managerUid,
                            "creatorName" to creatorName,
                            "creatorTerritory" to creatorTerritory,
                            "captureTimestamp" to Timestamp(Date(rx.createdAt)),
                            "timestamp" to FieldValue.serverTimestamp(),
                        ) + ScanCloudFields.geoMap(rx) + ScanCloudFields.duplicateMap(rx)).await()
                    }
                    if (auth.currentUser?.uid != uid) return Result.success()
                    val uploadedApproved = if (existing.exists()) existing.getBoolean("duplicateApproved") == true else rx.duplicateApproved
                    dao.markUploaded(uid, rx.id, rx.companyId, rx.scanId, uploadedApproved)
                    if (uploadedApproved == rx.duplicateApproved) {
                        approvalRejections.edit().remove(UserCaptureFiles.key(uid + "|" + rx.companyId + "|" + rx.scanId)).apply()
                    }
                    if (!existing.exists()) dao.markMetadataSynced(uid, rx.companyId, rx.id, rx.scanId)
                } catch (e: FirebaseFirestoreException) {
                    if (e.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw e
                    if (auth.currentUser?.uid != uid) return Result.success()
                    dao.markRejected(uid, rx.id, rx.companyId, rx.scanId)
                    rejected = true
                }
            }
            // Approval writes are owner-only and mutate no attribution or scan content.
            for (rx in dao.pendingDuplicateApprovals(uid)) {
                val rejectionKey = UserCaptureFiles.key(uid + "|" + rx.companyId + "|" + rx.scanId)
                if (approvalRejections.getBoolean(rejectionKey, false)) continue
                if (auth.currentUser?.uid != uid) return Result.success()
                val verified = TrustedMembership.refreshSession(applicationContext, uid)
                if (auth.currentUser?.uid != uid) return Result.success()
                if (verified?.role != UserRole.MPO || !verified.active || verified.companyId != company) return Result.retry()
                if (rx.companyId != company) continue // Never reroute a capture to a different tenant.
                val scanRef = firestore.collection("companies").document(rx.companyId).collection("team_scans").document(rx.scanId)
                val remoteDoc = runCatching { scanRef.get(Source.SERVER).await() }.getOrNull()
                if (remoteDoc == null || !remoteDoc.exists() || remoteDoc.getString("createdByUid") != uid ||
                    remoteDoc.getBoolean("duplicateApproved") != rx.duplicateApproved) {
                    try {
                        scanRef.update("duplicateApproved", rx.duplicateApproved).await()
                    } catch (e: FirebaseFirestoreException) {
                        if (e.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw e
                        // Preserve the unacknowledged Room marker; persist a per-row denial
                        // separately so periodic work does not retry a permanent rejection.
                        if (auth.currentUser?.uid != uid) return Result.success()
                        val fresh = TrustedMembership.refreshSession(applicationContext, uid)
                        if (auth.currentUser?.uid != uid) return Result.success()
                        if (fresh?.role != UserRole.MPO || !fresh.active || fresh.companyId != company) return Result.retry()
                        check(approvalRejections.edit().putBoolean(rejectionKey, true).commit()) { "Could not persist approval rejection" }
                        rejected = true
                        continue
                    }
                }
                if (auth.currentUser?.uid != uid) return Result.success()
                val fresh = TrustedMembership.refreshSession(applicationContext, uid)
                if (auth.currentUser?.uid != uid) return Result.success()
                if (fresh?.role != UserRole.MPO || !fresh.active || fresh.companyId != company) return Result.retry()
                dao.finishDuplicateApproval(uid, company, rx.id, rx.scanId, rx.duplicateApproved)
                approvalRejections.edit().remove(rejectionKey).apply()
            }
            // Backfill previously uploaded scans that still have original local detail.
            // Transactions add missing metadata only; attribution and medicine rows stay immutable.
            var afterId = 0L
            while (true) {
                if (auth.currentUser?.uid != uid) return Result.success()
                val rows = dao.metadataBackfillCandidates(uid, company, afterId)
                if (rows.isEmpty()) break
                for (rx in rows) {
                    if (auth.currentUser?.uid != uid) return Result.success()
                    afterId = rx.id
                    val localMedicines = dao.medicinesFor(uid, rx.id).take(100)
                    val ref = firestore.collection("companies").document(company).collection("team_scans").document(rx.scanId)
                    val complete = try {
                        firestore.runTransaction { transaction ->
                            check(auth.currentUser?.uid == uid)
                            val doc = transaction.get(ref)
                            if (!doc.exists() || doc.getString("createdByUid") != uid || doc.getString("scanId") != rx.scanId ||
                                doc.getString("doctorName") != ScanCloudFields.boundedText(rx.doctorName, 200) ||
                                doc.getString("doctorSpecialty") != ScanCloudFields.boundedText(rx.doctorSpecialty, 200) ||
                                doc.getString("territory") != ScanCloudFields.boundedText(rx.territory, 200) ||
                                !ScanCloudFields.sameMedicines(doc.get("medicines"), localMedicines, requireCompany = false) ||
                                !ScanCloudFields.compatibleMetadata(doc, rx.prescriptionDate, localMedicines) ||
                                (doc.contains("captureTimestamp") && (doc.get("captureTimestamp") as? Timestamp)?.toDate()?.time != rx.createdAt)) {
                                false
                            } else {
                                val updates = mutableMapOf<String, Any>()
                                val date = ScanCloudFields.boundedRawDate(rx.prescriptionDate)
                                if (date != null && doc.get("prescription_date_raw") == null) updates["prescription_date_raw"] = date
                                val dateTimestamp = ScanCloudFields.timestamp(rx.prescriptionDate)
                                if (dateTimestamp != null && doc.get("prescription_date") == null) updates["prescription_date"] = dateTimestamp
                                if (doc.get("medex_product_ids") == null && localMedicines.any { !it.medexProductId.isNullOrBlank() }) {
                                    val encoded = ScanCloudFields.encodeIds(localMedicines)
                                    if (encoded.length <= 32_000) updates["medex_product_ids"] = encoded
                                }
                                if (updates.isNotEmpty()) transaction.update(ref, updates)
                                true
                            }
                        }.await()
                    } catch (e: FirebaseFirestoreException) {
                        if (e.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw e
                        false
                    }
                    if (complete && auth.currentUser?.uid == uid) dao.markMetadataSynced(uid, company, rx.id, rx.scanId)
                }
                if (rows.size < 100) break
            }
            if (rejected) return Result.failure()
            return Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.retry()
        }
    }
}

object UploadScheduling {
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    fun workTag(uid: String): String = "rx-upload-user-" + UserCaptureFiles.key(uid)
    fun periodicName(uid: String): String = "rx-upload-" + UserCaptureFiles.key(uid)

    /** Periodic work rescues a crash between Room commit and one-shot enqueue. */
    fun start(context: Context, uid: String) {
        if (uid.isBlank() || uid == "legacy_user") return
        val manager = WorkManager.getInstance(context)
        val periodic = PeriodicWorkRequestBuilder<UploadScanWorker>(15, TimeUnit.MINUTES)
            .setConstraints(network).setInputData(workDataOf("uid" to uid)).addTag(workTag(uid)).build()
        manager.enqueueUniquePeriodicWork(periodicName(uid), ExistingPeriodicWorkPolicy.KEEP, periodic)
        enqueue(context, uid)
    }

    fun enqueue(context: Context, uid: String): UUID? {
        if (uid.isBlank() || uid == "legacy_user") return null
        val request = OneTimeWorkRequestBuilder<UploadScanWorker>()
            .setConstraints(network).setInputData(workDataOf("uid" to uid)).addTag(workTag(uid)).build()
        WorkManager.getInstance(context).enqueue(request)
        return request.id
    }

    fun enqueueExpedited(context: Context, uid: String): UUID? {
        if (uid.isBlank() || uid == "legacy_user") return null
        val request = OneTimeWorkRequestBuilder<UploadScanWorker>()
            .setConstraints(network)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setInputData(workDataOf("uid" to uid))
            .addTag(workTag(uid))
            .build()
        WorkManager.getInstance(context).enqueue(request)
        return request.id
    }
}

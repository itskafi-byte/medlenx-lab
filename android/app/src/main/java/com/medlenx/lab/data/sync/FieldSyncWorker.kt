package com.medlenx.lab.data.sync

import android.content.Context
import androidx.room.withTransaction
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
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentReference
import com.medlenx.lab.data.local.DailyCallReportEntity
import com.medlenx.lab.data.local.DoctorVisitEntity
import com.medlenx.lab.data.local.PharmacyVisitEntity
import com.medlenx.lab.data.local.MpoTargetAllocationEntity
import com.medlenx.lab.data.local.JointFieldworkEntity
import com.medlenx.lab.data.local.AsmIssueEntity
import com.medlenx.lab.data.local.TeamMeetingEntity
import com.medlenx.lab.data.local.MedLenXDatabase
import com.medlenx.lab.data.local.UserCaptureFiles
import com.medlenx.lab.data.model.UserRole
import com.medlenx.lab.data.repo.MpoSyncRecovery
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/** Field outbox. UI saves must retain the original tenant and manager snapshots. */
class FieldSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val uid = inputData.getString("uid")?.takeIf { it.isNotBlank() && it != "legacy_user" } ?: return Result.failure()
        val app = TrustedMembership.firebase(applicationContext) ?: return Result.retry()
        val auth = FirebaseAuth.getInstance(app)
        if (auth.currentUser?.uid != uid) return Result.success()
        return try {
            val member = try {
                TrustedMembership.refreshSession(applicationContext, uid)
            } catch (e: FirebaseFirestoreException) {
                if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) return Result.success()
                throw e
            } ?: return Result.success()
            if (auth.currentUser?.uid != uid || !member.active || member.companyId.isBlank()) return Result.success()
            val company = member.companyId
            val root = FirebaseFirestore.getInstance(app).collection("companies").document(company)
            val db = MedLenXDatabase.get(applicationContext)
            val dao = db.fieldWorkDao()
            var rejected = false
            // Only update a row if it is still exactly the version that was sent. A
            // concurrent local edit remains pending, not falsely acknowledged.
            suspend fun send(collection: String, id: String, payload: Map<String, Any?>, merge: Boolean = false,
                             update: Boolean = false, finish: suspend (String) -> Unit) {
                if (id.isBlank() || '/' in id || id == "." || id == "..") return
                if (auth.currentUser?.uid != uid) throw CancellationException("account changed")
                val ref = root.collection(collection).document(id)
                var state = "UPLOADED"
                try {
                    if (update) ref.update(payload.mapValues { (_, value) -> value ?: com.google.firebase.firestore.FieldValue.delete() }).await()
                    else if (merge) ref.set(payload, SetOptions.merge()).await()
                    else ref.set(payload).await()
                } catch (e: FirebaseFirestoreException) {
                    if (e.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw e
                    // Create-only calls/visits can have a lost acknowledgement.
                    // Confirm the entire submitted payload before accepting it.
                    val same = if (collection == "doctor_calls" || collection == "pharmacy_visits") {
                        try {
                            val existing = ref.get(Source.SERVER).await()
                            existing.exists() && payload.all { (key, value) ->
                                val actual = existing.get(key)
                                if (value is Number && actual is Number) value.toDouble() == actual.toDouble() else value == actual
                            }
                        } catch (read: FirebaseFirestoreException) {
                            if (read.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw read
                            false
                        }
                    } else false
                    if (!same) { state = "FAILED_REJECTED"; rejected = true }
                }
                if (auth.currentUser?.uid != uid) throw CancellationException("account changed")
                db.withTransaction {
                    check(auth.currentUser?.uid == uid)
                    finish(state)
                    check(auth.currentUser?.uid == uid)
                }
            }
            if (member.role == UserRole.MPO) {
                val manager = member.managerUid
                if (!manager.isNullOrBlank()) {
                    db.withTransaction {
                        check(auth.currentUser?.uid == uid)
                        for (c in dao.mpoSyncCandidateCalls(uid)) {
                            if ((c.companyId.isBlank() || c.managerUid.isBlank() || c.cloudId.isBlank()) &&
                                MpoSyncRecovery.canRepairDoctorCall(uid, c, member)) {
                                dao.saveCall(c.copy(companyId = company, managerUid = manager,
                                    cloudId = c.cloudId.ifBlank { UUID.randomUUID().toString() }, syncStatus = "PENDING"))
                            }
                        }
                        for (v in dao.mpoSyncCandidatePharmacies(uid)) {
                            if ((v.company.isBlank() || v.managerUid.isBlank() || v.cloudId.isBlank()) &&
                                MpoSyncRecovery.canRepairPharmacyVisit(uid, v, member)) {
                                dao.savePharmacy(v.copy(company = company, managerUid = manager,
                                    cloudId = v.cloudId.ifBlank { UUID.randomUUID().toString() }, syncStatus = "PENDING"))
                            }
                        }
                        for (rep in dao.mpoSyncCandidateReports(uid)) {
                            if ((rep.company.isBlank() || rep.managerUid.isBlank() || rep.cloudId.isBlank()) &&
                                MpoSyncRecovery.canRepairDailyReport(uid, rep, member)) {
                                dao.saveReport(rep.copy(company = company, managerUid = manager,
                                    cloudId = rep.cloudId.ifBlank { "${uid}_${rep.reportDate}" }, syncStatus = "PENDING"))
                            }
                        }
                        check(auth.currentUser?.uid == uid)
                    }
                }
                for (r in dao.pendingCalls(uid, company)) {
                    if (r.managerUid.isBlank() || r.managerUid != member.managerUid) continue
                    send("doctor_calls", r.cloudId, mapOf("createdByUid" to uid, "mpoUid" to uid, "managerUid" to r.managerUid,
                        "doctorName" to r.doctorName, "specialty" to r.specialty, "mrId" to r.mrId, "visitedAt" to r.visitedAt, "session" to r.session,
                        "detailedBrands" to r.detailedBrands, "samplesDistributed" to r.samplesDistributed,
                        "literatureLeft" to r.literatureLeft, "competitorNotes" to r.competitorNotes, "lat" to r.lat, "lng" to r.lng)) { state ->
                        if (dao.callById(r.id) == r) dao.saveCall(r.copy(syncStatus = state))
                    }
                }
                for (r in dao.pendingPharmacies(uid, company)) {
                    if (r.managerUid.isBlank() || r.managerUid != member.managerUid) continue
                    send("pharmacy_visits", r.cloudId, mapOf("createdByUid" to uid, "mpoUid" to uid, "managerUid" to r.managerUid,
                        "pharmacyName" to r.pharmacyName, "chemistName" to r.chemistName, "territory" to r.territory,
                        "district" to r.district, "lat" to r.lat, "lng" to r.lng, "stockStatus" to r.stockStatus,
                        "outOfStockBrands" to r.outOfStockBrands, "fastMovingCompetitor" to r.fastMovingCompetitor,
                        "orderAmountBdt" to r.orderAmountBdt, "notes" to r.notes, "visitedAt" to r.visitedAt)) { state ->
                        if (dao.pharmacyById(r.id) == r) dao.savePharmacy(r.copy(syncStatus = state))
                    }
                }
                for (r in dao.pendingMpoReports(uid, company)) {
                    if (r.managerUid.isBlank() || r.managerUid != member.managerUid || r.cloudId != uid + "_" + r.reportDate) continue
                    val ref = root.collection("dcr_reports").document(r.cloudId)
                    val existing = runCatching { ref.get(Source.SERVER).await() }.getOrNull()
                    if (existing != null && existing.exists() && existing.getString("status") == "REVIEWED" &&
                        existing.getString("createdByUid") == uid && existing.getString("managerUid") == r.managerUid) {
                        db.withTransaction {
                            check(auth.currentUser?.uid == uid)
                            if (dao.reportById(r.id) == r) {
                                dao.saveReport(r.copy(status = "REVIEWED", asmFeedback = existing.getString("asmFeedback").orEmpty(),
                                    reviewedAt = (existing.get("reviewedAt") as? com.google.firebase.Timestamp)?.toDate()?.time
                                        ?: (existing.get("reviewedAt") as? Number)?.toLong(),
                                    syncStatus = "UPLOADED"))
                            }
                            check(auth.currentUser?.uid == uid)
                        }
                        continue
                    }
                    if (existing != null && existing.exists()) {
                        send("dcr_reports", r.cloudId, mapOf(
                            "morningDoctorCalls" to r.morningDoctorCalls, "eveningDoctorCalls" to r.eveningDoctorCalls,
                            "pharmacyVisitsCount" to r.pharmacyVisitsCount, "rxScannedCount" to r.rxScannedCount,
                            "ordersBookedBdt" to r.ordersBookedBdt, "marketFeedback" to r.marketFeedback, "status" to r.status,
                            "submittedAt" to r.submittedAt), update = true) { state ->
                            if (dao.reportById(r.id) == r) dao.saveReport(r.copy(syncStatus = state))
                        }
                    } else {
                        send("dcr_reports", r.cloudId, mapOf("createdByUid" to uid, "mpoUid" to uid, "managerUid" to r.managerUid,
                            "reportDate" to r.reportDate, "morningDoctorCalls" to r.morningDoctorCalls, "eveningDoctorCalls" to r.eveningDoctorCalls,
                            "pharmacyVisitsCount" to r.pharmacyVisitsCount, "rxScannedCount" to r.rxScannedCount,
                            "ordersBookedBdt" to r.ordersBookedBdt, "marketFeedback" to r.marketFeedback, "status" to r.status,
                            "submittedAt" to r.submittedAt), merge = true) { state ->
                            if (dao.reportById(r.id) == r) dao.saveReport(r.copy(syncStatus = state))
                        }
                    }
                }
            } else if (member.role == UserRole.AM_ASM) {
                for (r in dao.pendingTargets(uid, company)) {
                    send("mpo_targets", r.id, mapOf("mpoUid" to r.mpoUid, "managerUid" to uid, "month" to r.month,
                        "dailyRxTarget" to r.dailyRxTarget, "monthlyRxTarget" to r.monthlyRxTarget,
                        "brandTargetsJson" to r.brandTargetsJson, "updatedBy" to r.updatedBy, "updatedAt" to r.updatedAt)) { state ->
                        if (dao.targetById(r.id) == r) dao.saveTarget(r.copy(syncStatus = state))
                    }
                }
                for (r in dao.pendingJoint(uid, company)) {
                    send("joint_fieldwork", r.cloudId, mapOf("managerUid" to uid, "mpoUid" to r.mpoUid, "mpoName" to r.mpoName,
                        "date" to r.date, "territory" to r.territory, "doctorsVisited" to r.doctorsVisited,
                        "pitchRating" to r.pitchRating, "disciplineRating" to r.disciplineRating,
                        "coachingNotes" to r.coachingNotes, "actionItems" to r.actionItems, "createdAt" to r.createdAt)) { state ->
                        if (dao.jointById(r.id) == r) dao.saveJoint(r.copy(syncStatus = state))
                    }
                }
                for (r in dao.pendingIssues(uid, company)) {
                    send("asm_issues", r.cloudId, mapOf("managerUid" to uid, "relatedMpoUid" to r.relatedMpoUid,
                        "category" to r.category, "title" to r.title, "accountOrDepotName" to r.accountOrDepotName,
                        "details" to r.details, "priority" to r.priority, "status" to r.status,
                        "createdAt" to r.createdAt, "updatedAt" to r.updatedAt)) { state ->
                        if (dao.issueById(r.id) == r) dao.saveIssue(r.copy(syncStatus = state))
                    }
                }
                for (r in dao.pendingMeetings(uid, company)) {
                    send("team_meetings", r.cloudId, mapOf("managerUid" to uid, "title" to r.title, "meetingType" to r.meetingType,
                        "date" to r.date, "attendeeMpoUidsJson" to r.attendeeMpoUidsJson,
                        "newProductLaunches" to r.newProductLaunches, "promoMaterialsDistributed" to r.promoMaterialsDistributed,
                        "strategyNotes" to r.strategyNotes, "createdAt" to r.createdAt)) { state ->
                        if (dao.meetingById(r.id) == r) dao.saveMeeting(r.copy(syncStatus = state))
                    }
                }
                for (r in dao.pendingReviews(uid, company)) {
                    if (r.reviewedAt == null) continue
                    send("dcr_reports", r.cloudId, mapOf("status" to "REVIEWED", "asmFeedback" to r.asmFeedback,
                        "reviewedAt" to r.reviewedAt), update = true) { state ->
                        if (dao.reportById(r.id) == r) dao.saveReport(r.copy(syncStatus = state))
                    }
                }
                TeamRosterSync.refresh(applicationContext, uid, company)
            }
            pull(root, db, auth, uid, company, member.role)
            if (rejected) Result.failure() else Result.success()
        } catch (e: CancellationException) { throw e }
        catch (e: FirebaseFirestoreException) {
            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) Result.failure() else Result.retry()
        } catch (_: Exception) { Result.retry() }
    }
    private suspend fun pull(root: DocumentReference, db: MedLenXDatabase, auth: FirebaseAuth,
                             uid: String, company: String, role: UserRole) {
        val dao = db.fieldWorkDao()
        suspend fun pages(collection: String, field: String, action: suspend (DocumentSnapshot) -> Unit) {
            val base: Query = root.collection(collection).whereEqualTo(field, uid)
                .orderBy(FieldPath.documentId()).limit(100)
            var cursor: DocumentSnapshot? = null
            do {
                if (auth.currentUser?.uid != uid) throw CancellationException("account changed")
                val page = (cursor?.let { base.startAfter(it) } ?: base).get(Source.SERVER).await()
                val fresh = TrustedMembership.refreshSession(applicationContext, uid)
                if (auth.currentUser?.uid != uid || fresh?.companyId != company || fresh.role != role)
                    throw CancellationException("membership changed")
                db.withTransaction {
                    check(auth.currentUser?.uid == uid)
                    for (doc in page.documents) if (!doc.metadata.hasPendingWrites() && doc.getString(field) == uid) action(doc)
                    check(auth.currentUser?.uid == uid)
                }
                cursor = if (page.documents.count() == 100) page.documents.last() else null
            } while (cursor != null)
        }
        fun DocumentSnapshot.text(key: String) = getString(key).orEmpty()
        fun DocumentSnapshot.long(key: String) = getLong(key) ?: 0L
        fun DocumentSnapshot.double(key: String) = (get(key) as? Number)?.toDouble() ?: 0.0
        fun DocumentSnapshot.time(key: String): Long? = when (val v = get(key)) {
            is com.google.firebase.Timestamp -> v.toDate().time
            is Number -> v.toLong()
            else -> null
        }
        if (role == UserRole.MPO) {
            pages("mpo_targets", "mpoUid") { doc ->
                val old = dao.targetById(doc.id)
                if (old == null || (old.company == company && old.mpoUid == uid && old.syncStatus == "UPLOADED")) {
                    dao.saveTarget(MpoTargetAllocationEntity(doc.id, company, uid, doc.text("managerUid"), doc.text("month"),
                        doc.long("dailyRxTarget").toInt(), doc.long("monthlyRxTarget").toInt(), doc.text("brandTargetsJson"),
                        doc.text("updatedBy"), doc.time("updatedAt") ?: 0, "UPLOADED"))
                }
            }
            pages("dcr_reports", "mpoUid") { doc ->
                if (doc.text("status") != "REVIEWED" || doc.text("createdByUid") != uid) return@pages
                db.withTransaction {
                    val old = dao.reportByCloud(company, doc.id)
                    if (old != null) {
                        if (old.userId == uid && old.syncStatus == "UPLOADED" && old.managerUid == doc.text("managerUid"))
                            dao.saveReport(old.copy(status = "REVIEWED", asmFeedback = doc.text("asmFeedback"), reviewedAt = doc.time("reviewedAt")))
                    } else {
                        // Restore a reviewed report on a new device without replacing an unsent local edit.
                        val manager = doc.text("managerUid").takeIf { it.isNotBlank() } ?: return@withTransaction
                        val date = doc.text("reportDate").takeIf { it.isNotBlank() } ?: return@withTransaction
                        if (doc.id != uid + "_" + date) return@withTransaction
                        dao.saveReport(DailyCallReportEntity(0, doc.id, uid, manager, company, date,
                            doc.long("morningDoctorCalls").toInt(), doc.long("eveningDoctorCalls").toInt(), doc.long("pharmacyVisitsCount").toInt(),
                            doc.long("rxScannedCount").toInt(), doc.double("ordersBookedBdt"), doc.text("marketFeedback"), "REVIEWED",
                            doc.text("asmFeedback"), doc.time("submittedAt"), doc.time("reviewedAt"), "UPLOADED"))
                    }
                }
            }
            return
        }
        // One equality filter with document-ID pagination uses Firestore's
        // single-field indexes. Never replace an unacknowledged local edit.
        pages("mpo_targets", "managerUid") { doc ->
            val mpo = doc.getString("mpoUid")?.takeIf { it.isNotBlank() } ?: return@pages
            val month = doc.getString("month") ?: return@pages
            val daily = doc.getLong("dailyRxTarget") ?: return@pages
            val monthly = doc.getLong("monthlyRxTarget") ?: return@pages
            if (daily !in 0..Int.MAX_VALUE.toLong() || monthly !in 0..Int.MAX_VALUE.toLong()) return@pages
            val old = dao.targetById(doc.id)
            if (old != null && (old.company != company || old.managerUid != uid || old.mpoUid != mpo || old.syncStatus != "UPLOADED")) return@pages
            dao.saveTarget(MpoTargetAllocationEntity(doc.id, company, mpo, uid, month, daily.toInt(), monthly.toInt(),
                doc.text("brandTargetsJson"), doc.text("updatedBy"), doc.time("updatedAt") ?: 0, "UPLOADED"))
        }
        pages("joint_fieldwork", "managerUid") { doc ->
            val mpo = doc.getString("mpoUid")?.takeIf { it.isNotBlank() } ?: return@pages
            val date = doc.getString("date") ?: return@pages
            val pitch = doc.getLong("pitchRating") ?: return@pages
            val discipline = doc.getLong("disciplineRating") ?: return@pages
            if (pitch !in 1L..5L || discipline !in 1L..5L) return@pages
            val old = dao.jointByCloud(company, doc.id)
            if (old != null && (old.managerUid != uid || old.mpoUid != mpo || old.syncStatus != "UPLOADED")) return@pages
            dao.saveJoint(JointFieldworkEntity(old?.id ?: 0, doc.id, company, uid, mpo, doc.text("mpoName"), date,
                doc.text("territory"), doc.text("doctorsVisited"), pitch.toInt(), discipline.toInt(), doc.text("coachingNotes"),
                doc.text("actionItems"), doc.time("createdAt") ?: 0, "UPLOADED"))
        }
        pages("asm_issues", "managerUid") { doc ->
            val category = doc.getString("category") ?: return@pages
            val title = doc.getString("title") ?: return@pages
            val status = doc.getString("status") ?: return@pages
            val old = dao.issueByCloud(company, doc.id)
            if (old != null && (old.managerUid != uid || old.syncStatus != "UPLOADED")) return@pages
            dao.saveIssue(AsmIssueEntity(old?.id ?: 0, doc.id, company, uid, doc.text("relatedMpoUid"), category, title,
                doc.text("accountOrDepotName"), doc.text("details"), doc.text("priority"), status,
                doc.time("createdAt") ?: 0, doc.time("updatedAt") ?: 0, "UPLOADED"))
        }
        pages("team_meetings", "managerUid") { doc ->
            val title = doc.getString("title") ?: return@pages
            val type = doc.getString("meetingType") ?: return@pages
            val date = doc.getString("date") ?: return@pages
            val old = dao.meetingByCloud(company, doc.id)
            if (old != null && (old.managerUid != uid || old.syncStatus != "UPLOADED")) return@pages
            dao.saveMeeting(TeamMeetingEntity(old?.id ?: 0, doc.id, company, uid, title, type, date,
                doc.text("attendeeMpoUidsJson"), doc.text("newProductLaunches"), doc.text("promoMaterialsDistributed"),
                doc.text("strategyNotes"), doc.time("createdAt") ?: 0, "UPLOADED"))
        }
        pages("team_scans", "managerUid") { doc ->
            val creator = doc.getString("createdByUid")?.takeIf { it.isNotBlank() } ?: return@pages
            val rxDao = db.prescriptionDao()
            if (rxDao.isDeletedScan(uid, company, doc.id) != 0) return@pages
            val parsed = RestoreHistoryWorker.parse(doc, uid, company, creator) ?: return@pages
            if (rxDao.countByScanId(uid, doc.id) != 0) {
                rxDao.updateCloudDuplicate(uid, company, doc.id, creator, parsed.first.imageHash.orEmpty(),
                    parsed.first.contentFingerprint, parsed.first.isDuplicate, parsed.first.duplicateOfScanId, (doc.get("duplicateApproved") as? Boolean), true)
                rxDao.updateRestoredGeo(uid, company, doc.id, parsed.first.lat, parsed.first.lng,
                    parsed.first.geoDistrict.takeIf { it.isNotBlank() }, parsed.first.upazila.takeIf { it.isNotBlank() },
                    parsed.first.territoryVerdict.takeIf { it != "UNKNOWN" })
                (doc.get("captureTimestamp") as? com.google.firebase.Timestamp)?.toDate()?.time?.let {
                    rxDao.updateRestoredCaptureTime(uid, company, doc.id, it)
                }
                parsed.first.prescriptionDate?.let { rxDao.updateRestoredPrescriptionDate(uid, company, doc.id, it) }
                parsed.second.forEach { med ->
                    med.medexProductId?.let { rxDao.updateRestoredProductId(uid, company, doc.id, med.lineNumber, med.brandName, it) }
                }
                return@pages
            }
            val id = rxDao.insertRestored(parsed.first)
            if (id != -1L) rxDao.insertMedicines(parsed.second.map { med ->
                val original = med.companyName
                med.copy(prescriptionId = id, rawCompanyName = original,
                    companyName = original?.let { db.manufacturerAliasDao().canonicalFor(it) ?: it })
            })
        }
        val freshScanMember = TrustedMembership.refreshSession(applicationContext, uid)
        if (auth.currentUser?.uid != uid || freshScanMember?.companyId != company || freshScanMember.role != UserRole.AM_ASM)
            throw CancellationException("membership changed")
        db.withTransaction { HistoricalDuplicateReconciler.reconcile(db, uid, company, uid, null) { auth.currentUser?.uid == uid } }
        pages("dcr_reports", "managerUid") { doc ->
            val mpo = doc.text("mpoUid"); if (mpo.isBlank()) return@pages
            val old = dao.reportByCloud(company, doc.id)
            if (old != null && (old.userId != mpo || old.managerUid != uid || old.syncStatus != "UPLOADED")) return@pages
            dao.saveReport(DailyCallReportEntity(old?.id ?: 0, doc.id, mpo, uid, company, doc.text("reportDate"),
                doc.long("morningDoctorCalls").toInt(), doc.long("eveningDoctorCalls").toInt(), doc.long("pharmacyVisitsCount").toInt(),
                doc.long("rxScannedCount").toInt(), doc.double("ordersBookedBdt"), doc.text("marketFeedback"), doc.text("status"),
                doc.text("asmFeedback"), doc.time("submittedAt"), doc.time("reviewedAt"), "UPLOADED"))
        }
        pages("doctor_calls", "managerUid") { doc ->
            val mpo = doc.text("mpoUid"); if (mpo.isBlank()) return@pages
            val old = dao.callByCloud(company, doc.id)
            if (old != null && (old.userId != mpo || old.managerUid != uid || old.syncStatus != "UPLOADED")) return@pages
            dao.saveCall(DoctorVisitEntity(id = old?.id ?: 0, userId = mpo, targetId = old?.targetId ?: dao.nextImportedCallTargetId(),
                prescriptionId = old?.prescriptionId ?: 0, doctorName = doc.text("doctorName"), mrId = doc.text("mrId"),
                visitedAt = doc.time("visitedAt") ?: 0, companyId = company, cloudId = doc.id, managerUid = uid,
                specialty = doc.text("specialty"), session = doc.text("session"), detailedBrands = doc.text("detailedBrands"), samplesDistributed = doc.text("samplesDistributed"),
                literatureLeft = doc.getBoolean("literatureLeft") == true, competitorNotes = doc.text("competitorNotes"),
                lat = (doc.get("lat") as? Number)?.toDouble(), lng = (doc.get("lng") as? Number)?.toDouble(), syncStatus = "UPLOADED"))
        }
        pages("pharmacy_visits", "managerUid") { doc ->
            val mpo = doc.text("mpoUid"); if (mpo.isBlank()) return@pages
            val old = dao.pharmacyByCloud(company, doc.id)
            if (old != null && (old.userId != mpo || old.managerUid != uid || old.syncStatus != "UPLOADED")) return@pages
            dao.savePharmacy(PharmacyVisitEntity(old?.id ?: 0, doc.id, mpo, uid, company, doc.text("pharmacyName"),
                doc.text("chemistName"), doc.text("territory"), doc.text("district"), (doc.get("lat") as? Number)?.toDouble(),
                (doc.get("lng") as? Number)?.toDouble(), doc.text("stockStatus"), doc.text("outOfStockBrands"),
                doc.text("fastMovingCompetitor"), doc.double("orderAmountBdt"), doc.text("notes"), doc.time("visitedAt") ?: 0, "UPLOADED"))
        }
    }
}

object FieldSyncScheduler {
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    private fun tag(uid: String) = "field-sync-" + UserCaptureFiles.key(uid)
    fun enqueueNow(context: Context, uid: String): UUID? {
        if (uid.isBlank() || uid == "legacy_user") return null
        val request = OneTimeWorkRequestBuilder<FieldSyncWorker>().setConstraints(network)
            .setInputData(workDataOf("uid" to uid)).addTag(tag(uid)).build()
        WorkManager.getInstance(context).enqueue(request)
        return request.id
    }
    fun enqueueExpedited(context: Context, uid: String): UUID? {
        if (uid.isBlank() || uid == "legacy_user") return null
        val request = OneTimeWorkRequestBuilder<FieldSyncWorker>()
            .setConstraints(network)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setInputData(workDataOf("uid" to uid))
            .addTag(tag(uid))
            .build()
        WorkManager.getInstance(context).enqueue(request)
        return request.id
    }
    fun schedulePeriodic(context: Context, uid: String) {
        if (uid.isBlank() || uid == "legacy_user") return
        val request = PeriodicWorkRequestBuilder<FieldSyncWorker>(15, TimeUnit.MINUTES).setConstraints(network)
            .setInputData(workDataOf("uid" to uid)).addTag(tag(uid)).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(tag(uid), ExistingPeriodicWorkPolicy.KEEP, request)
    }
    fun cancel(context: Context, uid: String) {
        if (uid.isBlank() || uid == "legacy_user") return
        WorkManager.getInstance(context).cancelAllWorkByTag(tag(uid))
    }
}

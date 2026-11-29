package com.medlenx.lab.data.sync

import com.medlenx.lab.data.local.AuditFeedEvent
import com.medlenx.lab.data.local.MedLenXDatabase
import com.medlenx.lab.data.repo.PHash
import com.medlenx.lab.data.repo.PrescriptionFingerprint
import com.medlenx.lab.data.repo.RxAudit

/** Local-only, deterministic, tenant-scoped history analysis. Never queues an upload. */
internal object HistoricalDuplicateReconciler {
    private fun scan(e: AuditFeedEvent): PrescriptionFingerprint.Scan {
        val r = e.prescription
        return PrescriptionFingerprint.Scan(r.scanId.ifBlank { "local-${r.id}" }, r.creatorUid.ifBlank { r.userId },
            r.doctorName, e.medicines.map { PrescriptionFingerprint.Medicine(it.brandName, it.generic, it.medexProductId.orEmpty()) },
            r.createdAt, r.prescriptionDate)
    }
    suspend fun reconcile(db: MedLenXDatabase, uid: String, company: String, manager: String?, owner: String?, stillValid: () -> Boolean) {
        check(stillValid())
        val dao = db.prescriptionDao()
        val originals = mutableMapOf<String, MutableList<AuditFeedEvent>>()
        for (event in dao.historicalDuplicateEvents(uid, company, manager, owner)) {
            val rx = event.prescription
            val draft = scan(event)
            val prior = originals.getOrPut(draft.creatorUid) { mutableListOf() }
            if (rx.isDuplicate) continue
            val original = prior.firstOrNull { earlier ->
                val h1 = rx.imageHash?.takeIf { it.matches(Regex("[0-9a-fA-F]{16}")) }
                val h2 = earlier.prescription.imageHash?.takeIf { it.matches(Regex("[0-9a-fA-F]{16}")) }
                val visual = h1 != null && h2 != null && (PHash.hammingDistance(h1, h2)?.let { it <= RxAudit.DUPLICATE_THRESHOLD } == true)
                visual || PrescriptionFingerprint.contentMatches(draft, scan(earlier))
            }
            if (original == null) prior.add(event) else
                dao.markHistoricalDuplicate(uid, company, rx.id, original.prescription.id, original.prescription.scanId.takeIf { it.isNotBlank() })
        }
        check(stillValid())
    }
}

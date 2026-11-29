package com.medlenx.lab.data.repo

import com.medlenx.lab.data.local.AuditFeedEvent
import com.medlenx.lab.data.local.PrescriptionEntity
import com.medlenx.lab.data.model.EnrichedMedicine
import com.medlenx.lab.data.model.VlScanResult

/** Local-only detection. The caller must supply only the current MPO's non-deleted rows. */
object DuplicateDetector {
    fun draft(uid: String, rx: PrescriptionEntity, result: VlScanResult, enriched: List<EnrichedMedicine>): PrescriptionFingerprint.Scan =
        PrescriptionFingerprint.Scan("__new_capture__", uid, rx.doctorName, result.medicines.mapIndexed { index, med ->
            val e = enriched.getOrNull(index)
            PrescriptionFingerprint.Medicine(med.brandName, med.genericName.ifBlank { e?.genericName.orEmpty() }, e?.medexProductId.orEmpty())
        }, rx.createdAt, rx.prescriptionDate)

    private fun previous(e: AuditFeedEvent): PrescriptionFingerprint.Scan = PrescriptionFingerprint.Scan(
        e.prescription.scanId.ifBlank { "local-${e.prescription.id}" }, e.prescription.userId,
        e.prescription.doctorName, e.medicines.map { PrescriptionFingerprint.Medicine(it.brandName, it.generic, it.medexProductId.orEmpty()) },
        e.prescription.createdAt, e.prescription.prescriptionDate)

    /** Return the earliest matching local row; visual match needs a real, valid 64-bit digest. */
    fun find(draft: PrescriptionFingerprint.Scan, hash: String?, candidates: List<AuditFeedEvent>): PrescriptionEntity? {
        val validHash = hash?.takeIf { it.matches(Regex("[0-9a-fA-F]{16}")) }
        return candidates.asSequence().filter { event ->
            val rx = event.prescription
            rx.userId == draft.creatorUid && (rx.creatorUid.isBlank() || rx.creatorUid == draft.creatorUid) && rx.createdAt <= draft.createdAt
        }.sortedWith(compareBy<AuditFeedEvent> { it.prescription.createdAt }.thenBy { it.prescription.id })
            .firstOrNull { event ->
                val oldHash = event.prescription.imageHash?.takeIf { it.matches(Regex("[0-9a-fA-F]{16}")) }
                val visual = if (validHash != null && oldHash != null) PHash.hammingDistance(validHash, oldHash)?.let { it <= RxAudit.DUPLICATE_THRESHOLD } == true else false
                visual || PrescriptionFingerprint.contentMatches(draft, previous(event))
            }?.prescription
    }
}

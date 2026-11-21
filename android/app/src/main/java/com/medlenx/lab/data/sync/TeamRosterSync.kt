package com.medlenx.lab.data.sync

import android.content.Context
import androidx.room.withTransaction
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.medlenx.lab.data.local.MedLenXDatabase
import com.medlenx.lab.data.local.TeamMemberCacheEntity
import com.medlenx.lab.data.model.UserRole
import kotlinx.coroutines.tasks.await

/** Server-only roster refresh. Not scheduled independently of field sync. */
internal object TeamRosterSync {
    suspend fun refresh(context: Context, uid: String, company: String) {
        val app = TrustedMembership.firebase(context) ?: error("Firebase unavailable")
        val auth = FirebaseAuth.getInstance(app)
        check(auth.currentUser?.uid == uid)
        val initial = TrustedMembership.refreshSession(context, uid)
        check(auth.currentUser?.uid == uid && initial?.companyId == company && initial.role == UserRole.AM_ASM)
        val query = FirebaseFirestore.getInstance(app).collection("companies").document(company)
            .collection("members").whereEqualTo("managerUid", uid).whereEqualTo("active", true)
            .orderBy(FieldPath.documentId()).limit(100)
        val rows = mutableListOf<TeamMemberCacheEntity>()
        var cursor: DocumentSnapshot? = null
        do {
            check(auth.currentUser?.uid == uid)
            val page = (cursor?.let { query.startAfter(it) } ?: query).get(Source.SERVER).await()
            check(auth.currentUser?.uid == uid)
            for (doc in page.documents) {
                if (doc.metadata.hasPendingWrites() || doc.getBoolean("active") != true ||
                    doc.getString("role") != "MPO" || doc.getString("managerUid") != uid) continue
                val target = doc.getLong("dailyRxTarget")?.coerceIn(1, 9999)?.toInt() ?: 10
                rows.add(TeamMemberCacheEntity(
                    uid = doc.id, company = company, managerUid = uid,
                    displayName = doc.getString("displayName").orEmpty(),
                    employeeId = doc.getString("employeeId").orEmpty(),
                    territory = doc.getString("territory").orEmpty(),
                    district = doc.getString("district").orEmpty(),
                    avatarId = doc.getString("avatarId").orEmpty(), dailyRxTarget = target,
                    active = true, lastActiveAt = doc.getTimestamp("lastActiveAt")?.toDate()?.time,
                ))
            }
            cursor = if (page.documents.count() == 100) page.documents.last() else null
        } while (cursor != null)
        // Do not replace the offline cache with a partial page or stale session.
        val session = TrustedMembership.refreshSession(context, uid)
        check(auth.currentUser?.uid == uid && session?.companyId == company && session.role == UserRole.AM_ASM)
        val db = MedLenXDatabase.get(context)
        db.withTransaction {
            check(auth.currentUser?.uid == uid)
            db.fieldWorkDao().clearTeam(company, uid)
            db.fieldWorkDao().saveTeamMembers(rows)
            check(auth.currentUser?.uid == uid)
        }
    }
}

package com.medlenx.lab.data.sync

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.medlenx.lab.BuildConfig
import com.medlenx.lab.data.local.UserCaptureFiles
import com.medlenx.lab.data.model.ServerRolePolicy
import com.medlenx.lab.data.model.TrustedMemberSession
import com.medlenx.lab.data.model.UserRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

/** Company IDs originate only in administrator-managed Firestore documents. */
object TrustedMembership {
    @Synchronized
    fun firebase(context: Context): FirebaseApp? {
        if (BuildConfig.FIREBASE_API_KEY.isBlank() || BuildConfig.FIREBASE_APP_ID.isBlank() || BuildConfig.FIREBASE_PROJECT_ID.isBlank()) return null
        return FirebaseApp.getApps(context).firstOrNull() ?: FirebaseApp.initializeApp(
            context, FirebaseOptions.Builder().setApiKey(BuildConfig.FIREBASE_API_KEY)
                .setApplicationId(BuildConfig.FIREBASE_APP_ID).setProjectId(BuildConfig.FIREBASE_PROJECT_ID).build(),
        )
    }

    private fun prefs(context: Context, uid: String) = context.getSharedPreferences(
        "medlenx_membership_" + UserCaptureFiles.key(uid), Context.MODE_PRIVATE,
    )

    fun cachedCompany(context: Context, uid: String): String = prefs(context, uid).getString("company", "").orEmpty()

    /** Last verified metadata is for immutable capture attribution, not cloud authorization. */
    fun cachedSnapshot(context: Context, uid: String): TrustedMemberSession? {
        if (uid.isBlank() || uid == "legacy_user") return null
        val p = prefs(context, uid)
        val company = p.getString("company", "").orEmpty().trim()
        val role = ServerRolePolicy.parseActiveRole(true, p.getString("role", null))
        if (role != null && company.isNotEmpty() && '/' !in company && company != "." && company != "..") {
            val manager = p.getString("managerUid", null)?.trim()?.takeIf {
                it.isNotEmpty() && '/' !in it && it != "." && it != ".."
            }
            return TrustedMemberSession(uid, company, role, manager,
                p.getString("managerName", null), p.getString("zone", "").orEmpty(),
                p.getString("district", "").orEmpty(), p.getString("territory", "").orEmpty(),
                p.getString("displayName", "").orEmpty(), p.getString("employeeId", "").orEmpty(),
                upazila = p.getString("upazila", "").orEmpty())
        }
        return null
    }

    /**
     * Offline / pre-refresh fallback for capture-time attribution of [uid].
     *
     * Checks live verified session -> per-UID verified SharedPreferences cache ->
     * exact-UID active `team_members_cache` row in Room. Never authorizes uploads.
     */
    suspend fun verifiedMpoCaptureSnapshot(context: Context, uid: String): TrustedMemberSession? {
        if (uid.isBlank() || uid == "legacy_user") return null
        val live = _session.value
        val cached = cachedSnapshot(context, uid)
        val direct = com.medlenx.lab.data.repo.MpoSyncRecovery.resolveMpoMembership(uid, live, cached)
        if (direct != null) return direct
        val teamRows = runCatching {
            com.medlenx.lab.data.local.MedLenXDatabase.get(context).fieldWorkDao().cachedMembersForUid(uid)
        }.getOrDefault(emptyList())
        return com.medlenx.lab.data.repo.MpoSyncRecovery.resolveMpoMembership(uid, live, cached, teamRows)
    }

    private val _session = MutableStateFlow<TrustedMemberSession?>(null)
    val session: StateFlow<TrustedMemberSession?> = _session.asStateFlow()

    /** Clear account-scoped UI state immediately on sign-out or account switch. */
    fun clearSession() { _session.value = null }

    /** Never treat editable Settings or the device-wide Firestore cache as authority. */
    suspend fun refresh(context: Context, uid: String): String? = refreshSession(context, uid)?.companyId

    suspend fun refreshSession(context: Context, uid: String): TrustedMemberSession? {
        val app = firebase(context) ?: return null
        val auth = FirebaseAuth.getInstance(app)
        if (auth.currentUser?.uid != uid) return null
        val db = FirebaseFirestore.getInstance(app)
        val user = db.collection("users").document(uid).get(Source.SERVER).await()
        val company = user.getString("companyId").orEmpty()
        if (company.isBlank() || company.contains('/') || company == "." || company == "..") {
            if (auth.currentUser?.uid == uid) {
                prefs(context, uid).edit().remove("company").apply()
                if (_session.value?.uid == uid) _session.value = null
            }
            return null
        }
        val members = db.collection("companies").document(company).collection("members")
        val member = members.document(uid).get(Source.SERVER).await()
        val role = ServerRolePolicy.parseActiveRole(member.getBoolean("active"), member.getString("role"))
        val name = member.getString("displayName").orEmpty()
        if (role == null || name.isBlank()) {
            if (auth.currentUser?.uid == uid) {
                prefs(context, uid).edit().remove("company").apply()
                if (_session.value?.uid == uid) _session.value = null
            }
            return null
        }
        val managerUid = member.getString("managerUid")?.trim()?.takeIf {
            it.isNotEmpty() && '/' !in it && it != "." && it != ".."
        }
        // Name is presentation only; failure to read it never grants privileges.
        val managerName = if (role == UserRole.MPO && managerUid != null) {
            try { members.document(managerUid).get(Source.SERVER).await().getString("displayName") }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        } else null
        if (auth.currentUser?.uid != uid) return null
        val snapshot = TrustedMemberSession(uid, company, role, managerUid, managerName,
            member.getString("zone").orEmpty(), member.getString("district").orEmpty(),
            member.getString("territory").orEmpty(), name, member.getString("employeeId").orEmpty(),
            upazila = member.getString("upazila").orEmpty())
        prefs(context, uid).edit().putString("company", company).putString("role", role.code)
            .putString("managerUid", managerUid).putString("managerName", managerName)
            .putString("zone", snapshot.zone).putString("district", snapshot.district)
            .putString("territory", snapshot.territory).putString("displayName", snapshot.displayName)
            .putString("employeeId", snapshot.employeeId).putString("upazila", snapshot.upazila).apply()
        if (role == UserRole.MPO && managerUid != null) {
            runCatching {
                val target = member.getLong("dailyRxTarget")?.coerceIn(1, 9999)?.toInt() ?: 10
                com.medlenx.lab.data.local.MedLenXDatabase.get(context).fieldWorkDao().saveTeamMember(
                    com.medlenx.lab.data.local.TeamMemberCacheEntity(
                        uid = uid, company = company, managerUid = managerUid,
                        displayName = snapshot.displayName, employeeId = snapshot.employeeId,
                        territory = snapshot.territory, district = snapshot.district,
                        avatarId = member.getString("avatarId").orEmpty(), dailyRxTarget = target,
                        active = true, lastActiveAt = member.getTimestamp("lastActiveAt")?.toDate()?.time,
                    )
                )
            }
        }
        _session.value = snapshot
        return snapshot
    }
}

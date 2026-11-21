package com.medlenx.lab.data.model

/**
 * A server-confirmed membership snapshot. The class itself grants no access:
 * only server-side rules can authorize a read or write.
 */
data class TrustedMemberSession(
    val uid: String,
    val companyId: String,
    val role: UserRole,
    val managerUid: String?,
    val managerName: String?,
    val zone: String,
    val district: String,
    val territory: String,
    val displayName: String,
    val employeeId: String,
    val active: Boolean = true,
    val upazila: String = "",
)

/**
 * Separate from the permissive local-profile parser. Unexpected server role strings
 * fail closed rather than becoming an authorized MPO or supervisor.
 */
internal object ServerRolePolicy {
    fun parseActiveRole(active: Boolean?, rawRole: String?): UserRole? {
        if (active != true) return null
        return when (rawRole) {
            UserRole.MPO.code -> UserRole.MPO
            UserRole.AM_ASM.code -> UserRole.AM_ASM
            else -> null
        }
    }
}

package com.medlenx.lab.data.model

/** Presentation/profile roles only; Firestore authorization must validate server membership. */
enum class UserRole(val code: String, val label: String, val shortLabel: String) {
    MPO("MPO", "MPO (Medical Promotion Officer)", "MPO"),
    AM_ASM("AM_ASM", "AM / ASM (Area Manager / Area Sales Manager)", "AM / ASM");

    companion object {
        /** Maps older local labels to a display preference; never use this default to grant access. */
        fun fromCode(raw: String?): UserRole = when (raw?.trim()?.uppercase(java.util.Locale.ROOT)) {
            "AM_ASM", "AM", "ASM", "AREA MANAGER", "AREA SALES MANAGER", "RSM", "MANAGER" -> AM_ASM
            "MPO", "MR", "MEDICAL REPRESENTATIVE", "OFFICER" -> MPO
            else -> MPO
        }
    }
}

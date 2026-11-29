package com.medlenx.lab.data.repo

/** Classification only: never rewrites a capture's company or manager. */
object FieldRouting {
    fun formerManager(recordCompany: String, recordManager: String, verifiedCompany: String, verifiedManager: String?): Boolean =
        verifiedCompany.isNotBlank() && !verifiedManager.isNullOrBlank() && recordCompany == verifiedCompany &&
            recordManager.isNotBlank() && recordManager != verifiedManager
}

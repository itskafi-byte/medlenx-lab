package com.medlenx.lab.data.repo

/** Remove a dosage-form label only when it is a separate leading token.
 * Keep the original OCR line separately and never remove an entire brand name. */
object MedicineNameSanitizer {
    private val prefix = Regex("^(?:(?:tab|tablet|tablets|fab|cap|capsule|capsules|syp|syrup|inj|injection|drop|drops|susp|suspension|oint|ointment|cream|gel|inhaler|spray|supp|suppository|sachet|rx)\\.?\\s+)+", RegexOption.IGNORE_CASE)
    fun cleanBrand(raw: String): String {
        val trimmed = raw.trim()
        val clean = trimmed.replaceFirst(prefix, "").trim()
        return clean.ifBlank { trimmed }
    }
}

package com.medlenx.lab.data.repo

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs

/** Pure matching primitives; callers must enforce account, roster and deletion scope. */
object PrescriptionFingerprint {
    data class Medicine(val brand: String, val generic: String = "", val medexProductId: String = "")
    data class Scan(val scanId: String, val creatorUid: String, val doctor: String,
                    val medicines: List<Medicine>, val createdAt: Long, val prescriptionDate: String? = null)

    private fun normalize(value: String): String = value.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().replace(Regex("\\s+"), " ")

    fun doctor(value: String): String = normalize(value).split(' ')
        .filter { it.isNotBlank() && it !in setOf("dr", "doctor", "prof", "professor", "assoc", "associate") }
        .joinToString(" ")

    private fun brand(value: String): String = normalize(MedicineNameSanitizer.cleanBrand(value))
    private fun generic(value: String): String = normalize(value)
    private fun token(m: Medicine): String = when {
        m.medexProductId.isNotBlank() -> "id:" + m.medexProductId.trim().lowercase(Locale.ROOT)
        generic(m.generic).isNotBlank() -> "generic:" + generic(m.generic)
        else -> "brand:" + brand(m.brand)
    }
    private fun bucket(s: Scan): String = s.prescriptionDate?.trim()?.takeIf { it.isNotBlank() }
        ?: Instant.ofEpochMilli(s.createdAt).atZone(ZoneOffset.UTC).toLocalDate().toString()

    /** Digest is opaque, contains no patient identifiers, and uses a stable UTC fallback date. */
    fun digest(scan: Scan): String {
        val tokens = scan.medicines.map(::token).filterNot { it.endsWith(":") }.sorted()
        val bytes = listOf(doctor(scan.doctor), bucket(scan), *tokens.toTypedArray())
            .joinToString("\u001f").toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xff) }
    }

    /** Two substitutions maximum, with a bounded memory and work budget. */
    internal fun distance(a: String, b: String): Int {
        if (abs(a.length - b.length) > 2 || a.length > 200 || b.length > 200) return 3
        var previous = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val next = IntArray(b.length + 1)
            next[0] = i + 1
            for (j in b.indices) next[j + 1] = minOf(next[j] + 1, previous[j + 1] + 1, previous[j] + if (a[i] == b[j]) 0 else 1)
            previous = next
        }
        return previous[b.length]
    }

    private fun sameMedicine(a: Medicine, b: Medicine): Boolean {
        // IDs are definitive when both exist. If only one side has an ID, compare
        // names rather than making historical scans unmatchable.
        if (a.medexProductId.isNotBlank() && b.medexProductId.isNotBlank() && a.medexProductId == b.medexProductId) return true
        val ga = generic(a.generic); val gb = generic(b.generic)
        if (ga.isNotBlank() && gb.isNotBlank() && distance(ga, gb) <= 2) return true
        val ba = brand(a.brand); val bb = brand(b.brand)
        return ba.length >= 4 && bb.length >= 4 && distance(ba, bb) <= 2
    }

    /** One-to-one maximum matching avoids over-counting repeated medicine lines. */
    fun overlap(a: List<Medicine>, b: List<Medicine>): Double {
        val left = a.filter { token(it).substringAfter(':').isNotBlank() }
        val right = b.filter { token(it).substringAfter(':').isNotBlank() }
        if (left.isEmpty() || right.isEmpty() || left.size > 100 || right.size > 100) return 0.0
        val paired = IntArray(right.size) { -1 }
        fun augment(i: Int, seen: BooleanArray): Boolean {
            for (j in right.indices) {
                if (seen[j] || !sameMedicine(left[i], right[j])) continue
                seen[j] = true
                if (paired[j] < 0 || augment(paired[j], seen)) { paired[j] = i; return true }
            }
            return false
        }
        var matches = 0
        for (i in left.indices) if (augment(i, BooleanArray(right.size))) matches++
        return matches.toDouble() / (left.size + right.size - matches)
    }

    fun contentMatches(a: Scan, b: Scan): Boolean {
        if (a.creatorUid.isBlank() || a.creatorUid != b.creatorUid || a.scanId == b.scanId) return false
        val da = doctor(a.doctor); val db = doctor(b.doctor)
        if (da.length < 4 || db.length < 4 || distance(da, db) > 2) return false
        val dateA = a.prescriptionDate?.trim().orEmpty(); val dateB = b.prescriptionDate?.trim().orEmpty()
        val sameDate = dateA.isNotBlank() && dateA == dateB
        val elapsed = abs(a.createdAt - b.createdAt)
        if (!sameDate && elapsed > 7L * 24 * 60 * 60 * 1000) return false
        return overlap(a.medicines, b.medicines) >= 0.70
    }

    /** Maps later scans to the earliest eligible original. Does not mutate or sync. */
    fun reconcile(scans: List<Scan>): Map<String, String> {
        val originals = mutableListOf<Scan>()
        val duplicates = linkedMapOf<String, String>()
        scans.sortedWith(compareBy<Scan> { it.createdAt }.thenBy { it.scanId }).forEach { current ->
            if (current.scanId.isNotBlank()) {
                val original = originals.firstOrNull { contentMatches(it, current) }
                if (original == null) originals.add(current) else duplicates[current.scanId] = original.scanId
            }
        }
        return duplicates
    }
}

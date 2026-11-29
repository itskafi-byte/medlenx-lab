package com.medlenx.lab.data.repo

import java.util.Locale

/** Name grouping is always applied inside a caller's already-authorized scope. */
object DoctorGrouping {
    fun key(name: String): String = name.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
        .replace(Regex("\\s+"), " ").removePrefix("dr ").trim()

    fun matches(name: String, groupKey: String): Boolean = groupKey.isNotBlank() && key(name) == groupKey

    data class Snapshot<T>(val name: String, val specialty: String, val doctorId: Long?, val value: T)
    data class Group<T>(val key: String, val name: String, val specialty: String, val doctorIds: List<Long>, val snapshots: List<Snapshot<T>>)
    fun <T> group(snapshots: List<Snapshot<T>>): List<Group<T>> = snapshots
        .filter { key(it.name).isNotBlank() }.groupBy { key(it.name) }.map { (key, entries) ->
            Group(key, entries.first().name.trim(), specialty(entries.map { it.specialty }), entries.mapNotNull { it.doctorId }.distinct(), entries)
        }

    data class Summary(val name: String, val specialty: String, val count: Int)

    fun summarize(snapshots: List<Pair<String, String>>): List<Summary> = snapshots
        .filter { key(it.first).isNotBlank() }.groupBy { key(it.first) }
        .map { (_, entries) -> Summary(entries.first().first.trim(), specialty(entries.map { it.second }), entries.size) }
        .sortedWith(compareByDescending<Summary> { it.count }.thenBy { key(it.name) })

    fun specialty(values: List<String>): String = values.map { it.trim() }.filter { it.isNotEmpty() }
        .groupBy { it.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ") }
        .entries.sortedWith(compareByDescending<Map.Entry<String, List<String>>> { it.value.size }.thenBy { it.key })
        .firstOrNull()?.value?.sortedWith(String.CASE_INSENSITIVE_ORDER)?.firstOrNull().orEmpty()
}

package com.medlenx.lab.ui.screens.analytics

import com.medlenx.lab.data.local.LiveScanFeedRow
import com.medlenx.lab.data.local.PrescriptionEntity
import com.medlenx.lab.data.repo.CompanySlice
import com.medlenx.lab.data.repo.DashboardKpis
import com.medlenx.lab.data.repo.DoctorLeader
import com.medlenx.lab.data.repo.MedicineMatcher
import com.medlenx.lab.data.repo.MostPrescribed
import com.medlenx.lab.data.repo.PyMath
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Maps the ported aggregates onto the view models the Analytics screen already
 * renders, so the layout from the Figma export is preserved while the numbers
 * become real.
 */

private fun pct(delta: Double): String =
    "${if (delta >= 0) "" else "-"}${PyMath.fixed1(abs(delta))}%"

fun DashboardKpis.toKpiData(): List<KpiDatum> {
    val rx = totalPrescriptions
    return listOf(
        KpiDatum(
            label = "Total Captured",
            value = rx.window.toString(),
            delta = pct(rx.deltaPercent),
            deltaUp = rx.deltaPercent >= 0,
            today = rx.today.toString(),
            week = rx.week.toString(),
            month = rx.month.toString(),
        ),
        KpiDatum(
            label = "Identified Medicines",
            value = identifiedItems.toString(),
            delta = null,
            deltaUp = true,
        ),
        KpiDatum(
            label = "Target Share",
            value = "${PyMath.fixed1(marketShare.percentage)}%",
            // A difference of two percentages, not a percent change.
            delta = "${if (marketShare.deltaPercent >= 0) "+" else ""}" +
                "${PyMath.fixed1(marketShare.deltaPercent)} pts",
            deltaUp = marketShare.deltaPercent >= 0,
            track = marketShare.percentage.toInt().coerceIn(0, 100),
        ),
        KpiDatum(
            label = "Active Doctor Coverage",
            value = doctorCoverage.active.toString(),
            delta = "of ${doctorCoverage.total}",
            deltaUp = true,
        ),
    )
}

/** Top brand is reported by the KPI strip's footnote, not as a fifth tile. */
fun DashboardKpis.topBrandLabel(): String =
    if (topBrand.count == 0) "No brand captured yet"
    else "${topBrand.brand} · ${topBrand.count} captures"

fun List<MostPrescribed>.toBarData(): List<BarDatum> =
    map {
        BarDatum(
            name = it.brandName,
            value = it.captureCount,
            manufacturer = it.manufacturer,
            sharePercent = it.marketSharePercent,
        )
    }

fun List<CompanySlice>.toDonutData(): List<DonutDatum> =
    map {
        DonutDatum(
            name = it.company,
            count = it.count,
            sharePercent = it.percentage,
            isOthers = it.isOthers,
            members = it.members,
        )
    }

/**
 * The donut's centre, as a caption and a value.
 *
 * The number is the *own* company's share whenever the own company is a slice of its
 * own. The previous label read the first slice, so whenever a competitor led the donut
 * the centre captioned somebody else's share "SoV". One decimal, the same precision as
 * the Target Share KPI card beside it.
 *
 * The own company is not always a slice: [AnalyticsMetrics.companyShare] folds every
 * company under 3% into "Others", so a small own presence is inside that bucket and
 * has no share of its own to print. Then the caption reads "Top SoV" and the value is
 * the leading company's share - the number the old label showed, now labelled as what
 * it actually is. Slices are in count-descending order from the DAO and "Others" is
 * appended last, so the first non-Others slice is the leader.
 */
fun List<CompanySlice>.centreSoV(ownCompany: String): Pair<String, String> {
    val own = firstOrNull {
        !it.isOthers && ownCompany.isNotBlank() &&
            MedicineMatcher.sameCompany(it.company, ownCompany)
    }
    if (own != null) return "Own SoV" to "${PyMath.fixed1(own.percentage)}%"
    val top = firstOrNull { !it.isOthers } ?: return "SoV" to "—"
    return "Top SoV" to "${PyMath.fixed1(top.percentage)}%"
}

fun List<DoctorLeader>.toLeaderRows(offset: Int): List<DoctorLeaderRow> =
    mapIndexed { i, d ->
        DoctorLeaderRow(
            doctorId = d.doctorId,
            rank = offset + i + 1,
            name = d.doctorName,
            meta = listOf(d.specialty, d.chamber, d.district)
                .filter { it.isNotBlank() && it != "N/A" }
                .joinToString(" • "),
            brandMatchCount = d.brandMatchRx,
            conversion = d.conversionRate.toInt(),
            rxCount = d.prescriptions,
            avgSharePerRx = d.avgSharePerRx,
            topCompetitor = d.topCompetitor,
            avgMedicinesPerRx = d.avgMedicinesPerRx,
            ourAvgMedicines = d.ourAvgMedicines,
            ourSharePct = d.ourSharePct,
            topCompetitorSharePct = d.topCompetitorSharePct,
            otherSharePct = d.otherSharePct,
            doctorIds = d.doctorIds,
            groupKey = d.groupKey,
        )
    }

/** "2m ago" style relative stamps, matching the export's feed column. */
fun relativeAgo(epochMillis: Long, now: Long = System.currentTimeMillis()): String {
    val mins = ((now - epochMillis) / 60_000L).coerceAtLeast(0)
    return when {
        mins < 1 -> "just now"
        mins < 60 -> "${mins}m ago"
        mins < 60 * 24 -> "${mins / 60}h ago"
        else -> "${mins / (60 * 24)}d ago"
    }
}

fun List<LiveScanFeedRow>.toLiveScanRows(): List<LiveScanRow> = map { r ->
    LiveScanRow(
        time = relativeAgo(r.createdAt),
        doctor = r.doctorName.ifBlank { "Unknown doctor" },
        specialty = r.doctorSpecialty.ifBlank { "General" },
        brand = r.brandName.ifBlank { "Unidentified" },
        company = r.companyName.orEmpty().ifBlank { "Unmatched" },
        verified = r.companyVerified,
        confidence = r.confidenceScore.toInt(),
        location = listOf(r.upazila, r.district).filter { it.isNotBlank() }
            .joinToString(", ").ifBlank { "—" },
    )
}

private val rxStamp: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)
        .withZone(ZoneId.systemDefault())

fun List<PrescriptionEntity>.toRecentRxRows(
    currentUid: String? = null, officerName: String? = null, officerAvatarUri: String? = null,
    officerAvatarId: String? = null,
): List<RecentRxRow> = map { p ->
    RecentRxRow(
        id = p.id,
        doctor = p.doctorName.ifBlank { "Unknown doctor" },
        bmdc = p.doctorBmdcNo.ifBlank { "—" },
        meds = p.totalMedicines,
        area = listOf(p.upazila, p.district).filter { it.isNotBlank() }
            .joinToString(" ").ifBlank { "—" },
        mr = p.mrId.ifBlank { "—" },
        duplicate = p.isDuplicate && !p.duplicateApproved,
        officerName = officerName?.takeIf { currentUid != null && p.userId == currentUid && it.isNotBlank() },
        officerAvatarUri = officerAvatarUri?.takeIf { currentUid != null && p.userId == currentUid },
        officerAvatarId = officerAvatarId?.takeIf { currentUid != null && p.userId == currentUid },
    )
}

/** Exposed so the Recent Prescriptions card can show a real capture stamp. */
fun formatRxStamp(epochMillis: Long): String =
    rxStamp.format(Instant.ofEpochMilli(epochMillis))

package com.medlenx.lab.ui.screens.rx

import com.medlenx.lab.ui.components.displayMedicineText

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Biotech
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.medlenx.lab.data.model.EnrichedMedicine
import com.medlenx.lab.data.model.needsAuditFollowUp
import com.medlenx.lab.data.repo.RxAudit
import com.medlenx.lab.ui.components.CompanyBadge
import com.medlenx.lab.ui.components.ConfidenceBadge
import com.medlenx.lab.ui.components.FlowRowCompat
import com.medlenx.lab.ui.components.MlxCard
import com.medlenx.lab.ui.components.MlxFilterChip
import com.medlenx.lab.ui.components.MlxIconButton
import com.medlenx.lab.ui.components.PillTone
import com.medlenx.lab.ui.components.RegulatoryPill
import com.medlenx.lab.ui.components.StatusPill
import com.medlenx.lab.ui.theme.Mlx
import com.medlenx.lab.ui.theme.MlxD
import com.medlenx.lab.ui.theme.MlxType

/** The four pills across the top of the drawer (App.tsx:787). */
enum class RxAuditFilter(val label: String) {
    All("All"),
    OwnPharma("Own Pharma"),
    Competitors("Competitors"),
    LowConfidence("Low Conf. (<80%)"),
}

/**
 * Prescription Audit Summary - Figma `RxAuditSummary` (App.tsx:778-897).
 *
 * Everything here is derived from the real scan result rather than the export's mock
 * array, so the counts, the market-share split and the export payloads all agree with
 * what the rep actually scanned. The arithmetic lives in
 * [com.medlenx.lab.data.repo.RxAudit], ported from `app/rx_audit.py`.
 *
 * Two deliberate departures from the mock:
 *
 *  - The export renders `<RegPill label="Duplicate Rx Detected"/>` on every
 *    *competitor* row (App.tsx:857), which is a placeholder bug - it has nothing to
 *    do with duplication. Here the pill is driven by [duplicateOfRxIds] instead.
 *  - The therapeutic-class bar is computed from the medicines' own classes rather
 *    than the hardcoded 33/17/17/17/16.
 *
 * @param duplicateOfRxIds Rx ids whose perceptual hash matched this prescription, so
 *   the duplicate alert only fires when it is true.
 */
@Composable
fun RxAuditScreen(
    rxId: String,
    doctorName: String,
    doctorSpecialty: String,
    repId: String,
    district: String,
    medicines: List<EnrichedMedicine>,
    ownCompany: String,
    /** False when [ownCompany] is the fallback; the share footnote says so. */
    ownCompanyConfirmed: Boolean = true,
    offTerritory: Boolean,
    duplicateOfRxIds: List<String>,
    onBack: () -> Unit,
    actionsEnabled: Boolean,
    onDelete: () -> Unit,
    onApprove: () -> Unit,
    approvalSyncPending: Boolean = false,
    approvalSyncBusy: Boolean = false,
    approvalSyncMessage: String? = null,
    onRetryApprovalSync: () -> Unit = {},
    onPitchCard: (EnrichedMedicine) -> Unit,
    onVerifyAgainstMedex: (EnrichedMedicine) -> Unit,
    onExportCsv: (String) -> Unit,
    onCopyClipboard: (String) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    var filter by remember { mutableStateOf(RxAuditFilter.All) }

    // The audit arithmetic in RxAudit works on the drawer's row shape; the live scan
    // is mapped to it once here, rather than by overloads that the JVM cannot tell
    // apart (see `RxAudit.linesOf`).
    val lines = remember(medicines) { RxAudit.linesOf(medicines) }

    val own = remember(medicines, ownCompany) {
        medicines.filter { RxAudit.sameCompanyLoose(it.company, ownCompany) }
    }
    val filtered = when (filter) {
        RxAuditFilter.All -> medicines
        RxAuditFilter.OwnPharma -> own
        RxAuditFilter.Competitors -> medicines.filter { it !in own }
        RxAuditFilter.LowConfidence ->
            medicines.filter { needsAuditFollowUp(it.confidencePercent) }
    }
    val share = remember(lines, ownCompany) {
        RxAudit.buildMarketShare(lines, ownCompany)
    }
    val antibiotics = medicines.count { it.isAntibiotic }
    val broadSpectrum = medicines.count { it.broadSpectrum }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = MlxD.ScreenMargin, vertical = MlxD.Space3),
        verticalArrangement = Arrangement.spacedBy(MlxD.Space3),
    ) {
        AuditHeader(
            rxId = rxId,
            subtitle = buildString {
                append("$doctorName ($doctorSpecialty)")
                append("  •  ${medicines.size} Medicines Detected")
                append("  •  MR $repId  •  $district")
            },
            duplicateDetected = duplicateOfRxIds.isNotEmpty(),
            onBack = onBack,
            actionsEnabled = actionsEnabled,
            onDelete = onDelete,
        )

        // Filter pills - horizontal scroll, exactly as the web's overflow-x row.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RxAuditFilter.entries.forEach { f ->
                val count = when (f) {
                    RxAuditFilter.All -> medicines.size
                    RxAuditFilter.OwnPharma -> own.size
                    RxAuditFilter.Competitors -> medicines.size - own.size
                    RxAuditFilter.LowConfidence ->
                        medicines.count { needsAuditFollowUp(it.confidencePercent) }
                }
                MlxFilterChip(
                    label = "${f.label} ($count)",
                    selected = filter == f,
                    onClick = { filter = f },
                )
            }
        }

        if (duplicateOfRxIds.isNotEmpty()) {
            DuplicateFraudNote(duplicateOfRxIds, actionsEnabled, onApprove)
        }

        if (approvalSyncPending || approvalSyncMessage != null) {
            MlxCard {
                if (approvalSyncPending) {
                    StatusPill("Approval sync pending", PillTone.Amber)
                    Text("The approval is saved locally but has not been confirmed by the server. Retry after fixing access or connectivity.", style = MlxType.BodySmall)
                    androidx.compose.material3.TextButton(onClick = onRetryApprovalSync, enabled = actionsEnabled && !approvalSyncBusy) {
                        Text(if (approvalSyncBusy) "Syncing..." else "Retry Sync")
                    }
                }
                approvalSyncMessage?.let {
                    Text(it, style = MlxType.BodySmall, color = Mlx.Text600)
                }
            }
        }

        ClinicalStrip(
            antibiotics = antibiotics,
            broadSpectrum = broadSpectrum,
            total = medicines.size,
            offTerritory = offTerritory,
            slices = classBreakdown(medicines),
        )

        MarketShareCard(
            ownLabel = share.ownCompany.ifBlank { "Own portfolio" },
            ownCount = share.ownCount,
            competitorCount = share.competitorCount,
            total = share.totalMedicines,
            onExportCsv = { onExportCsv(RxAudit.itemsToCsv(lines, ownCompany)) },
            ownCompanyAssumed = !ownCompanyConfirmed,
            onCopyClipboard = {
                onCopyClipboard(
                    RxAudit.itemsToClipboard(
                        lines,
                        RxAudit.clipboardHeader(
                            rxNo = rxId,
                            doctorName = doctorName,
                            count = medicines.size,
                            mrId = repId,
                        ),
                    )
                )
            },
        )

        filtered.forEach { med ->
            AuditItemCard(
                medicine = med,
                isOwn = med in own,
                isDuplicate = rxId in duplicateOfRxIds,
                onPitchCard = { onPitchCard(med) },
                onVerifyAgainstMedex = { onVerifyAgainstMedex(med) },
            )
        }
    }
}

// ------------------------------------------------------------------ header ----

@Composable
private fun AuditHeader(
    rxId: String,
    subtitle: String,
    duplicateDetected: Boolean,
    onBack: () -> Unit,
    actionsEnabled: Boolean,
    onDelete: () -> Unit,
) {
    MlxCard {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(MlxD.Space2)) {
            MlxIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back to verification",
                onClick = onBack,
            )
            DeleteScanButton(enabled = actionsEnabled, onDelete = onDelete)
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Medication,
                        contentDescription = null,
                        tint = Mlx.Brand600,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Prescription Audit Summary — Rx #$rxId",
                        style = MlxType.CardTitle.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                        color = Mlx.Text900,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (duplicateDetected) {
                        RegulatoryPill(
                            text = "Duplicate Rx Detected",
                            tone = PillTone.Red,
                            icon = Icons.Filled.Warning,
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MlxType.Meta,
                    color = Mlx.Text500,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

// ------------------------------------------------------------ fraud notice ----

@Composable
private fun DuplicateFraudNote(duplicateOfRxIds: List<String>, actionsEnabled: Boolean, onApprove: () -> Unit) {
    // #FEF2F2 / #FECACA / #B31D1D, per App.tsx:838.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Mlx.DangerSoftBg)
            .padding(MlxD.Space3),
    ) {
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = Mlx.DangerDeep,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "Fraud alert: this physical prescription appears to have been " +
                        "scanned before — first captured as " +
                        duplicateOfRxIds.joinToString(", ") { "Rx #$it" } +
                        ". Excluded from local target credit until owner-approved. Uploaded approvals are queued for synchronization.",
                    style = MlxType.BodySmall,
                    color = Mlx.DangerDeep,
                )
            }
            DuplicateOverrideButton(enabled = actionsEnabled, onApprove = onApprove)
        }
    }
}

// ------------------------------------------------------------ item cards ----

@Composable
private fun AuditItemCard(
    medicine: EnrichedMedicine,
    isOwn: Boolean,
    isDuplicate: Boolean,
    onPitchCard: () -> Unit,
    onVerifyAgainstMedex: () -> Unit,
) {
    val lowConfidence = needsAuditFollowUp(medicine.confidencePercent)
    MlxCard(
        background = if (lowConfidence) Mlx.GuessBg else Mlx.Surface,
        borderColor = Mlx.Brand200,
        padding = MlxD.Space3,
    ) {
        // Brand + strength, dotted-underline as the web does, then the type/dosage meta.
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(MlxD.Space2)) {
            Text(
                text = "${displayMedicineText(medicine.brandName)} ${medicine.strength}".trim(),
                style = MlxType.Body.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    textDecoration = TextDecoration.Underline,
                ),
                color = Mlx.Text900,
            )
            Text(
                text = buildString {
                    append(medicine.type.ifBlank { medicine.form })
                    append(" • ")
                    append(medicine.dosage.ifBlank { medicine.frequency })
                },
                style = MlxType.Footnote,
                color = Mlx.Text400,
            )
        }

        // Regulatory chips - only the flags this medicine actually carries.
        //
        // Every one of these three is tested against its *flag*, never against the
        // field being non-null. `Compliance.nemlLookup`, `tripsLookup` and
        // `priceCeilingAlert` all return a value unconditionally - a not-listed
        // molecule comes back as `NemlStatus(listed = false, ...)`, not as null - so
        // `neml != null` was true for every medicine on this screen and the badges
        // were unconditional. The web tests `m.neml.listed`, `m.trips.watch` and
        // `m.dgda_price_alert.flagged` (`index.html:2922-2940`).
        FlowRowCompat(
            modifier = Modifier.padding(top = 6.dp, bottom = 6.dp),
            horizontalSpacing = 4.dp,
            verticalSpacing = 4.dp,
        ) {
            if (medicine.neml?.listed == true) {
                RegulatoryPill(text = "NEML Listed", tone = PillTone.Emerald, icon = Icons.Filled.Check)
            }
            when {
                medicine.broadSpectrum -> RegulatoryPill(
                    text = "ABX Broad-Spectrum",
                    tone = PillTone.AmberSolid,
                    icon = Icons.Filled.Star,
                )
                medicine.isAntibiotic -> RegulatoryPill(
                    text = "ABX",
                    tone = PillTone.Amber,
                    icon = Icons.Filled.Biotech,
                )
            }
            if (medicine.dgdaAlert?.flagged == true) {
                RegulatoryPill(
                    text = "DGDA Price Alert",
                    tone = PillTone.RedSoft,
                    icon = Icons.Filled.Block,
                )
            }
            if (medicine.tripsWatch?.watch == true) {
                RegulatoryPill(text = "TRIPS Watch", tone = PillTone.Blue, icon = Icons.Filled.Flag)
            }
            if (isDuplicate) {
                RegulatoryPill(
                    text = "Duplicate Rx Detected",
                    tone = PillTone.Red,
                    icon = Icons.Filled.Warning,
                )
            }
            medicine.therapeuticClass?.takeIf { it.isNotBlank() }?.let { cls ->
                StatusPill(text = cls, tone = PillTone.Slate)
            }
        }

        // Competitor rows offer the substitution and the pitch card.
        if (!isOwn) {
            FlowRowCompat(horizontalSpacing = 6.dp, verticalSpacing = 6.dp) {
                medicine.substitution?.let { sub ->
                    PillButton(
                        text = "Own Portfolio Match: ${displayMedicineText(sub.ownBrand.brandName.ifBlank { "—" })}",
                        filled = false,
                        icon = Icons.Filled.AutoAwesome,
                        onClick = onPitchCard,
                    )
                }
                PillButton(
                    text = "Generate Doctor Pitch Card",
                    filled = true,
                    icon = Icons.Filled.Badge,
                    onClick = onPitchCard,
                )
            }
        }

        if (lowConfidence) {
            // The web makes the whole underlined line clickable; keep the 48dp target.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = MlxD.TouchTarget)
                    .clickable(onClick = onVerifyAgainstMedex),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = "Verify against Medex",
                    style = MlxType.BodySmall.copy(
                        color = Mlx.GuessAccent,
                        textDecoration = TextDecoration.Underline,
                    ),
                )
            }
        }

        Text(
            text = displayMedicineText(medicine.genericName),
            style = MlxType.BodySmall,
            color = Mlx.Text600,
            modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                CompanyBadge(name = medicine.company.orEmpty(), size = 20.dp)
                Text(
                    text = displayMedicineText(medicine.company.orEmpty().ifBlank { "Unknown Brand" }),
                    style = MlxType.BodySmall.copy(
                        fontWeight = if (isOwn) FontWeight.Bold else FontWeight.Normal,
                        fontStyle = if (isOwn) FontStyle.Normal else FontStyle.Italic,
                    ),
                    color = if (isOwn) Mlx.Violet else Mlx.Text400,
                )
                if (isOwn) {
                    Icon(
                        imageVector = Icons.Filled.Home,
                        contentDescription = "Own portfolio",
                        tint = Mlx.Violet,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
            ConfidenceBadge(percent = medicine.confidencePercent)
        }
    }
}

/**
 * The two violet pill buttons under a competitor row (App.tsx:861-864). Drawn by hand
 * because neither is a [com.medlenx.lab.ui.components.MlxButton] tone.
 */

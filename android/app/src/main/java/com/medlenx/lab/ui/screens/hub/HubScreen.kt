package com.medlenx.lab.ui.screens.hub

import com.medlenx.lab.ui.components.displayMedicineText

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.GppGood
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.border
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Balance
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Paid
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.Icon
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.medlenx.lab.data.model.DgdaAdjustedRow
import com.medlenx.lab.data.model.DgdaBannedRow
import com.medlenx.lab.data.model.DgdaPriceRow
import com.medlenx.lab.data.model.HealthDayDetail
import com.medlenx.lab.data.model.HealthDayEntry
import com.medlenx.lab.data.model.MedexProduct
import com.medlenx.lab.data.model.NewsItem
import com.medlenx.lab.data.repo.TripsMoleculeVolume
import com.medlenx.lab.ui.components.FrostedIcon
import com.medlenx.lab.ui.components.MedicineThumb
import com.medlenx.lab.ui.components.ButtonTone
import com.medlenx.lab.ui.components.DarkHero
import com.medlenx.lab.ui.components.FlowRowCompat
import com.medlenx.lab.ui.components.MlxButton
import com.medlenx.lab.ui.components.MlxCard
import com.medlenx.lab.ui.components.MlxEmptyState
import com.medlenx.lab.ui.components.MlxFilterChip
import com.medlenx.lab.ui.components.MlxIconButton
import com.medlenx.lab.ui.components.CompanyBadge
import com.medlenx.lab.ui.components.MiniKpiTile
import com.medlenx.lab.ui.components.MlxTextField
import com.medlenx.lab.ui.components.RegulatoryPill
import com.medlenx.lab.ui.components.SectionHeader
import com.medlenx.lab.ui.components.PillTone
import com.medlenx.lab.ui.components.StatusPill
import com.medlenx.lab.data.repo.PharmaHub
import com.medlenx.lab.ui.navigation.HubTab
import com.medlenx.lab.ui.theme.Mlx
import com.medlenx.lab.ui.theme.MlxD
import com.medlenx.lab.ui.theme.MlxShape
import com.medlenx.lab.ui.theme.MlxType
import java.time.LocalDate
import java.time.Month

/**
 * Pharma Intelligence Hub.
 *
 * Web equivalent: `HubScreen` (App.tsx:1565-1590) — a header card, a segmented
 * six-tab strip, and one panel per tab. The DGDA tab is the exception: it has
 * no web counterpart and is built from the bundled dataset directly.
 *
 * Every value on screen comes from the bundled datasets, not from the Figma
 * mock. That mock invents most of its content: its health-day calendar lists
 * World Pneumonia Day on 1 Nov and World COPD Day on 10 Nov, while
 * `data/health_days.json` for 2026 puts them on the 12th and 18th and has only
 * four November entries at all. The data file wins.
 */
@Composable
fun HubScreen(
    vm: HubViewModel,
    onOpenJob: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** The campaign card's two exports, supplied by the shell that owns the picker. */
    onShareDayPdf: (HealthDayDetail) -> Unit = {},
    onShareDayWhatsApp: (HealthDayDetail) -> Unit = {},
) {
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tabs = HubTab.entries

    val copyTarget = LocalContext.current

    // A Dialog composes into its own window, so it is rendered as a sibling of
    // the scrolling column rather than inside it — nested in the Column it would
    // be clipped to the scroller's bounds.
    vm.dayDetail?.let { detail ->
        HealthDaySheet(
            detail = detail,
            onDismiss = vm::closeDayDetail,
            onSharePdf = { onShareDayPdf(detail) },
            onShareWhatsApp = { onShareDayWhatsApp(detail) },
            onCopyScript = {
                val clipboard = copyTarget.getSystemService(Context.CLIPBOARD_SERVICE)
                    as? ClipboardManager
                clipboard?.setPrimaryClip(
                    ClipData.newPlainText("Campaign script", detail.promoScript),
                )
                Toast.makeText(copyTarget, "Campaign script copied", Toast.LENGTH_SHORT).show()
            },
        )
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(MlxD.CardGap),
    ) {
        DarkHero {
            Text("Pharma Intelligence Hub", style = MlxType.HeroTitle, color = Color.White)
            Text(
                text = "MedEx catalogue, industry news, jobs and health campaigns",
                style = MlxType.BodySmall,
                color = Color.White.copy(alpha = 0.80f),
                modifier = Modifier.padding(top = MlxD.Space1),
            )
        }
        // Six existing modules: keep DGDA Monitor accessible alongside the five core modules.
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            tabs.chunked(3).forEachIndexed { rowIndex, row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEachIndexed { columnIndex, tab ->
                        val index = rowIndex * 3 + columnIndex
                        val selected = tabIndex == index
                        val icon = when (tab) {
                            HubTab.Index -> Icons.Filled.Medication
                            HubTab.Trips -> Icons.Filled.Public
                            HubTab.News -> Icons.Filled.Newspaper
                            HubTab.Jobs -> Icons.Outlined.WorkOutline
                            HubTab.HealthDays -> Icons.Filled.EventAvailable
                            HubTab.Dgda -> Icons.Filled.GppGood
                        }
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (selected) Mlx.Brand600 else Color.White)
                            .border(1.dp, if (selected) Mlx.Brand600 else Mlx.Brand200, RoundedCornerShape(12.dp))
                            .selectable(selected = selected, role = Role.Tab, onClick = { tabIndex = index })
                            .heightIn(min = 64.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(icon, contentDescription = null, tint = if (selected) Color.White else Mlx.Brand600, modifier = Modifier.size(19.dp))
                            Text(tab.label, color = if (selected) Color.White else Mlx.Text900, style = MlxType.Meta,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
        Crossfade(targetState = tabs[tabIndex], modifier = Modifier.weight(1f).fillMaxWidth(), label = "Hub section") { tab ->
            when (tab) {
                HubTab.News -> NewsTab(vm, onOpenJob)
                HubTab.Jobs -> JobsTab(vm, onOpenJob)
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    when (tab) {
                        HubTab.Index -> DrugIndexTab(vm)
                        HubTab.Trips -> TripsTab(vm, onOpenJob)
                        HubTab.HealthDays -> HealthDaysTab(vm)
                        HubTab.Dgda -> DgdaTab(vm)
                        else -> Unit
                    }
                }
            }
        }
    }
}

// ══════════════════════════════ HEALTH DAY SHEET ═════════════════════════════

/**
 * The campaign card for one health day — the web's `#healthDayModal`
 * (`openHealthDayModal`, index.html:3845).
 *
 * This is where the chamber summary lives on the web, and therefore where it
 * lives here: the receipt PDF *and* the WhatsApp share are both offered from this
 * card, over the day's brand focus. The pitch card's own share button was removed
 * when this sheet arrived, because the web offers that card as a PDF only — the
 * button had been an approximation of this screen rather than a port of anything.
 *
 * @param onSharePdf      hands the generated PDF to the system file picker.
 * @param onShareWhatsApp sends the same body text the PDF is built from.
 */
@Composable
private fun HealthDaySheet(
    detail: HealthDayDetail,
    onDismiss: () -> Unit,
    onSharePdf: () -> Unit,
    onShareWhatsApp: () -> Unit,
    onCopyScript: () -> Unit,
) {
    val day = detail.day

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            MlxCard {
                // Bounded and scrolling: the script, three chip rows and the tip
                // strip together run past a phone screen.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 560.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = day.name,
                                style = MlxType.PanelTitle,
                                color = Mlx.Text900,
                            )
                            Text(
                                text = "${day.org.ifBlank { "WHO" }} • " +
                                    "${monthName(day.month)} ${day.day}",
                                style = MlxType.Meta,
                                color = Mlx.Text500,
                            )
                        }
                        MlxIconButton(Icons.Filled.Close, "Close", onDismiss)
                    }

                    // Focus pills — blue, as the web's `bg-blue-50 text-blue-700`.
                    FlowRowCompat(
                        modifier = Modifier.padding(top = MlxD.Space3),
                        horizontalSpacing = 4.dp,
                        verticalSpacing = 4.dp,
                    ) {
                        detail.focus.forEach { RegulatoryPill(text = it, tone = PillTone.Blue) }
                    }

                    Text(
                        text = day.summary,
                        style = MlxType.BodySmall,
                        color = Mlx.Text600,
                        modifier = Modifier.padding(top = MlxD.Space3),
                    )

                    // The web's `bg-slate-50` script block, with its uppercase label.
                    Text(
                        text = "PRE-GENERATED MPO SCRIPT",
                        style = MlxType.SectionLabel,
                        color = Mlx.Text500,
                        modifier = Modifier.padding(top = MlxD.Space4, bottom = MlxD.Space2),
                    )
                    Text(
                        text = detail.promoScript,
                        style = MlxType.BodySmall,
                        color = Mlx.Text900,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MlxShape.Medium)
                            .background(Mlx.Brand50)
                            .border(1.dp, Mlx.Brand200, MlxShape.Medium)
                            .padding(MlxD.Space3),
                    )

                    LabelledChips("CAMPAIGN BRAND FOCUS", detail.brandFocus, PillTone.Emerald)
                    LabelledChips("COLLATERAL TO CARRY", detail.collateral, PillTone.Blue)

                    if (day.mpoTip.isNotBlank()) {
                        Text(
                            text = day.mpoTip,
                            style = MlxType.Meta,
                            color = Mlx.Brand700,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = MlxD.Space3)
                                .clip(MlxShape.Medium)
                                .background(Mlx.Brand50)
                                .border(1.dp, Mlx.Accent100, MlxShape.Medium)
                                .padding(MlxD.Space3),
                        )
                    }

                    // The web's three actions. "Copy script" is full width on its
                    // own row because three equal-weight buttons at these label
                    // lengths do not fit across a phone.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = MlxD.Space4),
                        horizontalArrangement = Arrangement.spacedBy(MlxD.Space2),
                    ) {
                        MlxButton(
                            text = "PDF summary",
                            onClick = onSharePdf,
                            icon = Icons.Filled.Description,
                            modifier = Modifier.weight(1f),
                        )
                        MlxButton(
                            text = "WhatsApp",
                            onClick = onShareWhatsApp,
                            tone = ButtonTone.Outline,
                            icon = Icons.Filled.Share,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    MlxButton(
                        text = "Copy script",
                        onClick = onCopyScript,
                        tone = ButtonTone.Outline,
                        icon = Icons.Filled.ContentCopy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = MlxD.Space2),
                    )
                }
            }
        }
    }
}

/** A titled row of pills, with the web's literal "none" when the list is empty. */
@Composable
private fun LabelledChips(title: String, values: List<String>, tone: PillTone) {
    Text(
        text = title,
        style = MlxType.SectionLabel,
        color = Mlx.Text500,
        modifier = Modifier.padding(top = MlxD.Space3),
    )
    if (values.isEmpty()) {
        Text("none", style = MlxType.Meta, color = Mlx.Text400)
        return
    }
    FlowRowCompat(
        modifier = Modifier.padding(top = 4.dp),
        horizontalSpacing = 4.dp,
        verticalSpacing = 4.dp,
    ) {
        values.forEach { RegulatoryPill(text = it, tone = tone) }
    }
}

// ═══════════════════════════════════════ DGDA ═══════════════════════════════

/**
 * DGDA regulatory monitor: the banned, price-adjusted and gazette price lists.
 *
 * Android-only, and the one tab here with no web screen behind it — the backend
 * exposes `/api/dgda/monitor` but no UI calls it, so this is laid out from the
 * dataset shape instead of being ported. The data is the same bundled
 * `dgda_prices.json` the compliance layer flags scans against, so what an
 * officer reads here and what a prescription flags as banned cannot disagree.
 */
@Composable
private fun DgdaTab(vm: HubViewModel) {
    val d = vm.dgda()

    Column(verticalArrangement = Arrangement.spacedBy(MlxD.CardGap)) {
        MlxCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionHeader(
                    title = "DGDA Regulatory Monitor",
                    icon = Icons.Filled.Balance,
                    modifier = Modifier.weight(1f),
                )
                if (d.gazette.isNotBlank()) {
                    StatusPill(text = d.gazette, tone = PillTone.Slate)
                }
            }
            Text(
                text = listOfNotNull(
                    d.source.takeIf { it.isNotBlank() },
                    d.updatedAt.takeIf { it.isNotBlank() }?.let { "updated $it" },
                ).joinToString(" • ").ifBlank { "Bundled regulatory dataset" },
                style = MlxType.Meta,
                color = Mlx.Text500,
                modifier = Modifier.padding(top = MlxD.Space2, bottom = MlxD.Space3),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(MlxD.Space2)) {
                MiniKpiTile("Banned", d.banned.size.toString(), Modifier.weight(1f))
                MiniKpiTile("Price adjusted", d.priceAdjusted.size.toString(), Modifier.weight(1f))
                MiniKpiTile("Gazette prices", d.prices.size.toString(), Modifier.weight(1f))
            }
        }

        DgdaListCard(
            title = "Banned items",
            icon = Icons.Filled.Block,
            count = d.banned.size,
            emptyMessage = "No banned items in the bundled dataset.",
        ) {
            d.banned.forEach { DgdaBannedRow(it) }
        }

        DgdaListCard(
            title = "Price adjusted",
            icon = Icons.Filled.Paid,
            count = d.priceAdjusted.size,
            emptyMessage = "No price adjustments in the bundled dataset.",
        ) {
            d.priceAdjusted.forEach { DgdaAdjustedRow(it) }
        }

        DgdaListCard(
            title = "Gazette prices",
            icon = Icons.Filled.Medication,
            count = d.prices.size,
            emptyMessage = "No gazette price rows in the bundled dataset.",
        ) {
            d.prices.forEach { DgdaGazetteRow(it) }
        }
    }
}

/** One of the three sections, so an empty dataset still says so. */
@Composable
private fun DgdaListCard(
    title: String,
    icon: ImageVector,
    count: Int,
    emptyMessage: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    MlxCard {
        SectionHeader(
            title = title,
            icon = icon,
            subtitle = "$count ${if (count == 1) "entry" else "entries"}",
        )
        if (count == 0) {
            MlxEmptyState(message = emptyMessage, icon = icon)
        } else {
            Column(
                modifier = Modifier.padding(top = MlxD.Space3),
                verticalArrangement = Arrangement.spacedBy(MlxD.Space3),
                content = content,
            )
        }
    }
}

@Composable
private fun DgdaBannedRow(row: DgdaBannedRow) {
    val title = row.brand.ifBlank { row.generic }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = displayMedicineText(title), style = MlxType.CardTitle, color = Mlx.Text900)
            // The generic is dropped from the subtitle when it only repeats the
            // brand, which is the common case in this file.
            Text(
                text = listOf(row.generic, row.reason)
                    .filter { it.isNotBlank() && it != title }.map(::displayMedicineText)
                    .joinToString(" • ")
                    .ifBlank { "—" },
                style = MlxType.Meta,
                color = Mlx.Text500,
            )
        }
        StatusPill(
            text = "BANNED",
            tone = PillTone.Red,
            modifier = Modifier.padding(start = MlxD.Space2),
        )
    }
}

@Composable
private fun DgdaAdjustedRow(row: DgdaAdjustedRow) {
    val title = row.brand.ifBlank { row.generic }
    // null on either side means "no change can be shown", not "no change".
    val delta = if (row.oldMrp != null && row.newMrp != null) row.newMrp - row.oldMrp else null
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = displayMedicineText(title), style = MlxType.CardTitle, color = Mlx.Text900)
            Text(
                text = listOf(row.generic, row.note)
                    .filter { it.isNotBlank() && it != title }.map(::displayMedicineText)
                    .joinToString(" • ")
                    .ifBlank { "—" },
                style = MlxType.Meta,
                color = Mlx.Text500,
            )
        }
        StatusPill(
            text = "${bdt(row.oldMrp)} → ${bdt(row.newMrp)}",
            tone = when {
                delta == null || delta == 0.0 -> PillTone.Slate
                delta > 0 -> PillTone.Red
                else -> PillTone.Emerald
            },
            modifier = Modifier.padding(start = MlxD.Space2),
        )
    }
}

@Composable
private fun DgdaGazetteRow(row: DgdaPriceRow) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayMedicineText(row.brand.ifBlank { row.generic.ifBlank { "—" } }),
                style = MlxType.CardTitle,
                color = Mlx.Text900,
            )
            Text(
                text = listOf(
                    displayMedicineText(row.generic),
                    displayMedicineText(row.company),
                    listOf(row.strength, row.type).filter { it.isNotBlank() }
                        .joinToString(" "),
                ).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "—" },
                style = MlxType.Meta,
                color = Mlx.Text500,
            )
            if (row.pack.isNotBlank()) {
                Text(text = row.pack, style = MlxType.MicroPill, color = Mlx.Text400)
            }
        }
        StatusPill(
            text = bdt(row.mrp),
            tone = PillTone.Slate,
            modifier = Modifier.padding(start = MlxD.Space2),
        )
    }
}

/** Prices in the app's existing BDT style (`DoctorPitchCard.mrpLabel`). */
private fun bdt(v: Double?): String {
    if (v == null) return "—"
    return "${if (v % 1.0 == 0.0) v.toInt().toString() else v.toString()} BDT"
}

// ═══════════════════════════════════════ NEWS ══════════════════════════════

@Composable
private fun NewsTab(vm: HubViewModel, onOpenUrl: (String) -> Unit) {
    val feed = vm.news

    LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(MlxD.CardGap)) {
        item { MlxCard {
            SectionHeader(
                title = "Industry News",
                icon = Icons.AutoMirrored.Filled.Article,
                trailing = {
                    MlxButton(
                        text = if (vm.newsLoading) "Refreshing…" else "Refresh",
                        onClick = vm::refreshNews,
                        icon = Icons.Filled.Refresh,
                        enabled = !vm.newsLoading,
                        textStyle = MlxType.Meta,
                    )
                },
            )
            Text(
                text = if (feed == null) {
                    "Loading headlines…"
                } else if (feed.liveCount == 0) {
                    "Live RSS unreachable — showing the unverified bundled snapshot only. " +
                        "${feed.curatedCount} bundled item(s)."
                } else {
                    "${feed.liveCount} live from the WHO feed · " +
                        "${feed.curatedCount} unverified bundled items. Live items are marked."
                },
                style = MlxType.Meta,
                color = Mlx.Text500,
                modifier = Modifier.padding(top = MlxD.Space2),
            )
        } }

        val items = feed?.items.orEmpty()
        if (feed != null && items.isEmpty()) {
            item { MlxEmptyState(
                message = "No headlines available. The bundled feed could not be read " +
                    "and no live items came through.",
                icon = Icons.AutoMirrored.Filled.Article,
            ) }
        } else if (items.isNotEmpty()) {
            itemsIndexed(items) { index, item ->
                if (index == 0) FeaturedNewsCard(item, onOpenUrl) else NewsRow(item, onOpenUrl)
            }
        }
    }
}

@Composable
private fun FeaturedNewsCard(item: NewsItem, onOpenUrl: (String) -> Unit) {
    DarkHero {
        FrostedIcon(Icons.AutoMirrored.Filled.Article, Color(0xFF7DD3FC))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(MlxD.Space2)) {
                if (item.live) {
                    StatusPill(text = "LIVE", tone = PillTone.EmeraldSolid)
                }
                StatusPill(text = "Source: ${item.source.ifBlank { "Unknown" }}", tone = PillTone.BlueSolid)
            }
        }
        Text(
            text = item.title,
            style = MlxType.CardTitle,
            color = Color.White,
            modifier = Modifier.padding(top = MlxD.Space2),
        )
        if (item.summary.isNotBlank()) {
            Text(
                text = item.summary,
                style = MlxType.BodySmall,
                color = Mlx.Brand100,
                modifier = Modifier.padding(top = MlxD.Space2),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = MlxD.Space3),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = item.publishedAt.take(10),
                style = MlxType.Meta,
                color = Mlx.Brand200,
            )
            if (item.url.isNotBlank()) {
                MlxButton(
                    text = "Read",
                    onClick = { onOpenUrl(item.url) },
                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                    textStyle = MlxType.Meta,
                )
            }
        }
    }
}

@Composable
private fun NewsRow(item: NewsItem, onOpenUrl: (String) -> Unit) {
    MlxCard {
        FrostedIcon(Icons.AutoMirrored.Filled.Article, Color(0xFF0EA5E9))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "Source: ${item.source.ifBlank { "Unknown" }}",
                    style = MlxType.SectionLabel,
                    color = Mlx.Text600,
                )
                if (item.live) {
                    StatusPill(
                        text = "LIVE",
                        tone = PillTone.EmeraldSolid,
                        modifier = Modifier.padding(start = MlxD.Space2),
                    )
                }
            }
            Text(
                text = item.publishedAt.take(10),
                style = MlxType.Meta,
                color = Mlx.Text400,
            )
        }
        Text(
            text = item.title,
            style = MlxType.CardTitle,
            modifier = Modifier.padding(top = MlxD.Space1),
        )
        if (item.summary.isNotBlank()) {
            Text(
                text = item.summary,
                style = MlxType.BodySmall,
                color = Mlx.Text600,
                modifier = Modifier.padding(top = MlxD.Space1),
            )
        }
        if (item.tags.isNotEmpty()) {
            FlowRowCompat(
                modifier = Modifier.padding(top = MlxD.Space2),
                horizontalSpacing = MlxD.Space1,
                verticalSpacing = MlxD.Space1,
            ) {
                item.tags.forEach { tag -> StatusPill(text = tag, tone = PillTone.Slate) }
            }
        }
        if (item.url.isNotBlank()) {
            MlxButton(
                text = "Open",
                onClick = { onOpenUrl(item.url) },
                icon = Icons.AutoMirrored.Filled.OpenInNew,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = MlxD.Space3),
                textStyle = MlxType.Meta,
            )
        }
    }
}

// ═══════════════════════════════════════ TRIPS ═════════════════════════════

@Composable
private fun TripsTab(vm: HubViewModel, onOpenUrl: (String) -> Unit) {
    val p = vm.portfolio()

    Column(verticalArrangement = Arrangement.spacedBy(MlxD.CardGap)) {
        MlxCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionHeader(
                    title = "TRIPS Waiver Portfolio Tracker",
                    icon = Icons.Filled.Public,
                    modifier = Modifier.weight(1f),
                )
                StatusPill(
                    text = "LDC limit: 2033",
                    tone = PillTone.Amber,
                )
            }
            Text("The WTO pharmaceutical transition for LDC members lasts until 1 January 2033 or graduation, whichever is earlier. Bangladesh's graduation is scheduled for 24 November 2029. Export rules depend on destination law and licences; verify current decisions.",
                style = MlxType.Meta, color = Mlx.Text500, modifier = Modifier.padding(top = MlxD.Space2, bottom = MlxD.Space2))
            Text("Sources", style = MlxType.FieldLabel)
            FlowRowCompat(horizontalSpacing = MlxD.Space2, verticalSpacing = MlxD.Space2) {
                MlxFilterChip(label = "WTO TRIPS", selected = false, onClick = { onOpenUrl("https://www.wto.org/english/tratop_e/trips_e/pharmpatenoftxt_e.htm") })
                MlxFilterChip(label = "UN / Xinhua (Oct 2026)", selected = false, onClick = { onOpenUrl("https://english.news.cn/20261030/8e86931a3256488395a4d3bdb99b0066/c.html") })
            }
            Text("Informational only — not legal advice", style = MlxType.Meta, modifier = Modifier.padding(bottom = MlxD.Space3))
            Row(horizontalArrangement = Arrangement.spacedBy(MlxD.Space2)) {
                MiniKpiTile("Molecules on watch", p.totals.watched.toString(), Modifier.weight(1f))
                MiniKpiTile(
                    "With field volume (${p.days}d)",
                    p.totals.withFieldVolume.toString(),
                    Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.padding(top = MlxD.Space2),
                horizontalArrangement = Arrangement.spacedBy(MlxD.Space2),
            ) {
                MiniKpiTile("Watch-list items scanned", p.totals.volume.toString(), Modifier.weight(1f))
                MiniKpiTile("Rising vs prev period", "+${p.totals.rising}", Modifier.weight(1f))
            }
            FlowRowCompat(
                modifier = Modifier.padding(top = MlxD.Space3),
                horizontalSpacing = MlxD.Space2,
                verticalSpacing = MlxD.Space2,
            ) {
                listOf(30, 90, 180).forEach { d ->
                    MlxFilterChip(
                        label = "$d days",
                        selected = vm.tripsDays == d,
                        onClick = { vm.updateTripsDays(d) },
                    )
                }
            }
        }

        if (p.totals.volume == 0) {
            MlxEmptyState(
                message = "No watch-list molecules in scans from the last ${p.days} days on " +
                    "this device. The full watch list is listed below at zero volume so " +
                    "nothing is hidden - the counts rise as prescriptions are scanned here.",
                icon = Icons.Filled.Public,
            )
        }

        p.molecules.forEach { mol -> TripsMoleculeCard(mol) }
    }
}

@Composable
private fun TripsMoleculeCard(mol: TripsMoleculeVolume) {
    MlxCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = mol.molecule, style = MlxType.CardTitle)
                Text(
                    text = listOf(mol.therapeuticClass, mol.originator)
                        .filter { it.isNotBlank() }
                        .joinToString(" • "),
                    style = MlxType.Meta,
                    color = Mlx.Text500,
                )
            }
            StatusPill(
                text = mol.watchLevel.uppercase(),
                tone = when (mol.watchLevel) {
                    "critical" -> PillTone.Red
                    "high" -> PillTone.Amber
                    else -> PillTone.Slate
                },
                modifier = Modifier.padding(start = MlxD.Space2),
            )
        }

        FlowRowCompat(
            modifier = Modifier.padding(top = MlxD.Space2),
            horizontalSpacing = MlxD.Space4,
            verticalSpacing = MlxD.Space1,
        ) {
            Text(
                text = "${mol.currentVolume} items",
                style = MlxType.BodySmall,
                color = Mlx.Text900,
            )
            Text(
                text = when {
                    mol.delta > 0 -> buildString {
                        append("▲ +${mol.delta}")
                        mol.deltaPct?.let { append(" (+$it%)") }
                    }
                    mol.delta < 0 -> buildString {
                        append("▼ ${kotlin.math.abs(mol.delta)}")
                        mol.deltaPct?.let { append(" ($it%)") }
                    }
                    else -> "—"
                },
                style = MlxType.BodySmall,
                color = when {
                    mol.delta > 0 -> Mlx.Ok600
                    mol.delta < 0 -> Mlx.Danger
                    else -> Mlx.Text400
                },
            )
        }

        if (mol.topTerritories.isNotEmpty()) {
            Text(
                text = mol.topTerritories.joinToString(", ") { "${it.name} (${it.count})" },
                style = MlxType.Meta,
                color = Mlx.Text500,
                modifier = Modifier.padding(top = MlxD.Space2),
            )
        }
        if (mol.brands.isNotEmpty()) {
            FlowRowCompat(
                modifier = Modifier.padding(top = MlxD.Space2),
                horizontalSpacing = MlxD.Space1,
                verticalSpacing = MlxD.Space1,
            ) {
                mol.brands.forEach { brand ->
                    StatusPill(text = displayMedicineText(brand), tone = PillTone.Slate)
                }
            }
        }
    }
}

// ═══════════════════════════════════ DRUG INDEX ════════════════════════════

/** Labels for `medex_browse`'s four curated slices. */
private val BROWSE_FILTERS = listOf(
    "top10" to "Top 10 Pharma",
    "cardiology" to "Cardiology",
    "antibiotics" to "Antibiotics",
    "otc" to "OTC",
)

@Composable
private fun DrugIndexTab(vm: HubViewModel) {
    val rows = vm.indexRows()
    val browse = vm.browse()
    val genericCount by vm.genericCount.collectAsState(initial = null)

    // Distinct counts over 25k rows; recomputed only when the catalogue arrives.
    val dosageForms = remember(vm.products) {
        vm.products.map { it.type.trim() }.filter { it.isNotEmpty() }.distinct().size
    }
    val companies = remember(vm.products) {
        vm.products.map { it.company.trim() }.filter { it.isNotEmpty() }.distinct().size
    }
    Column(verticalArrangement = Arrangement.spacedBy(MlxD.CardGap)) {
        MlxTextField(
            value = vm.indexQuery,
            onValueChange = { vm.searchIndex(it) },
            placeholder = "Search Napa, Seclo, Injection, Square, Omeprazole...",
            modifier = Modifier.fillMaxWidth(),
        )
        MlxCard {
            SectionHeader(
                title = "25K+ Drug Index & Search",
                icon = Icons.Filled.Medication,
            )
            Row(
                modifier = Modifier.padding(top = MlxD.Space3),
                horizontalArrangement = Arrangement.spacedBy(MlxD.Space2),
            ) {
                MiniKpiTile("Total medicines", vm.products.size.toString(), Modifier.weight(1f), background = Color(0xFFE8F5FF), borderColor = Color.Transparent)
                MiniKpiTile("Dosage forms", dosageForms.toString(), Modifier.weight(1f), background = Color(0xFFF2ECFF), borderColor = Color.Transparent)
            }
            Row(
                modifier = Modifier.padding(top = MlxD.Space2),
                horizontalArrangement = Arrangement.spacedBy(MlxD.Space2),
            ) {
                MiniKpiTile("Companies", companies.toString(), Modifier.weight(1f), background = Color(0xFFE5F8F0), borderColor = Color.Transparent)
                MiniKpiTile("Generics", genericCount?.toString() ?: "—", Modifier.weight(1f), background = Color(0xFFFFF4DE), borderColor = Color.Transparent)
            }

            Column(Modifier.fillMaxWidth().padding(top = MlxD.Space3), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BROWSE_FILTERS.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { (key, label) -> MlxFilterChip(label = label, selected = vm.browseCategory == key,
                            onClick = { vm.updateBrowseCategory(key) }, modifier = Modifier.weight(1f)) }
                    }
                }
            }

            Text(
                text = if (vm.indexQuery.isBlank()) {
                    "Showing the ${BROWSE_FILTERS.first { it.first == vm.browseCategory }.second} " +
                        "slice — ${browse.total} matches from the bundled catalogue, " +
                        "top ${rows.size} shown. Registration is not independently verified."
                } else {
                    "${rows.size} result(s) for \"${vm.indexQuery.trim()}\". Registration is not independently verified."
                },
                style = MlxType.Meta,
                color = Mlx.Text500,
                modifier = Modifier.padding(top = MlxD.Space2),
            )
        }

        if (vm.products.isEmpty()) {
            MlxEmptyState(
                message = "The bundled catalogue is still importing into the on-device " +
                    "database. It runs once on first launch and the index fills in when " +
                    "it finishes.",
                icon = Icons.Filled.Medication,
            )
        } else {
            TopCompaniesHero(vm)

            if (rows.isEmpty()) {
                MlxEmptyState(
                    message = if (vm.indexQuery.isBlank()) {
                        "No catalogue rows match that filter."
                    } else {
                        "Nothing in the catalogue matches \"${vm.indexQuery.trim()}\"."
                    },
                )
            } else {
                rows.forEach { product -> ProductRow(product) }
            }
        }
    }
}

/**
 * "Currently Popular Medicines".
 *
 * The web app fills this by live-scraping medex.com.bd, which the standalone
 * build cannot do. It is driven instead by `unique_companies_from` over the
 * bundled catalogue, and the caption says so rather than claiming a live fetch.
 */
@Composable
private fun TopCompaniesHero(vm: HubViewModel) {
    val companies = remember(vm.products) {
        PharmaHub.uniqueCompaniesFrom(vm.products, limit = 8).companies
    }
    if (companies.isEmpty()) return

    DarkHero {
        Text(
            text = "Leading Companies in the Catalogue",
            style = MlxType.CardTitle,
            color = Color.White,
        )
        Text(
            text = "Ranked by brand count in the bundled MedEx catalogue (offline index).",
            style = MlxType.Meta,
            color = Mlx.Brand200,
            modifier = Modifier.padding(top = MlxD.Space1, bottom = MlxD.Space3),
        )
        companies.forEach { entry ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = MlxD.Space1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompanyBadge(name = entry.name, size = 28.dp)
                Text(
                    text = displayMedicineText(entry.name),
                    style = MlxType.BodySmall,
                    color = Color.White,
                    maxLines = 1,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = MlxD.Space2),
                )
                StatusPill(text = "${entry.brands} brands", tone = PillTone.Amber)
            }
        }
    }
}

@Composable
private fun ProductRow(product: MedexProduct) {
    MlxCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The catalogue row already carries its pack photo, so pass it through
            // and let the name-based resolver cover anything that does not.
            MedicineThumb(
                name = product.brandName,
                imageUrl = product.packImage ?: product.imageUrl,
                size = 64.dp,
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = MlxD.Space3),
            ) {
                Text(text = displayMedicineText(product.brandName), style = MlxType.CardTitle)
                Text(
                    text = listOf(product.type, product.strength)
                        .filter { it.isNotBlank() }
                        .joinToString(" "),
                    style = MlxType.Meta,
                    color = Mlx.Text500,
                )
                if (product.generic.isNotBlank()) {
                    Text(
                        text = displayMedicineText(product.generic),
                        style = MlxType.Meta,
                        color = Mlx.Text500,
                    )
                }
                if (product.company.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = MlxD.Space1),
                    ) {
                        CompanyBadge(name = product.company, size = 16.dp)
                        Text(
                            text = displayMedicineText(product.company),
                            style = MlxType.MicroPill,
                            color = Mlx.Text600,
                            maxLines = 1,
                            modifier = Modifier.padding(start = MlxD.Space1),
                        )
                    }
                }
                FlowRowCompat(
                    modifier = Modifier.padding(top = MlxD.Space2),
                    horizontalSpacing = MlxD.Space1,
                    verticalSpacing = MlxD.Space1,
                ) {
                    StatusPill(text = "Registration unverified", tone = PillTone.Slate)
                }
            }
        }
    }
}

// ═══════════════════════════════════ HEALTH DAYS ═══════════════════════════

@Composable
private fun HealthDaysTab(vm: HubViewModel) {
    val calendar = vm.calendar()
    val monthDays = calendar.byMonth[vm.month] ?: emptyList()
    val next = calendar.next

    Column(verticalArrangement = Arrangement.spacedBy(MlxD.CardGap)) {
        if (next != null) {
            DarkHero {
                Text(
                    text = "Next campaign window",
                    style = MlxType.SectionLabel,
                    color = Mlx.Brand300,
                )
                Text(
                    text = "${next.day.name} — ${formatDay(next.day.day)} ${monthName(next.day.month)}",
                    style = MlxType.CardTitle,
                    color = Color.White,
                    modifier = Modifier.padding(top = MlxD.Space2),
                )
                Text(
                    text = next.day.summary,
                    style = MlxType.BodySmall,
                    color = Mlx.Brand100,
                    modifier = Modifier.padding(top = MlxD.Space2),
                )
                Text(
                    text = buildString {
                        append("${next.daysUntil} days out")
                        if (next.day.focus.isNotEmpty()) {
                            append(" • Focus: ${next.day.focus.joinToString(", ")}")
                        }
                    },
                    style = MlxType.Meta,
                    color = Mlx.Brand200,
                    modifier = Modifier.padding(top = MlxD.Space2),
                )
            }
        }

        MlxCard {
            Text("International Health Days Calendar", style = MlxType.PanelTitle)
            if (vm.healthDays != null && vm.healthDays?.year != calendar.year) {
                Text("Dates come from the ${vm.healthDays?.year} bundled calendar; movable observances can change. Verify dates before planning.",
                    style = MlxType.Meta, color = Mlx.Danger, modifier = Modifier.padding(top = MlxD.Space2))
            }
            Text(
                text = "Click any WHO / global health day to pull a pre-generated " +
                    "promotional script & campaign brand focus for your doctor visits.",
                style = MlxType.Meta,
                color = Mlx.Text500,
                modifier = Modifier.padding(top = MlxD.Space1, bottom = MlxD.Space3),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MlxIconButton(
                    icon = Icons.Filled.ChevronLeft,
                    contentDescription = "Previous month",
                    onClick = { vm.stepMonth(-1) },
                )
                Text(
                    text = "${monthName(vm.month)} ${calendar.year}",
                    style = MlxType.CardTitle,
                )
                MlxIconButton(
                    icon = Icons.Filled.ChevronRight,
                    contentDescription = "Next month",
                    onClick = { vm.stepMonth(1) },
                )
            }

            Spacer(Modifier.height(MlxD.Space3))
            CalendarGrid(
                year = calendar.year,
                month = vm.month,
                entries = monthDays,
                today = vm.today,
            )

            if (monthDays.isEmpty()) {
                MlxEmptyState(
                    message = "No WHO or UN health days recorded for " +
                        "${monthName(vm.month)} ${calendar.year}.",
                    modifier = Modifier.padding(top = MlxD.Space3),
                )
            } else {
                FlowRowCompat(
                    modifier = Modifier.padding(top = MlxD.Space4),
                    horizontalSpacing = MlxD.Space2,
                    verticalSpacing = MlxD.Space2,
                ) {
                    monthDays.forEach { entry ->
                        MlxFilterChip(
                            label = "${entry.day.name} • ${formatDay(entry.day.day)} " +
                                monthShort(entry.day.month),
                            selected = entry.status == "today",
                            onClick = { vm.openDayDetail(entry.day) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarGrid(
    year: Int,
    month: Int,
    entries: List<HealthDayEntry>,
    today: LocalDate,
) {
    val first = LocalDate.of(year, month, 1)
    val daysInMonth = Month.of(month).length(first.isLeapYear)
    // Web grid is Sunday-first; DayOfWeek.value is Monday=1..Sunday=7.
    val leadingBlanks = first.dayOfWeek.value % 7
    val cells = leadingBlanks + daysInMonth
    val rows = (cells + 6) / 7
    val byDay = entries.groupBy { it.day.day }

    Column(verticalArrangement = Arrangement.spacedBy(MlxD.Space1)) {
        Row(horizontalArrangement = Arrangement.spacedBy(MlxD.Space1)) {
            listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat").forEach { d ->
                Text(
                    text = d,
                    style = MlxType.SectionLabel,
                    color = Mlx.Text400,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        repeat(rows) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(MlxD.Space1)) {
                repeat(7) { col ->
                    val index = row * 7 + col
                    val dayNum = index - leadingBlanks + 1
                    Box(modifier = Modifier.weight(1f)) {
                        if (dayNum in 1..daysInMonth) {
                            val hits = byDay[dayNum].orEmpty()
                            val isToday = dayNum == today.dayOfMonth &&
                                month == today.monthValue && year == today.year
                            CalendarCell(
                                dayNum = dayNum,
                                entries = hits,
                                isToday = isToday,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.62f)
                                    .background(Mlx.Screen, MlxShape.Small),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarCell(
    dayNum: Int,
    entries: List<HealthDayEntry>,
    isToday: Boolean,
    modifier: Modifier = Modifier,
) {
    val accent = entries.firstOrNull()?.day?.color?.let { parseHex(it) }
    Column(
        modifier = modifier
            .aspectRatio(0.62f)
            .background(
                if (isToday) Mlx.Blue100 else Mlx.Surface,
                RoundedCornerShape(MlxD.Space2),
            )
            .then(
                if (accent != null) {
                    Modifier.padding(top = MlxD.Space1)
                } else {
                    Modifier
                },
            )
            .padding(MlxD.Space1),
    ) {
        // The coloured top rule the web grid draws for days that carry a campaign.
        if (accent != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(accent, RoundedCornerShape(2.dp)),
            )
        }
        Text(
            text = dayNum.toString(),
            style = MlxType.SectionLabel,
            color = if (isToday) Mlx.Brand700 else Mlx.Text400,
        )
        entries.firstOrNull()?.let { entry ->
            Text(
                text = entry.day.name,
                style = MlxType.MicroPill,
                color = Mlx.Text900,
                maxLines = 2,
                modifier = Modifier.padding(top = MlxD.Space1),
            )
            Text(
                text = "Campaign",
                style = MlxType.MicroPill,
                color = Mlx.Brand600,
                modifier = Modifier.padding(top = MlxD.Space1),
            )
        }
    }
}

// ═══════════════════════════════════════ JOBS ══════════════════════════════

@Composable
private fun JobsTab(vm: HubViewModel, onOpenJob: (String) -> Unit) {
    val board = vm.board()

    LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(MlxD.CardGap)) {
        item { DarkHero {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Work, contentDescription = null, tint = Color.White)
                Text(
                    text = "Health & Pharma Job Board",
                    style = MlxType.CardTitle,
                    color = Color.White,
                    modifier = Modifier.padding(start = MlxD.Space2),
                )
            }
            Text(
                text = "Bundled job-listing snapshot. Listings may be outdated; verify availability with the employer.",
                style = MlxType.BodySmall,
                color = Mlx.Brand100,
                modifier = Modifier.padding(top = MlxD.Space2, bottom = MlxD.Space3),
            )
            JobKpi("Listings in snapshot", board.total.toString(), Modifier.fillMaxWidth())
        } }

        item { MlxCard {
            Text("Filter roles", style = MlxType.SectionLabel)
            // App.tsx:1465 - the keyword box. `jobQuery` already feeds
            // PharmaHub.pharmaJobs(q = ...); without a field to set it the ported
            // filter existed but could never be driven from the UI.
            MlxTextField(
                value = vm.jobQuery,
                onValueChange = vm::updateJobQuery,
                placeholder = "Company, city, keyword...",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = MlxD.Space2),
            )
            FlowRowCompat(
                modifier = Modifier.padding(top = MlxD.Space2),
                horizontalSpacing = MlxD.Space2,
                verticalSpacing = MlxD.Space2,
            ) {
                MlxFilterChip(
                    label = "All roles",
                    selected = vm.jobCategory.isEmpty(),
                    onClick = { vm.updateJobCategory("") },
                )
                board.categories.forEach { cat ->
                    MlxFilterChip(
                        label = cat,
                        selected = vm.jobCategory == cat,
                        onClick = { vm.updateJobCategory(cat) },
                    )
                }
            }
            // App.tsx:1462 - the web's second select is "All departments". The ported
            // filter (PharmaHub.pharmaJobs(department = ...)) and JobBoard.departments
            // both already existed; nothing drove them.
            FlowRowCompat(
                modifier = Modifier.padding(top = MlxD.Space2),
                horizontalSpacing = MlxD.Space2,
                verticalSpacing = MlxD.Space2,
            ) {
                MlxFilterChip(
                    label = "All departments",
                    selected = vm.jobDepartment.isEmpty(),
                    onClick = { vm.updateJobDepartment("") },
                )
                board.departments.forEach { dept ->
                    MlxFilterChip(
                        label = dept,
                        selected = vm.jobDepartment == dept,
                        onClick = { vm.updateJobDepartment(dept) },
                    )
                }
            }
            FlowRowCompat(
                modifier = Modifier.padding(top = MlxD.Space2),
                horizontalSpacing = MlxD.Space2,
                verticalSpacing = MlxD.Space2,
            ) {
                MlxFilterChip(
                    label = "All locations",
                    selected = vm.jobLocation.isEmpty(),
                    onClick = { vm.updateJobLocation("") },
                )
                board.locations.forEach { loc ->
                    MlxFilterChip(
                        label = loc,
                        selected = vm.jobLocation == loc,
                        onClick = { vm.updateJobLocation(loc) },
                    )
                }
            }
        } }

        if (board.jobs.isEmpty()) {
            item { MlxEmptyState(
                message = "No vacancies match those filters. Clear a filter to see " +
                    "all ${board.total} roles.",
            ) }
        } else {
            items(board.jobs) { enriched ->
                val job = enriched.job
                MlxCard {
                    FrostedIcon(Icons.Filled.Work, Color(0xFFF59E0B))
                    StatusPill(text = "Source: ${vm.jobs?.source?.ifBlank { "Bundled snapshot" } ?: "Bundled snapshot"}", tone = PillTone.Slate)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = job.title,
                            style = MlxType.CardTitle,
                            modifier = Modifier.weight(1f),
                        )
                        StatusPill(
                            text = job.category,
                            tone = PillTone.Blue,
                            modifier = Modifier.padding(start = MlxD.Space2),
                        )
                    }
                    Text(
                        text = job.company,
                        style = MlxType.BodySmall,
                        color = Mlx.Text700,
                        modifier = Modifier.padding(top = MlxD.Space1),
                    )
                    IconLine(Icons.Filled.LocationOn, "${job.location} • ${job.experience}")
                    Text(
                        text = job.description,
                        style = MlxType.BodySmall,
                        color = Mlx.Text600,
                        maxLines = 2,
                        modifier = Modifier.padding(top = MlxD.Space2),
                    )
                    if (enriched.tags.isNotEmpty()) {
                        FlowRowCompat(
                            modifier = Modifier.padding(top = MlxD.Space2),
                            horizontalSpacing = MlxD.Space1,
                            verticalSpacing = MlxD.Space1,
                        ) {
                            enriched.tags.forEach { tag ->
                                StatusPill(text = tag, tone = PillTone.Slate)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = MlxD.Space3),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconLine(Icons.Filled.Paid, job.salary)
                        Text(
                            text = "Deadline: ${job.deadline.ifBlank { "Not provided" }}",
                            style = MlxType.Meta,
                            color = Mlx.Text500,
                        )
                    }
                    Row(
                        modifier = Modifier.padding(top = MlxD.Space2),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconLine(Icons.Filled.School, job.education)
                        Spacer(Modifier.weight(1f))
                        IconLine(Icons.Filled.Schedule, job.type)
                    }
                    MlxButton(
                        text = "Open careers / search",
                        onClick = { onOpenJob(enriched.applyUrl) },
                        icon = Icons.AutoMirrored.Filled.OpenInNew,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = MlxD.Space3),
                    )
                }
            }
        }
    }
}

@Composable
private fun JobKpi(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(
                Color.White.copy(alpha = 0.10f),
                RoundedCornerShape(MlxD.Space3),
            )
            .padding(MlxD.Space3),
    ) {
        Text(text = value, style = MlxType.KpiValue, color = Color.White)
        Text(text = label, style = MlxType.Meta, color = Mlx.Brand200)
    }
}

@Composable
private fun IconLine(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = MlxD.Space1),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Mlx.Text400,
            modifier = Modifier.height(MlxD.IconSmall),
        )
        Text(
            text = text,
            style = MlxType.Meta,
            color = Mlx.Text600,
            modifier = Modifier.padding(start = MlxD.Space1),
        )
    }
}

// ═══════════════════════════════════ HELPERS ═══════════════════════════════

private val MONTHS = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)

private fun monthName(month: Int): String = MONTHS.getOrElse(month - 1) { "" }

private fun monthShort(month: Int): String = monthName(month).take(3)

private fun formatDay(day: Int): String = if (day < 10) "0$day" else day.toString()

/** Parses the `#RRGGBB` accent colours the health-day dataset ships. */
private fun parseHex(hex: String): Color? = runCatching {
    Color(android.graphics.Color.parseColor(hex))
}.getOrNull()

#!/usr/bin/env python3
"""Structural UI regression guards; not a Compose compile or layout/screenshot test."""
from pathlib import Path
root = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/medlenx/lab/ui'
def read(p): return (root / p).read_text()
theme = read('theme/Theme.kt'); typography = read('theme/Type.kt'); shared = read('components/EnterpriseUi.kt')
assert 'onPrimary = Color.White' in theme
assert 'labelLarge = MlxType.CardTitle.copy(color = Color.Unspecified)' in typography
assert 'bodyLarge = MlxType.Body.copy(color = Color.Unspecified)' in typography
assert 'contentColor = Color.White' in shared and 'BorderStroke(1.dp' in shared and 'containerColor = Color.White' in shared
bar = read('shell/MlxTopBar.kt'); assert '"MedLenX" else "MedLenX Lab"' in bar and 'softWrap = false' in bar
assert 'Icons.Rounded.Tune' in read('navigation/Destination.kt')
progress = read('screens/field/FieldProgressCard.kt')
for word in ('Morning', 'Evening', 'Pharmacy', 'DCR:', 'Modifier.fillMaxWidth()'): assert word in progress
dash = read('screens/asm/AsmDashboardScreen.kt')
for word in ('Zone Command', 'Team Rx', 'Active MPOs', 'Monthly Target', 'DCRs Today', 'Stock-Outs', 'Off-Territory', 'progressBarRangeInfo', 'Modifier.weight(1f)'): assert word in dash
ops = read('screens/asm/AsmOperationsScreen.kt')
for word in ('BrandQuotaEditor', 'JSONObject(raw', 'next.remove(key)', 'quotaDraft', 'Save Target Allocation'): assert word in ops
assert 'Brand quotas JSON' not in ops
analytics = read('screens/asm/AsmAnalyticsScreen.kt')
for word in ('LazyRow(', 'PaddingValues(horizontal = 0.dp)', 'Modifier.widthIn(max = 220.dp)', 'No prescription data in the last 30 days.', 'No Share of Voice data in the last 30 days.', '.height(120.dp)'): assert word in analytics
assert 'scaleBar = {}' in read('screens/team/MapboxHeatmap.kt')
for p in ('screens/scan/ScanHome.kt', 'screens/field/FieldWorkScreen.kt', 'screens/asm/AsmDashboardScreen.kt', 'screens/analytics/AnalyticsScreen.kt'):
    assert 'padding(bottom = 28.dp)' in read(p), p
assert 'bottom = 32.dp' in read('screens/asm/MpoDetailScreen.kt')
assert 'padding(bottom = 36.dp)' in ops
print('compactuicheck: contrast, compact layout and quota UI wiring PASS (static only)')

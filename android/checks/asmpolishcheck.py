#!/usr/bin/env python3
"""Static regression guards for supervisor presentation; not a Compose or device test."""
from pathlib import Path
root = Path(__file__).resolve().parents[1]/'app/src/main/java/com/medlenx/lab'
def read(path): return (root/path).read_text()
chips = read('ui/components/MedicineDisplay.kt')
sheet = read('ui/screens/asm/AsmPrescriptionDetailSheet.kt')
analytics = read('ui/screens/asm/AsmAnalyticsScreen.kt')
avatar = read('ui/components/OfficerAvatar.kt')
feed = read('ui/screens/team/TeamFeed.kt')
for entity in ('amp', 'quot', '#39', 'lt', 'gt', 'nbsp', '#160'): assert entity in chips
for needle in ('MedicineChip', 'FFECFDF5', 'FFA7F3D0', '12.sp', 'displayMedicineText'): assert needle in chips
for needle in ('FlowRow', 'MedicineChip', '+${meds.size - 5} more', '%.1f%%', 'navigationBarsPadding()', 'medicinesFor(vm.uid, rx.id)', 'byBrandExact(brand)'): assert needle in sheet
for needle in ('Top Prescribed Brands', 'Brand Breakdown', 'Prescribing Doctors & MPOs', 'DrillProgress', 'donutColors', '%.1f%%', 'SupervisorRxCard'): assert needle in analytics
assert 'creatorUid in assigned' in analytics and 'managerUid == vm.uid' in analytics
assert 'officerInitials' in avatar and 'officerAvatarColor' in avatar and 'ui-avatars.com' not in avatar
assert 'MedicineMatcher.sameCompany(it.company, ownCompany)' in feed
for path in ('ui/screens/hub/HubScreen.kt', 'ui/screens/rx/RxAuditScreen.kt', 'ui/screens/analytics/RxBreakdownSheet.kt', 'ui/screens/analytics/AnalyticsCharts.kt'): assert 'displayMedicineText' in read(path)
print('asmpolishcheck: display-only decoding, pills, sheets and scope wiring PASS (static only)')

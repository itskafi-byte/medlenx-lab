#!/usr/bin/env python3
"""Structural checks only; not an authorization, Compose or device test."""
from pathlib import Path
p = Path(__file__).resolve().parents[1]/'app/src/main/java/com/medlenx/lab'
def read(path): return (p/path).read_text()
sheet=read('ui/screens/asm/AsmPrescriptionDetailSheet.kt')
analytics=read('ui/screens/asm/AsmAnalyticsScreen.kt')
dash=read('ui/screens/asm/AsmDashboardScreen.kt')
detail=read('ui/screens/asm/MpoDetailScreen.kt')
assert 'ModalBottomSheet' in sheet and 'skipPartiallyExpanded = true' in sheet
assert 'medicinesFor(vm.uid, rx.id)' in sheet and 'byId(it)' in sheet and 'byBrandExact(brand)' in sheet
assert 'delete' not in sheet.lower() and 'duplicate' not in sheet.lower()
assert 'creatorUid in assigned' in analytics and 'companyId == company' in analytics and 'managerUid == vm.uid' in analytics
for key in ('doctorGroup', 'brandKey', 'companyKey', 'onBarClick', 'onSliceClick', 'SupervisorRxCard'): assert key in analytics
for key in ('onAnalytics()', 'onTargets()', 'onInspectDcr(', 'panel = "stock"', 'panel = "territory"', 'creatorUid in ids', 'it.scanId == live.id'): assert key in dash
for key in ('SupervisorRxCard', 'AsmPrescriptionDetailSheet', 'samplesDistributed', 'competitorNotes', 'reviewVm.review'): assert key in detail
assert 'joinMeta(call.doctorName, call.specialty)' in read('ui/screens/field/FieldWorkScreen.kt')
print('asmdrilldowncheck: read-only UI and scope wiring PASS (static only)')

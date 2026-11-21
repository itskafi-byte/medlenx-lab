#!/usr/bin/env python3
"""Structural checks only; no Compose, Firestore or device execution."""
from pathlib import Path
root = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/medlenx/lab'
shell = (root/'ui/shell/MedLenXShell.kt').read_text()
dashboard = (root/'ui/screens/asm/AsmDashboardScreen.kt').read_text()
detail = (root/'ui/screens/asm/MpoDetailViewModel.kt').read_text()
ops = (root/'ui/screens/asm/AsmOpsViewModel.kt').read_text()
analytics = (root/'ui/screens/asm/AsmAnalyticsScreen.kt').read_text()
for needle in ('AsmDashboardScreen(asmVm', 'MpoDetailScreen(asmVm', 'AsmOperationsScreen(asmVm', 'if (isAsm) AsmAnalyticsScreen(asmVm, analyticsVm)'):
    assert needle in shell, needle
for needle in ('creatorUid in ids', 'TeamFeedRepository.observe', 'state.scans.filter', 'vm.refresh()', 'onInspect(mpo.uid)', 'onCoTravel(mpo.uid)'):
    assert needle in dashboard, needle
for needle in ('assignedMember(', 'current == report', 'status = "REVIEWED"', 'syncStatus = "PENDING"', 'enqueueNow'):
    assert needle in detail, needle
for needle in ('assignedMember(', 'UserRole.AM_ASM', 'withTransaction', 'enqueueNow', 'saveTarget', 'saveJoint', 'saveIssue', 'saveMeeting'):
    assert needle in ops, needle
assert 'All My MPOs' in analytics and 'creatorUid in assigned' in analytics
print('asmuicheck: structural manager-scoping and routing PASS (not runtime validation)')

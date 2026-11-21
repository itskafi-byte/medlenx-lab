#!/usr/bin/env python3
"""Fast structural checks; does not compile or exercise the Android UI."""
from pathlib import Path
root = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/medlenx/lab'
shell = (root/'ui/shell/MedLenXShell.kt').read_text()
nav = (root/'ui/navigation/Destination.kt').read_text()
field = (root/'ui/screens/field/FieldWorkViewModel.kt').read_text()
screen = (root/'ui/screens/field/FieldWorkScreen.kt').read_text()
settings = (root/'ui/screens/settings/SettingsScreen.kt').read_text()
for value in ('listOf(Scan, FieldWork, Analytics, Hub)', 'listOf(AsmDashboard, AsmOps, Analytics, Hub)', 'data class MpoDetail'):
    assert value in nav, value
for value in ('memberSession.collectAsState()', 'session?.role == UserRole.AM_ASM',
              'Destination.Scan -> if (!isAsm) ScanScreen', 'showScanShortcut = !isAsm', 'FieldWorkScreen(vm = fieldVm)'):
    assert value in shell, value
for value in ('UUID.randomUUID()', 'nextImportedCallTargetId()', 'syncStatus = if (m.managerUid.isNullOrBlank()) "LOCAL_ONLY" else "PENDING"',
              'graph.fieldSyncScheduler.enqueueNow(app, uid)', 'old.status != "REVIEWED"', 'stillSignedIn()'):
    assert value in field, value
for value in ('MORNING', 'EVENING', 'Log Doctor Call', 'Log Pharmacy Visit', 'DcrSubmissionCard'):
    assert value in screen, value
assert 'Server Verified:' in settings and 'does not grant access or supervisor mode' in settings
print('fieldworkuicheck: structural UI and save guards PASS (no compilation or runtime validation)')

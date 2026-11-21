#!/usr/bin/env python3
"""Static checks only: not a rules emulator or security proof."""
from pathlib import Path
root = Path(__file__).resolve().parents[1]
base = root/'app/src/main/java/com/medlenx/lab'
rules = (root/'firebase/firestore.rules').read_text()
for needle in ("function isMpo(companyId)", "function isAsm(companyId)", "function isManagerOf(companyId, mpoUid)",
               "data.get('role', '') == 'MPO'", "data.get('role', '') == 'AM_ASM'",
               "resource.data.get('managerUid', '')", "resource.data.createdByUid == request.auth.uid",
               "request.resource.data.createdByUid == request.auth.uid", "request.resource.data.managerUid == myManagerUid(companyId)"):
    assert needle in rules, needle
feed = (base/'data/sync/TeamFeedRepository.kt').read_text()
assert '.whereEqualTo(if (role == UserRole.AM_ASM) "managerUid" else "createdByUid", uid)' in feed
worker = (base/'data/sync/UploadScanWorker.kt').read_text()
for needle in ('membership?.role != UserRole.MPO', 'rx.managerUid != membership.managerUid',
               '"creatorRole" to "MPO"', '"createdByUid" to uid', '"managerUid" to rx.managerUid'):
    assert needle in worker, needle
print('hierarchysecuritycheck: draft role/tenant wiring PASS (static only; emulator required)')

#!/usr/bin/env python3
"""Static contract checks; emulator, Kotlin and WorkManager are not exercised."""
from pathlib import Path
import json
root = Path(__file__).resolve().parents[1]
base = root/'app/src/main/java/com/medlenx/lab'
worker = (base/'data/sync/FieldSyncWorker.kt').read_text()
upload = (base/'data/sync/UploadScanWorker.kt').read_text()
geo = (base/'data/sync/ScanCloudFields.kt').read_text()
restore = (base/'data/sync/RestoreHistoryWorker.kt').read_text()
rules = (root/'firebase/firestore.rules').read_text()
tests = (root/'firebase/tests/security.test.mjs').read_text()
indexes = json.loads((root/'firebase/firestore.indexes.json').read_text())['indexes']
for name in ('mpo_targets', 'joint_fieldwork', 'asm_issues', 'team_meetings'):
    assert f'pages("{name}", "managerUid")' in worker
    assert any(i['collectionGroup'] == name and i['fields'][0]['fieldPath'] == 'managerUid' for i in indexes)
for needle in ('Source.SERVER', 'startAfter(it)', 'fresh.role != role', 'old.syncStatus != "UPLOADED"', 'auth.currentUser?.uid == uid'):
    assert needle in worker, needle
for field in ('lat', 'lng', 'geoDistrict', 'upazila', 'territoryVerdict'):
    assert f'"{field}"' in geo and f"'{field}'" in rules and f'"{field}"' in restore, field
assert 'ScanCloudFields.geoMap(rx)' in upload
assert 'scan geo fields are optional, bounded, and immutable' in tests
print('fieldsyncfixcheck: pull, index and geo wiring PASS (static only; no emulator/runtime proof)')

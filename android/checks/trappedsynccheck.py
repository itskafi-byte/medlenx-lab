#!/usr/bin/env python3
"""Host SQLite & static regression checks for MPO trapped-data elimination."""
from pathlib import Path
import re, sqlite3

root = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/medlenx/lab'
dao_src = (root / 'data/local/Daos.kt').read_text()

def sql(name: str) -> str:
    m = re.search(r'@Query\(\s*(?:"""((?:(?!""").)*?)"""|"([^"\n]+)")\s*\)\s*(?:suspend\s+)?fun\s+' + name + r'\(', dao_src, re.S)
    assert m, f'missing query {name}'
    return m.group(1) or m.group(2)

db = sqlite3.connect(':memory:')
db.executescript('''
CREATE TABLE prescriptions(
    id INTEGER PRIMARY KEY,
    user_id TEXT NOT NULL,
    creator_uid TEXT NOT NULL DEFAULT '',
    company_id TEXT NOT NULL DEFAULT '',
    manager_uid TEXT NOT NULL DEFAULT '',
    creator_name TEXT NOT NULL DEFAULT '',
    creator_territory TEXT NOT NULL DEFAULT '',
    scan_id TEXT NOT NULL DEFAULT '',
    restore_scan_id TEXT,
    sync_status TEXT NOT NULL DEFAULT 'LOCAL_ONLY',
    image_hash TEXT,
    content_fingerprint TEXT NOT NULL DEFAULT '',
    duplicate_of_scan_id TEXT,
    is_duplicate INTEGER NOT NULL DEFAULT 0,
    duplicate_approved INTEGER NOT NULL DEFAULT 0,
    duplicate_approval_pending INTEGER NOT NULL DEFAULT 0
);
INSERT INTO prescriptions VALUES
    -- 1: PENDING duplicate scan owned by mpo-1
    (1, 'mpo-1', 'mpo-1', 'acme', 'asm-1', 'Officer One', 'Dhaka', 'uuid-1', NULL, 'PENDING', 'h1', 'fp1', NULL, 1, 0, 0),
    -- 2: Blank-snapshot offline scan owned by mpo-1
    (2, 'mpo-1', 'mpo-1', '', '', '', '', '', NULL, 'PENDING', 'h2', 'fp2', NULL, 0, 0, 0),
    -- 3: legacy_user scan (must never be repaired/reassigned)
    (3, 'legacy_user', '', '', '', '', '', '', NULL, 'LOCAL_ONLY', 'h3', 'fp3', NULL, 0, 0, 0),
    -- 4: Other UID's scan (must never be repaired, counted, or deleted by mpo-1)
    (4, 'mpo-2', 'mpo-2', '', '', '', '', '', NULL, 'PENDING', 'h4', 'fp4', NULL, 0, 0, 0),
    -- 5: Former supervisor scan owned by mpo-1 (must never be silently rerouted)
    (5, 'mpo-1', 'mpo-1', 'acme', 'former-asm', 'Officer One', 'Dhaka', 'uuid-5', NULL, 'FAILED_REJECTED', 'h5', 'fp5', NULL, 0, 0, 0),
    -- 6: UPLOADED scan with stale matched approval
    (6, 'mpo-1', 'mpo-1', 'acme', 'asm-1', 'Officer One', 'Dhaka', 'uuid-6', NULL, 'UPLOADED', 'h6', 'fp6', NULL, 1, 1, 1);
''')

# 1. Toggling duplicate approval on a PENDING scan updates duplicate_approved=1 and keeps duplicate_approval_pending=0
assert db.execute(sql('approveDuplicateForTesting'), {'currentUid': 'mpo-1', 'id': 1}).rowcount == 1
assert db.execute('SELECT duplicate_approved, duplicate_approval_pending FROM prescriptions WHERE id = 1').fetchone() == (1, 0)

# Marking that approved PENDING scan as UPLOADED (uploadedApproved=1) keeps duplicate_approval_pending=0
assert db.execute(sql('markUploaded'), {'currentUid': 'mpo-1', 'id': 1, 'company': 'acme', 'scanId': 'uuid-1', 'uploadedApproved': 1}).rowcount == 1
assert db.execute('SELECT sync_status, duplicate_approved, duplicate_approval_pending FROM prescriptions WHERE id = 1').fetchone() == ('UPLOADED', 1, 0)

# 2. Repair blank-snapshot scan owned by mpo-1 while strictly refusing legacy_user, other UID, and former supervisor
repair = sql('repairOrResetOwnedScan')
for row_id in (2, 3, 4, 5):
    db.execute(repair, {
        'currentUid': 'mpo-1',
        'id': row_id,
        'company': 'acme',
        'manager': 'asm-1',
        'creatorName': 'Officer One',
        'creatorTerritory': 'Dhaka South',
        'scanId': f'repaired-{row_id}',
    })

assert db.execute('SELECT company_id, manager_uid, creator_name, creator_territory, scan_id, sync_status FROM prescriptions WHERE id = 2').fetchone() == (
    'acme', 'asm-1', 'Officer One', 'Dhaka South', 'repaired-2', 'PENDING'
)
assert db.execute('SELECT user_id, company_id, manager_uid, sync_status FROM prescriptions WHERE id = 3').fetchone() == ('legacy_user', '', '', 'LOCAL_ONLY')
assert db.execute('SELECT user_id, company_id, manager_uid, sync_status FROM prescriptions WHERE id = 4').fetchone() == ('mpo-2', '', '', 'PENDING')
assert db.execute('SELECT user_id, company_id, manager_uid, sync_status FROM prescriptions WHERE id = 5').fetchone() == ('mpo-1', 'acme', 'former-asm', 'FAILED_REJECTED')

# 3. Cloud reconciliation clears duplicate_approval_pending when cloud duplicateApproved matches local
assert db.execute(sql('updateCloudDuplicate'), {
    'uid': 'mpo-1', 'company': 'acme', 'scanId': 'uuid-6', 'creator': 'mpo-1',
    'imageHash': '', 'fingerprint': '', 'isDuplicate': 1, 'originalScanId': None, 'approved': 1, 'supervisor': 0
}).rowcount == 1
assert db.execute('SELECT duplicate_approval_pending FROM prescriptions WHERE id = 6').fetchone() == (0,)

# 4. Scoped trapped queries exclude other UID ('mpo-2') and already-UPLOADED rows
scoped_ids = [r[0] for r in db.execute(sql('observeScopedLocalAudits'), {'currentUid': 'mpo-1'}).fetchall()]
assert scoped_ids == [2, 3, 5], scoped_ids

# 5. Static wiring checks across repository, workers, and Settings UI
scan_repo = (root / 'data/repo/ScanRepository.kt').read_text()
field_vm = (root / 'ui/screens/field/FieldWorkViewModel.kt').read_text()
scan_vm = (root / 'ui/screens/scan/ScanViewModel.kt').read_text()
upload_worker = (root / 'data/sync/UploadScanWorker.kt').read_text()
field_worker = (root / 'data/sync/FieldSyncWorker.kt').read_text()
settings_vm = (root / 'ui/screens/settings/SettingsViewModel.kt').read_text()
settings_ui = (root / 'ui/screens/settings/SettingsScreen.kt').read_text()

assert 'MpoSyncRecovery.resolveCaptureAttribution' in scan_repo and 'cachedMembersForUid' in scan_repo
assert 'MpoSyncRecovery.resolveMpoMembership' in field_vm and 'cachedMembersForUid' in field_vm
assert 'MpoSyncRecovery.selectQueuedReplay' in scan_vm and 'discardBrokenQueuedScan' in scan_vm
assert 'enqueueExpedited' in upload_worker and 'enqueueExpedited' in field_worker
assert 'UploadScheduling.enqueueExpedited' in settings_vm and 'fieldSyncScheduler.enqueueExpedited' in settings_vm
assert 'vm.pendingApprovalCount > 0' in settings_ui and 'Sync & Reconcile Now' in settings_ui

print('trappedsynccheck: approval state, offline attribution fallback, safe snapshot repair, queue unblocking, and Settings scoping PASS')

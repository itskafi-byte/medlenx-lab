#!/usr/bin/env python3
"""Host SQLite/static guard for duplicate sync. Not a Room or Firestore emulator test."""
from pathlib import Path
import re, sqlite3
root = Path(__file__).resolve().parents[1]
base = root/'app/src/main/java/com/medlenx/lab'
dao = (base/'data/local/Daos.kt').read_text()
def sql(name):
    m = re.search(r'@Query\(\s*(?:"""((?:(?!""").)*?)"""|"([^"\n]+)")\s*\)\s*(?:suspend\s+)?fun\s+'+name+r'\(', dao, re.S)
    assert m, name
    return m.group(1) or m.group(2)
c = sqlite3.connect(':memory:')
c.executescript('''CREATE TABLE prescriptions(id INTEGER PRIMARY KEY,user_id TEXT,company_id TEXT,creator_uid TEXT,scan_id TEXT,sync_status TEXT,
 image_hash TEXT,content_fingerprint TEXT NOT NULL DEFAULT '',is_duplicate INTEGER NOT NULL DEFAULT 0,duplicate_of_scan_id TEXT,
 duplicate_approved INTEGER NOT NULL DEFAULT 0,duplicate_approval_pending INTEGER NOT NULL DEFAULT 0,duplicate_of INTEGER);
 INSERT INTO prescriptions VALUES(1,'a','c','a','s','UPLOADED',NULL,'',0,NULL,1,1,NULL);
 INSERT INTO prescriptions VALUES(2,'m','c','a','s','UPLOADED',NULL,'',0,NULL,0,0,NULL);
''')
args=dict(uid='a',company='c',scanId='s',creator='a',imageHash='1234',fingerprint='abc',isDuplicate=1,originalScanId=None,approved=0,supervisor=0)
assert c.execute(sql('updateCloudDuplicate'),args).rowcount == 1
assert c.execute('SELECT is_duplicate,duplicate_approved,duplicate_approval_pending FROM prescriptions WHERE id=1').fetchone() == (1,1,1)
assert c.execute(sql('finishDuplicateApproval'),dict(uid='a',company='c',id=1,scanId='s',approved=0)).rowcount == 0
assert c.execute(sql('finishDuplicateApproval'),dict(uid='a',company='c',id=1,scanId='s',approved=1)).rowcount == 1
assert c.execute(sql('updateCloudDuplicate'),dict(args, approved=None)).rowcount == 1
assert c.execute('SELECT duplicate_approved FROM prescriptions WHERE id=1').fetchone() == (1,)
assert c.execute(sql('updateCloudDuplicate'),dict(args,uid='m',creator='a',supervisor=1)).rowcount == 1
assert c.execute(sql('pendingDuplicateApprovals'),dict(uid='m')).fetchall() == []
assert c.execute(sql('finishDuplicateApproval'),dict(uid='m',company='c',id=2,scanId='s',approved=0)).rowcount == 0
upload=(base/'data/sync/UploadScanWorker.kt').read_text()
assert '.update("duplicateApproved", rx.duplicateApproved).await()' in upload
assert 'approvalRejections.edit().putBoolean(rejectionKey, true).commit()' in upload
assert upload.index('.update("duplicateApproved", rx.duplicateApproved).await()') < upload.index('dao.finishDuplicateApproval(')
recon=(base/'data/sync/HistoricalDuplicateReconciler.kt').read_text()
assert 'PHash.hammingDistance' in recon and 'PrescriptionFingerprint.contentMatches' in recon and 'markHistoricalDuplicate' in recon
print('duplicatesynca2check: approval isolation and reconciliation wiring PASS (host/static only)')

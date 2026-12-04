#!/usr/bin/env python3
"""Exercise actual rejection and account-scoped trapped-audit purge DAO SQL in SQLite."""
from pathlib import Path
import re, sqlite3
s = (Path(__file__).resolve().parents[1] / 'app/src/main/java/com/medlenx/lab/data/local/Daos.kt').read_text()
def query(name):
    matches = re.findall(r'@Query\("([^"\n]+)"\)\s*(?:suspend\s+)?fun\s+' + name + r'\(', s)
    assert len(matches) == 1, (name, matches)
    return matches[0]
db = sqlite3.connect(':memory:')
db.executescript('''CREATE TABLE prescriptions(id INTEGER PRIMARY KEY, user_id TEXT, company_id TEXT, scan_id TEXT, sync_status TEXT, image_path TEXT, duplicate_approval_pending INTEGER NOT NULL DEFAULT 0);
CREATE TABLE scanned_medicines(prescription_id INTEGER); CREATE TABLE doctor_visits(prescription_id INTEGER);
INSERT INTO prescriptions VALUES
(1,'a','old','x','PENDING','/a',1),(2,'a','','y','PENDING','/b',0),
(3,'b','old','z','FAILED_REJECTED','/c',0),(4,'legacy_user','','','LOCAL_ONLY','/d',0),
(5,'a','old','w','UPLOADED','/e',0),(6,'b','','','LOCAL_ONLY','/f',0),
(7,'legacy_user','','','UPLOADED','/g',0),(8,'b','','','PENDING','/h',0),
(9,'b','','','UPLOADED','/i',0),(10,'a','old','','LOCAL_ONLY','/j',0);
INSERT INTO scanned_medicines SELECT id FROM prescriptions; INSERT INTO doctor_visits SELECT id FROM prescriptions;''')
mark=query('markRejected')
assert db.execute(mark,dict(currentUid='b',id=1,company='old',scanId='x')).rowcount == 0
assert db.execute(mark,dict(currentUid='a',id=1,company='wrong',scanId='x')).rowcount == 0
assert db.execute(mark,dict(currentUid='a',id=1,company='old',scanId='x')).rowcount == 1
assert db.execute('SELECT duplicate_approval_pending FROM prescriptions WHERE id=1').fetchone()[0] == 0
assert db.execute(mark,dict(currentUid='a',id=1,company='old',scanId='x')).rowcount == 0
assert db.execute(query('pendingUploadCount'),dict(currentUid='a')).fetchone()[0] == 1
# Scoped to currentUid ('a') + non-uploaded legacy_user; never touches user 'b' or UPLOADED rows!
assert db.execute(query('observeTrappedCount'),dict(currentUid='a')).fetchone()[0] == 4
confirmed=[r[0] for r in db.execute(query('trappedAudits'),dict(currentUid='a')).fetchall()]
assert confirmed == [1,2,4,10]
# One acknowledged row becomes ineligible; a newly-created row wasn't confirmed.
db.execute("UPDATE prescriptions SET sync_status='UPLOADED' WHERE id=2")
db.execute("INSERT INTO prescriptions VALUES(11,'a','','','LOCAL_ONLY','/k',0)")
actual=[r[0] for r in db.execute(query('trappedAudits'),dict(currentUid='a')).fetchall() if r[0] in confirmed]
assert actual == [1,4,10]
for name in ('deleteMedicinesForAudits','deleteVisitsForAudits'):
    db.execute(query(name).replace(':ids', ','.join('?' for _ in actual)),actual)
q=query('deleteTrappedAudits').replace(':ids', ','.join('?' for _ in actual)).replace(':currentUid', "'a'")
assert db.execute(q,actual).rowcount == len(actual)
# Other account 'b' rows (3,6,8,9) and uploaded rows (2,5,7) and unconfirmed row (11) remain untouched.
assert db.execute('SELECT id FROM prescriptions ORDER BY id').fetchall() == [(2,),(3,),(5,),(6,),(7,),(8,),(9,),(11,)]
root = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/medlenx/lab'
worker = (root / 'data/sync/UploadScanWorker.kt').read_text()
vm = (root / 'ui/screens/settings/SettingsViewModel.kt').read_text()
screen = (root / 'ui/screens/settings/SettingsScreen.kt').read_text()
assert worker.count('.addTag(workTag(uid))') >= 2
assert 'getWorkInfosByTagFlow(UploadScheduling.workTag(currentUid))' in vm
assert 'getWorkInfosForUniqueWorkFlow(UploadScheduling.periodicName(currentUid))' in vm
assert 'WorkInfo.State.FAILED' in vm and 'info.runAttemptCount >= 2' in vm
assert 'vm.syncTrouble' in screen and 'other signed-in accounts on this device' in screen.lower()
print('rejectedcheck: rejection guards, account-scoped purge, confirmation snapshot, child cleanup and status wiring PASS')

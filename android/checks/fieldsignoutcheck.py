#!/usr/bin/env python3
"""Host SQLite check of the account-scoped field sign-out count."""
from pathlib import Path
import re
import sqlite3
root = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/medlenx/lab'
source = (root/'data/local/Daos.kt').read_text()
match = re.search(r'@Query\("""(SELECT\s+\(SELECT COUNT\(\*\) FROM doctor_visits(?:(?!""").)*?)"""\)\s+suspend fun pendingFieldCount', source, re.S)
assert match, 'pendingFieldCount query missing'
sql = match.group(1)
db = sqlite3.connect(':memory:')
for table, cols in {
    'doctor_visits': "user_id TEXT, manager_uid TEXT, sync_status TEXT, company_id TEXT DEFAULT 'c', cloud_id TEXT DEFAULT 'id'",
    'pharmacy_visits': "user_id TEXT, manager_uid TEXT, sync_status TEXT, company TEXT DEFAULT 'c', cloud_id TEXT DEFAULT 'id'",
    'daily_call_reports': "user_id TEXT, manager_uid TEXT, status TEXT, sync_status TEXT, company TEXT DEFAULT 'c', cloud_id TEXT DEFAULT 'id'",
    'mpo_target_allocations': "manager_uid TEXT, sync_status TEXT, company TEXT DEFAULT 'c', id TEXT DEFAULT 'id'",
    'joint_fieldwork': "manager_uid TEXT, sync_status TEXT, company TEXT DEFAULT 'c', cloud_id TEXT DEFAULT 'id'",
    'asm_issues': "manager_uid TEXT, sync_status TEXT, company TEXT DEFAULT 'c', cloud_id TEXT DEFAULT 'id'",
    'team_meetings': "manager_uid TEXT, sync_status TEXT, company TEXT DEFAULT 'c', cloud_id TEXT DEFAULT 'id'",
}.items(): db.execute(f'CREATE TABLE {table} ({cols})')
db.execute("INSERT INTO doctor_visits(user_id, manager_uid, sync_status) VALUES ('a','mgr','PENDING'), ('b','mgr','PENDING'), ('a','mgr','UPLOADED'), ('a','','PENDING'), ('a','','LOCAL_ONLY')")
db.execute("INSERT INTO pharmacy_visits(user_id, manager_uid, sync_status) VALUES ('a','mgr','PENDING'), ('a','','PENDING'), ('a','','LOCAL_ONLY')")
db.execute("INSERT INTO daily_call_reports(user_id, manager_uid, status, sync_status) VALUES ('a','mgr','SUBMITTED','PENDING'), ('b','mgr','REVIEWED','PENDING'), ('b','mgr','SUBMITTED','PENDING'), ('a','','SUBMITTED','PENDING'), ('a','','SUBMITTED','LOCAL_ONLY')")
for table in ('mpo_target_allocations', 'joint_fieldwork', 'asm_issues', 'team_meetings'):
    db.execute(f"INSERT INTO {table}(manager_uid, sync_status) VALUES ('mgr','PENDING'), ('other','PENDING')")
assert db.execute(sql, {'uid':'a'}).fetchone()[0] == 3
assert db.execute(sql, {'uid':'mgr'}).fetchone()[0] == 5
assert db.execute(sql, {'uid':'other'}).fetchone()[0] == 4
assert db.execute(sql, {'uid':'nobody'}).fetchone()[0] == 0
former = re.search(r'@Query\("""((?:(?!""").)*?)"""\)\s*suspend fun formerManagerPendingCount', source, re.S).group(1)
params = {'uid':'a','company':'c','manager':'new'}
assert db.execute(former, params).fetchone()[0] == 3
assert db.execute(former, dict(params, manager='mgr')).fetchone()[0] == 0
assert db.execute(former, dict(params, company='other')).fetchone()[0] == 0
assert db.execute(former, dict(params, uid='b')).fetchone()[0] == 3
vm = (root/'ui/screens/settings/SettingsViewModel.kt').read_text()
assert 'observePendingFieldCount(currentUid)' in vm and 'pendingFieldCount(currentUid)' in vm
assert 'formerManagerPendingCount(currentUid, member.companyId, manager)' in vm
assert 'observePendingMpoRoutes(currentUid)' in vm and 'retryApprovalSync' in vm
print('fieldsignoutcheck: account-scoped pending field count PASS (host SQLite only)')

#!/usr/bin/env python3
"""Exercise supervisor analytics scope in host SQLite; not a Room runtime test."""
from pathlib import Path
import re, sqlite3
root = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/medlenx/lab'
src = (root/'data/local/Daos.kt').read_text()
m = re.search(r'@Query\("""((?:(?!""").)*)"""\)\s*fun observeScopedTeamAudits', src, re.S)
assert m
sql = m.group(1)
db = sqlite3.connect(':memory:')
db.executescript('''
CREATE TABLE prescriptions(id INTEGER PRIMARY KEY,user_id TEXT,company_id TEXT,manager_uid TEXT,creator_uid TEXT,sync_status TEXT,duplicate_of INTEGER,duplicate_approved INTEGER,created_at INTEGER);
CREATE TABLE team_members_cache(uid TEXT,company TEXT,manager_uid TEXT,active INTEGER);
INSERT INTO team_members_cache VALUES ('a','c','mgr',1),('b','c','mgr',1),('x','c','other',1),('gone','c','mgr',0),('a','d','other',1);
INSERT INTO prescriptions VALUES
(1,'mgr','c','mgr','a','UPLOADED',NULL,0,1),
(2,'mgr','c','mgr','b','UPLOADED',NULL,0,2),
(3,'mgr','c','mgr','gone','UPLOADED',NULL,0,3),
(4,'mgr','d','mgr','a','UPLOADED',NULL,0,4),
(5,'other','c','mgr','a','UPLOADED',NULL,0,5),
(6,'mgr','c','other','x','UPLOADED',NULL,0,6),
(7,'mgr','c','mgr','a','PENDING',NULL,0,7),
(8,'mgr','c','mgr','a','UPLOADED',1,0,8),
(9,'mgr','c','mgr','a','UPLOADED',1,1,9);
''')
def ids(mpo): return [r[0] for r in db.execute(sql, {'manager':'mgr','company':'c','mpo':mpo})]
assert ids(None) == [9,8,2,1]
assert ids('a') == [9,8,1]
assert ids('b') == [2]
assert ids('gone') == [] and ids('x') == []
print('scopedteamanalyticscheck: tenant, manager, roster, selection, sync and duplicates PASS (SQLite only)')

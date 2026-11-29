#!/usr/bin/env python3
"""Host SQLite simulation of v18->19->20 and FTS triggers; not Room/KSP validation."""
from pathlib import Path
import re, sqlite3
base = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/medlenx/lab/data/local'
src = (base/'Migrations.kt').read_text()
block = src.split('val MIGRATION_18_19', 1)[1].split('\n    }', 1)[0]
statements = re.findall(r'db.execSQL\("([^"\n]+)"\)', block)
assert len(statements) == 29, len(statements)
c = sqlite3.connect(':memory:')
c.executescript('''
CREATE TABLE officer_profile(user_id TEXT PRIMARY KEY, role TEXT NOT NULL);
INSERT INTO officer_profile VALUES('u1', 'RSM'), ('u2','MR');
CREATE TABLE prescriptions(id INTEGER PRIMARY KEY, user_id TEXT, scan_id TEXT NOT NULL DEFAULT '', duplicate_of INTEGER, duplicate_approved INTEGER NOT NULL DEFAULT 0);
INSERT INTO prescriptions VALUES (1,'u2','original-uuid',NULL,0), (2,'u2','later-uuid',1,1), (3,'u2','third-uuid',999,0), (4,'other','foreign-uuid',1,0);
CREATE TABLE doctor_visits(id INTEGER PRIMARY KEY, user_id TEXT);
INSERT INTO doctor_visits VALUES (1,'u2');
CREATE TABLE medex_products(id TEXT PRIMARY KEY, brand_name TEXT NOT NULL, generic TEXT NOT NULL, company TEXT NOT NULL, type TEXT NOT NULL);
INSERT INTO medex_products VALUES('p1', 'Napa', 'Paracetamol', 'Beximco', 'Tablet');
CREATE VIRTUAL TABLE medex_fts USING FTS4(brand_name TEXT NOT NULL, generic TEXT NOT NULL, company TEXT NOT NULL, type TEXT NOT NULL, tokenize=porter, content=medex_products, prefix=`2,3,4`);
INSERT INTO medex_fts(medex_fts) VALUES('rebuild');
CREATE TRIGGER before_update BEFORE UPDATE ON medex_products BEGIN DELETE FROM medex_fts WHERE docid=OLD.rowid; END;
CREATE TRIGGER before_delete BEFORE DELETE ON medex_products BEGIN DELETE FROM medex_fts WHERE docid=OLD.rowid; END;
CREATE TRIGGER after_update AFTER UPDATE ON medex_products BEGIN INSERT INTO medex_fts(docid,brand_name,generic,company,type) VALUES(NEW.rowid,NEW.brand_name,NEW.generic,NEW.company,NEW.type); END;
CREATE TRIGGER after_insert AFTER INSERT ON medex_products BEGIN INSERT INTO medex_fts(docid,brand_name,generic,company,type) VALUES(NEW.rowid,NEW.brand_name,NEW.generic,NEW.company,NEW.type); END;
''')
for stmt in statements: c.execute(stmt)
assert c.execute('SELECT user_id,role,manager_uid FROM officer_profile ORDER BY user_id').fetchall() == [('u1','AM_ASM',''),('u2','MPO','')]
assert c.execute('SELECT user_id,manager_uid FROM prescriptions WHERE id=1').fetchone() == ('u2','')
assert c.execute('SELECT user_id,sync_status FROM doctor_visits').fetchone() == ('u2','LOCAL_ONLY')
assert c.execute("SELECT count(*) FROM medex_fts WHERE medex_fts MATCH '\"nap*\"'").fetchone()[0] == 1
c.execute("UPDATE medex_products SET brand_name='Ace' WHERE id='p1'")
assert c.execute("SELECT count(*) FROM medex_fts WHERE medex_fts MATCH '\"ace*\"'").fetchone()[0] == 1
assert c.execute("SELECT count(*) FROM medex_fts WHERE medex_fts MATCH '\"nap*\"'").fetchone()[0] == 0
block20 = src.split('val MIGRATION_19_20', 1)[1].split('\n    }', 1)[0]
statements20 = re.findall(r'db.execSQL\("([^"\n]+)"\)', block20)
assert len(statements20) == 6, len(statements20)
for stmt in statements20: c.execute(stmt)
assert c.execute('SELECT id,duplicate_of,duplicate_of_scan_id,duplicate_approved,duplicate_approval_pending,content_fingerprint,is_duplicate FROM prescriptions ORDER BY id').fetchall() == [
    (1,None,None,0,0,'',0), (2,1,'original-uuid',1,0,'',1), (3,999,None,0,0,'',1), (4,1,None,0,0,'',1)]
assert c.execute("SELECT count(*) FROM medex_fts WHERE medex_fts MATCH '\"ace*\"'").fetchone()[0] == 1
c.execute("UPDATE medex_products SET brand_name='Napa' WHERE id='p1'")
assert c.execute("SELECT count(*) FROM medex_fts WHERE medex_fts MATCH '\"nap*\"'").fetchone()[0] == 1
for table in ('pharmacy_visits','daily_call_reports','mpo_target_allocations','joint_fieldwork','asm_issues','team_meetings','team_members_cache'):
    assert c.execute("SELECT count(*) FROM sqlite_master WHERE type='table' AND name=?", (table,)).fetchone()[0] == 1
assert 'Migrations.MIGRATION_18_19' in (base/'MedLenXDatabase.kt').read_text()
assert 'Migrations.MIGRATION_19_20' in (base/'MedLenXDatabase.kt').read_text()
print('fieldmigrationcheck: v18->19->20 preservation and FTS trigger simulation PASS (host SQLite only)')

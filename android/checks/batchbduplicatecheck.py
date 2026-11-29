#!/usr/bin/env python3
"""Host SQLite checks of duplicate exclusion in aggregate charts and export."""
from pathlib import Path
import re, sqlite3
root = Path(__file__).resolve().parents[1]/'app/src/main/java/com/medlenx/lab'
src = (root/'data/local/Daos.kt').read_text()
def query(name):
    m = re.search(r'@Query\(\s*"""((?:(?!""").)*?)"""\s*\)\s*(?:suspend\s+)?fun\s+'+name+r'\(', src, re.S)
    assert m, name
    return m.group(1)
c = sqlite3.connect(':memory:')
c.executescript('''
CREATE TABLE prescriptions(id INTEGER PRIMARY KEY,user_id TEXT,creator_uid TEXT,created_at INTEGER,is_duplicate INTEGER,duplicate_approved INTEGER,
 doctor_id INTEGER,doctor_name TEXT,doctor_specialty TEXT,district TEXT,territory TEXT,mr_id TEXT,prescription_source TEXT);
CREATE TABLE doctors(id INTEGER PRIMARY KEY);
CREATE TABLE manufacturer_aliases(alias_string TEXT COLLATE NOCASE PRIMARY KEY, canonical_company_id TEXT);
INSERT INTO manufacturer_aliases VALUES ('Acme','ACME Laboratories Ltd.'), ('Acme Lab','ACME Laboratories Ltd.');
CREATE TABLE scanned_medicines(id INTEGER PRIMARY KEY,prescription_id INTEGER,brand_name TEXT,generic TEXT,company_name TEXT,line_number INTEGER);
INSERT INTO prescriptions VALUES (1,'a','a',100,0,0,1,'Dr A','Pediatrics','','','',''),
 (2,'a','a',101,1,0,1,'Dr A','','','','',''),(3,'a','a',102,1,1,1,'Dr A','Pediatrics','','','',''),
 (4,'b','b',103,0,0,1,'Dr B','','','','','');
INSERT INTO scanned_medicines VALUES(1,1,'Napa','Paracetamol','Acme',1),(2,2,'Napa','Paracetamol','Acme',1),
 (3,3,'Napa','Paracetamol','Acme Lab',1),(4,4,'Napa','Paracetamol','Acme',1);
''')
args=dict(currentUid='a',since=0,limit=8,district=None,territory=None,specialty=None,mrId=None,source=None)
assert c.execute(query('mostPrescribedRows'),args).fetchone()[-1] == 2
assert c.execute(query('companyShareRows'),args).fetchone() == ('ACME Laboratories Ltd.', 2)
assert len(c.execute(query('scanExportRows'), args).fetchall()) == 2
c.execute('UPDATE prescriptions SET duplicate_approved=1 WHERE id=2')
assert c.execute(query('mostPrescribedRows'),args).fetchone()[-1] == 3
assert c.execute(query('companyShareRows'),args).fetchone()[-1] == 3
assert len(c.execute(query('scanExportRows'), args).fetchall()) == 3
asm = (root/'ui/screens/asm/AsmAnalyticsScreen.kt').read_text()
assert 'auditEvents.filter { !it.prescription.isDuplicate || it.prescription.duplicateApproved }' in asm
assert 'auditEvents.take(20)' in asm and 'DoctorGrouping.key' in asm
print('batchbduplicatecheck: aggregate exclusion and supervisor filtering PASS (host/static only)')

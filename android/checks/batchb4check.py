#!/usr/bin/env python3
"""Host SQL regression for alias/duplicate/window parity; not an Android test."""
from pathlib import Path
import json, re, sqlite3
app = Path(__file__).resolve().parents[1] / 'app/src/main'
root = app/'java/com/medlenx/lab'
src = (root/'data/local/Daos.kt').read_text()
def query(name):
    return re.search(r'@Query\(\s*"""((?:(?!""").)*?)"""\s*\)\s*(?:suspend\s+)?fun\s+'+name+r'\(', src, re.S).group(1)
db = sqlite3.connect(':memory:')
db.executescript('''CREATE TABLE manufacturer_aliases(alias_string TEXT COLLATE NOCASE PRIMARY KEY, canonical_company_id TEXT);
CREATE TABLE doctors(id INTEGER PRIMARY KEY);
CREATE TABLE prescriptions(id INTEGER PRIMARY KEY,user_id TEXT,creator_uid TEXT,created_at INTEGER,is_duplicate INTEGER,duplicate_approved INTEGER,doctor_id INTEGER,doctor_name TEXT,doctor_specialty TEXT,district TEXT,territory TEXT,mr_id TEXT,prescription_source TEXT);
CREATE TABLE scanned_medicines(id INTEGER PRIMARY KEY,prescription_id INTEGER,brand_name TEXT,generic TEXT,company_name TEXT);''')
for item in json.loads((app/'assets/manufacturer_aliases.json').read_text()):
    for alias in item['aliases'] + [item['canonical']]:
        db.execute('INSERT OR REPLACE INTO manufacturer_aliases VALUES(?,?)', (alias, item['canonical']))
db.executemany('INSERT INTO prescriptions VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)', [
 (1,'a','a',100,0,0,1,'Dr A','Pediatrics','','','',''), (2,'a','a',101,0,0,2,'dr a','','','','',''),
 (3,'a','a',102,1,0,2,'Dr A','','','','',''), (4,'a','a',103,1,1,2,'Dr A','','','','',''),
 (5,'a','a',99,0,0,3,'Dr B','','','','',''), (6,'b','b',104,0,0,4,'Dr C','','','','','')])
db.executemany('INSERT INTO scanned_medicines VALUES(?,?,?,?,?)', [(1,1,'Brand','g','ACME Lab'),(2,2,'Brand','g','ACME'),(3,3,'Brand','g','ACME'),(4,4,'Brand','g','Square'),(5,5,'Brand','g','Square'),(6,6,'Brand','g','ACME')])
args=dict(currentUid='a',since=100,limit=8,district=None,territory=None,specialty=None,mrId=None,source=None)
shares = db.execute(query('companyShareRows'),args).fetchall()
bars = db.execute(query('mostPrescribedRows'),args).fetchall()
assert sorted(shares) == [('ACME Laboratories Ltd.',2), ('Square Pharmaceuticals PLC',1)], shares
assert bars[0][-1] == 3 and sum(r[1] for r in shares) == 3
leader_events = db.execute(query('doctorLeaderEvents'), dict(args, searchQuery='', specialtyFilter='Pediatrics')).fetchall()
assert [r[0] for r in leader_events] == [4,2,1]
vm=(root/'ui/screens/analytics/AnalyticsViewModel.kt').read_text()
assert 'DoctorGrouping.group' in vm and 'DoctorGrouping.matches' in vm and 'group.doctorIds' in vm
assert 'all.drop(offset).take(pageSize)' in vm and 'observeGroupedDoctorAudit' in vm
asm=(root/'ui/screens/asm/AsmAnalyticsScreen.kt').read_text()
assert 'CompanyAliases.canonical' in asm and 'events.filter { !it.prescription.isDuplicate' not in asm
assert 'auditEvents.filter { !it.prescription.isDuplicate || it.prescription.duplicateApproved }' in asm
chart=(root/'ui/screens/analytics/AnalyticsCharts.kt').read_text()
assert '.fillMaxWidth(datum.value / maxValue)' in chart and '.weight(1f)' in chart
print('batchb4check: scoped grouped snapshots, alias SQL, duplicate cutoff and bar wiring PASS (host/static only)')

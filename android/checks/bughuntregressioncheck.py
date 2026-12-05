#!/usr/bin/env python3
"""Host SQLite & static regression checks for full-codebase root-cause bug fixes."""
from pathlib import Path
import json, re, sqlite3

root = Path(__file__).resolve().parents[1]
base = root / 'app/src/main/java/com/medlenx/lab'

def read(rel: str) -> str:
    return (base / rel).read_text(encoding='utf-8')

# 1. AssetCatalogue: full-count check + single Room transaction
catalogue = read('data/local/AssetCatalogue.kt')
graph = read('data/config/AppGraph.kt')
medex_json = json.loads((root / 'app/src/main/assets/data/medex_full.json').read_text(encoding='utf-8'))
assert len(medex_json) == 25_105
assert 'EXPECTED_CATALOGUE_COUNT = 25_105' in catalogue
assert 'existing >= EXPECTED_CATALOGUE_COUNT && !force' in catalogue
assert 'existing > 0 && !force' not in catalogue
assert 'runInTransaction {' in catalogue
assert 'db.withTransaction { block() }' in graph

# 2. ScanCloudFields & UploadScanWorker: Firestore rule bounds & non-finite confidence sanitization
cloud = read('data/sync/ScanCloudFields.kt')
upload = read('data/sync/UploadScanWorker.kt')
for needle in ('boundedText(', 'boundedRawDate(', 'rx.imageHash.orEmpty().take(128)',
               'rx.contentFingerprint.take(128)', 'med.confidenceScore.takeIf { it.isFinite() } ?: 0.0',
               'meds.take(100)', 'medicines.take(100)'):
    assert needle in cloud, needle
for needle in ('ScanCloudFields.boundedText(rx.doctorName, 200)',
               'ScanCloudFields.boundedText(rx.doctorSpecialty, 200)',
               'ScanCloudFields.boundedText(rx.territory, 200)',
               'ScanCloudFields.boundedRawDate(rx.prescriptionDate)',
               'encoded.length <= 32_000',
               '.take(100)'):
    assert needle in upload, needle

# 3. FieldSyncWorker: DCR create vs update affectedKeys() & REVIEWED server reconciliation
field_worker = read('data/sync/FieldSyncWorker.kt')
assert 'existing.getString("status") == "REVIEWED"' in field_worker
assert 'if (existing != null && existing.exists())' in field_worker

# 4. CameraViewfinder: recycle leaked bitmaps on disposal or rotation exception
camera = read('ui/screens/scan/CameraViewfinder.kt')
assert 'prepared?.recycle()' in camera
assert 'bitmap.recycle()' in camera and 'catch (t: Throwable)' in camera

# 5. AsmAnalyticsScreen: Identified Medicines KPI tile matches identifiedItems
asm_analytics = read('ui/screens/asm/AsmAnalyticsScreen.kt')
assert 'MetricTile("Identified Medicines", identifiedItems.count().toString()' in asm_analytics
assert 'MetricTile("Identified Medicines", items.count().toString()' not in asm_analytics
assert 'if (ownCompany.isNotBlank() && identifiedItems.isNotEmpty())' in asm_analytics

# 6. Daos.kt: scannedSince & stewardshipRows exclude unapproved duplicates
dao_src = read('data/local/Daos.kt')
def sql(name: str) -> str:
    m = re.search(r'@Query\(\s*(?:"""((?:(?!""").)*?)"""|"([^"\n]+)")\s*\)\s*(?:suspend\s+)?fun\s+' + name + r'\(', dao_src, re.S)
    assert m, f'missing query {name}'
    return m.group(1) or m.group(2)

db = sqlite3.connect(':memory:')
db.executescript('''
CREATE TABLE doctors(id INTEGER PRIMARY KEY);
CREATE TABLE prescriptions(
    id INTEGER PRIMARY KEY, user_id TEXT, creator_uid TEXT, doctor_id INTEGER,
    doctor_name TEXT, doctor_specialty TEXT, district TEXT, territory TEXT,
    created_at INTEGER, is_duplicate INTEGER NOT NULL DEFAULT 0, duplicate_approved INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE scanned_medicines(id INTEGER PRIMARY KEY, prescription_id INTEGER, generic TEXT, brand_name TEXT);
INSERT INTO prescriptions VALUES
    (1, 'u1', 'u1', 1, 'Dr A', 'Medicine', 'Dhaka', 'Dhanmondi', 1000, 0, 0),
    (2, 'u1', 'u1', 1, 'Dr A', 'Medicine', 'Dhaka', 'Dhanmondi', 1001, 1, 0),
    (3, 'u1', 'u1', 1, 'Dr A', 'Medicine', 'Dhaka', 'Dhanmondi', 1002, 1, 1),
    (4, 'u2', 'u2', 1, 'Dr B', 'Medicine', 'Dhaka', 'Dhanmondi', 1003, 0, 0);
INSERT INTO scanned_medicines VALUES
    (1, 1, 'Sofosbuvir', 'Soforal'),
    (2, 2, 'Sofosbuvir', 'Soforal'),
    (3, 3, 'Azithromycin', 'Zimax'),
    (4, 4, 'Azithromycin', 'Zimax');
''')

scanned = db.execute(sql('scannedSince'), {'currentUid': 'u1', 'since': 0}).fetchall()
assert len(scanned) == 2, scanned  # rx 1 (non-dup) + rx 3 (approved dup), excluding rx 2 (unapproved dup) & rx 4 (u2)

steward = db.execute(sql('stewardshipRows'), {'currentUid': 'u1', 'since': 0}).fetchall()
assert [r[0] for r in steward] == [1, 3], steward

# 7. AnalyticsViewModel & TeamViewModel: resolveOwnCompany + SQLite LIKE wildcard stripping
analytics_vm = read('ui/screens/analytics/AnalyticsViewModel.kt')
team_vm = read('ui/screens/team/TeamViewModel.kt')
assert analytics_vm.count('MedicineMatcher.resolveOwnCompany(') >= 3
assert '.replace("%", "")' in team_vm and '.replace("_", "")' in team_vm
assert 'resolveOwnCompany(' in team_vm

# 8. HubViewModel: searchJob cancellation against stale out-of-order results
hub_vm = read('ui/screens/hub/HubViewModel.kt')
assert 'private var searchJob: kotlinx.coroutines.Job? = null' in hub_vm
assert hub_vm.count('searchJob?.cancel()') >= 2

# 9. LocationRepository: reject (0.0, 0.0) Null Island & non-finite coordinates
loc_repo = read('data/repo/LocationRepository.kt')
assert 'isValidCoordinate(' in loc_repo
assert '1e-6' in loc_repo and 'lat.isFinite()' in loc_repo

# 10. CSV formula injection sanitization across all 3 CSV exporters
pycsv = read('data/repo/PyCsv.kt')
export_docs = read('data/export/ExportDocuments.kt')
rx_audit = read('data/repo/RxAudit.kt')
export_mgr = read('data/export/AnalyticsExportManager.kt')
assert 'fun sanitizeFormula(' in pycsv
assert 'PyCsv.sanitizeFormula(' in export_docs
assert 'PyCsv.sanitizeFormula(' in rx_audit
assert 'PyCsv::sanitizeFormula' in export_mgr

print('bughuntregressioncheck: catalogue, cloud bounds, DCR sync, camera bitmap, duplicate SQL, own-company, GPS & CSV guards PASS')

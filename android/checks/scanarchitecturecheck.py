#!/usr/bin/env python3
"""Static and SQLite guards for strict scan schema, ID persistence and CameraX wiring."""
from pathlib import Path
import json, re, sqlite3
root = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/medlenx/lab'
read = lambda x: (root/x).read_text()
client = read('data/remote/MedLenXVlClient.kt')
monitor = read('data/remote/OpenRouterKeyMonitor.kt')
engine_ui = read('ui/screens/settings/VisionEngineCard.kt')
graph = read('data/config/AppGraph.kt')
build = (Path(__file__).resolve().parents[1] / 'app/build.gradle.kts').read_text()
assert 'val openRouterKeys = (1..3)' in build
assert 'BuildConfig.OPENROUTER_API_KEY_3' in graph and 'BuildConfig.OPENROUTER_API_KEY_4' not in graph
assert '(0 until 3)' in monitor and 'it !in 0..3' in monitor and 'slot !in 0..3' in monitor
for text in ('Vision Engine', 'Smart Routing', 'Primary Engine', 'Secondary Engine', 'Reserve Engine',
             'Automatic Failover', 'Sync Status', 'LinearProgressIndicator'):
    assert text in engine_ui, text
for forbidden in ('"AI Key Pool', '"Slot ', '"API Key'):
    assert forbidden not in engine_ui and forbidden not in read('ui/screens/settings/SettingsScreen.kt'), forbidden
for needle in ('openrouter/free', 'nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free',
               'https://openrouter.ai/api/v1/chat/completions', 'ImagePrep.bitmapUploadJpeg(bitmap)',
               'patient_info', 'prescription_date', 'data:image/jpeg;base64,$fullImage',
               'GeminiScanParser.parse(json, text)', 'Base64.NO_WRAP', 'delay(1000)',
               'put("temperature", 0.1)', 'put("max_tokens", 4096)', 'MedLenXVlErrors.providerMessage'):
    assert needle in client, needle
assert 'BuildConfig.MEDLENX_VL_API_KEY' in client and 'response_format' not in client
assert client.count('put("type", "image_url")') == 1
assert 'JsonObject(payload + ("model" to JsonPrimitive(model)))' in client
parser = read('data/remote/GeminiScanParser.kt')
assert 'expectedLines' not in parser and 'score in 0.0..1.0' in parser
assert 'parseToJsonElement(clean(text))' in parser
prep = read('data/remote/ImagePrep.kt')
assert 'private const val MAX_EDGE = 1280' in prep and 'private const val JPEG_QUALITY = 78' in prep
assert 'if (upload !== source) upload.recycle()' in prep and 'cropUploadJpeg' not in prep
vm = read('ui/screens/scan/ScanViewModel.kt')
assert 'DocumentLocator' not in vm and 'lines-v1:' not in vm
assert 'queueForLater(currentUid, file.absolutePath, "")' in vm
assert 'LineSelector(' not in read('ui/screens/scan/ScanScreen.kt')
migrations = read('data/local/Migrations.kt')
stmt = re.search(r'val MIGRATION_13_14.*?db.execSQL\("([^\"]+)"\)', migrations, re.S).group(1)
db = sqlite3.connect(':memory:')
db.execute('CREATE TABLE scanned_medicines(id INTEGER PRIMARY KEY, brand_name TEXT)')
db.execute("INSERT INTO scanned_medicines VALUES(1,'Original OCR')")
db.execute(stmt)
assert db.execute('SELECT brand_name, medex_product_id FROM scanned_medicines').fetchone() == ('Original OCR', None)
db.execute("INSERT INTO scanned_medicines(brand_name, medex_product_id) VALUES('Edited','medex-42')")
assert db.execute('SELECT medex_product_id FROM scanned_medicines WHERE id=2').fetchone()[0] == 'medex-42'
assert 'version = 20' in read('data/local/MedLenXDatabase.kt') and 'Migrations.MIGRATION_13_14' in read('data/local/MedLenXDatabase.kt')
assert 'medexProductId = pick?.id' in read('data/repo/MedicineEnricher.kt')
assert 'checkNotNull(index.productById(preferredId))' in read('data/repo/MedicineEnricher.kt')
vm = read('ui/screens/scan/ScanViewModel.kt')
assert 'preferredIds = cards.map { it.medexProductId }' in vm
assert vm.count('medexProductId = product.id.takeIf') >= 2
assert 'medexProductId = null' in vm and 'medexProductId = audit?.medexProductId' in read('data/repo/ScanRepository.kt')
camera = read('ui/screens/scan/CameraViewfinder.kt')
for needle in ('PreviewView(', 'AndroidView(', 'ImageCapture.Builder()', 'bindToLifecycle(', 'capture.takePicture(executor',
               'BitmapFactory.decodeByteArray(bytes, 0, bytes.size)', 'finally { image.close() }',
               'provider?.unbind(preview, capture)', 'executor.shutdown()', 'framing guide only'):
    assert needle in camera, needle
screen = read('ui/screens/scan/ScanScreen.kt')
assert 'CameraViewfinder(' in screen and 'ActivityResultContracts.TakePicture()' not in screen
assert 'ActivityResultContracts.PickVisualMedia()' in screen and 'vm.onCameraCaptured(bitmap, uid)' in screen
assert 'FirebaseAuth.getInstance().currentUser?.uid != expectedUid' in vm
assert 'scanRepository.scan(bitmap)' in vm
assert 'parkForReplay(file, outcome.message)' in vm and 'error = outcome.message' in vm

stmt15 = re.search(r'val MIGRATION_14_15.*?db.execSQL\("([^\"]+)"\)', migrations, re.S).group(1)
db.execute('CREATE TABLE prescriptions(id INTEGER PRIMARY KEY, doctor_name TEXT)')
db.execute("INSERT INTO prescriptions VALUES(1, 'Original doctor')")
db.execute(stmt15)
assert db.execute('SELECT doctor_name, prescription_date FROM prescriptions').fetchone() == ('Original doctor', None)
assert 'Migrations.MIGRATION_14_15' in read('data/local/MedLenXDatabase.kt')
assert 'prescriptionDate = doctor.prescriptionDate' in vm
assert 'return false // keep queue row' in vm and 'lines-v1:' not in vm

print('scanarchitecturecheck: schema, migration, IDs and CameraX wiring PASS (static/SQLite only)')

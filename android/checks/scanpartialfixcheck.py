#!/usr/bin/env python3
"""Host structural checks only; not a device, Kotlin or Firestore test."""
from pathlib import Path
p = Path(__file__).resolve().parents[1]/'app/src/main/java/com/medlenx/lab'
def read(name): return (p/name).read_text()
name = read('data/repo/MedicineNameSanitizer.kt')
parser = read('data/remote/GeminiScanParser.kt')
enrich = read('data/repo/MedicineEnricher.kt')
vm = read('ui/screens/scan/ScanViewModel.kt')
assert all(x in name for x in ('fab', 'tab', 'syp', 'cap', 'inj', 'sachet', 'RegexOption.IGNORE_CASE'))
assert 'MedicineNameSanitizer.cleanBrand(brand.content)' in parser and 'rawText = brand.content' in parser
assert 'index.match(cleanBrand' in enrich and 'MedicineNameSanitizer.cleanBrand(m.brandName)' in enrich
assert 'PHash.compute(it)' in vm and 'check(hash.isNotBlank())' in vm and 'assignedTerritory()' in vm
assert 'deviceState.memberSession.collect {' in vm and 'Discard a verdict computed for an earlier membership' in vm
print('scanpartialfixcheck: OCR, oriented-hash and membership-location wiring PASS (static only)')

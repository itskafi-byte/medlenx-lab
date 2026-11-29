#!/usr/bin/env python3
"""Structural checks for an unintegrated duplicate-matcher prototype."""
from pathlib import Path
root = Path(__file__).resolve().parents[1]
p = root/'app/src/main/java/com/medlenx/lab/data/repo/PrescriptionFingerprint.kt'
s = p.read_text()
for text in ('MedicineNameSanitizer.cleanBrand', 'MessageDigest.getInstance("SHA-256")', 'fun contentMatches', 'fun overlap', 'fun reconcile', 'creatorUid != b.creatorUid', '>= 0.70'):
    assert text in s, text
db = (root/'app/src/main/java/com/medlenx/lab/data/local/MedLenXDatabase.kt').read_text()
assert 'version = 20' in db and 'MIGRATION_19_20' in db
print('fingerprintprototypecheck: unintegrated matcher structure PASS (not compiled or runtime tested)')

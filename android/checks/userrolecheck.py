#!/usr/bin/env python3
"""Static guard for the role vocabulary; does not prove authorization or compile Kotlin."""
from pathlib import Path
base = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/medlenx/lab'
source = (base / 'data/model/UserRole.kt').read_text()
for text in ('MPO("MPO", "MPO (Medical Promotion Officer)", "MPO")',
             'AM_ASM("AM_ASM", "AM / ASM (Area Manager / Area Sales Manager)", "AM / ASM")',
             'fun fromCode(raw: String?)', '"MEDICAL REPRESENTATIVE"', '"AREA MANAGER"',
             '"RSM"', 'else -> MPO', 'never use this default to grant access'):
    assert text in source, text
print('userrolecheck: local role vocabulary PASS (static only; no authorization claim)')
policy = (base / 'data/model/TrustedMemberSession.kt').read_text()
assert 'if (active != true) return null' in policy
assert 'null -> UserRole.MPO' not in policy and 'else -> null' in policy
assert 'UserRole.fromCode(' not in policy
print('userrolecheck: separate fail-closed server-role vocabulary PASS (static only; not emulator tested)')

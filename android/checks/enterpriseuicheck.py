#!/usr/bin/env python3
"""Host checks for enterprise UI wiring and catalogue count; no Android runtime test."""
from pathlib import Path
import re, sqlite3
root = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/medlenx/lab'
def read(path): return (root/path).read_text()
dao = read('data/local/Daos.kt')
query = re.search(r'@Query\("([^"]+)"\)\s*fun observeGenericCount', dao).group(1)
db = sqlite3.connect(':memory:'); db.execute('CREATE TABLE medex_products(generic TEXT)')
db.executemany('INSERT INTO medex_products VALUES (?)', [('Paracetamol',), ('Paracetamol',), ('Aspirin',), (None,)])
assert db.execute(query).fetchone()[0] == 2
hub = read('ui/screens/hub/HubScreen.kt')
assert 'tabs.chunked(3)' in hub and 'HubTab.Dgda ->' in hub and 'vm.genericCount.collectAsState' in hub
assert 'BROWSE_FILTERS.chunked(2)' in hub and 'Informational only — not legal advice' in hub
assert 'Ranked by brand count in the bundled MedEx catalogue (offline index).' in hub
assert 'Pharmaceutical Field Intelligence' in read('ui/auth/AuthGate.kt')
settings = read('ui/screens/settings/SettingsScreen.kt')
assert 'Admin-Verified Workspace' in settings and 'verified.role.label' in settings and 'team.count() == 1' in settings
field = read('ui/screens/field/FieldWorkScreen.kt')
assert 'EnterpriseSegments' in field and 'EnterpriseProgress' in field and 'No Pharmacy Visits Yet' in field
assert 'EnterpriseEmpty' in read('ui/screens/field/DcrSubmissionCard.kt')
detail = read('ui/screens/asm/MpoDetailScreen.kt')
assert 'Back to Team' in detail and 'EnterpriseSegments' in detail and detail.count('EnterpriseEmpty(') == 4
assert 'onBack = { navController.popBackStack() }' in read('ui/shell/MedLenXShell.kt')
print('enterpriseuicheck: catalogue SQL and UI wiring PASS (host/static only)')

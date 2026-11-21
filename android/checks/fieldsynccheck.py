#!/usr/bin/env python3
"""Structural checks only; these do not execute WorkManager, Room or Firestore."""
from pathlib import Path
root = Path(__file__).resolve().parents[1]
base = root / 'app/src/main/java/com/medlenx/lab'
worker = (base / 'data/sync/FieldSyncWorker.kt').read_text()
roster = (base / 'data/sync/TeamRosterSync.kt').read_text()
gate = (base / 'ui/auth/AuthGate.kt').read_text()
graph = (base / 'data/config/AppGraph.kt').read_text()
for token in ('TrustedMembership.refreshSession', 'auth.currentUser?.uid != uid', 'Source.SERVER',
              'FirebaseFirestoreException.Code.PERMISSION_DENIED', 'FAILED_REJECTED', 'Result.retry()',
              'db.withTransaction', 'TeamRosterSync.refresh', 'FieldPath.documentId()',
              'NetworkType.CONNECTED', 'ExistingPeriodicWorkPolicy.KEEP', '15, TimeUnit.MINUTES',
              'cancelAllWorkByTag', 'dao.reportById(r.id) == r'):
    assert token in worker, token
for collection in ('doctor_calls', 'pharmacy_visits', 'dcr_reports', 'mpo_targets',
                   'joint_fieldwork', 'asm_issues', 'team_meetings', 'team_scans'):
    assert '"' + collection + '"' in worker, collection
assert 'update = true' in worker and '"asmFeedback" to r.asmFeedback' in worker
assert 'whereEqualTo("managerUid", uid)' in roster and 'whereEqualTo("active", true)' in roster
assert 'fieldSyncScheduler' in graph and 'scheduler.schedulePeriodic' in gate and 'scheduler.enqueueNow' in gate
assert 'fieldSyncScheduler.cancel' in gate
print('fieldsynccheck: structural guards PASS (not a runtime or security proof)')

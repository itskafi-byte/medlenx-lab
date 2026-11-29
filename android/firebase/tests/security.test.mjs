// Synthetic emulator fixtures ONLY. Never point these tests at a live project.
import { readFileSync } from 'node:fs';
import { after, before, beforeEach, test } from 'node:test';
import { initializeTestEnvironment, assertFails, assertSucceeds } from '@firebase/rules-unit-testing';
import { collection, doc, getDoc, getDocs, query, serverTimestamp, setDoc, updateDoc, where } from 'firebase/firestore';

let env;
const company = 'company-a';
const uuid = '12345678-1234-4123-8123-123456789abc';
const person = (name, role, managerUid = null, active = true) => ({ active, displayName: name, role, managerUid });
const scan = (owner, manager) => ({ scanId: uuid, doctorName: 'Synthetic', doctorSpecialty: 'General', territory: 'Test',
  medicines: [], scannedBy: 'Alice', createdByUid: owner, creatorRole: 'MPO', managerUid: manager,
  creatorName: 'Alice', creatorTerritory: 'Test', timestamp: serverTimestamp() });
const member = (db, uid, c = company) => doc(db, `companies/${c}/members/${uid}`);
const ref = (db, kind, id, c = company) => doc(db, `companies/${c}/${kind}/${id}`);

before(async () => {
  env = await initializeTestEnvironment({ projectId: 'demo-medlenx',
    firestore: { rules: readFileSync(new URL('../firestore.rules', import.meta.url), 'utf8') } });
});
after(async () => { await env?.cleanup(); });
beforeEach(async () => {
  await env.clearFirestore();
  await env.withSecurityRulesDisabled(async ctx => {
    const db = ctx.firestore();
    for (const [uid, c, data] of [
      ['manager', company, person('Manager', 'AM_ASM')],
      ['othermanager', company, person('Other Manager', 'AM_ASM')],
      ['alice', company, person('Alice', 'MPO', 'manager')],
      ['bob', company, person('Bob', 'MPO', 'othermanager')],
      ['norole', company, { active: true, displayName: 'No Role', managerUid: 'manager' }],
      ['inactive', company, person('Inactive', 'MPO', 'manager', false)],
      ['outsider', 'company-b', person('Outside', 'MPO', 'othermanager')],
    ]) {
      await setDoc(doc(db, `users/${uid}`), { companyId: c });
      await setDoc(member(db, uid, c), data);
    }
    await setDoc(ref(db, 'team_scans', 'legacy'), { createdByUid: 'alice', doctorName: 'Synthetic' });
    await setDoc(ref(db, 'team_scans', 'assigned'), { createdByUid: 'alice', managerUid: 'manager' });
    await setDoc(ref(db, 'team_scans', 'other'), { createdByUid: 'bob', managerUid: 'othermanager' });
    for (const kind of ['dcr_reports', 'doctor_calls', 'pharmacy_visits']) {
      await setDoc(ref(db, kind, 'mine'), { mpoUid: 'alice', managerUid: 'manager', status: 'SUBMITTED', asmFeedback: '', reviewedAt: null });
      await setDoc(ref(db, kind, 'other'), { mpoUid: 'bob', managerUid: 'othermanager', status: 'SUBMITTED', asmFeedback: '', reviewedAt: null });
    }
  });
});

test('only an active MPO can create an attributed scan', async () => {
  const alice = env.authenticatedContext('alice').firestore();
  await assertFails(setDoc(ref(alice, 'team_scans', uuid), scan('alice', 'othermanager')));
  await assertFails(setDoc(ref(alice, 'team_scans', uuid), scan('bob', 'manager')));
  await assertSucceeds(setDoc(ref(alice, 'team_scans', uuid), scan('alice', 'manager')));
  const manager = env.authenticatedContext('manager').firestore();
  await assertFails(setDoc(ref(manager, 'team_scans', uuid), scan('manager', 'manager')));
});

test('scan geo fields are optional, bounded, and immutable', async () => {
  const alice = env.authenticatedContext('alice').firestore();
  const target = ref(alice, 'team_scans', uuid);
  const base = scan('alice', 'manager');
  await assertFails(setDoc(target, { ...base, lat: 91, lng: 90 }));
  await assertFails(setDoc(target, { ...base, lat: 23.7 }));
  await assertFails(setDoc(target, { ...base, lat: '23', lng: 90 }));
  await assertFails(setDoc(target, { ...base, territoryVerdict: 'FAKE' }));
  await assertFails(setDoc(target, { ...base, geoDistrict: 'x'.repeat(201) }));
  await assertSucceeds(setDoc(target, { ...base, lat: 23.7, lng: 90.4, geoDistrict: 'Dhaka', upazila: 'Test', territoryVerdict: 'OFF_TERRITORY' }));
  await assertFails(updateDoc(target, { lat: 24.0 }));
});

test('legacy scans belong only to the original creator', async () => {
  const alice = env.authenticatedContext('alice').firestore();
  const manager = env.authenticatedContext('manager').firestore();
  const bob = env.authenticatedContext('bob').firestore();
  await assertSucceeds(getDoc(ref(alice, 'team_scans', 'legacy')));
  await assertFails(getDoc(ref(manager, 'team_scans', 'legacy')));
  await assertFails(getDoc(ref(bob, 'team_scans', 'legacy')));
});

test('manager reads only assigned members and attributed records', async () => {
  const manager = env.authenticatedContext('manager').firestore();
  await assertSucceeds(getDoc(member(manager, 'alice')));
  await assertFails(getDoc(member(manager, 'bob')));
  await assertSucceeds(getDocs(query(collection(manager, `companies/${company}/members`), where('managerUid', '==', 'manager'), where('active', '==', true))));
  for (const kind of ['team_scans', 'dcr_reports', 'doctor_calls', 'pharmacy_visits']) {
    const mine = kind === 'team_scans' ? 'assigned' : 'mine';
    await assertSucceeds(getDoc(ref(manager, kind, mine)));
    await assertFails(getDoc(ref(manager, kind, 'other')));
    await assertSucceeds(getDocs(query(collection(manager, `companies/${company}/${kind}`), where('managerUid', '==', 'manager'))));
    await assertFails(getDoc(ref(manager, kind, mine, 'company-b')));
  }
});

test('manager targets and DCR review are strictly scoped', async () => {
  const manager = env.authenticatedContext('manager').firestore();
  const target = { mpoUid: 'alice', managerUid: 'manager', month: '2026-09', dailyRxTarget: 10 };
  await assertSucceeds(setDoc(ref(manager, 'mpo_targets', 'alice_2026-09'), target));
  await assertSucceeds(updateDoc(ref(manager, 'mpo_targets', 'alice_2026-09'), { dailyRxTarget: 11 }));
  await assertFails(setDoc(ref(manager, 'mpo_targets', 'bob_2026-09'), { ...target, mpoUid: 'bob' }));
  await assertFails(updateDoc(ref(manager, 'dcr_reports', 'mine'), { marketFeedback: 'forged' }));
  await assertSucceeds(updateDoc(ref(manager, 'dcr_reports', 'mine'), { status: 'REVIEWED', asmFeedback: 'Synthetic', reviewedAt: serverTimestamp() }));
  await assertFails(updateDoc(ref(manager, 'dcr_reports', 'other'), { status: 'REVIEWED', asmFeedback: 'x', reviewedAt: serverTimestamp() }));
});

test('missing role and inactive membership fail closed', async () => {
  for (const uid of ['norole', 'inactive']) {
    const db = env.authenticatedContext(uid).firestore();
    await assertFails(setDoc(ref(db, 'team_scans', uuid), scan(uid, 'manager')));
    await assertFails(getDoc(ref(db, 'team_scans', 'assigned')));
    await assertFails(getDoc(ref(db, 'dcr_reports', 'mine')));
    await assertFails(getDoc(ref(db, 'avatars', uid)));
    await assertFails(getDoc(doc(db, `companies/${company}`)));
    await assertFails(getDocs(query(collection(db, `companies/${company}/joint_fieldwork`), where('mpoUid', '==', uid))));
  }
});

test('clients cannot modify administrator membership or assignment fields', async () => {
  const alice = env.authenticatedContext('alice').firestore();
  for (const patch of [{ role: 'AM_ASM' }, { managerUid: 'othermanager' }, { active: false }, { companyId: 'company-b' }]) {
    await assertFails(setDoc(member(alice, 'alice'), patch, { merge: true }));
    await assertFails(setDoc(doc(alice, 'users/alice'), patch, { merge: true }));
  }
});

test('private profile and company avatar directory keep existing protection', async () => {
  const alice = env.authenticatedContext('alice').firestore();
  const bob = env.authenticatedContext('bob').firestore();
  const outside = env.authenticatedContext('outsider').firestore();
  const own = doc(alice, 'users/alice');
  const avatar = ref(alice, 'avatars', 'alice');
  await assertSucceeds(setDoc(own, { avatarId: 'avatar_02' }, { merge: true }));
  await assertFails(setDoc(avatar, { avatarId: 'avatar_09' }));
  await assertFails(setDoc(avatar, { avatarId: 'avatar_02', displayName: 'private' }));
  await assertSucceeds(setDoc(avatar, { avatarId: 'avatar_02' }));
  await assertSucceeds(getDoc(ref(bob, 'avatars', 'alice')));
  await assertFails(getDoc(ref(outside, 'avatars', 'alice')));
  await assertFails(getDoc(doc(bob, 'users/alice')));
  await assertFails(setDoc(ref(bob, 'avatars', 'alice'), { avatarId: 'avatar_01' }));
});

test('MPO DCR may not forge review feedback or tamper with another owner', async () => {
  const alice = env.authenticatedContext('alice').firestore();
  const dcr = ref(alice, 'dcr_reports', 'alice_2026-09-01');
  const data = { mpoUid: 'alice', managerUid: 'manager', reportDate: '2026-09-01', status: 'SUBMITTED', asmFeedback: '', reviewedAt: null };
  await assertFails(setDoc(dcr, { ...data, asmFeedback: 'forged' }));
  await assertFails(setDoc(dcr, { ...data, managerUid: 'othermanager' }));
  await assertSucceeds(setDoc(dcr, data));
  await assertFails(updateDoc(dcr, { status: 'REVIEWED', asmFeedback: 'forged' }));
  await assertFails(updateDoc(ref(alice, 'dcr_reports', 'other'), { status: 'SUBMITTED' }));
});

test('duplicate scan metadata and owner approval are tightly scoped', async () => {
  const alice = env.authenticatedContext('alice').firestore();
  const manager = env.authenticatedContext('manager').firestore();
  const target = ref(alice, 'team_scans', uuid);
  const fields = { imageHash: '0123456789abcdef', contentFingerprint: 'a'.repeat(64), isDuplicate: true,
    duplicateOfScanId: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa', duplicateApproved: false };
  await assertFails(setDoc(target, { ...scan('alice', 'manager'), ...fields, isDuplicate: 'true' }));
  await assertFails(setDoc(target, { ...scan('alice', 'manager'), ...fields, duplicateOfScanId: 'invalid' }));
  await assertSucceeds(setDoc(target, { ...scan('alice', 'manager'), ...fields }));
  await assertSucceeds(updateDoc(target, { duplicateApproved: true }));
  await assertFails(updateDoc(ref(manager, 'team_scans', uuid), { duplicateApproved: false }));
  for (const tamper of [{ createdByUid: 'bob' }, { managerUid: 'othermanager' }, { creatorRole: 'AM_ASM' },
    { scanId: 'different' }, { medicines: [] }, { timestamp: serverTimestamp() }]) {
    // Use a changed medicines value rather than an equal value, which Firestore does not count as a mutation.
    if ('medicines' in tamper) tamper.medicines = [{ brand: 'forged' }];
    await assertFails(updateDoc(target, { duplicateApproved: false, ...tamper }));
  }
});

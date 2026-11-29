# Firestore administration and schema guide

This guide describes the **checked-in** Android client and rules [server-enforced access conditions], not the unknown configuration currently deployed to your Firebase project [a container for Google services]. The rules and indexes [structures that support queries] have **not** been deployed or emulator-tested [tested in a local simulator] from this environment. Review, run the tests below, and coordinate rollout with the client; do not assume a deployment is safe merely because this guide is complete. No live records have been created or changed here.

## 1. Terms and trust boundary

Firebase Authentication [the account sign-in service] gives each user a UID [unique account identifier]. Cloud Firestore [the online document database] stores documents [named records] in collections [groups of documents]; a subcollection [collection under a document] belongs to its path. A document ID [record name] is not a field [named value] unless explicitly written as one. A string [text value], boolean [true/false value], null [no value], map [named-value object], array [ordered list], number [integer or decimal], and timestamp [date-time value] are different Firestore types. A query [filtered database request] must be allowed by the rules for every possible result. Admin Console operations use administrative privileges; the rules govern client requests and do not constrain administrators.

The authoritative join is `users/{uid}.companyId` → `companies/{companyId}/members/{uid}`. `TrustedMembership.refreshSession` reads both from the server [the online authoritative source], checks the signed-in UID, a nonblank valid company ID, `active == true`, a nonblank `displayName`, and an **exact** role `MPO` or `AM_ASM`. `managerUid` is optional in the parser but required for an MPO's new cloud scan/field writes. The rules also check account/company membership and explicit role. Local Settings designation and company choice do **not** grant authority. A member missing or having an invalid role cannot sync company data; update existing members before rollout. A self member record remains readable for bootstrap [initial membership lookup] when active even without a role. Never rename `active`, `createdByUid`, or `companyId`.

## 2. Paths and fields

`{uid}`, `{companyId}`, etc. below are placeholders [values to replace with actual identifiers], not literal IDs. The app does not create company or membership records. Do not seed real Firestore with examples or test accounts. Fields below describe what the checked-in client writes or reads; field-work rules do not enforce an exhaustive schema for every field, so these tables are **not** a claim that every field is rule-required.

```text
users/{uid}                              private profile and company pointer
companies/{companyId}                    administrator-owned company document
  members/{uid}                          administrator-owned membership
  avatars/{uid}                          company-visible avatar ID only
  team_scans/{scanId}                    structured scan, never its photo
  dcr_reports/{dcrId}                    daily call report
  doctor_calls/{callId}
  pharmacy_visits/{visitId}
  mpo_targets/{targetId}
  joint_fieldwork/{logId}
  asm_issues/{issueId}
  team_meetings/{meetingId}
```

### Administration and profile

| Path / field | Type and meaning |
|---|---|
| `users/{uid}.companyId` | String: company document ID, set by administrator. Self clients cannot change it. Preserve an existing document's other fields. |
| `users/{uid}.officerProfile` | Optional private map: `company`, `employeeId`, `fullName`, `designation`, `division`, `territory`, `portfolio` (strings), `dailyTarget` (integer 1–9999), `monthlyTarget` (array, at most 100). The map must contain exactly these fields under the rules. |
| `users/{uid}.avatarId` | Optional string `avatar_01` through `avatar_08`; only the owner can read their user document. |
| `companies/{companyId}` | Administrator-owned document; **no company fields are required or read by this client/rules**. For Console creation use `name` as a descriptive string, not an authorization field. Clients cannot create, update, list or delete companies. |
| `members/{uid}.active` | Boolean `true` for active access; `false` suspends access. Do not use the string `"true"`. |
| `members/{uid}.role` | Exact string `MPO` or `AM_ASM`; invalid/missing fails closed for company data. |
| `members/{uid}.managerUid` | String UID of assigned supervisor for an MPO, or null for an AM/ASM. Unassigned MPO may be null, but cannot sync new field records or scans. |
| `members/{uid}.displayName` | Nonblank string, required by the client; scan upload sets `scannedBy` to the current member display name. |
| `members/{uid}.zone`, `district`, `territory`, `upazila`, `employeeId` | Optional strings read for roster, location and presentation. `dailyRxTarget` is an optional integer used for roster display (default 10); `lastActiveAt` may be a timestamp. |
| `members/{uid}.avatarId`, `phone`, `updatedAt` | Self-update is limited to these fields; `avatarId` must be an allowed avatar ID and `phone` a string of at most 64 characters. Membership, company, role and assignment are administrator-controlled. |
| `avatars/{uid}.avatarId` | Exactly one field, the owner's valid avatar ID; the private `users/{uid}.avatarId` must match after the write. Active explicit-role company members can read this directory [collection of small IDs], not private profiles. No Firebase Storage or photo upload is involved. |

### Scan data

`team_scans/{scanId}` uses an app-generated lowercase version-4 UUID [random unique identifier]; `scanId` inside the document must equal its ID. On creation the allowlisted fields are:

| Fields | Client meaning and rule constraints |
|---|---|
| `scanId`, `createdByUid`, `creatorRole`, `managerUid` | Required strings: UUID, signed-in owner UID, literal `MPO`, and that MPO's current nonblank assigned manager UID. AM/ASM cannot create scans. |
| `doctorName`, `doctorSpecialty`, `territory` | Required strings, each at most 200 characters. |
| `scannedBy` | Required; must equal the current member's `displayName`. |
| `creatorName`, `creatorTerritory` | Required strings, each at most 200 characters; capture-time attribution [who and where the record was captured]. |
| `medicines` | Required array, at most 100 entries. Client entries contain `brand`, `generic`, `confidence`, `company`, `medex_product_id`; the rules bound the array but do not validate each entry's full shape. |
| `timestamp`, `captureTimestamp` | `timestamp` is required and must equal server request time; `captureTimestamp` is an optional timestamp recording local capture time. |
| `prescription_date`, `prescription_date_raw` | Optional nullable timestamp and nullable string (at most 1000 characters). ISO [standard year-month-day] date text can be converted to UTC [universal time] timestamp; original text is preserved. |
| `lat`, `lng` | Optional paired numbers, latitude −90…90 and longitude −180…180. Both or neither must be present. |
| `geoDistrict`, `upazila` | Optional strings, each at most 200 characters. |
| `territoryVerdict` | Optional string `IN_TERRITORY` or `OFF_TERRITORY`. Unknown is omitted, not uploaded as `UNKNOWN`. Older records may lack all geo fields. |
| `imageHash`, `contentFingerprint` | Optional bounded strings (up to 128 characters) for visual and content matching. |
| `isDuplicate`, `duplicateApproved` | Optional booleans; older documents may omit them. |
| `duplicateOfScanId` | Optional null or lowercase v4 UUID naming the earlier scan. |
| `medex_product_ids` | Optional string added later by owner-only metadata backfill [filling selected missing information] on an already uploaded scan, not allowed in initial create; at most 32000 characters. |

Owner updates are limited to adding missing `prescription_date`, `prescription_date_raw`, or `medex_product_ids`, and changing boolean `duplicateApproved` under the rules; geo and attribution are immutable to clients. Scan deletion is denied. Legacy scans lacking `managerUid` remain readable only to the original `createdByUid` under these rules, provided that owner is active and has a valid role. The app never infers or uploads historical supervisor assignments. An administrator can explicitly review and, if appropriate, separately backfill a historically verified assignment with an approved audit procedure; this is privileged manual work, not an app feature. Never guess or mass-assign a current supervisor to old records.

### Field-work data

Dates below are strings when written as `date`, `month` or `reportDate`; the worker writes `visitedAt`, `submittedAt`, `reviewedAt`, `updatedAt`, `createdAt` as numeric epoch milliseconds [milliseconds since 1 January 1970] or null, not necessarily Firestore timestamps. The pull parser accepts numbers and timestamps. The rules themselves enforce ownership/scope as summarized, but not exhaustive field types for these collections.

| Path and ID used by app | Client-written fields | Access summary |
|---|---|---|
| `dcr_reports/{dcrId}` = `<mpoUid>_<YYYY-MM-DD>` | `createdByUid`, `mpoUid`, `managerUid`, `reportDate`, `morningDoctorCalls`, `eveningDoctorCalls`, `pharmacyVisitsCount`, `rxScannedCount`, `ordersBookedBdt`, `marketFeedback`, `status`, `submittedAt`; supervisor review changes `status`, `asmFeedback`, `reviewedAt`. | Own MPO or recorded manager reads. MPO creates `DRAFT`/`SUBMITTED` without review; can edit allowed fields before review. Recorded manager can set `REVIEWED` and feedback. No client delete. |
| `doctor_calls/{callId}` = app-generated UUID | `createdByUid`, `mpoUid`, `managerUid`, `doctorName`, `specialty`, `mrId`, `visitedAt`, `session`, `detailedBrands`, `samplesDistributed`, `literatureLeft`, `competitorNotes`, `lat`, `lng` | Own MPO creates with current assigned manager; own MPO or recorded manager reads. No client update/delete. |
| `pharmacy_visits/{visitId}` = app-generated UUID | `createdByUid`, `mpoUid`, `managerUid`, `pharmacyName`, `chemistName`, `territory`, `district`, `lat`, `lng`, `stockStatus`, `outOfStockBrands`, `fastMovingCompetitor`, `orderAmountBdt`, `notes`, `visitedAt` | Same ownership and create-only policy as doctor calls. |
| `mpo_targets/{targetId}` = `<mpoUid>_<YYYY-MM>` | `mpoUid`, `managerUid`, `month`, `dailyRxTarget`, `monthlyRxTarget`, `brandTargetsJson`, `updatedBy`, `updatedAt` | Own MPO/recorded manager reads; an AM/ASM may create/update only for an active, currently assigned MPO whose user company matches. No client delete. |
| `joint_fieldwork/{logId}` = app-generated UUID | `managerUid`, `mpoUid`, `mpoName`, `date`, `territory`, `doctorsVisited`, `pitchRating`, `disciplineRating`, `coachingNotes`, `actionItems`, `createdAt` | Recorded manager or named MPO may read if an active member; supervisor creates/updates for assigned MPO; recorded manager may delete. |
| `asm_issues/{issueId}` = app-generated UUID | `managerUid`, `relatedMpoUid`, `category`, `title`, `accountOrDepotName`, `details`, `priority`, `status`, `createdAt`, `updatedAt` | Recorded AM/ASM reads, creates, updates or deletes. |
| `team_meetings/{meetingId}` = app-generated UUID | `managerUid`, `title`, `meetingType`, `date`, `attendeeMpoUidsJson`, `newProductLaunches`, `promoMaterialsDistributed`, `strategyNotes`, `createdAt` | Recorded AM/ASM reads, creates, updates or deletes. |

Important: scan and field reads are scoped by **recorded** `managerUid`; these rules do not universally recheck the current roster for historical reads. The local supervisor analytics additionally filters the latest active assigned roster. The current capture's tenant [company boundary] and supervisor are snapshots [values saved at capture], not dynamically rerouted on reassignment.

## 3. Manual sign-up-first administration

Use the actual UID copied from **Firebase Console → Authentication → Users** for every real user. Do not use the placeholders below as real IDs. Sign-up in the app is necessary, but an administrator manually grants membership. The app may already have created `users/{uid}` for its private profile: **edit fields in place**, preserving `officerProfile` and `avatarId`.

### A. Create a company

1. Select the correct Firebase project → **Firestore Database → Data**. If Firestore is not initialized, follow the Console setup and choose the approved location; do not use an unrelated project.
2. Choose **Start collection** (or select existing `companies`), enter collection ID `companies`, and choose **Next**.
3. Enter a stable unique document ID such as your real company identifier. Add `name` as type **string** with the company display name and save. `name` is only an administrative label; the code does not require or read it. Do not use a slash in the ID.

### B. Update the one existing MPO in place

1. The MPO signs in/up in the app. In **Authentication → Users**, find that account and copy its UID.
2. In **Firestore Database → Data → users**, open the document whose ID is that UID. Add/edit `companyId` as a **string**, exactly the company document ID. Do not replace the document or remove profile/avatar fields.
3. Open **companies → your company document → members → the same UID**. Edit the existing document; do not delete or recreate it. Keep `active` as **boolean** `true` and preserve `displayName`, `createdByUid` if present, and other existing fields. Add `role` as string `MPO` and `managerUid` as string containing the actual assigned AM/ASM Authentication UID.
4. Save, check the manager is active, `AM_ASM`, and in the same company. Until explicit `role: "MPO"` is saved, the new client fails closed and cloud sync is blocked. Older scans without `managerUid` stay owner-only unless explicitly reviewed and backfilled by an administrator as above.

### C. Create an AM/ASM

1. The person signs up in MedLenX Lab. In **Authentication → Users**, copy the real UID.
2. In **Firestore Database → Data → users**, open the matching UID document if present and add `companyId` (string), preserving other fields; otherwise add a document with that exact UID and `companyId`.
3. Open **companies → your company → members → Add document**. Paste that same UID as document ID. Set `active` boolean `true`, `role` string `AM_ASM`, `managerUid` type **null**, and `displayName`, `zone`, `district`, `employeeId` as strings. Save. The latter location/employee fields are presentation metadata; nonblank `displayName` is needed for the client.
4. Have the manager sign in and refresh while online; local Settings selection cannot authorize the account.

### D. Add six to twelve MPOs under that AM/ASM

For each person: have them sign up → copy their actual Authentication UID → add/preserve `users/{uid}.companyId` → create/edit `companies/{companyId}/members/{uid}` using that UID, `active` boolean `true`, `role` string `MPO`, `managerUid` string equal to the actual manager UID, and nonblank `displayName`. Optionally add `employeeId`, `zone`, `district`, `upazila`, `territory` strings. This is an operational example, not a six- or twelve-member software limit. Replace every bracketed placeholder with verified real values; do not paste it as a real ID.

| Member document ID | `displayName` | `employeeId` | `district` | `territory` | `active` | `role` | `managerUid` |
|---|---|---|---|---|---|---|---|
| `<MPO_1_UID>` | Officer 1 | MPO-01 | Narayanganj | Narayanganj Sadar | true | MPO | `<ASM_UID>` |
| `<MPO_2_UID>` | Officer 2 | MPO-02 | Narayanganj | Siddhirganj | true | MPO | `<ASM_UID>` |
| `<MPO_3_UID>` | Officer 3 | MPO-03 | Narayanganj | Bandar | true | MPO | `<ASM_UID>` |
| `<MPO_4_UID>` | Officer 4 | MPO-04 | Narayanganj | Sonargaon | true | MPO | `<ASM_UID>` |
| `<MPO_5_UID>` | Officer 5 | MPO-05 | Narayanganj | Rupganj | true | MPO | `<ASM_UID>` |
| `<MPO_6_UID>` | Officer 6 | MPO-06 | Narayanganj | Araihazar | true | MPO | `<ASM_UID>` |

These location labels are examples, not a guarantee they match the app's bundled territory list. Use the Console field type **boolean** for `active`, **string** for all other values in the table. Set every `users/{MPO_UID}.companyId` to the same actual company ID.

### E. Edit, reassign, promote or suspend

- **Edit:** locate the member by actual UID in the Console and edit only the intended fields. Keep `users/{uid}.companyId` aligned and preserve existing data.
- **Reassign:** verify the new manager is an active AM/ASM in the same company, then edit the MPO member's `managerUid` string. Historical scans retain their original supervisor snapshot; the previous manager may remain permitted to read records attributed to them, while local analytics filters the latest roster. Do not silently rewrite history. Pending field records stamped with the old manager can be skipped by the worker yet still block sign-out; preserve data and plan reassignment only after pending work is resolved. Do not delete data as a workaround. A pre-existing same-month target ID can also conflict with the prior manager's allocation.
- **Promote:** after reviewing outstanding MPO work, set `role` to `AM_ASM`, set `managerUid` to null, and add/update zone and district. Existing scan snapshots do not change; new scan creation is denied to AM/ASM. Review any pending work first.
- **Suspend:** set `active` boolean `false`; do not delete the user, member, or historical records. Server access is denied, but local data already on devices is not remotely erased. Refresh is necessary for local session/roster changes to be observed.

Unassigned MPO doctor calls, pharmacy visits and DCRs are stored `LOCAL_ONLY` [on this device only], with an inline notice; assigning a manager later does not silently upload or reroute them. Scans with missing routing snapshots may remain pending but are skipped. Never promise automatic recovery or upload of old local-only data.

## 4. Rules, indexes and verification

**Status:** the checked-in rules/indexes were not deployed, and `security.test.mjs` was syntax-checked but not run in an emulator here. Actual deployed rules may differ. Do not point synthetic tests at live Firestore.

### Local test first

Follow [`android/firebase/tests/README.md`](android/firebase/tests/README.md). It uses Firebase CLI [command-line administration tool], Node.js [JavaScript runtime], the rules-unit-testing library [local permissions test tool], and a demo project ID [non-production identifier]:

```sh
# Install dependencies as described in android/firebase/tests/README.md first.
cd android/firebase
firebase emulators:exec --only firestore --project demo-medlenx --config firebase.test.json "node --test tests/security.test.mjs"
```

The checked-in cases cover: valid/forged MPO scan attribution and AM/ASM scan denial; optional geo bounds, types, paired coordinates and immutability; owner-only legacy scans; manager's own versus other manager's member/scan/DCR/call/pharmacy reads and filtered queries; target assignment and DCR review restrictions; missing role/inactive denial; client attempts to alter membership and company; private profile and avatar isolation; and MPO attempts to forge review. These tests do **not** cover the Android client, local migration, offline queues, reassignment, or sign-out. Add independent manual/device testing; do not equate test names with results.

### Deploy after approval

1. Confirm project, backups [recoverable copies], existing access, client compatibility, tests and rollout window. Deployment changes live access; it is an administrator action, not performed here.
2. For rules via Console: **Firestore Database → Rules**, open the checked-in `android/firebase/firestore.rules`, copy its entire contents into the editor, review, and click **Publish**. The Console may show validation errors; resolve them before proceeding. Console publishing rules alone does **not** deploy the index JSON [the structured index definition file].
3. For indexes use the CLI with the supplied configuration. From `android/firebase`, authenticate using your normal local Firebase setup and select the intended project explicitly:

```sh
firebase deploy --only firestore:rules,firestore:indexes --project YOUR_PROJECT_ID --config firebase.test.json
```

Replace `YOUR_PROJECT_ID` with the approved real project ID. The CLI deploys both files referenced by that configuration; the `emulators` section is for local testing. Alternatively create each composite index [multi-field query index] listed verbatim in `firestore.indexes.json` using **Firestore Database → Indexes → Composite → Create index**, choosing collection ID, fields, order and collection scope exactly as listed, then wait for build completion. Single-field equality/document-ID pagination also relies on Firestore's normal single-field indexes [indexes on individual fields]. Do not copy the JSON into the Rules editor.
4. After deployment, review the project rules and index build status. Using only approved synthetic accounts and records in an isolated test environment, perform the same allow/deny checks and verify client uploads, restore, roster refresh, scoped analytics, account switching and offline behavior. Never put synthetic records in the real project under this workflow. Confirm production onboarding manually without exposing patient information.

### Local v20 duplicate handling

Room `MIGRATION_19_20` adds `content_fingerprint`, `duplicate_of_scan_id`, `is_duplicate`, and `duplicate_approval_pending`. Local review warns on pHash or fuzzy normalized content matches. A signed-in active MPO owner queues approval updates; AM/ASM pulls and historical reconciliation are read-only. Legacy cloud documents remain compatible and are not silently backfilled by reconciliation. Unit, emulator and device validation are still required before deploying the checked-in rules.

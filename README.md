# MedLenX Lab

MedLenX Lab is an Android prescription-audit prototype for reviewing medicine lines, matching them against a bundled catalogue, and exploring local and company-scoped analytics. The Android application is in [`android/`](android/); the detailed code audit and supervisor guide is in [PROJECT_DEFENSE_AND_README.md](PROJECT_DEFENSE_AND_README.md).

## Features

- CameraX capture or image import, single-image extraction and human verification.
- MedLenX VL-assisted extraction with editable doctor, medicine and location review before saving.
- Automatic location permission and GPS/EXIF detection with district and best-effort upazila/territory fill; manual edits remain available.
- Room-based local records, bundled medicine catalogue, offline capture queue and background synchronization of verified results.
- Role-split daily field work, supervisor dashboard, team analytics and CSV/PDF exports [downloadable table and printable summary files].
- Analytics, prescription audit, drug information, team activity and profile settings.

The app sends one resized full prescription image through MedLenX VL to its routing service (OpenRouter) and selected model provider. Structured results may be shared with approved members of the same company; prescription photos are not uploaded by the scan sync worker. AI output must be reviewed by a person and is not a clinical diagnosis.

## Getting started

1. Open `android/` in Android Studio and install the Android SDK required by the Gradle configuration (currently compile SDK 37).
2. Configure `android/local.properties` or environment variables: `MEDLENX_VL_API_KEY` for scanning (the legacy `OPENROUTER_API_KEY` is also accepted), `FIREBASE_API_KEY`, `FIREBASE_APP_ID`, and `FIREBASE_PROJECT_ID` for Firebase. `MAPBOX_ACCESS_TOKEN` is optional. Android Studio normally configures `sdk.dir`.
3. Configure Firebase Authentication [account sign-in] and Firestore [cloud document database], then follow the [Firestore administration guide](FIRESTORE_ADMIN_AND_SCHEMA_GUIDE.md) to test and coordinate the rules [server permissions], indexes [query structures], and manually approved membership. They have not been deployed or emulator-tested here.
4. Build and run from Android Studio or, from `android/`, run `./gradlew assembleDebug` (Windows: `gradlew.bat assembleDebug`). The app's Gradle task checks for required bundled datasets.

The current source requests `google/gemma-4-31b-it:free` through MedLenX VL; on failure it waits 2.5 seconds and retries once with `nvidia/nemotron-3.5-super-vl:free`. The delay does not guarantee rate-limit recovery. Availability, multimodal support and account access for either model have not been verified. The same prescription image is sent again on fallback. The key is embedded in the APK and can be extracted: use an expendable restricted key for local prototypes, and a secure backend before public distribution. Review privacy and provider data policies, since masking the output does not remove patient details from the image sent to the provider. Redact sensitive information before sharing logs.

## Architecture and storage

Compose screens and ViewModels use a manually wired `AppGraph`, repositories, Room and private image files. Before MedLenX VL requests, a validated default-network gate parks offline captures for later review; verified local scans are separately queued for network-constrained WorkManager upload. Network validation cannot guarantee the service is reachable. A server-confirmed membership and Firestore rules govern company-scoped sharing. History restore cannot recover local-only images or records never uploaded.

The bundled medicine catalogue is imported into Room. Search uses a Room-managed FTS4 external-content index over brand, generic, company and type, with Porter tokenization and token-prefix `MATCH`. Migration 16→17 builds the index and 17→18 adds 2/3/4-character prefix indexes by rebuilding it; enrichment uses a separate in-memory matcher. Prefix search differs from arbitrary substring search, and performance has not been benchmarked. See the [defense guide](PROJECT_DEFENSE_AND_README.md) for the full flow, code index, exact core imports, known limitations, technical Q&A and step-by-step development guide.

## Dual-role workflows

An MPO [medical promotion officer] gets Scan, Field / DCR [daily call report], Analytics and Hub. Morning/evening doctor calls, pharmacy visits with stock, competitor and order information, and end-of-day reports are saved locally; an AM/ASM [area manager or area sales manager] can review reports. An AM/ASM gets Team, Manage, Analytics and Hub: a roster, dashboard, team feed, coordinate map, off-territory alerts, MPO detail, target allocation, joint fieldwork, issues and meetings. Supervisor analytics uses the active locally cached assigned roster and offers All My MPOs or one MPO, with charts, leaderboard and CSV/PDF exports for the last 30 days; recent prescriptions show up to 20 scoped records across all dates. The requested 6–12-person roster is an example, not an enforced size.

Settings has a two-role designation dropdown [local presentation choice]. Cloud access requires server-confirmed `users/{uid}.companyId` and active `members/{uid}` with exact `role` and assignment; changing Settings never grants permissions. The shell prevents a verified AM/ASM from entering Scan, and the checked-in Firestore rules independently deny AM/ASM scan creation. An administrator must manually add the explicit `MPO` role to existing MPO memberships. See the [admin guide](FIRESTORE_ADMIN_AND_SCHEMA_GUIDE.md) for sign-up-first steps.

Room v20 retains the earlier migrations and FTS4. `MIGRATION_19_20` adds `content_fingerprint`, `duplicate_of_scan_id`, `is_duplicate`, and `duplicate_approval_pending` while preserving local duplicate links. Hybrid visual pHash and fuzzy doctor/medicine matching warn during review; owner approvals are queued for cloud propagation and pulled history is reconciled locally. `FieldSyncWorker` [background field synchronization] and its scheduler use account-scoped, network-constrained work and server-confirmed membership. Unassigned-manager doctor calls, pharmacy visits and DCRs are `LOCAL_ONLY` [stored only on this device] and never automatically rerouted or uploaded. Scan and field snapshots retain their original company and supervisor.

## Known limitations

- Legacy approvals never uploaded cannot be recovered across devices; local reconciliation is a heuristic, not proof. Local deletion uses a device tombstone [restore-suppression marker], not cloud deletion, and keeps photos.
- Settings distinguishes pending records attributed to a former supervisor using the last verified membership snapshot; they remain local and are not silently rerouted. Offline or stale membership can delay correct classification. Rejected duplicate approval updates can be retried from Settings or the saved scan audit while its approval is pending.
- The supervisor roster is the latest successful server refresh, not an instantaneous push [automatic live update]. Historical records with no `managerUid` remain owner-only under the checked-in rules unless an administrator explicitly reviews and backfills them. Previously attributed records retain their original supervisor.
- MPO ScanHome reads current assigned manager brand quotas when available; no field record is rerouted. The 30-item team feed is not complete history. Map locations and territory verdicts are approximate and optional; only valid coordinates are plotted. Leaderboard doctor names/specialties can collide. Supervisor CSV/PDF and charts use a 30-day window; recent prescriptions are not date-limited; missing company identification makes market share unavailable.
- The v20 source, rules, indexes and emulator cases need Android compilation, migration/device tests and emulator security tests before any production deployment. No live validation has been performed in this environment.

## Technical debt roadmap

The proposed roadmap includes content-addressable IDs with an explicit conflict policy, an encrypted vault with an independently retained and recoverable backup, and an on-device PII redaction layer. None is implemented. Hash-based IDs still need atomic writes and privacy review; encryption on the same device alone cannot survive a wipe; and text detection alone cannot guarantee PII redaction. See the [defense guide](PROJECT_DEFENSE_AND_README.md#5-architectural-weaknesses-and-future-roadmap) for the design caveats.

## Validation status

Documentation was prepared from source without compiling, running device tests or calling the model service. In particular, the current endpoint and Firestore deployment require verification. The FTS migration and Room-generated triggers still require local compilation and device testing. A host-only SQLite check is available with `python3 android/checks/medexftscheck.py`; it does not validate generated Room code. Do not uninstall the app or clear its data to troubleshoot if local-only records must be retained.

## Location and privacy

The scan screen asks for approximate or precise location once per screen session; denying it does not block capture. Automatic detection prefers photo EXIF coordinates, otherwise a cached device fix no older than five minutes, then a time-limited fresh fix. Manual refresh requests a fresh fix and may replace the three location fields. The bundled `bd_geo.json` contains **district centroids only**, not upazila or territory coordinates; offline the app can estimate the nearest district and use a matching assigned profile territory, but cannot infer an upazila. Online Android Geocoder may supply matching locality names; when it disagrees with the centroid, review the warning and enter details manually. The officer profile has no upazila field. These are estimates, not administrative-boundary proof. Reverse geocoding may transmit coordinates to the system geocoding provider; location permission and privacy policies matter.

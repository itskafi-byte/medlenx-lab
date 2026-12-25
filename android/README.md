# MedLenX Lab — Android

Native Android port of the MedLenX Lab web app (`templates/index.html`), built with
Jetpack Compose + Material 3.

## Status

The checked-in source includes single-image capture and review, analytics, Hub, Settings, and role-split MPO [medical promotion officer] and AM/ASM [area manager or area sales manager] workflows. It is **not verified by an Android build or device test in this environment**. The Firestore rules [server access controls] and indexes [query structures] have not been deployed or emulator-tested here. See the [defense manual](../PROJECT_DEFENSE_AND_README.md) and [Firestore admin guide](../FIRESTORE_ADMIN_AND_SCHEMA_GUIDE.md).

MPO tabs are Scan, Field / DCR [daily call report], Analytics and Hub. AM/ASM tabs are Team, Manage, Analytics and Hub. A verified AM/ASM is redirected away from Scan, and the rules separately deny AM/ASM scan writes. Settings role selection is not cloud authorization: trusted server membership requires `active: true`, exact `role`, and company assignment. Supervisor screens provide a cached active roster, dashboard, map, field operations, individual MPO views and scoped analytics/export. Team CSV [spreadsheet text] and PDF [printable document] exports use 30 days; the recent-prescription list shows up to 20 across all dates.

Room v19 [local database schema] adds field-work and roster tables through `MIGRATION_18_19` [non-destructive upgrade], leaving earlier migrations and FTS4 [local full-text search] intact. Background field sync uses `FieldSyncWorker` and `FieldSyncScheduler` [network-constrained jobs]. Unassigned-manager calls, pharmacy visits and DCRs are local-only and not automatically rerouted. A pending field record from an old supervisor can still block sign-out even when skipped by the worker; roster changes appear after a successful refresh. Duplicate approval does not propagate to another device; legacy cloud scans with no manager remain owner-only unless explicitly reviewed by an administrator. Do not delete local data as a troubleshooting step.

### Capture and review

The scanner accepts one full image, which is resized to a maximum 1280-pixel edge and JPEG [compressed image] quality 78 for MedLenX VL. The scanner tries five free models in order: `google/gemma-4-31b-it:free`, `google/gemma-4-26b-a4b-it:free`, `nvidia/nemotron-3.5-super-vl:free`, `nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free`, and `openrouter/free`. It pauses one second between retryable failures; availability and image support remain unverified. There is no line selection or detected orange bounding box; scan highlights are illustrative. The zoomable viewer provides a full-screen option. Doctor, dynamic medicine and location details are reviewable before saving. GPS [satellite positioning] is optional; see Automatic location below.

> The source pins Gradle 9.7.1 / AGP 9.3.2 / Kotlin 2.3.0. Compatibility with the user's JDK 25 installation needs a local build; see below.

## Building — read this if your Android Studio ships JDK 25

Android Studio Quail 4 (2026.1.4) bundles JetBrains Runtime **25.0.3**, and that is what
Gradle runs on by default. The pins in this repo were bumped to a set that supports it.

Verified against Gradle's own compatibility documentation
(`platforms/documentation/docs/src/docs/userguide/releases/compatibility.adoc`, read
from the `gradle/gradle` repo at each tag):

| Gradle | JVM that can *run* Gradle | Quote from the doc |
|---|---|---|
| 8.9 (previous pin) | 17-22 | - |
| 9.0.0 | 17-24 | "JVM 25 and later versions are not yet supported." |
| **9.1.0** | **17-25** | "A JVM version between 17 and 25 is required to execute Gradle." |
| 9.7.1 (latest stable) | 17-26 | - |

So **Gradle 9.1.0 is the minimum that runs on JDK 25.** Gradle 8.9 fails before it ever
reaches the Kotlin compiler.

### Where the pins came from

AGP, Kotlin, KSP, Room, the Compose BOM and every androidx / kotlinx version are copied
from **Google's own `android/nowinandroid` sample** (`gradle/libs.versions.toml`, last
updated 2026-09-02), which builds with exactly this set. Gradle 9.7.1 is both the newest
stable tag on `gradle/gradle` and the version nowinandroid's own wrapper pins.

| Pinned | Was | Now |
|---|---|---|
| Gradle | 8.9 | **9.7.1** |
| AGP | 8.5.2 | **9.3.2** |
| Kotlin | 2.0.20 | **2.3.0** |
| KSP | 2.0.20-1.0.25 | **2.3.4** |
| Room | 2.6.1 | **2.8.3** |
| Compose BOM | 2024.09.02 | **2025.09.01** |
| compileSdk / targetSdk | 34 / 34 | **37 / 36** |

Code and DSL changes that came with the bump:

- `android.kotlinOptions` **was removed in AGP 9**. The JVM target now lives on the
  top-level `kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }` extension.
- `vectorDrawables { useSupportLibrary = true }` dropped - it is a no-op at `minSdk 26`.
- `signingConfigs.getByName(...)` -> `signingConfigs.named(...).get()`.
- haze moved off its deprecated API: `haze` -> `hazeSource`, `hazeChild` -> `hazeEffect`,
  `remember { HazeState() }` -> `rememberHazeState()`. Pinned at **1.7.3**, the newest
  stable in the 1.x line; haze 2.0 renames the whole API again.
- **Vico removed from the catalog.** It was pinned but never used - the analytics charts
  are drawn with Compose `Canvas`.

### If the build still objects to the toolchain

The one thing that cannot be verified without a network connection to Google Maven is
whether Studio accepts AGP 9.3.2 as-is. If it does not:

- Take the **AGP Upgrade Assistant** prompt on first sync - it picks a mutually
  compatible AGP + Gradle + Kotlin.
- Or point Gradle at an older JDK instead:
  `Settings -> Build, Execution, Deployment -> Build Tools -> Gradle -> Gradle JDK`,
  choose 17 or 21. Everything in `gradle/libs.versions.toml` moves as a set - see the
  comment at the top of that file.

## First build

```bash
cd android
cp local.properties.example local.properties
# set sdk.dir and the numbered OpenRouter key variables locally for scanning
./gradlew assembleDebug      # or: open this folder in Android Studio
```

The Gradle wrapper is committed (`gradlew`, `gradlew.bat`,
`gradle/wrapper/gradle-wrapper.jar`), so no separate Gradle install is needed. On
Linux/macOS make it executable first if the zip lost the bit: `chmod +x gradlew`.

### Bundled datasets

The app is standalone, so it ships the same JSON the web backend served. The nine
datasets are **committed** under `app/src/main/assets/data/` — this branch is meant
to be downloaded and built on its own, with nothing outside `android/`.

Two Gradle tasks guard them:

- `checkMedLenXAssets`, wired to `preBuild`, **fails the build** if any dataset is
  missing rather than producing an APK with a silently empty drug index.
- `refreshMedLenXAssets` re-copies them from an external directory, but only when
  you ask: `./gradlew refreshMedLenXAssets -Pmedlenx.dataDir=/abs/path`. It never
  runs on its own, so a build cannot clobber the committed files.

Imported on first launch into Room: `medex_full.json` (25,105 DGDA-registered SKUs,
a top-level JSON array, ~16 MB), `bd_locations.json`, `bd_geo.json`, `neml_list.json`,
`trips_waiver.json`, `dgda_prices.json`, `health_days.json`, `pharma_jobs.json`,
`pharma_news.json`.

## API key handling

Configure up to three keys using `OPENROUTER_API_KEY_1` through `OPENROUTER_API_KEY_3`
in `android/local.properties` (git-ignored) or environment variables. If slot 1 is
blank, `MEDLENX_VL_API_KEY` and then `OPENROUTER_API_KEY` are supported as legacy
fallbacks. Rebuild after changing keys. Settings offers slot selection, availability
refresh and automatic account-level failover. Quota results and short key fingerprints
are cached locally; raw keys are not stored in that cache. Do not paste keys into chat
or version control.

**The key is extractable from the APK.** Restrict and rate-limit it; use a backend
proxy before public distribution. This prototype uses OkHttp to call the model-routing service directly.

One full prescription image is resized to a maximum 1280-pixel edge without upscaling and JPEG-compressed at quality 78, then sent through MedLenX VL. The app tries the five free models listed above in order, with a cancellable one-second pause between retryable failures. Authentication errors and the daily free-model limit stop the current key’s model chain and may advance to another key; account credit errors stop the scan. A reasoning-parameter rejection is retried once without that parameter on the same model. This does not guarantee rate-limit recovery; model availability and image support require live verification. The original local capture remains unchanged. The image can contain patient identifiers even though the requested output is masked. A trimmed provider error message may be shown with the API key redacted; it may still contain sensitive information.

Queued scans, including older rows with line-selection data, reopen for explicit full-image extraction when online; they are not silently submitted. Prescription dates and MedEx IDs are included in new cloud
uploads. ISO dates also get a UTC-midnight timestamp; the original date text is
retained even when it cannot be parsed. An owner-only background backfill adds
missing metadata for previously uploaded scans that still have local details.
It leaves conflicting or unavailable records untouched. Photos remain local.

Older deployed rules may reject new scan fields and backfill writes. Test and coordinate the rules, indexes and client rollout using the [admin guide](../FIRESTORE_ADMIN_AND_SCHEMA_GUIDE.md); do not deploy untested changes. Old uploads whose local details have already been lost cannot be reconstructed from the cloud.

## Versions

`gradle/libs.versions.toml` pins Gradle 9.7.1 / AGP 9.3.2 / Kotlin 2.3.0 / KSP 2.3.4 /
Room 2.8.3 — a mutually compatible set, sourced from Google's `android/nowinandroid`
sample. If Android Studio offers upgrades, take them together or codegen will break.

## Design tokens

`ui/theme/` holds the palette, type scale, shapes and dimensions ported 1:1 from the
web app's design. The standalone Figma prompt file is not part of this release.

## Firebase sign-in setup

This build uses Firebase Authentication email/password accounts. In the Firebase
console, create a project, add an Android app with package `com.medlenx.lab`, and
turn on **Authentication → Sign-in method → Email/Password**. Download the app's
`google-services.json` for reference. Copy `project_info.project_id`,
`client[0].client_info.mobilesdk_app_id`, and `client[0].api_key[0].current_key`
into `FIREBASE_PROJECT_ID`, `FIREBASE_APP_ID`, and `FIREBASE_API_KEY` respectively
in `android/local.properties`. The Firebase API key is a project identifier, not
the MedLenX VL API key. Restrict it appropriately and never paste the
MedLenX VL key into Firebase settings. Rebuild after changing the values.

Scans and settings are scoped by signed-in account; sign-out retains local data.
Only eligible structured scan results are synced, not prescription photographs.
Review the current defense guide and Firestore rules for isolation and recovery limitations.

### Automatic location

On entering the scan workspace the app requests fine/coarse permission once per screen session; capture still works when denied. After a capture or gallery pick, photo EXIF GPS is preferred, then a recent cached device location (at most five minutes old), then a cancellable fresh fix with a bounded wait. Manual refresh requests a fresh fix. A nearest bundled district centroid is only an estimate, not a district boundary. When online, Android Geocoder provides possible locality names; unsupported, conflicting, or unavailable results must be reviewed manually. The bundled geo file has no upazila or territory coordinates, and the officer profile has no upazila field, so offline upazila remains blank unless manually entered; an assigned profile territory is used only when listed for the estimated district. Manually edited fields are preserved by automatic updates; explicit refresh can overwrite them. Geocoding may disclose coordinates to the system provider. Test permission denial, approximate location, indoors, offline, photo EXIF, competing manual edits, and both old and new Android versions on device.

The numbered configuration variables take precedence over the legacy slot-one names. The actual routing endpoint remains OpenRouter.

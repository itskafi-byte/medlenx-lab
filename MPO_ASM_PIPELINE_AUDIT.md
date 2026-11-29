# MPO / AM-ASM pipeline audit (partial; static inspection)

This is **not an end-to-end validation** and is not a claim that the duplicate or location epic is complete. No Android build, device, emulator or live Firestore was used. Findings are from source inspection; the reported scans and their causes could not be inspected.

## Changes in this patch

- The VL prompt and parser remove separate leading dosage-form tokens from the displayed brand; raw OCR remains in `rawText`. Enrichment, manual MedEx verification, autocomplete and catalogue search use the sanitized lookup key. Edited rows are sanitized on save. Existing OCR values in stored rows are not rewritten.
- Save hashes the oriented bitmap used in review and reports a failure rather than silently saving a null hash. Existing hashes made from unrotated gallery files may not match the new oriented hashes. The A1 review/save flow now uses a hybrid local warning; runtime validation is still required.
- Location comparison and address resolution prefer the current verified MPO membership territory, with the last verified capture snapshot and local profile as fallbacks. Membership updates trigger re-verification. An absent fix or insufficient location evidence remains unknown; no location is invented. Whether this resolves the reported Redmi scans requires device testing.

## Batch A1 + A2 implementation status

Implemented in source: Room v20 duplicate columns and backfill, local hybrid review/save detection, duplicate cloud payload and owner-only approval updates, Firestore rule changes and emulator test cases, local post-pull reconciliation, and supervisor badges with unapproved duplicate exclusion from primary counts. A rejected approval retains its pending marker and is suppressed from automatic retries by a persistent device-local rejection marker; Settings now offers an explicit retry action. Reconciliation is device-local and does not backfill old cloud duplicate links, so existing legacy documents rely on reconciliation on each device. Existing historical approvals never uploaded cannot be recovered from the server.

**Validation limits:** no Android compilation, Kotlin unit test execution, emulator/rules test, device, or live Firestore access was performed. The implementation is not verified end-to-end; static/host checks cannot establish Compose, Room runtime, Firestore rules, or device behavior. False positives and the rolling window require particular review before deployment.

## Confirmed remaining defects and limits

1. Local hybrid matching and post-pull historical reconciliation are implemented but unverified at runtime; fuzzy matches are not proof of duplication.
2. Legacy approval state that was never uploaded is unknowable on another device. Legacy docs with missing capture time use upload time for reconciliation; matches and counts can differ between devices.
3. Source-level primary local/supervisor counts exclude flagged unapproved duplicates while audit lists retain them; device and Firebase validation remain pending.
4. Both supervisor and MPO leaderboards now group normalized doctor names and choose a frequent nonblank specialty. Chart and drill-down source calculations use the identified-company denominator and bundled alias lookup. These changes remain uncompiled and require runtime validation.
5. Settings now classifies same-company former-manager field records separately for sign-out using the latest verified or cached membership; they remain on-device. This is not device-tested and cannot detect an assignment change not yet refreshed.
6. `TeamFeedRepository` is limited to 30 newest documents and only shows fields present in the feed. The feed joins locally reconciled status, but may briefly show only cloud status before a local pull finishes. A GPS fix, permissions, geocoder availability, and trusted territory data are device/deployment dependent. `geoMap` sends paired valid coordinates and only known verdicts, and supervisor history parses those same fields; this is not evidence that a particular capture had them.
7. `saveVerified` stores the reviewed `med.genericName` rather than the enrichment-only fallback generic, so a blank generic can remain blank in Room/cloud. Automatically persisting an unconfirmed fuzzy match could misattribute a drug and needs explicit ambiguity/confirmation handling. MedEx matching already has a bounded fuzzy fallback, but ambiguous 1–2 character drug-name changes can be clinically different products. The requested Cipricin/Ciplocin behavior has not been validated or changed; it must not be silently treated as a certain clinical match.
8. Target, DCR and navigation handoffs have been inspected in source; supervisor brand allocations are rendered on ScanHome and refresh is tracked. None has been device-tested. Most-prescribed, share-of-voice and aggregate CSV queries exclude unapproved duplicates. Emulator execution of the Firestore rules cases remains outstanding.

## Next steps before claiming this epic complete

Review and device-test the v20 migration, owner approval synchronization, legacy behavior, paginated reconciliation and tombstone handling. Test false-positive/override cases and lossless sync/restore on emulator and on devices before deploying rules. Validate the workflow, sign-out and analytics changes on devices and Firebase emulator. No existing Firestore records should be seeded or modified as part of testing without explicit authorization.

## Batch B status: partial

Settings now offers approval retry and distinguishes former-manager field records without deleting or rerouting them. Supervisor doctor groups normalize names and choose a frequent nonblank specialty. Aggregate export, most-prescribed, share-of-voice and generic matrix SQL gained duplicate exclusion. Geo diagnostics log permission/provider, location presence, resolved district and verdict without raw coordinates. Host checks do not verify these changes on Android. MPO name-grouped leaderboard/drill-down, complete chart/alias parity, 30-day consistency across selectable periods and complete workflow/target/DCR validation remain open; this batch is not complete.

## Batch B2 continuation: partial

Inline RxAudit now exposes pending owner approval sync with the Settings retry action. ScanHome reads manager brand quotas, and Zone Command displays tracked work status on refresh. Brand bar shares and company breakdown now use identified-company denominators; unit-test source includes the 3/28 and 7/28 examples. These changes have not been compiled or exercised on Android. MPO leader grouping and its doctor drill-down have not been changed; global filter periods and some chart/drill-down scopes still differ, and the bi-directional workflow review is incomplete. Do not treat this as the requested final closure.

## Batch B3 continuation: partial, not final closure

ScanHome weekly Top Doctors now groups normalized doctor names and chooses the most frequent nonblank specialty, with unit-test source. Source tracing found Zone Command, DCR Status and prescription detail navigation pass the selected MPO's UID. MPO sync now restores reviewed DCRs absent on the device, while preserving pending local edits. These are source-level changes, not end-to-end verification. The MPO analytics leaderboard still groups by doctor ID and its multi-ID/null drilldowns and pagination remain open. Manufacturer alias normalization, rolling-window and chart/medicine drill-down parity across both roles remain open. Compilation, unit-test execution, device and Firebase emulator/live validation remain pending.

## Batch B4: source-level items implemented; validation pending

This section supersedes the earlier partial status notes. MPO leaderboard snapshots are grouped by the shared normalized name before sorting and pagination, with all contributing non-null local IDs retained and blank specialties merged into the most frequent nonblank specialty. Medicine drill-down filters the same scoped, duplicate-eligible snapshots by the group name; audit history remains inclusive of duplicates and is scoped to the account and group. This deliberately groups same-name doctors, including null-ID snapshots, which can conflate different people with identical names.

MPO aggregates and company breakdown resolve the bundled alias table at query time; supervisor analytics resolves the same table for scoped snapshots. Both use identified-company medicine mentions as the chart denominator, duplicate eligibility, and a rolling 30-day cutoff for the default 30-day view; percentages are displayed to one decimal. The horizontal bar uses the available weighted track and scales against the largest count. Focused Kotlin test sources and a host SQLite/static regression were added. Source-level B1–B4 items are implemented, not validated end-to-end.

**Still required:** local Android compilation and Room verification, execution of Kotlin unit tests, device/emulator testing including 360–392 dp layout, Firebase emulator rules and round-trip testing, and authorized deployment/live verification. Host checks do not establish runtime, security rules, rendering, or actual data accuracy. Fetching grouped snapshots before pagination may need performance assessment for large accounts. No live Firestore access was performed.

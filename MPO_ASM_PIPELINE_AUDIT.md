# MPO / AM-ASM pipeline audit (partial; static inspection)

This is **not an end-to-end validation** and is not a claim that the duplicate or location epic is complete. No Android build, device, emulator or live Firestore was used. Findings are from source inspection; the reported scans and their causes could not be inspected.

## Changes in this patch

- The VL prompt and parser remove separate leading dosage-form tokens from the displayed brand; raw OCR remains in `rawText`. Enrichment, manual MedEx verification, autocomplete and catalogue search use the sanitized lookup key. Edited rows are sanitized on save. Existing OCR values in stored rows are not rewritten.
- Save hashes the oriented bitmap used in review and reports a failure rather than silently saving a null hash. Existing hashes made from unrotated gallery files may not match the new oriented hashes. The A1 review/save flow now uses a hybrid local warning; runtime validation is still required.
- Location comparison and address resolution prefer the current verified MPO membership territory, with the last verified capture snapshot and local profile as fallbacks. Membership updates trigger re-verification. An absent fix or insufficient location evidence remains unknown; no location is invented. Whether this resolves the reported Redmi scans requires device testing.

## Batch A1 + A2 implementation status

Implemented in source: Room v20 duplicate columns and backfill, local hybrid review/save detection, duplicate cloud payload and owner-only approval updates, Firestore rule changes and emulator test cases, local post-pull reconciliation, and supervisor badges with unapproved duplicate exclusion from primary counts. A rejected approval retains its pending marker and is suppressed from automatic retries by a persistent device-local rejection marker; there is currently no user-facing retry action. Reconciliation is device-local and does not backfill old cloud duplicate links, so existing legacy documents rely on reconciliation on each device. Existing historical approvals never uploaded cannot be recovered from the server.

**Validation limits:** no Android compilation, Kotlin unit test execution, emulator/rules test, device, or live Firestore access was performed. The implementation is not verified end-to-end; static/host checks cannot establish Compose, Room runtime, Firestore rules, or device behavior. False positives and the rolling window require particular review before deployment.

## Confirmed remaining defects and limits

1. Local hybrid matching and post-pull historical reconciliation are implemented but unverified at runtime; fuzzy matches are not proof of duplication.
2. Legacy approval state that was never uploaded is unknowable on another device. Legacy docs with missing capture time use upload time for reconciliation; matches and counts can differ between devices.
3. Primary local/supervisor counts exclude flagged unapproved duplicates while audit lists retain them; exhaustive chart, leaderboard and export validation remains Batch B.
4. The supervisor leaderboard groups by both normalized doctor name and specialty, so blank and populated specialties can split one doctor. The brand bar percentages use the top-eight total, whereas company share uses identified-company items and the medicine drill-down uses all items; they need an explicitly unified denominator before the requested parity is achieved.
5. An MPO record captured under a previous manager can remain pending yet be skipped after reassignment; the current pending-field sign-out guard can still block. Do not delete the record or silently redirect it.
6. `TeamFeedRepository` is limited to 30 newest documents and only shows fields present in the feed. The feed joins locally reconciled status, but may briefly show only cloud status before a local pull finishes. A GPS fix, permissions, geocoder availability, and trusted territory data are device/deployment dependent. `geoMap` sends paired valid coordinates and only known verdicts, and supervisor history parses those same fields; this is not evidence that a particular capture had them.
7. `saveVerified` stores the reviewed `med.genericName` rather than the enrichment-only fallback generic, so a blank generic can remain blank in Room/cloud. Automatically persisting an unconfirmed fuzzy match could misattribute a drug and needs explicit ambiguity/confirmation handling. MedEx matching already has a bounded fuzzy fallback, but ambiguous 1–2 character drug-name changes can be clinically different products. The requested Cipricin/Ciplocin behavior has not been validated or changed; it must not be silently treated as a certain clinical match.
8. Targets, DCRs, feedback, call/visit sync, refresh completion feedback, and every export/graph were not fully audited or device-tested in this partial pass. Emulator execution of the new Firestore rules cases remains outstanding.

## Next steps before claiming this epic complete

Review and device-test the v20 migration, owner approval synchronization, legacy behavior, paginated reconciliation and tombstone handling. Test false-positive/override cases and lossless sync/restore on emulator and on devices before deploying rules. Separately complete the workflow, sign-out and analytics audit. No existing Firestore records should be seeded or modified as part of testing without explicit authorization.

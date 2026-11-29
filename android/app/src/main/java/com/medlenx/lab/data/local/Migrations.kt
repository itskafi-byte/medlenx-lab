package com.medlenx.lab.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Schema migrations.
 *
 * The database was created with `fallbackToDestructiveMigration`, which is fine
 * while every table is derived data — a wiped database loses nothing that the
 * next scan does not rebuild. That stopped being true the moment the doctor
 * identity table arrived: it exists precisely to give *historical* prescriptions
 * a stable doctor, and a destructive upgrade would delete the history it is meant
 * to attribute. So v1→v2 is a real migration.
 *
 * Room validates the resulting schema against the entity definitions when the
 * database opens, and a mismatch throws there rather than corrupting anything —
 * but it throws at runtime, on the user's device, and cannot be checked from
 * here. The DDL below therefore mirrors what Room generates for
 * [DoctorEntity] field by field, including the `INTEGER NOT NULL` on every
 * non-null Kotlin property and the index names, which Room derives from the
 * table and column.
 *
 * A shipped migration is never edited. Adding a column means adding a new
 * `Migration(n, n+1)` and bumping the version, however much tidier it would be
 * to fold the change into the statement that already created the table: a device
 * that already ran the old revision keeps the old shape, and Room compares the
 * schema it *has* against the entities it is handed. Editing the older statement
 * would therefore break exactly the devices that upgraded in good faith. The
 * checks in `android/checks/migrationcheck.py` replay the chain in order and hold
 * the end result to the entities, so each statement is judged as the step it is
 * rather than on its own.
 */
object Migrations {

    /** Preserve existing local duplicate links and backfill only same-owner cloud UUIDs. */
    val MIGRATION_19_20 = object : Migration(19, 20) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `is_duplicate` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `content_fingerprint` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `duplicate_of_scan_id` TEXT")
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `duplicate_approval_pending` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE `prescriptions` SET `duplicate_of_scan_id` = (SELECT original.`scan_id` FROM `prescriptions` AS original WHERE original.`id` = `prescriptions`.`duplicate_of` AND original.`user_id` = `prescriptions`.`user_id` AND TRIM(original.`scan_id`) != '') WHERE `duplicate_of` IS NOT NULL")
            db.execSQL("UPDATE `prescriptions` SET `is_duplicate` = 1 WHERE `duplicate_of` IS NOT NULL OR `duplicate_of_scan_id` IS NOT NULL")
        }
    }

    /** Add field-work storage without modifying previous migrations or the FTS index. */
    val MIGRATION_18_19 = object : Migration(18, 19) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `officer_profile` ADD COLUMN `manager_uid` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `officer_profile` ADD COLUMN `manager_name` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `officer_profile` ADD COLUMN `zone` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `manager_uid` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `creator_uid` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `creator_name` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `creator_territory` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `geo_district` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `territory_verdict` TEXT NOT NULL DEFAULT 'UNKNOWN'")
            db.execSQL("ALTER TABLE `doctor_visits` ADD COLUMN `company_id` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `doctor_visits` ADD COLUMN `cloud_id` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `doctor_visits` ADD COLUMN `manager_uid` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `doctor_visits` ADD COLUMN `specialty` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `doctor_visits` ADD COLUMN `session` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `doctor_visits` ADD COLUMN `detailed_brands` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `doctor_visits` ADD COLUMN `samples_distributed` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `doctor_visits` ADD COLUMN `literature_left` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `doctor_visits` ADD COLUMN `competitor_notes` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `doctor_visits` ADD COLUMN `lat` REAL")
            db.execSQL("ALTER TABLE `doctor_visits` ADD COLUMN `lng` REAL")
            db.execSQL("ALTER TABLE `doctor_visits` ADD COLUMN `sync_status` TEXT NOT NULL DEFAULT 'LOCAL_ONLY'")
            db.execSQL("UPDATE `officer_profile` SET `role` = CASE WHEN UPPER(TRIM(`role`)) IN ('AM_ASM','AM','ASM','AREA MANAGER','AREA SALES MANAGER','RSM','MANAGER') THEN 'AM_ASM' ELSE 'MPO' END")
            db.execSQL("CREATE TABLE IF NOT EXISTS `pharmacy_visits` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `cloud_id` TEXT NOT NULL, `user_id` TEXT NOT NULL, `manager_uid` TEXT NOT NULL, `company` TEXT NOT NULL, `pharmacy_name` TEXT NOT NULL, `chemist_name` TEXT NOT NULL, `territory` TEXT NOT NULL, `district` TEXT NOT NULL, `lat` REAL, `lng` REAL, `stock_status` TEXT NOT NULL, `out_of_stock_brands` TEXT NOT NULL, `fast_moving_competitor` TEXT NOT NULL, `order_amount_bdt` REAL NOT NULL, `notes` TEXT NOT NULL, `visited_at` INTEGER NOT NULL, `sync_status` TEXT NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `daily_call_reports` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `cloud_id` TEXT NOT NULL, `user_id` TEXT NOT NULL, `manager_uid` TEXT NOT NULL, `company` TEXT NOT NULL, `report_date` TEXT NOT NULL, `morning_doctor_calls` INTEGER NOT NULL, `evening_doctor_calls` INTEGER NOT NULL, `pharmacy_visits_count` INTEGER NOT NULL, `rx_scanned_count` INTEGER NOT NULL, `orders_booked_bdt` REAL NOT NULL, `market_feedback` TEXT NOT NULL, `status` TEXT NOT NULL, `asm_feedback` TEXT NOT NULL, `submitted_at` INTEGER, `reviewed_at` INTEGER, `sync_status` TEXT NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `mpo_target_allocations` (`id` TEXT NOT NULL, `company` TEXT NOT NULL, `mpo_uid` TEXT NOT NULL, `manager_uid` TEXT NOT NULL, `month` TEXT NOT NULL, `daily_rx_target` INTEGER NOT NULL, `monthly_rx_target` INTEGER NOT NULL, `brand_targets_json` TEXT NOT NULL, `updated_by` TEXT NOT NULL, `updated_at` INTEGER NOT NULL, `sync_status` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `joint_fieldwork` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `cloud_id` TEXT NOT NULL, `company` TEXT NOT NULL, `manager_uid` TEXT NOT NULL, `mpo_uid` TEXT NOT NULL, `mpo_name` TEXT NOT NULL, `date` TEXT NOT NULL, `territory` TEXT NOT NULL, `doctors_visited` TEXT NOT NULL, `pitch_rating` INTEGER NOT NULL, `discipline_rating` INTEGER NOT NULL, `coaching_notes` TEXT NOT NULL, `action_items` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `sync_status` TEXT NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `asm_issues` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `cloud_id` TEXT NOT NULL, `company` TEXT NOT NULL, `manager_uid` TEXT NOT NULL, `related_mpo_uid` TEXT NOT NULL, `category` TEXT NOT NULL, `title` TEXT NOT NULL, `account_or_depot_name` TEXT NOT NULL, `details` TEXT NOT NULL, `priority` TEXT NOT NULL, `status` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, `sync_status` TEXT NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `team_meetings` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `cloud_id` TEXT NOT NULL, `company` TEXT NOT NULL, `manager_uid` TEXT NOT NULL, `title` TEXT NOT NULL, `meeting_type` TEXT NOT NULL, `date` TEXT NOT NULL, `attendee_mpo_uids_json` TEXT NOT NULL, `new_product_launches` TEXT NOT NULL, `promo_materials_distributed` TEXT NOT NULL, `strategy_notes` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `sync_status` TEXT NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `team_members_cache` (`uid` TEXT NOT NULL, `company` TEXT NOT NULL, `manager_uid` TEXT NOT NULL, `display_name` TEXT NOT NULL, `employee_id` TEXT NOT NULL, `territory` TEXT NOT NULL, `district` TEXT NOT NULL, `avatar_id` TEXT NOT NULL, `daily_rx_target` INTEGER NOT NULL, `active` INTEGER NOT NULL, `last_active_at` INTEGER, PRIMARY KEY(`uid`, `company`, `manager_uid`))")
        }
    }


    /** Create and populate the Room-managed external-content FTS4 index. */
    val MIGRATION_16_17 = object : Migration(16, 17) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS `medex_fts` USING FTS4(`brand_name` TEXT NOT NULL, `generic` TEXT NOT NULL, `company` TEXT NOT NULL, `type` TEXT NOT NULL, tokenize=porter, content=`medex_products`)")
            db.execSQL("INSERT INTO `medex_fts`(`medex_fts`) VALUES('rebuild')")
        }
    }


    /** Add FTS prefix indexes without touching the underlying catalogue or user data. */
    val MIGRATION_17_18 = object : Migration(17, 18) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP TABLE IF EXISTS `medex_fts`")
            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS `medex_fts` USING FTS4(`brand_name` TEXT NOT NULL, `generic` TEXT NOT NULL, `company` TEXT NOT NULL, `type` TEXT NOT NULL, tokenize=porter, content=`medex_products`, prefix=`2,3,4`)")
            db.execSQL("INSERT INTO `medex_fts`(`medex_fts`) VALUES('rebuild')")
        }
    }

    /**
     * Creates `doctors`, adds `prescriptions.doctor_id`, and backfills.
     *
     * The backfill is done in Kotlin over a cursor rather than in one `UPDATE ...
     * SELECT`, because the identity key has to be computed with exactly the same
     * rule the save path uses ([DoctorIdentity.keyOf]). Expressing that rule a
     * second time in SQL would mean two implementations of the thing the identity
     * depends on, and a migration whose notion of "same doctor" drifted from the
     * app's would split one doctor across two rows the first time a new
     * prescription was saved.
     */
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `doctors` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`identity_key` TEXT NOT NULL, " +
                    "`name` TEXT NOT NULL, " +
                    "`specialty` TEXT NOT NULL, " +
                    "`chamber` TEXT NOT NULL, " +
                    "`district` TEXT NOT NULL, " +
                    "`upazila` TEXT NOT NULL, " +
                    "`bmdc_no` TEXT NOT NULL)",
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_doctors_identity_key` " +
                    "ON `doctors` (`identity_key`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_doctors_name` ON `doctors` (`name`)",
            )
            // Nullable and with no default: the column is added to a populated
            // table, and NOT NULL without a default would fail on every existing
            // row. Rows the backfill cannot attribute stay null, which is also what
            // the web's own `doctor_id` allows.
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `doctor_id` INTEGER")

            backfillDoctors(db)
        }
    }

    /**
     * Adds `doctors.territory`.
     *
     * The doctor profile is the join target for the tiering and leaderboard
     * queries, and they read specialty / district / territory off it rather than
     * off the prescription row. `territory` was missed in v2 and the queries fell
     * back to `prescriptions.territory`, which under a `GROUP BY doctor` is
     * whichever row SQLite happened to scan last — a value that could change
     * between two runs of the same query. A profile column is one value per
     * doctor, so it is both correct and stable.
     *
     * `NOT NULL DEFAULT ''` rather than nullable: `ALTER TABLE ADD COLUMN` cannot
     * add a NOT NULL column to a populated table without a default, and every
     * other text column on this entity is non-null with `''` standing in for
     * unknown. The web's own columns are nullable, but there `None` and `''` are
     * the same value to every reader — the queries all wrap them in `IFNULL`.
     */
    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `doctors` ADD COLUMN `territory` TEXT NOT NULL DEFAULT ''",
            )
            backfillTerritory(db)
        }
    }

    /** Preserve historical audits without guessing which account owns them. */
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `user_id` TEXT NOT NULL DEFAULT 'legacy_user'")
        }
    }

    /** Preserve unattributed offline captures without assigning them to a user. */
    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `queued_scans` ADD COLUMN `user_id` TEXT NOT NULL DEFAULT 'legacy_user'")
        }
    }

    /** Profiles and targets from before account scoping remain unassigned. */
    val MIGRATION_5_6 = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `officer_profile_new` (" +
                "`user_id` TEXT NOT NULL, `company` TEXT NOT NULL, `employee_id` TEXT NOT NULL, " +
                "`full_name` TEXT NOT NULL, `role` TEXT NOT NULL, `division` TEXT NOT NULL, " +
                "`territory` TEXT NOT NULL, `portfolio` TEXT NOT NULL, PRIMARY KEY(`user_id`))")
            db.execSQL("INSERT INTO `officer_profile_new` (`user_id`, `company`, `employee_id`, `full_name`, `role`, `division`, `territory`, `portfolio`) " +
                "SELECT 'legacy_user', `company`, `employee_id`, `full_name`, `role`, `division`, `territory`, `portfolio` FROM `officer_profile` WHERE `id` = 1")
            db.execSQL("DROP TABLE `officer_profile`")
            db.execSQL("ALTER TABLE `officer_profile_new` RENAME TO `officer_profile`")
            db.execSQL("ALTER TABLE `brand_targets` ADD COLUMN `user_id` TEXT NOT NULL DEFAULT 'legacy_user'")
        }
    }

    /** Keep older team and report records unassigned instead of guessing ownership. */
    val MIGRATION_6_7 = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `doctor_targets` ADD COLUMN `user_id` TEXT NOT NULL DEFAULT 'legacy_user'")
            db.execSQL("ALTER TABLE `doctor_visits` ADD COLUMN `user_id` TEXT NOT NULL DEFAULT 'legacy_user'")
            db.execSQL("ALTER TABLE `error_reports` ADD COLUMN `user_id` TEXT NOT NULL DEFAULT 'legacy_user'")
        }
    }

    /** Pre-isolation doctors cannot safely be assigned to a specific account. */
    val MIGRATION_7_8 = object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `doctors` ADD COLUMN `user_id` TEXT NOT NULL DEFAULT 'legacy_user'")
        }
    }

    /** Old audits require an explicit migration before any cloud upload. */
    val MIGRATION_8_9 = object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `scan_id` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `sync_status` TEXT NOT NULL DEFAULT 'LOCAL_ONLY'")
        }
    }

    /** Existing pending rows lack a capture-time company and remain unrouteable. */
    val MIGRATION_9_10 = object : Migration(9, 10) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `company_id` TEXT NOT NULL DEFAULT ''")
        }
    }

    /** Uniqueness for cloud-restored UUIDs, without changing legacy blank IDs. */
    val MIGRATION_10_11 = object : Migration(10, 11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `restore_scan_id` TEXT")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_prescriptions_user_id_scan_id` ON `prescriptions` (`user_id`, `scan_id`)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_prescriptions_user_id_restore_scan_id` ON `prescriptions` (`user_id`, `restore_scan_id`)")
        }
    }

    /** Preserve all historical medicine rows; older matches have no recorded catalogue ID. */
    val MIGRATION_15_16 = object : Migration(15, 16) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE prescriptions ADD COLUMN metadata_synced INTEGER NOT NULL DEFAULT 0")
        }
    }

    val MIGRATION_14_15 = object : Migration(14, 15) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE prescriptions ADD COLUMN prescription_date TEXT")
        }
    }

    val MIGRATION_13_14 = object : Migration(13, 14) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `scanned_medicines` ADD COLUMN `medex_product_id` TEXT")
        }
    }

    /** Device-local approvals and deletion tombstones do not alter cloud records. */
    val MIGRATION_12_13 = object : Migration(12, 13) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `prescriptions` ADD COLUMN `duplicate_approved` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE TABLE IF NOT EXISTS `deleted_scan_tombstones` (`user_id` TEXT NOT NULL, `company_id` TEXT NOT NULL, `scan_id` TEXT NOT NULL, PRIMARY KEY(`user_id`, `company_id`, `scan_id`))")
        }
    }

    /** Preserve the previously recorded manufacturer before canonicalizing known aliases. */
    fun migration11To12(context: android.content.Context): Migration = object : Migration(11, 12) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `manufacturer_aliases` (`alias_string` TEXT NOT NULL COLLATE NOCASE, `canonical_company_id` TEXT NOT NULL, PRIMARY KEY(`alias_string`))")
            db.execSQL("ALTER TABLE `scanned_medicines` ADD COLUMN `raw_company_name` TEXT")
            ManufacturerAliases.seed(context, db)
            db.execSQL("UPDATE scanned_medicines SET raw_company_name = company_name")
            db.execSQL("""UPDATE scanned_medicines SET company_name =
                (SELECT canonical_company_id FROM manufacturer_aliases WHERE alias_string = TRIM(scanned_medicines.company_name) COLLATE NOCASE)
                WHERE EXISTS (SELECT 1 FROM manufacturer_aliases WHERE alias_string = TRIM(scanned_medicines.company_name) COLLATE NOCASE)""")
        }
    }

    /**
     * Fills `territory` from the most recent prescription that has one.
     *
     * The save path refreshes the profile on every scan from then on, so this is
     * only about making an existing database match what a fresh install would
     * have. Latest-first because the profile tracks the doctor's current
     * territory, not the first one ever recorded.
     *
     * A correlated subquery in one `UPDATE` would be shorter, but the rule above
     * is a statement about ordering that SQLite would have to re-derive per row;
     * a single pass with an in-memory map also keeps this consistent with
     * [backfillDoctors].
     */
    private fun backfillTerritory(db: SupportSQLiteDatabase) {
        val latest = HashMap<Long, String>()
        db.query(
            "SELECT doctor_id, territory FROM prescriptions " +
                "WHERE doctor_id IS NOT NULL ORDER BY created_at ASC",
        ).use { cursor ->
            val idIdx = cursor.getColumnIndex("doctor_id")
            val territoryIdx = cursor.getColumnIndex("territory")
            if (idIdx < 0 || territoryIdx < 0) return
            while (cursor.moveToNext()) {
                // Ascending order, so the last non-blank value seen for a doctor
                // is the one from their most recent prescription.
                val value = cursor.getString(territoryIdx)
                if (!value.isNullOrBlank()) latest[cursor.getLong(idIdx)] = value
            }
        }
        for ((doctorId, territory) in latest) {
            db.execSQL(
                "UPDATE `doctors` SET `territory` = ? WHERE `id` = ?",
                // Explicit type argument: the two bind values are a String and a
                // Long, and nothing here can confirm which common supertype Kotlin
                // would infer for them.
                arrayOf<Any?>(territory, doctorId),
            )
        }
    }

    /**
     * Attributes existing prescriptions to doctors.
     *
     * Reads the distinct doctor blocks, resolves each to an id, then writes the id
     * back onto the prescriptions it came from. The whole migration already runs
     * inside a transaction, so a failure here leaves the database at v1 rather
     * than half-migrated.
     *
     * Row by row rather than in bulk: the number of prescriptions on a handset is
     * small (this is a field officer's device, not the server), and a bulk path
     * would need the key rule in SQL again.
     */
    private fun backfillDoctors(db: SupportSQLiteDatabase) {
        // key -> doctors.id, so a doctor seen on twenty prescriptions is inserted
        // once and looked up in memory for the rest.
        val ids = HashMap<String, Long>()

        db.query(
            "SELECT id, doctor_name, doctor_bmdc_no, chamber, district, " +
                "doctor_specialty, upazila FROM prescriptions",
        ).use { cursor ->
            val idIdx = cursor.getColumnIndex("id")
            val nameIdx = cursor.getColumnIndex("doctor_name")
            val bmdcIdx = cursor.getColumnIndex("doctor_bmdc_no")
            val chamberIdx = cursor.getColumnIndex("chamber")
            val districtIdx = cursor.getColumnIndex("district")
            val specialtyIdx = cursor.getColumnIndex("doctor_specialty")
            val upazilaIdx = cursor.getColumnIndex("upazila")
            // A schema where these are absent means the table does not look like
            // this migration's `from` version, so skip rather than write garbage.
            if (idIdx < 0 || nameIdx < 0 || bmdcIdx < 0 || chamberIdx < 0 ||
                districtIdx < 0 || specialtyIdx < 0 || upazilaIdx < 0
            ) {
                return
            }

            while (cursor.moveToNext()) {
                val prescriptionId = cursor.getLong(idIdx)
                val name = cursor.getString(nameIdx)
                val bmdc = cursor.getString(bmdcIdx)
                val chamber = cursor.getString(chamberIdx)
                val district = cursor.getString(districtIdx)
                val specialty = cursor.getString(specialtyIdx)
                val upazila = cursor.getString(upazilaIdx)

                val key = DoctorIdentity.keyOf(name, bmdc, chamber, district) ?: continue

                val doctorId = ids[key] ?: run {
                    db.execSQL(
                        "INSERT OR IGNORE INTO `doctors` " +
                            "(`identity_key`, `name`, `specialty`, `chamber`, " +
                            "`district`, `upazila`, `bmdc_no`) VALUES (?, ?, ?, ?, ?, ?, ?)",
                        arrayOf(
                            key,
                            DoctorIdentity.displayName(name),
                            specialty.orEmpty(),
                            chamber.orEmpty(),
                            district.orEmpty(),
                            upazila.orEmpty(),
                            bmdc.orEmpty(),
                        ),
                    )
                    db.query(
                        "SELECT `id` FROM `doctors` WHERE `identity_key` = ? LIMIT 1",
                        arrayOf(key),
                    ).use { idCursor ->
                        if (!idCursor.moveToFirst()) return@run null
                        idCursor.getLong(0)
                    }?.also { ids[key] = it }
                } ?: continue

                db.execSQL(
                    "UPDATE `prescriptions` SET `doctor_id` = ? WHERE `id` = ?",
                    arrayOf(doctorId, prescriptionId),
                )
            }
        }
    }
}

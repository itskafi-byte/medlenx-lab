package com.medlenx.lab.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        DoctorEntity::class,
        PharmacyVisitEntity::class,
        DailyCallReportEntity::class,
        MpoTargetAllocationEntity::class,
        JointFieldworkEntity::class,
        AsmIssueEntity::class,
        TeamMeetingEntity::class,
        TeamMemberCacheEntity::class,

        MedexEntity::class,
        MedexFtsEntity::class,
        PrescriptionEntity::class,
        ScannedMedicineEntity::class,
        QueuedScanEntity::class,
        OfficerProfileEntity::class,
        BrandTargetEntity::class,
        DoctorTargetEntity::class,
        DoctorVisitEntity::class,
        ErrorReportEntity::class,
        ManufacturerAlias::class,
        DeletedScanTombstone::class,
    ],
    version = 20,
    exportSchema = false,
)
abstract class MedLenXDatabase : RoomDatabase() {

    abstract fun fieldWorkDao(): FieldWorkDao

    abstract fun manufacturerAliasDao(): ManufacturerAliasDao
    abstract fun doctorDao(): DoctorDao
    abstract fun medexDao(): MedexDao
    abstract fun prescriptionDao(): PrescriptionDao
    abstract fun queueDao(): QueueDao
    abstract fun profileDao(): ProfileDao
    abstract fun rsmDao(): RsmDao

    companion object {
        @Volatile private var instance: MedLenXDatabase? = null

        fun get(context: Context): MedLenXDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                MedLenXDatabase::class.java,
                "medlenx.db",
            )
                // Never silently wipe unsynced local data on an unknown schema.
                .addMigrations(Migrations.MIGRATION_1_2, Migrations.MIGRATION_2_3, Migrations.MIGRATION_3_4, Migrations.MIGRATION_4_5, Migrations.MIGRATION_5_6, Migrations.MIGRATION_6_7, Migrations.MIGRATION_7_8, Migrations.MIGRATION_8_9, Migrations.MIGRATION_9_10, Migrations.MIGRATION_10_11, Migrations.migration11To12(context.applicationContext), Migrations.MIGRATION_12_13, Migrations.MIGRATION_13_14, Migrations.MIGRATION_14_15, Migrations.MIGRATION_15_16, Migrations.MIGRATION_16_17, Migrations.MIGRATION_17_18, Migrations.MIGRATION_18_19, Migrations.MIGRATION_19_20)
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        ManufacturerAliases.seed(context.applicationContext, db)
                    }
                })
                .build()
                .also { instance = it }
        }
    }
}

package com.accend.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        UserEntity::class,
        ExerciseEntity::class,
        ExerciseProgressionEntity::class,
        ExerciseLogEntity::class,
        NutritionLogEntity::class,
        MeditationLogEntity::class,
        ScreenTimeLogEntity::class,
        DeepWorkLogEntity::class,
        ReadingLogEntity::class,
        DayLogEntity::class,
        MoneyTransactionEntity::class,
        SavingsMoveEntity::class,
        SkillLogEntity::class,
        WeightLogEntity::class,
        HeightLogEntity::class
    ],
    version = 2,
    exportSchema = false
)
@TypeConverters(AccendConverters::class)
abstract class AccendDatabase : RoomDatabase() {
    abstract fun userDao(): UserDao
    abstract fun exerciseDao(): ExerciseDao
    abstract fun exerciseLogDao(): ExerciseLogDao
    abstract fun nutritionDao(): NutritionDao
    abstract fun mindDao(): MindDao
    abstract fun dayLogDao(): DayLogDao
    abstract fun moneyDao(): MoneyDao
    abstract fun savingsDao(): SavingsDao
    abstract fun skillDao(): SkillDao
    abstract fun bodyDao(): BodyDao

    companion object {
        private const val DB_NAME = "accend_v2.db"

        /**
         * v1 -> v2 (custom training plan): adds EXP share + plan-window columns to exercise.
         * Column defaults MUST match the @ColumnInfo(defaultValue) on ExerciseEntity exactly.
         * Backfills expReward so each weekday's exercises sum to exactly the 150 EXP pool
         * (integer split, remainder units to the lowest orderInDay first).
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE exercise ADD COLUMN expReward INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE exercise ADD COLUMN createdOn TEXT NOT NULL DEFAULT '2000-01-01'")
                db.execSQL("ALTER TABLE exercise ADD COLUMN archivedOn TEXT")
                db.execSQL("ALTER TABLE exercise ADD COLUMN isCustom INTEGER NOT NULL DEFAULT 0")

                val idsByDay = mutableMapOf<Int, MutableList<Long>>()
                db.query(
                    "SELECT id, dayOfWeek FROM exercise ORDER BY dayOfWeek ASC, orderInDay ASC"
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        val dow = cursor.getInt(1)
                        idsByDay.getOrPut(dow) { mutableListOf() }.add(id)
                    }
                }
                idsByDay.values.forEach { ids ->
                    if (ids.isEmpty()) return@forEach
                    val base = 150 / ids.size
                    var remainder = 150 - base * ids.size
                    ids.forEach { id ->
                        val share = base + if (remainder > 0) {
                            remainder--
                            1
                        } else {
                            0
                        }
                        db.execSQL("UPDATE exercise SET expReward = $share WHERE id = $id")
                    }
                }
            }
        }

        fun create(context: Context): AccendDatabase =
            Room.databaseBuilder(context.applicationContext, AccendDatabase::class.java, DB_NAME)
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}

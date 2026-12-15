package dev.tehcmanmax.saynudge.data.db

import android.content.Context
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import dev.tehcmanmax.saynudge.domain.ReminderStatus

class SaynudgeTypeConverters {
    @TypeConverter
    fun statusToString(value: ReminderStatus): String = value.name

    @TypeConverter
    fun stringToStatus(raw: String): ReminderStatus =
        runCatching { ReminderStatus.valueOf(raw) }.getOrDefault(ReminderStatus.ACTIVE)
}

@Database(
    entities = [ReminderEntity::class, PendingCalendarDelete::class],
    version = 2,
    exportSchema = false
)
@TypeConverters(SaynudgeTypeConverters::class)
abstract class SaynudgeDatabase : RoomDatabase() {
    abstract fun reminderDao(): ReminderDao

    companion object {
        fun build(context: Context): SaynudgeDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                SaynudgeDatabase::class.java,
                "saynudge_reminders.db"
            ).addMigrations(object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE pending_calendar_deletes (eventId INTEGER NOT NULL PRIMARY KEY, calendarId INTEGER)")
                    db.execSQL("ALTER TABLE voice_reminders ADD COLUMN calendarId INTEGER")
                }
            }).build()
    }
}

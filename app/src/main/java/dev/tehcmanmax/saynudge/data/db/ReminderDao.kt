package dev.tehcmanmax.saynudge.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import dev.tehcmanmax.saynudge.domain.ReminderStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface ReminderDao {
    @Transaction
    suspend fun purge(rows: List<ReminderEntity>) {
        rows.forEach { row ->
            row.calendarEventId?.let { queueDelete(PendingCalendarDelete(it, row.calendarId)) }
        }
        deleteByIds(rows.map { it.id })
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun queueDelete(pending: PendingCalendarDelete)

    @Query("SELECT * FROM pending_calendar_deletes")
    suspend fun pendingDeletes(): List<PendingCalendarDelete>

    @Query("DELETE FROM pending_calendar_deletes WHERE eventId = :eventId")
    suspend fun finishDelete(eventId: Long)


    @Query(
        """
        SELECT * FROM voice_reminders
        WHERE status = :status
        ORDER BY COALESCE(notifyAtMillis, expiresAtMillis) ASC, createdAtMillis DESC
        """
    )
    fun observeByStatus(status: ReminderStatus): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM voice_reminders WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ReminderEntity?

    @Query("SELECT * FROM voice_reminders WHERE status = 'ACTIVE'")
    suspend fun getAllActive(): List<ReminderEntity>

    @Query("SELECT * FROM voice_reminders WHERE status = 'ACTIVE' AND expiresAtMillis <= :nowMillis")
    suspend fun findExpiredActive(nowMillis: Long): List<ReminderEntity>

    @Query("SELECT * FROM voice_reminders WHERE status = 'BINNED' AND purgeAtMillis IS NOT NULL AND purgeAtMillis <= :nowMillis")
    suspend fun findPurgeableBinned(nowMillis: Long): List<ReminderEntity>

    @Query("SELECT * FROM voice_reminders WHERE status = 'BINNED'")
    suspend fun getAllBinned(): List<ReminderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ReminderEntity): Long

    @Update
    suspend fun update(entity: ReminderEntity)

    @Query("DELETE FROM voice_reminders WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM voice_reminders WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)
}

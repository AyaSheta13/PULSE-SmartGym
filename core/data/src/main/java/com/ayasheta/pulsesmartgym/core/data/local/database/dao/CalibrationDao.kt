package com.ayasheta.pulsesmartgym.core.data.local.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.ayasheta.pulsesmartgym.core.data.local.database.entity.CalibrationRecordEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CalibrationDao {

    @Query(
        "SELECT * FROM scoped_calibrations " +
            "WHERE ownerId = :ownerId AND deviceId = :deviceId AND exerciseId = :exerciseId " +
            "ORDER BY calibratedAtEpochMs DESC LIMIT 1",
    )
    fun observeLatest(ownerId: String, deviceId: String, exerciseId: String): Flow<CalibrationRecordEntity?>

    @Query(
        "SELECT * FROM scoped_calibrations " +
            "WHERE ownerId = :ownerId AND deviceId = :deviceId AND exerciseId = :exerciseId " +
            "ORDER BY calibratedAtEpochMs DESC LIMIT 1",
    )
    suspend fun getLatest(ownerId: String, deviceId: String, exerciseId: String): CalibrationRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CalibrationRecordEntity)

    @Query("DELETE FROM scoped_calibrations WHERE ownerId = :ownerId AND deviceId = :deviceId AND exerciseId = :exerciseId")
    suspend fun deleteForExercise(ownerId: String, deviceId: String, exerciseId: String)

    @Query("DELETE FROM scoped_calibrations WHERE ownerId = :ownerId AND deviceId = :deviceId")
    suspend fun deleteForDevice(ownerId: String, deviceId: String)

    @Query("DELETE FROM scoped_calibrations WHERE ownerId = :ownerId")
    suspend fun deleteForOwner(ownerId: String)
}

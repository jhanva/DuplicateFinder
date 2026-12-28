package com.duplicatefinder.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.duplicatefinder.data.local.db.entities.ImageHashEntity

@Dao
interface ImageHashDao {
    @Query("SELECT * FROM image_hashes WHERE imageId IN (:imageIds)")
    suspend fun getByImageIds(imageIds: List<Long>): List<ImageHashEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ImageHashEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<ImageHashEntity>)

    @Query("DELETE FROM image_hashes WHERE imageId = :imageId")
    suspend fun deleteByImageId(imageId: Long)
}

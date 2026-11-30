package com.example.hybridpdf.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.hybridpdf.data.local.dao.DocumentDao
import com.example.hybridpdf.data.local.entity.DocumentEntity
import com.example.hybridpdf.data.local.entity.FolderEntity
import com.example.hybridpdf.data.local.entity.ViewerProfileEntity

@Database(
    entities = [
        DocumentEntity::class,
        ViewerProfileEntity::class,
        FolderEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "hybrid_pdf_viewer.db"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

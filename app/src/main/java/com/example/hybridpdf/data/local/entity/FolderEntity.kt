package com.example.hybridpdf.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

// SAF (Storage Access Framework) で選択・永続化されたフォルダ情報
@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey val treeUri: String,
    val displayName: String,
    val includeSubfolders: Boolean = true,
    val defaultReadingDirection: String = "RTL",
    val addedTimestamp: Long = System.currentTimeMillis()
)

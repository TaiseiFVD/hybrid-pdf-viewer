package com.example.hybridpdf.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

// ファイル/タイトル情報
@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey val uri: String,
    val title: String,
    val seriesId: String?,       // タイトル別グループID
    val volumeIndex: Int,        // 巻数
    val totalPages: Int,
    val lastReadPage: Int,
    val lastReadTimestamp: Long,
    val thumbnailPath: String?,
    val fileSize: Long = 0L,     // リスト詳細表示用のファイルサイズ（バイト）
    val folderUri: String = ""   // 所属するルートフォルダURI
)

package com.example.hybridpdf.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

// ファイルごとの個別表示設定
@Entity(tableName = "viewer_profiles")
data class ViewerProfileEntity(
    @PrimaryKey val documentUri: String,
    val readingDirection: String = "RTL", // "RTL", "LTR", "VERTICAL"
    val isSpreadEnabled: Boolean = true,  // 見開き有効化
    val isCoverOffset: Boolean = true,    // 表紙単独オフセット
    val rotationAngle: Int = 0,           // 全ページ共通の回転角度 (0, 90, 180, 270)
    val pageRotationsJson: String = "",   // ページ単位の90度回転オフセット ("pageIndex:angle,...")
    val zoomScale: Float = 1.0f,          // 拡大倍率
    val panOffsetX: Float = 0.0f,         // 拡大位置X
    val panOffsetY: Float = 0.0f,         // 拡大位置Y
    val isAutoCropEnabled: Boolean = false, // 余白トリミング（Phase 2）
    val manualCropMargin: Float = 0.0f,   // 手動トリミング率（0.0〜0.20）
    val pinnedPageIndex: Int = -1         // リファレンス用ピン留めページ番号（-1 = 未設定）
)

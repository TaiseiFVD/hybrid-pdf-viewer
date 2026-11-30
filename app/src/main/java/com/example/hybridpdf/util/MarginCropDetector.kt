package com.example.hybridpdf.util

import android.graphics.Bitmap
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 漫画・スキャン書籍の余白トリミング（Crop）処理ユーティリティ（仕様3.3-4）
 * - 自動トリミング: 周囲の白余白（高輝度ピクセル）を走査してコンテンツ領域のバウンディングボックスを自動検出
 * - 手動トリミング: 指定されたマージン率（0.0〜0.20）で上下左右を均等クリップ
 */
object MarginCropDetector {

    // 白余白とみなすRGB輝度しきい値 (0..255)
    private const val WHITE_THRESHOLD = 242
    // 最大トリミング率（誤検出でページ中央まで切り落とさないための安全上限: 各辺最大18%）
    private const val MAX_AUTO_CROP_RATIO = 0.18f

    /**
     * Bitmapからトリミング後の新しいBitmapを生成して返す。
     * 注意: 元のBitmapとは別のインスタンスを返す（またはトリミング不要な場合は元のBitmapをそのまま返す）。
     */
    fun applyCrop(
        source: Bitmap,
        isAutoCropEnabled: Boolean,
        manualCropMargin: Float
    ): Bitmap {
        val manual = manualCropMargin.coerceIn(0f, 0.22f)
        if (!isAutoCropEnabled && manual <= 0.001f) {
            return source
        }

        val w = source.width
        val h = source.height
        if (w < 32 || h < 32) return source

        val normRect = if (isAutoCropEnabled) {
            val autoRect = detectContentBoundsNormalized(source)
            // 手動マージンも設定されている場合はさらに内側へオフセット
            RectF(
                (autoRect.left + manual).coerceAtMost(0.40f),
                (autoRect.top + manual).coerceAtMost(0.40f),
                (autoRect.right - manual).coerceAtLeast(0.60f),
                (autoRect.bottom - manual).coerceAtLeast(0.60f)
            )
        } else {
            RectF(
                manual,
                manual,
                1f - manual,
                1f - manual
            )
        }

        val leftPx = (normRect.left * w).toInt().coerceIn(0, w - 16)
        val topPx = (normRect.top * h).toInt().coerceIn(0, h - 16)
        val rightPx = (normRect.right * w).toInt().coerceIn(leftPx + 16, w)
        val bottomPx = (normRect.bottom * h).toInt().coerceIn(topPx + 16, h)

        val cropW = rightPx - leftPx
        val cropH = bottomPx - topPx

        if (cropW >= w - 4 && cropH >= h - 4) {
            return source
        }

        return runCatching {
            Bitmap.createBitmap(source, leftPx, topPx, cropW, cropH)
        }.getOrDefault(source)
    }

    /**
     * ページの四辺から内側に向かってピクセルをサンプリングし、
     * 白余白を除いたコンテンツ矩形（0.0f..1.0f）を検出する。
     */
    fun detectContentBoundsNormalized(bitmap: Bitmap): RectF {
        val w = bitmap.width
        val h = bitmap.height
        val stepX = max(1, w / 120)
        val stepY = max(1, h / 160)

        val maxLeftPx = (w * MAX_AUTO_CROP_RATIO).toInt()
        val maxTopPx = (h * MAX_AUTO_CROP_RATIO).toInt()
        val minRightPx = (w * (1f - MAX_AUTO_CROP_RATIO)).toInt()
        val minBottomPx = (h * (1f - MAX_AUTO_CROP_RATIO)).toInt()

        // 上端の余白走査
        var topBound = 0
        topLoop@ for (y in 0 until maxTopPx step stepY) {
            var nonWhiteCount = 0
            for (x in (w / 10) until (w * 9 / 10) step stepX) {
                if (!isWhitePixel(bitmap.getPixel(x, y))) {
                    nonWhiteCount++
                    if (nonWhiteCount >= 2) {
                        topBound = max(0, y - stepY)
                        break@topLoop
                    }
                }
            }
            topBound = y
        }

        // 下端の余白走査
        var bottomBound = h
        bottomLoop@ for (y in (h - 1) downTo minBottomPx step stepY) {
            var nonWhiteCount = 0
            for (x in (w / 10) until (w * 9 / 10) step stepX) {
                if (!isWhitePixel(bitmap.getPixel(x, y))) {
                    nonWhiteCount++
                    if (nonWhiteCount >= 2) {
                        bottomBound = min(h, y + stepY)
                        break@bottomLoop
                    }
                }
            }
            bottomBound = y
        }

        // 左端の余白走査
        var leftBound = 0
        leftLoop@ for (x in 0 until maxLeftPx step stepX) {
            var nonWhiteCount = 0
            for (y in (h / 10) until (h * 9 / 10) step stepY) {
                if (!isWhitePixel(bitmap.getPixel(x, y))) {
                    nonWhiteCount++
                    if (nonWhiteCount >= 2) {
                        leftBound = max(0, x - stepX)
                        break@leftLoop
                    }
                }
            }
            leftBound = x
        }

        // 右端の余白走査
        var rightBound = w
        rightLoop@ for (x in (w - 1) downTo minRightPx step stepX) {
            var nonWhiteCount = 0
            for (y in (h / 10) until (h * 9 / 10) step stepY) {
                if (!isWhitePixel(bitmap.getPixel(x, y))) {
                    nonWhiteCount++
                    if (nonWhiteCount >= 2) {
                        rightBound = min(w, x + stepX)
                        break@rightLoop
                    }
                }
            }
            rightBound = x
        }

        return RectF(
            leftBound.toFloat() / w.toFloat(),
            topBound.toFloat() / h.toFloat(),
            rightBound.toFloat() / w.toFloat(),
            bottomBound.toFloat() / h.toFloat()
        )
    }

    private fun isWhitePixel(argb: Int): Boolean {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return r >= WHITE_THRESHOLD && g >= WHITE_THRESHOLD && b >= WHITE_THRESHOLD
    }

    /**
     * 見開きスキャンページを中央 50:50 固定で左半分または右半分に切り出す。
     */
    fun cropPageHalf(
        source: Bitmap,
        pageHalf: SpreadPageCalculator.PageHalf
    ): Bitmap {
        if (pageHalf == SpreadPageCalculator.PageHalf.FULL) return source
        val w = source.width
        val h = source.height
        if (w < 16 || h < 16) return source

        val splitX = (w / 2).coerceIn(8, w - 8)
        val leftPx = if (pageHalf == SpreadPageCalculator.PageHalf.LEFT_HALF) 0 else splitX
        val cropW = if (pageHalf == SpreadPageCalculator.PageHalf.LEFT_HALF) splitX else (w - splitX)

        return runCatching {
            Bitmap.createBitmap(source, leftPx, 0, cropW.coerceAtLeast(1), h)
        }.getOrDefault(source)
    }
}

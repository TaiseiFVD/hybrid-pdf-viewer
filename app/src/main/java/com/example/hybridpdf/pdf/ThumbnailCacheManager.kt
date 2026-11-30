package com.example.hybridpdf.pdf

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * 初回フォルダ読み込み時に、各ファイルの1ページ目を低解像度WebP（300x400程度）として
 * アプリ内部ストレージにキャッシュするマネージャー。
 * 一覧表示時はPDF自体を開かず、このキャッシュ画像のみをロードして高速スクロールを維持する。
 */
class ThumbnailCacheManager(private val context: Context) {

    private val cacheDir: File by lazy {
        File(context.filesDir, "thumbnails_webp").apply {
            if (!exists()) mkdirs()
        }
    }

    companion object {
        private const val THUMB_WIDTH = 300
        private const val THUMB_HEIGHT = 400
        private const val WEBP_QUALITY = 80
    }

    /**
     * URIに対応するキャッシュ済みWebPファイルパスを返す（存在する場合のみ）
     */
    fun getExistingThumbnailPath(uriString: String): String? {
        val file = getCacheFileForUri(uriString)
        return if (file.exists() && file.length() > 0L) file.absolutePath else null
    }

    /**
     * PDFの総ページ数と1ページ目のWebPサムネイル（300x400）を生成・保存する。
     * 既にキャッシュが存在する場合は再生成をスキップし、総ページ数のみ迅速に取得する。
     */
    suspend fun extractPageCountAndGenerateThumbnail(uri: Uri): Pair<Int, String?> =
        withContext(Dispatchers.IO) {
            val uriString = uri.toString()
            val targetFile = getCacheFileForUri(uriString)

            PdfRenderSession.open(context, uri)?.use { session ->
                val count = session.pageCount
                if (targetFile.exists() && targetFile.length() > 0L) {
                    return@withContext count to targetFile.absolutePath
                }

                if (count > 0) {
                    val bitmap = session.renderPage(
                        pageIndex = 0,
                        targetWidthPx = THUMB_WIDTH,
                        targetHeightPx = THUMB_HEIGHT,
                        rotationAngle = 0,
                        maxDimensionPx = THUMB_HEIGHT
                    )
                    if (bitmap != null) {
                        try {
                            FileOutputStream(targetFile).use { out ->
                                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    Bitmap.CompressFormat.WEBP_LOSSY
                                } else {
                                    @Suppress("DEPRECATION")
                                    Bitmap.CompressFormat.WEBP
                                }
                                bitmap.compress(format, WEBP_QUALITY, out)
                                out.flush()
                            }
                        } finally {
                            // OOM防止のため保存完了後ただちにBitmapを解放
                            bitmap.recycle()
                        }
                        return@withContext count to targetFile.absolutePath
                    }
                }
                count to null
            } ?: (0 to null)
        }

    /**
     * ファイルリネームやフォルダ間移動時に、既存のサムネイルキャッシュファイルを新URI用にリネームして引き継ぐ
     */
    fun migrateThumbnailForUriChange(oldUriString: String, newUriString: String): String? {
        val oldFile = getCacheFileForUri(oldUriString)
        val newFile = getCacheFileForUri(newUriString)
        if (!oldFile.exists()) {
            return if (newFile.exists()) newFile.absolutePath else null
        }
        return if (oldFile.renameTo(newFile)) {
            newFile.absolutePath
        } else {
            runCatching {
                oldFile.copyTo(newFile, overwrite = true)
                oldFile.delete()
                newFile.absolutePath
            }.getOrNull()
        }
    }

    /**
     * ファイル削除時に、対応するサムネイルキャッシュを即座に削除してストレージ圧迫を防ぐ
     */
    fun deleteThumbnailForUri(uriString: String) {
        runCatching {
            val file = getCacheFileForUri(uriString)
            if (file.exists()) {
                file.delete()
            }
        }
    }

    /**
     * 自動ガベージコレクション（孤立キャッシュ掃除）：
     * 現在DBに存在する有効なURI一覧 [validUris] に紐づかない孤立WebPサムネイルファイルを一括削除し、
     * ストレージ圧迫を防止する。
     */
    fun pruneOrphanThumbnails(validUris: Set<String>): Int {
        return runCatching {
            val validFileNames = validUris.mapTo(HashSet(validUris.size)) { uri ->
                "thumb_${sha256Hex(uri)}.webp"
            }
            var deletedCount = 0
            cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name !in validFileNames) {
                    if (file.delete()) {
                        deletedCount++
                    }
                }
            }
            deletedCount
        }.getOrDefault(0)
    }

    private fun getCacheFileForUri(uriString: String): File {
        val hash = sha256Hex(uriString)
        return File(cacheDir, "thumb_$hash.webp")
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }
}

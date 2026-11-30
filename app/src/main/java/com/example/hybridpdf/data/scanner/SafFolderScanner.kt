package com.example.hybridpdf.data.scanner

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.example.hybridpdf.data.smb.SmbClientManager
import com.example.hybridpdf.util.NaturalOrderComparator
import com.example.hybridpdf.util.SeriesGroupingParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * SAF (Storage Access Framework) の DocumentTree URI および NAS (SMB) ネットワークフォルダ配下を走査し、
 * PDF・画像ファイル一覧を取得するスキャナ。
 */
class SafFolderScanner(private val context: Context) {

    data class ScannedPdfItem(
        val uri: Uri,
        val fileName: String,
        val title: String,
        val seriesId: String,
        val volumeIndex: Int,
        val fileSize: Long,
        val lastModified: Long,
        val parentFolderKey: String
    )

    suspend fun scanFolder(
        treeUri: Uri,
        includeSubfolders: Boolean
    ): List<ScannedPdfItem> = withContext(Dispatchers.IO) {
        if (SmbClientManager.isSmbUri(treeUri)) {
            return@withContext SmbClientManager.scanFolder(
                context = context,
                smbFolderUrl = treeUri.toString(),
                includeSubfolders = includeSubfolders
            )
        }

        val resolver = context.contentResolver
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val results = mutableListOf<ScannedPdfItem>()

        traverseDirectory(
            resolver = resolver,
            treeUri = treeUri,
            parentDocId = rootDocId,
            parentPathKey = rootDocId,
            includeSubfolders = includeSubfolders,
            outList = results
        )

        // 自然順ソート（vol_1 -> vol_2 -> vol_10）で返却
        results.sortedWith { a, b ->
            NaturalOrderComparator.compare(a.title, b.title)
        }
    }

    /**
     * ツリーURIの表示名（フォルダ名）を取得する
     */
    fun resolveFolderDisplayName(treeUri: Uri): String {
        if (SmbClientManager.isSmbUri(treeUri)) {
            return SmbClientManager.resolveDisplayName(treeUri.toString())
        }
        return runCatching {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)
                } else null
            } ?: docId.substringAfterLast(':').ifBlank { treeUri.lastPathSegment ?: "フォルダ" }
        }.getOrElse {
            treeUri.lastPathSegment ?: "フォルダ"
        }
    }

    private fun traverseDirectory(
        resolver: ContentResolver,
        treeUri: Uri,
        parentDocId: String,
        parentPathKey: String,
        includeSubfolders: Boolean,
        outList: MutableList<ScannedPdfItem>
    ) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        val subdirectories = mutableListOf<Pair<String, String>>()

        runCatching {
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                val modCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idCol) ?: continue
                    val displayName = cursor.getString(nameCol) ?: continue
                    val mimeType = cursor.getString(mimeCol) ?: ""
                    val size = if (cursor.isNull(sizeCol)) 0L else cursor.getLong(sizeCol)
                    val lastMod = if (cursor.isNull(modCol)) 0L else cursor.getLong(modCol)

                    if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (includeSubfolders && !displayName.startsWith(".")) {
                            subdirectories.add(docId to "$parentPathKey/$displayName")
                        }
                    } else if (isSupportedDocumentFile(displayName, mimeType)) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        val parsed = SeriesGroupingParser.parse(
                            fileName = displayName,
                            parentFolderKey = parentPathKey
                        )
                        outList.add(
                            ScannedPdfItem(
                                uri = docUri,
                                fileName = displayName,
                                title = parsed.cleanTitle,
                                seriesId = parsed.seriesId,
                                volumeIndex = parsed.volumeIndex,
                                fileSize = size,
                                lastModified = lastMod,
                                parentFolderKey = parentPathKey
                            )
                        )
                    }
                }
            }
        }

        // サブフォルダも自然順で走査
        subdirectories
            .sortedWith { a, b -> NaturalOrderComparator.compare(a.second, b.second) }
            .forEach { (subDocId, subPathKey) ->
                traverseDirectory(
                    resolver = resolver,
                    treeUri = treeUri,
                    parentDocId = subDocId,
                    parentPathKey = subPathKey,
                    includeSubfolders = includeSubfolders,
                    outList = outList
                )
            }
    }

    companion object {
        val SUPPORTED_EXTENSIONS = setOf("pdf", "jpg", "jpeg", "png", "bmp", "webp")

        private val SUPPORTED_MIME_TYPES = setOf(
            "application/pdf",
            "image/jpeg",
            "image/jpg",
            "image/png",
            "image/bmp",
            "image/x-ms-bmp",
            "image/webp"
        )

        fun isSupportedDocumentFile(displayName: String, mimeType: String = ""): Boolean {
            if (SUPPORTED_MIME_TYPES.any { it.equals(mimeType, ignoreCase = true) }) {
                return true
            }
            val ext = displayName.substringAfterLast('.', "").lowercase()
            return ext in SUPPORTED_EXTENSIONS
        }
    }
}

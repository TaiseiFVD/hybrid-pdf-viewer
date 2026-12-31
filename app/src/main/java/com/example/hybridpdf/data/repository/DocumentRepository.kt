package com.example.hybridpdf.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.hybridpdf.data.local.dao.DocumentDao
import com.example.hybridpdf.data.local.entity.DocumentEntity
import com.example.hybridpdf.data.local.entity.FolderEntity
import com.example.hybridpdf.data.local.entity.ViewerProfileEntity
import com.example.hybridpdf.data.scanner.SafFolderScanner
import com.example.hybridpdf.data.smb.SmbClientManager
import com.example.hybridpdf.pdf.ThumbnailCacheManager
import com.example.hybridpdf.util.NaturalOrderComparator
import com.example.hybridpdf.util.SeriesGroupingParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * ファイル管理・シリーズスタック・読書履歴・表示プロファイルを統合管理するリポジトリ
 */
class DocumentRepository(
    private val context: Context,
    private val documentDao: DocumentDao,
    private val folderScanner: SafFolderScanner,
    private val thumbnailCacheManager: ThumbnailCacheManager
) {
    fun observeAllDocuments(): Flow<List<DocumentEntity>> = documentDao.observeAllDocuments()

    fun observeFolders(): Flow<List<FolderEntity>> = documentDao.observeFolders()

    fun observeViewerProfile(documentUri: String): Flow<ViewerProfileEntity?> =
        documentDao.observeViewerProfile(documentUri)

    suspend fun getDocumentByUri(uri: String): DocumentEntity? =
        documentDao.getDocumentByUri(uri)

    /**
     * 同一シリーズ内の全巻リストを巻数順＋自然順で取得（巻跨ぎ遷移・スタック展開用）
     */
    suspend fun getSeriesVolumes(seriesId: String): List<DocumentEntity> {
        val raw = documentDao.getDocumentsBySeriesId(seriesId)
        return raw.sortedWith { a, b ->
            val volCmp = a.volumeIndex.compareTo(b.volumeIndex)
            if (volCmp != 0) volCmp else NaturalOrderComparator.compare(a.title, b.title)
        }
    }

    /**
     * SAF ACTION_OPEN_DOCUMENT_TREE で選択されたフォルダの永続権限を取得し、DBへ登録後にスキャンを実行
     */
    suspend fun registerFolderAndScan(
        treeUri: Uri,
        includeSubfolders: Boolean = true,
        defaultDirection: String = "RTL",
        onProgress: (current: Int, total: Int, currentTitle: String) -> Unit = { _, _, _ -> }
    ) = withContext(Dispatchers.IO) {
        runCatching {
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, takeFlags)
        }.onFailure {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }

        val folderName = folderScanner.resolveFolderDisplayName(treeUri)
        val folderEntity = FolderEntity(
            treeUri = treeUri.toString(),
            displayName = folderName,
            includeSubfolders = includeSubfolders,
            defaultReadingDirection = defaultDirection,
            addedTimestamp = System.currentTimeMillis()
        )
        documentDao.upsertFolder(folderEntity)
        scanSingleFolder(folderEntity, onProgress)
    }

    /**
     * NAS (SMB) ネットワーク共有フォルダ（例: "smb://192.168.1.10/share/"）を登録してスキャンを実行
     */
    suspend fun registerSmbFolderAndScan(
        rawSmbUrl: String,
        username: String = "",
        password: String = "",
        domain: String = "",
        includeSubfolders: Boolean = true,
        defaultDirection: String = "RTL",
        onProgress: (current: Int, total: Int, currentTitle: String) -> Unit = { _, _, _ -> }
    ): Result<FolderEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val normalizedUrl = SmbClientManager.normalizeSmbFolderUrl(rawSmbUrl)
            SmbClientManager.saveCredentialsForUrl(
                context = context,
                smbUrl = normalizedUrl,
                credentials = SmbClientManager.SmbCredentials(
                    username = username,
                    password = password,
                    domain = domain
                )
            )
            // 接続・読み取り確認
            SmbClientManager.verifyConnection(context, normalizedUrl).getOrThrow()

            val folderName = SmbClientManager.resolveDisplayName(normalizedUrl)
            val folderEntity = FolderEntity(
                treeUri = normalizedUrl,
                displayName = folderName,
                includeSubfolders = includeSubfolders,
                defaultReadingDirection = defaultDirection,
                addedTimestamp = System.currentTimeMillis()
            )
            documentDao.upsertFolder(folderEntity)
            scanSingleFolder(folderEntity, onProgress)
            folderEntity
        }
    }

    /**
     * 単一PDFファイル（ACTION_OPEN_DOCUMENT または外部Intent）を登録・オープン準備する
     */
    suspend fun registerSinglePdfUri(uri: Uri): DocumentEntity = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val existing = documentDao.getDocumentByUri(uri.toString())
        if (existing != null && existing.totalPages > 0) {
            return@withContext existing
        }

        var fileName = uri.lastPathSegment ?: "Document.pdf"
        var fileSize = 0L
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        fileName = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        fileSize = cursor.getLong(sizeIdx)
                    }
                }
            }
        }

        val parsed = SeriesGroupingParser.parse(fileName, "standalone")
        val (pageCount, thumbPath) = thumbnailCacheManager.extractPageCountAndGenerateThumbnail(uri)
        val entity = DocumentEntity(
            uri = uri.toString(),
            title = parsed.cleanTitle,
            seriesId = parsed.seriesId,
            volumeIndex = parsed.volumeIndex,
            totalPages = pageCount,
            lastReadPage = existing?.lastReadPage ?: 0,
            lastReadTimestamp = existing?.lastReadTimestamp ?: 0L,
            thumbnailPath = thumbPath,
            fileSize = fileSize,
            folderUri = "standalone"
        )
        documentDao.upsertDocument(entity)
        entity
    }

    /**
     * 登録済みの全フォルダを再スキャンする
     */
    suspend fun refreshAllFolders(
        onProgress: (current: Int, total: Int, currentTitle: String) -> Unit = { _, _, _ -> }
    ) = withContext(Dispatchers.IO) {
        val folders = documentDao.getFolders()
        for (folder in folders) {
            scanSingleFolder(folder, onProgress)
        }
    }

    /**
     * サブフォルダ再帰探索のON/OFFを切り替えて再スキャンする
     */
    suspend fun toggleFolderSubfolders(
        folder: FolderEntity,
        includeSubfolders: Boolean,
        onProgress: (current: Int, total: Int, currentTitle: String) -> Unit = { _, _, _ -> }
    ) = withContext(Dispatchers.IO) {
        val updated = folder.copy(includeSubfolders = includeSubfolders)
        documentDao.upsertFolder(updated)
        scanSingleFolder(updated, onProgress)
    }

    suspend fun removeFolder(treeUri: String) = withContext(Dispatchers.IO) {
        val docsInFolder = documentDao.getAllDocuments().filter { it.folderUri == treeUri }
        docsInFolder.forEach { doc ->
            thumbnailCacheManager.deleteThumbnailForUri(doc.uri)
        }
        documentDao.deleteDocumentsByFolder(treeUri)
        documentDao.deleteFolder(treeUri)
        runStorageGarbageCollection()
    }

    /**
     * 孤立した表示プロファイルレコード、孤立WebPサムネイルキャッシュ、およびSMB一時キャッシュを一括掃除する自動ガベージコレクション
     */
    suspend fun runStorageGarbageCollection() = withContext(Dispatchers.IO) {
        runCatching {
            documentDao.pruneOrphanViewerProfiles()
            val validUris = documentDao.getAllDocuments().mapTo(HashSet()) { it.uri }
            thumbnailCacheManager.pruneOrphanThumbnails(validUris)
            SmbClientManager.pruneOrphanSmbCache(context, validUris)
        }
    }

    private suspend fun scanSingleFolder(
        folder: FolderEntity,
        onProgress: (current: Int, total: Int, currentTitle: String) -> Unit
    ) {
        val treeUri = Uri.parse(folder.treeUri)
        val scannedItems = folderScanner.scanFolder(
            treeUri = treeUri,
            includeSubfolders = folder.includeSubfolders
        )

        val existingDocsByUri = documentDao.getAllDocuments()
            .filter { it.folderUri == folder.treeUri }
            .associateBy { it.uri }

        val scannedUriSet = scannedItems.map { it.uri.toString() }.toSet()
        val removedUris = existingDocsByUri.keys.filter { it !in scannedUriSet }

        // =====================================================================
        // スマート引き継ぎ（外部ファイラー等でのリネーム・フォルダ移動の自動追跡）
        // 消えた旧URI群 (removedUris) と 新規出現したURI群を照合し、
        // レジューム位置・表示プロファイル・WebPサムネイルキャッシュを自動移行する。
        // =====================================================================
        val migratedOldDocByNewUri = mutableMapOf<String, DocumentEntity>()
        if (removedUris.isNotEmpty()) {
            val availableRemovedDocs = removedUris.mapNotNull { existingDocsByUri[it] }.toMutableList()
            val newlyAppearedItems = scannedItems.filter { it.uri.toString() !in existingDocsByUri }

            // Pass 1: タイトル完全一致 ＆ ファイルサイズ一致（別サブフォルダへの移動）
            for (newItem in newlyAppearedItems) {
                val newUriStr = newItem.uri.toString()
                val match = availableRemovedDocs.firstOrNull { oldDoc ->
                    oldDoc.title.equals(newItem.title, ignoreCase = true) &&
                        (oldDoc.fileSize <= 0L || newItem.fileSize <= 0L || oldDoc.fileSize == newItem.fileSize)
                }
                if (match != null) {
                    migratedOldDocByNewUri[newUriStr] = match
                    availableRemovedDocs.remove(match)
                }
            }

            // Pass 2: ファイルサイズ完全一致（外部ファイラーでのファイル名変更・リネーム）
            for (newItem in newlyAppearedItems) {
                val newUriStr = newItem.uri.toString()
                if (newUriStr in migratedOldDocByNewUri || newItem.fileSize <= 0L) continue

                val sizeCandidates = availableRemovedDocs.filter { it.fileSize == newItem.fileSize }
                val bestCandidate = when {
                    sizeCandidates.size == 1 -> sizeCandidates.first()
                    sizeCandidates.size > 1 -> {
                        // 同一親フォルダまたは巻数が一致する候補を優先
                        sizeCandidates.firstOrNull {
                            it.seriesId?.substringBefore("::", "") == newItem.parentFolderKey
                        } ?: sizeCandidates.firstOrNull {
                            it.volumeIndex == newItem.volumeIndex
                        } ?: sizeCandidates.first()
                    }
                    else -> null
                }
                if (bestCandidate != null) {
                    migratedOldDocByNewUri[newUriStr] = bestCandidate
                    availableRemovedDocs.remove(bestCandidate)
                }
            }

            // マッチしたペアの ViewerProfile と WebP サムネイルキャッシュを新URIへ移行
            for ((newUriStr, oldDoc) in migratedOldDocByNewUri) {
                thumbnailCacheManager.migrateThumbnailForUriChange(oldDoc.uri, newUriStr)
                val oldProfile = documentDao.getViewerProfile(oldDoc.uri)
                if (oldProfile != null && oldDoc.uri != newUriStr) {
                    documentDao.upsertViewerProfile(oldProfile.copy(documentUri = newUriStr))
                }
            }

            // 引き継がれずに純粋に削除されたファイルのサムネイルキャッシュを即時削除
            val migratedOldUriSet = migratedOldDocByNewUri.values.map { it.uri }.toSet()
            removedUris.forEach { oldUri ->
                if (oldUri !in migratedOldUriSet) {
                    thumbnailCacheManager.deleteThumbnailForUri(oldUri)
                }
            }

            documentDao.deleteViewerProfilesByUris(removedUris)
            documentDao.deleteDocumentsByUris(removedUris)
        }

        // 1段階目: ファイル一覧を即座にDBへ反映（既存キャッシュまたはスマート引き継ぎ元があれば引き継ぐ）
        val initialEntities = scannedItems.map { item ->
            val uriStr = item.uri.toString()
            val prev = existingDocsByUri[uriStr] ?: migratedOldDocByNewUri[uriStr]
            val cachedThumb = thumbnailCacheManager.getExistingThumbnailPath(uriStr)
                ?: prev?.thumbnailPath?.takeIf { java.io.File(it).exists() }
            DocumentEntity(
                uri = uriStr,
                title = item.title,
                seriesId = item.seriesId,
                volumeIndex = item.volumeIndex,
                totalPages = prev?.totalPages ?: 0,
                lastReadPage = prev?.lastReadPage ?: 0,
                lastReadTimestamp = prev?.lastReadTimestamp ?: 0L,
                thumbnailPath = cachedThumb,
                fileSize = item.fileSize,
                folderUri = folder.treeUri
            )
        }
        documentDao.upsertDocuments(initialEntities)

        // 2段階目: 未生成のサムネイル・総ページ数を順番に抽出してWebPキャッシュ生成
        val itemsNeedingExtraction = initialEntities.filter {
            it.totalPages <= 0 || it.thumbnailPath == null
        }
        val totalToExtract = itemsNeedingExtraction.size
        itemsNeedingExtraction.forEachIndexed { index, doc ->
            onProgress(index + 1, totalToExtract, doc.title)
            val (pages, thumbPath) = thumbnailCacheManager.extractPageCountAndGenerateThumbnail(
                Uri.parse(doc.uri)
            )
            documentDao.updateMetadata(
                uri = doc.uri,
                totalPages = pages,
                thumbnailPath = thumbPath
            )
        }

        // 3段階目: 孤立したViewerProfileやサムネイルキャッシュを一括掃除（自動GC）
        runStorageGarbageCollection()
    }

    /**
     * 読書位置（最終閲覧ページ・最終閲覧日時）を保存
     * 画面を閉じる直前の呼び出しでも確実にDBへ書き込まれるよう NonCancellable を適用
     */
    suspend fun saveReadingProgress(
        uri: String,
        pageIndex: Int,
        timestamp: Long = System.currentTimeMillis()
    ) =
        withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
            documentDao.updateReadingProgress(
                uri = uri,
                lastReadPage = pageIndex.coerceAtLeast(0),
                timestamp = timestamp
            )
        }

    /**
     * ファイルごとの表示プロファイルを取得（未作成の場合はフォルダまたはアプリのデフォルトで初期化）
     */
    suspend fun getOrCreateViewerProfile(documentUri: String): ViewerProfileEntity =
        withContext(Dispatchers.IO) {
            val existing = documentDao.getViewerProfile(documentUri)
            if (existing != null) return@withContext existing

            val doc = documentDao.getDocumentByUri(documentUri)
            val folderDefaultDir = if (doc != null && doc.folderUri.isNotBlank()) {
                documentDao.getFolders().firstOrNull { it.treeUri == doc.folderUri }?.defaultReadingDirection
            } else null

            val created = ViewerProfileEntity(
                documentUri = documentUri,
                readingDirection = folderDefaultDir ?: "RTL",
                isSpreadEnabled = true,
                isCoverOffset = true,
                rotationAngle = 0
            )
            documentDao.upsertViewerProfile(created)
            created
        }

    suspend fun updateViewerProfile(profile: ViewerProfileEntity) = withContext(Dispatchers.IO) {
        documentDao.upsertViewerProfile(profile)
    }

    // =========================================================================
    // 軽量ファイラー機能（リネーム・フォルダ新規作成・フォルダ間移動・削除）
    // 操作と同時に DB（DocumentEntity / ViewerProfileEntity）と WebP キャッシュを引き継ぐ
    // =========================================================================

    /**
     * PDFファイルのリネーム（レジューム・表示設定・サムネイルをそのまま新URIへ引き継ぎ）
     */
    suspend fun renamePdfDocument(
        doc: DocumentEntity,
        newNameWithoutOrWithExt: String
    ): Result<DocumentEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = newNameWithoutOrWithExt.trim()
            require(trimmed.isNotEmpty()) { "ファイル名が空です" }
            val oldUri = Uri.parse(doc.uri)
            val originalExt = extractFileExtension(oldUri)
            val typedExt = trimmed.substringAfterLast('.', "").lowercase()
            val newFileName = if (typedExt in SafFolderScanner.SUPPORTED_EXTENSIONS) {
                trimmed
            } else {
                "$trimmed.$originalExt"
            }

            val newUriStr = if (SmbClientManager.isSmbUri(doc.uri)) {
                SmbClientManager.renameSmbFile(context, doc.uri, newFileName)
            } else {
                val newUri = DocumentsContract.renameDocument(
                    context.contentResolver,
                    oldUri,
                    newFileName
                ) ?: error("ファイルのリネームに失敗しました")
                newUri.toString()
            }

            val parentFolderKey = doc.seriesId?.substringBefore("::", "") ?: ""
            val parsed = SeriesGroupingParser.parse(newFileName, parentFolderKey)
            val migratedThumb = thumbnailCacheManager.migrateThumbnailForUriChange(doc.uri, newUriStr)

            val updatedDoc = doc.copy(
                uri = newUriStr,
                title = parsed.cleanTitle,
                seriesId = parsed.seriesId,
                volumeIndex = parsed.volumeIndex,
                thumbnailPath = migratedThumb ?: doc.thumbnailPath
            )

            // ViewerProfile（開き方向・回転・見開き等の設定）も新URIへ移行
            val oldProfile = documentDao.getViewerProfile(doc.uri)
            if (oldProfile != null) {
                documentDao.upsertViewerProfile(oldProfile.copy(documentUri = newUriStr))
                if (doc.uri != newUriStr) {
                    documentDao.deleteViewerProfileByUri(doc.uri)
                }
            }

            if (doc.uri != newUriStr) {
                documentDao.deleteDocumentByUri(doc.uri)
            }
            documentDao.upsertDocument(updatedDoc)
            updatedDoc
        }
    }

    /**
     * PDFファイルを同じルートフォルダ配下の別サブフォルダへ移動（レジューム・設定・サムネイルを引き継ぎ）
     * @param targetRelativePath 移動先サブフォルダの相対パス（"" の場合はルートフォルダ直下）
     */
    suspend fun movePdfDocumentToRelativeFolder(
        doc: DocumentEntity,
        targetRelativePath: String
    ): Result<DocumentEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val treeUriStr = doc.folderUri.takeIf { it.isNotBlank() && it != "standalone" }
                ?: documentDao.getFolders().firstOrNull()?.treeUri
                ?: error("移動先のルートフォルダが見つかりません")

            val sourceUri = Uri.parse(doc.uri)
            val cleanTargetRel = targetRelativePath.trim('/')

            val (movedUriStr, targetParentKey) = if (SmbClientManager.isSmbUri(treeUriStr)) {
                val rootClean = treeUriStr.trimEnd('/')
                val targetFolderUrl = if (cleanTargetRel.isEmpty()) {
                    rootClean
                } else {
                    "$rootClean/$cleanTargetRel"
                }
                val newUrl = SmbClientManager.moveSmbFile(context, doc.uri, targetFolderUrl)
                newUrl to targetFolderUrl
            } else {
                val treeUri = Uri.parse(treeUriStr)
                val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val sourceDocId = DocumentsContract.getDocumentId(sourceUri)

                // 現在の親フォルダ documentId を算出
                val sourceParentDocId = if (sourceDocId.contains('/')) {
                    sourceDocId.substringBeforeLast('/')
                } else {
                    rootDocId
                }

                val targetParentDocId = if (cleanTargetRel.isEmpty()) {
                    rootDocId
                } else {
                    "$rootDocId/$cleanTargetRel"
                }

                if (sourceParentDocId == targetParentDocId) {
                    return@runCatching doc
                }

                val sourceParentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, sourceParentDocId)
                val targetParentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, targetParentDocId)

                val movedUri = DocumentsContract.moveDocument(
                    context.contentResolver,
                    sourceUri,
                    sourceParentUri,
                    targetParentUri
                ) ?: error("ファイルの移動に失敗しました")
                movedUri.toString() to targetParentDocId
            }

            val ext = extractFileExtension(sourceUri)
            val fileName = "${doc.title}.$ext"
            val parsed = SeriesGroupingParser.parse(fileName, targetParentKey)
            val migratedThumb = thumbnailCacheManager.migrateThumbnailForUriChange(doc.uri, movedUriStr)

            val updatedDoc = doc.copy(
                uri = movedUriStr,
                title = parsed.cleanTitle,
                seriesId = parsed.seriesId,
                volumeIndex = parsed.volumeIndex,
                thumbnailPath = migratedThumb ?: doc.thumbnailPath,
                folderUri = treeUriStr
            )

            val oldProfile = documentDao.getViewerProfile(doc.uri)
            if (oldProfile != null) {
                documentDao.upsertViewerProfile(oldProfile.copy(documentUri = movedUriStr))
                if (doc.uri != movedUriStr) {
                    documentDao.deleteViewerProfileByUri(doc.uri)
                }
            }

            if (doc.uri != movedUriStr) {
                documentDao.deleteDocumentByUri(doc.uri)
            }
            documentDao.upsertDocument(updatedDoc)
            updatedDoc
        }
    }

    /**
     * PDFファイルの実体削除 ＋ DBレコード・WebPサムネイルキャッシュの即時削除
     */
    suspend fun deletePdfDocument(doc: DocumentEntity): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (SmbClientManager.isSmbUri(doc.uri)) {
                SmbClientManager.deleteSmbFile(context, doc.uri)
            } else {
                val docUri = Uri.parse(doc.uri)
                val deleted = DocumentsContract.deleteDocument(context.contentResolver, docUri)
                if (!deleted) {
                    error("ファイルの削除に失敗しました")
                }
            }
            thumbnailCacheManager.deleteThumbnailForUri(doc.uri)
            documentDao.deleteViewerProfileByUri(doc.uri)
            documentDao.deleteDocumentByUri(doc.uri)
        }
    }

    /**
     * サブフォルダの新規作成
     * @param parentRelativePath 現在のフォルダ階層（"" = ルート直下）
     * @param newFolderName 作成するフォルダ名
     */
    suspend fun createSubfolder(
        selectedFolderUri: String?,
        parentRelativePath: String,
        newFolderName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = newFolderName.trim().replace('/', '_')
            require(cleanName.isNotEmpty()) { "フォルダ名が空です" }

            val folderEntity = if (selectedFolderUri != null) {
                documentDao.getFolders().firstOrNull { it.treeUri == selectedFolderUri }
            } else {
                documentDao.getFolders().firstOrNull()
            } ?: error("ルートフォルダが登録されていません")

            val cleanParentRel = parentRelativePath.trim('/')
            if (SmbClientManager.isSmbUri(folderEntity.treeUri)) {
                val rootClean = folderEntity.treeUri.trimEnd('/')
                val parentUrl = if (cleanParentRel.isEmpty()) rootClean else "$rootClean/$cleanParentRel"
                SmbClientManager.createSmbSubfolder(context, parentUrl, cleanName)
            } else {
                val treeUri = Uri.parse(folderEntity.treeUri)
                val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val parentDocId = if (cleanParentRel.isEmpty()) {
                    rootDocId
                } else {
                    "$rootDocId/$cleanParentRel"
                }

                val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                DocumentsContract.createDocument(
                    context.contentResolver,
                    parentDocUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    cleanName
                ) ?: error("サブフォルダの作成に失敗しました")
            }

            if (cleanParentRel.isEmpty()) cleanName else "$cleanParentRel/$cleanName"
        }
    }

    /**
     * サブフォルダのリネーム（配下の全PDFのURI・レジューム・設定・サムネイルも一括で新パスへ引き継ぎ）
     */
    suspend fun renameSubfolder(
        selectedFolderUri: String?,
        subfolderRelativePath: String,
        newFolderName: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanNewName = newFolderName.trim().replace('/', '_')
            require(cleanNewName.isNotEmpty()) { "フォルダ名が空です" }

            val folderEntity = if (selectedFolderUri != null) {
                documentDao.getFolders().firstOrNull { it.treeUri == selectedFolderUri }
            } else {
                documentDao.getFolders().firstOrNull()
            } ?: error("ルートフォルダが見つかりません")

            val cleanOldRel = subfolderRelativePath.trim('/')
            if (SmbClientManager.isSmbUri(folderEntity.treeUri)) {
                val rootClean = folderEntity.treeUri.trimEnd('/')
                val oldFolderUrl = "$rootClean/$cleanOldRel"
                val newFolderUrl = SmbClientManager.renameSmbSubfolder(context, oldFolderUrl, cleanNewName)

                val allDocs = documentDao.getAllDocuments().filter { it.folderUri == folderEntity.treeUri }
                val affectedDocs = allDocs.filter { it.uri.startsWith("$oldFolderUrl/") }
                val oldUrisToDelete = mutableListOf<String>()
                val newDocsToInsert = mutableListOf<DocumentEntity>()

                for (doc in affectedDocs) {
                    val suffix = doc.uri.removePrefix(oldFolderUrl)
                    val updatedUri = newFolderUrl + suffix
                    val newParentKey = updatedUri.substringBeforeLast('/', rootClean)
                    val ext = extractFileExtension(Uri.parse(doc.uri))
                    val parsed = SeriesGroupingParser.parse("${doc.title}.$ext", newParentKey)
                    val migratedThumb = thumbnailCacheManager.migrateThumbnailForUriChange(doc.uri, updatedUri)

                    val oldProfile = documentDao.getViewerProfile(doc.uri)
                    if (oldProfile != null && doc.uri != updatedUri) {
                        documentDao.upsertViewerProfile(oldProfile.copy(documentUri = updatedUri))
                    }
                    oldUrisToDelete.add(doc.uri)
                    newDocsToInsert.add(
                        doc.copy(
                            uri = updatedUri,
                            seriesId = parsed.seriesId,
                            thumbnailPath = migratedThumb ?: doc.thumbnailPath
                        )
                    )
                }
                if (oldUrisToDelete.isNotEmpty()) {
                    documentDao.deleteViewerProfilesByUris(oldUrisToDelete)
                    documentDao.deleteDocumentsByUris(oldUrisToDelete)
                }
                if (newDocsToInsert.isNotEmpty()) {
                    documentDao.upsertDocuments(newDocsToInsert)
                }
                return@runCatching
            }

            val treeUri = Uri.parse(folderEntity.treeUri)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val oldFolderDocId = "$rootDocId/$cleanOldRel"
            val oldFolderUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, oldFolderDocId)

            val renamedFolderUri = DocumentsContract.renameDocument(
                context.contentResolver,
                oldFolderUri,
                cleanNewName
            ) ?: error("フォルダのリネームに失敗しました")

            val newFolderDocId = DocumentsContract.getDocumentId(renamedFolderUri)

            // 配下にあった全ドキュメントのURI・seriesId・サムネイル・プロファイルを新フォルダパスへ一括更新
            val allDocs = documentDao.getAllDocuments().filter { it.folderUri == folderEntity.treeUri }
            val affectedDocs = allDocs.filter { doc ->
                val docId = runCatching { DocumentsContract.getDocumentId(Uri.parse(doc.uri)) }.getOrDefault("")
                docId.startsWith("$oldFolderDocId/")
            }

            val oldUrisToDelete = mutableListOf<String>()
            val newDocsToInsert = mutableListOf<DocumentEntity>()

            for (doc in affectedDocs) {
                val oldDocId = DocumentsContract.getDocumentId(Uri.parse(doc.uri))
                val suffix = oldDocId.removePrefix(oldFolderDocId) // "/file.pdf" or "/sub/file.pdf"
                val updatedDocId = newFolderDocId + suffix
                val updatedUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, updatedDocId).toString()

                val newParentKey = updatedDocId.substringBeforeLast('/', rootDocId)
                val ext = extractFileExtension(Uri.parse(doc.uri))
                val parsed = SeriesGroupingParser.parse("${doc.title}.$ext", newParentKey)
                val migratedThumb = thumbnailCacheManager.migrateThumbnailForUriChange(doc.uri, updatedUri)

                val oldProfile = documentDao.getViewerProfile(doc.uri)
                if (oldProfile != null && doc.uri != updatedUri) {
                    documentDao.upsertViewerProfile(oldProfile.copy(documentUri = updatedUri))
                }

                oldUrisToDelete.add(doc.uri)
                newDocsToInsert.add(
                    doc.copy(
                        uri = updatedUri,
                        seriesId = parsed.seriesId,
                        thumbnailPath = migratedThumb ?: doc.thumbnailPath
                    )
                )
            }

            if (oldUrisToDelete.isNotEmpty()) {
                documentDao.deleteViewerProfilesByUris(oldUrisToDelete)
                documentDao.deleteDocumentsByUris(oldUrisToDelete)
            }
            if (newDocsToInsert.isNotEmpty()) {
                documentDao.upsertDocuments(newDocsToInsert)
            }
        }
    }

    /**
     * サブフォルダの削除（配下の全PDF・プロファイル・WebPサムネイルも一括削除）
     */
    suspend fun deleteSubfolder(
        selectedFolderUri: String?,
        subfolderRelativePath: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val folderEntity = if (selectedFolderUri != null) {
                documentDao.getFolders().firstOrNull { it.treeUri == selectedFolderUri }
            } else {
                documentDao.getFolders().firstOrNull()
            } ?: error("ルートフォルダが見つかりません")

            if (SmbClientManager.isSmbUri(folderEntity.treeUri)) {
                val rootClean = folderEntity.treeUri.trimEnd('/')
                val targetFolderUrl = "$rootClean/${subfolderRelativePath.trim('/')}"
                SmbClientManager.deleteSmbSubfolder(context, targetFolderUrl)

                val allDocs = documentDao.getAllDocuments().filter { it.folderUri == folderEntity.treeUri }
                val removedDocs = allDocs.filter {
                    it.uri == targetFolderUrl || it.uri.startsWith("$targetFolderUrl/")
                }
                val removedUris = removedDocs.map { it.uri }
                removedUris.forEach { uri -> thumbnailCacheManager.deleteThumbnailForUri(uri) }
                if (removedUris.isNotEmpty()) {
                    documentDao.deleteViewerProfilesByUris(removedUris)
                    documentDao.deleteDocumentsByUris(removedUris)
                }
                return@runCatching
            }

            val treeUri = Uri.parse(folderEntity.treeUri)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val targetFolderDocId = "$rootDocId/${subfolderRelativePath.trim('/')}"
            val targetFolderUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, targetFolderDocId)

            val deleted = DocumentsContract.deleteDocument(context.contentResolver, targetFolderUri)
            if (!deleted) {
                error("フォルダの削除に失敗しました")
            }

            val allDocs = documentDao.getAllDocuments().filter { it.folderUri == folderEntity.treeUri }
            val removedDocs = allDocs.filter { doc ->
                val docId = runCatching { DocumentsContract.getDocumentId(Uri.parse(doc.uri)) }.getOrDefault("")
                docId == targetFolderDocId || docId.startsWith("$targetFolderDocId/")
            }
            val removedUris = removedDocs.map { it.uri }
            removedUris.forEach { uri -> thumbnailCacheManager.deleteThumbnailForUri(uri) }
            if (removedUris.isNotEmpty()) {
                documentDao.deleteViewerProfilesByUris(removedUris)
                documentDao.deleteDocumentsByUris(removedUris)
            }
        }
    }

    private fun extractFileExtension(uri: Uri): String {
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            ?: Uri.decode(uri.toString())
        val namePart = docId.substringAfterLast('/')
        val ext = namePart.substringAfterLast('.', "").lowercase()
        return if (ext in SafFolderScanner.SUPPORTED_EXTENSIONS) ext else "pdf"
    }
}

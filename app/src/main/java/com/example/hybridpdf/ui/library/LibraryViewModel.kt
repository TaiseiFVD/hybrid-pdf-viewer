package com.example.hybridpdf.ui.library

import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.hybridpdf.data.local.entity.DocumentEntity
import com.example.hybridpdf.data.local.entity.FolderEntity
import com.example.hybridpdf.data.repository.DocumentRepository
import com.example.hybridpdf.util.NaturalOrderComparator
import com.example.hybridpdf.util.SeriesGroupingParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 画面表示モード（グリッド / リスト詳細）
 */
enum class LibraryViewMode {
    GRID,
    LIST
}

/**
 * フォルダ階層エクスプローラー用のサブフォルダカード項目
 * 例: "74ロジック", "トランジスタ", "Lundahl" など
 */
data class SubfolderGridItem(
    val fullPath: String,            // 例: "primary:Documents/トランジスタ"
    val name: String,                // 例: "トランジスタ"
    val directPdfCount: Int,         // このフォルダ直下のPDF数
    val totalRecursivePdfCount: Int, // サブフォルダも含めた合計PDF数
    val childSubfolderCount: Int,    // 直下のサブフォルダ数
    val coverThumbnailPath: String?  // 代表サムネイル（フォルダ内先頭PDFのWebPキャッシュ）
)

/**
 * タイトル別スタック表示の1グループモデル
 * - 同一 seriesId を持つ複数巻を1つの「作品（タイトル）」として束ねる
 * - 代表サムネイルは第1巻（最も若い巻）の表紙サムネイルを使用する
 */
data class SeriesStackItem(
    val seriesId: String,
    val seriesTitle: String,
    val representativeDocument: DocumentEntity,
    val volumes: List<DocumentEntity>
) {
    val isStack: Boolean get() = volumes.size > 1
    val volumeCount: Int get() = volumes.size
    val totalPagesAllVolumes: Int get() = volumes.sumOf { it.totalPages }
    val lastReadTimestamp: Long get() = volumes.maxOfOrNull { it.lastReadTimestamp } ?: 0L
}

data class ScanProgressState(
    val isScanning: Boolean = false,
    val currentIndex: Int = 0,
    val totalCount: Int = 0,
    val currentTitle: String = ""
)

data class BreadcrumbCrumb(
    val label: String,
    val targetPath: String // "" = ルート階層
)

data class LibraryUiState(
    val folders: List<FolderEntity> = emptyList(),
    val selectedFolderUri: String? = null, // null = 全フォルダ表示
    val viewMode: LibraryViewMode = LibraryViewMode.GRID,
    val isFolderHierarchyEnabled: Boolean = true, // フォルダ別グリッド/階層表示モード（デフォルトON）
    val currentRelativePath: String = "",         // 現在のフォルダ階層（"" = ルート）
    val breadcrumbs: List<BreadcrumbCrumb> = emptyList(),
    val childSubfolders: List<SubfolderGridItem> = emptyList(),
    val allAvailableSubfolderPaths: List<String> = emptyList(), // 移動先フォルダ選択ダイアログ用の全サブフォルダ一覧
    val isSeriesStackEnabled: Boolean = true,
    val searchQuery: String = "",
    val allDocumentsSorted: List<DocumentEntity> = emptyList(),
    val seriesStacks: List<SeriesStackItem> = emptyList(),
    val expandedSeriesStack: SeriesStackItem? = null,
    val scanProgress: ScanProgressState = ScanProgressState(),
    val filerStatusMessage: String? = null
) {
    val canNavigateFolderUp: Boolean get() = currentRelativePath.isNotEmpty()
}

class LibraryViewModel(
    private val repository: DocumentRepository
) : ViewModel() {

    private val _selectedFolderUri = MutableStateFlow<String?>(null)
    private val _viewMode = MutableStateFlow(LibraryViewMode.GRID)
    private val _isFolderHierarchyEnabled = MutableStateFlow(true)
    private val _currentRelativePath = MutableStateFlow("")
    private val _isSeriesStackEnabled = MutableStateFlow(true)
    private val _searchQuery = MutableStateFlow("")
    private val _expandedSeriesId = MutableStateFlow<String?>(null)
    private val _scanProgress = MutableStateFlow(ScanProgressState())
    private val _createdEmptySubfolders = MutableStateFlow<Set<String>>(emptySet())
    private val _filerStatusMessage = MutableStateFlow<String?>(null)

    init {
        // 起動時に孤立したViewerProfileおよび孤立WebPサムネイルキャッシュを自動掃除（自動GC）
        viewModelScope.launch {
            repository.runStorageGarbageCollection()
        }
    }

    private data class FilterConfig(
        val selectedFolderUri: String?,
        val viewMode: LibraryViewMode,
        val isFolderHierarchyEnabled: Boolean,
        val currentRelativePath: String,
        val isSeriesStackEnabled: Boolean,
        val searchQuery: String,
        val expandedSeriesId: String?,
        val createdEmptySubfolders: Set<String>,
        val filerStatusMessage: String?
    )

    private val filterConfigFlow = combine(
        combine(_selectedFolderUri, _viewMode, _isFolderHierarchyEnabled) { f, m, h -> Triple(f, m, h) },
        combine(_currentRelativePath, _isSeriesStackEnabled, _searchQuery, _expandedSeriesId) { p, s, q, e ->
            listOf(p, s, q, e)
        },
        combine(_createdEmptySubfolders, _filerStatusMessage) { emptyDirs, msg -> emptyDirs to msg }
    ) { (folder, mode, hierarchy), rest, (emptyDirs, msg) ->
        FilterConfig(
            selectedFolderUri = folder,
            viewMode = mode,
            isFolderHierarchyEnabled = hierarchy,
            currentRelativePath = rest[0] as String,
            isSeriesStackEnabled = rest[1] as Boolean,
            searchQuery = rest[2] as String,
            expandedSeriesId = rest[3] as String?,
            createdEmptySubfolders = emptyDirs,
            filerStatusMessage = msg
        )
    }

    val uiState: StateFlow<LibraryUiState> = combine(
        repository.observeFolders(),
        repository.observeAllDocuments(),
        filterConfigFlow,
        _scanProgress
    ) { folders, docs, config, progress ->
        // 壊れたstandaloneレコードを除外し、選択中ルートフォルダでフィルタ
        val validDocs = docs.filter { doc ->
            !(doc.folderUri == "standalone" && doc.totalPages <= 0)
        }
        val filteredByRootFolder = if (config.selectedFolderUri == null) {
            validDocs
        } else {
            validDocs.filter { it.folderUri == config.selectedFolderUri }
        }

        // 各ルートフォルダの treeDocumentId マップを構築（例: SAF -> "primary:Documents", SMB -> "smb://192.168.1.10/share"）
        val rootDocIdsByTreeUri = folders.associate { f ->
            val docId = if (f.treeUri.startsWith("smb://", ignoreCase = true)) {
                f.treeUri.trimEnd('/')
            } else {
                runCatching {
                    DocumentsContract.getTreeDocumentId(Uri.parse(f.treeUri))
                }.getOrDefault("")
            }
            f.treeUri to docId
        }

        val isSearching = config.searchQuery.isNotBlank()

        // 各ドキュメントのルートからの相対フォルダパスを計算
        val docsWithRelPath = filteredByRootFolder.map { doc ->
            val relPath = extractRelativeFolderPath(
                doc,
                rootDocIdsByTreeUri,
                folders.size > 1 && config.selectedFolderUri == null,
                folders
            )
            doc to relPath
        }

        // 移動先選択ダイアログ用の全サブフォルダパス一覧を収集
        val allSubfolderPathsSet = mutableSetOf<String>()
        allSubfolderPathsSet.add("") // ルート直下
        for ((_, relPath) in docsWithRelPath) {
            if (relPath.isNotEmpty()) {
                val segments = relPath.split('/')
                var acc = ""
                for (seg in segments) {
                    acc = if (acc.isEmpty()) seg else "$acc/$seg"
                    allSubfolderPathsSet.add(acc)
                }
            }
        }
        allSubfolderPathsSet.addAll(config.createdEmptySubfolders)
        val sortedAllSubfolderPaths = allSubfolderPathsSet.sortedWith(NaturalOrderComparator)

        if (config.isFolderHierarchyEnabled && !isSearching) {
            val curPath = config.currentRelativePath
            val prefix = if (curPath.isEmpty()) "" else "$curPath/"

            // 1. 現在の階層直下にあるサブフォルダ一覧を抽出
            val subfolderBuckets = mutableMapOf<String, MutableList<Pair<DocumentEntity, String>>>()
            val directDocsInCurrentFolder = mutableListOf<DocumentEntity>()

            for ((doc, relPath) in docsWithRelPath) {
                if (relPath == curPath) {
                    directDocsInCurrentFolder.add(doc)
                } else if (curPath.isEmpty() && relPath.isNotEmpty()) {
                    val firstSegment = relPath.substringBefore('/')
                    subfolderBuckets.getOrPut(firstSegment) { mutableListOf() }.add(doc to relPath)
                } else if (curPath.isNotEmpty() && relPath.startsWith(prefix)) {
                    val remainder = relPath.removePrefix(prefix)
                    if (remainder.isNotEmpty()) {
                        val nextSegment = remainder.substringBefore('/')
                        subfolderBuckets.getOrPut(nextSegment) { mutableListOf() }.add(doc to relPath)
                    }
                }
            }

            // 新規作成したばかりの空サブフォルダもグリッドに表示
            for (emptyDir in config.createdEmptySubfolders) {
                if (curPath.isEmpty() && emptyDir.isNotEmpty() && !emptyDir.contains('/')) {
                    subfolderBuckets.putIfAbsent(emptyDir, mutableListOf())
                } else if (curPath.isNotEmpty() && emptyDir.startsWith(prefix)) {
                    val rem = emptyDir.removePrefix(prefix)
                    if (rem.isNotEmpty() && !rem.contains('/')) {
                        subfolderBuckets.putIfAbsent(rem, mutableListOf())
                    }
                }
            }

            // サブフォルダを自然順ソートして SubfolderGridItem に変換
            val childSubfolders = subfolderBuckets.entries
                .sortedWith { a, b -> NaturalOrderComparator.compare(a.key, b.key) }
                .map { (folderName, pairList) ->
                    val fullSubPath = if (curPath.isEmpty()) folderName else "$curPath/$folderName"
                    val sortedInFolder = pairList.map { it.first }.sortedWith { a, b ->
                        NaturalOrderComparator.compare(a.title, b.title)
                    }
                    val directCount = pairList.count { it.second == fullSubPath }
                    val childSubDirs = pairList.mapNotNull { (_, rPath) ->
                        if (rPath.startsWith("$fullSubPath/")) {
                            rPath.removePrefix("$fullSubPath/").substringBefore('/').takeIf { it.isNotEmpty() }
                        } else null
                    }.distinct().size

                    val coverThumb = sortedInFolder.firstOrNull { !it.thumbnailPath.isNullOrBlank() }?.thumbnailPath

                    SubfolderGridItem(
                        fullPath = fullSubPath,
                        name = folderName,
                        directPdfCount = directCount,
                        totalRecursivePdfCount = sortedInFolder.size,
                        childSubfolderCount = childSubDirs,
                        coverThumbnailPath = coverThumb
                    )
                }

            // 2. 現在のフォルダ直下にあるPDFファイル群を自然順ソート
            val sortedDirectDocs = directDocsInCurrentFolder.sortedWith { a, b ->
                NaturalOrderComparator.compare(a.title, b.title)
            }
            val stacks = buildSeriesStacks(sortedDirectDocs)
            val expandedStack = config.expandedSeriesId?.let { id ->
                stacks.firstOrNull { it.seriesId == id }
            }

            LibraryUiState(
                folders = folders,
                selectedFolderUri = config.selectedFolderUri,
                viewMode = config.viewMode,
                isFolderHierarchyEnabled = true,
                currentRelativePath = curPath,
                breadcrumbs = buildBreadcrumbs(curPath),
                childSubfolders = childSubfolders,
                allAvailableSubfolderPaths = sortedAllSubfolderPaths,
                isSeriesStackEnabled = config.isSeriesStackEnabled,
                searchQuery = config.searchQuery,
                allDocumentsSorted = sortedDirectDocs,
                seriesStacks = stacks,
                expandedSeriesStack = expandedStack,
                scanProgress = progress,
                filerStatusMessage = config.filerStatusMessage
            )
        } else {
            // フラット一覧表示または検索時
            val filteredBySearch = if (!isSearching) {
                filteredByRootFolder
            } else {
                val q = config.searchQuery.trim()
                filteredByRootFolder.filter {
                    it.title.contains(q, ignoreCase = true) ||
                        (it.seriesId?.contains(q, ignoreCase = true) == true)
                }
            }

            val sortedDocs = filteredBySearch.sortedWith { a, b ->
                NaturalOrderComparator.compare(a.title, b.title)
            }
            val stacks = buildSeriesStacks(sortedDocs)
            val expandedStack = config.expandedSeriesId?.let { id ->
                stacks.firstOrNull { it.seriesId == id }
            }

            LibraryUiState(
                folders = folders,
                selectedFolderUri = config.selectedFolderUri,
                viewMode = config.viewMode,
                isFolderHierarchyEnabled = config.isFolderHierarchyEnabled,
                currentRelativePath = config.currentRelativePath,
                breadcrumbs = buildBreadcrumbs(config.currentRelativePath),
                childSubfolders = emptyList(),
                allAvailableSubfolderPaths = sortedAllSubfolderPaths,
                isSeriesStackEnabled = config.isSeriesStackEnabled,
                searchQuery = config.searchQuery,
                allDocumentsSorted = sortedDocs,
                seriesStacks = stacks,
                expandedSeriesStack = expandedStack,
                scanProgress = progress,
                filerStatusMessage = config.filerStatusMessage
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = LibraryUiState()
    )

    /**
     * DocumentEntity の seriesId ("parentFolderKey::title") からルートフォルダに対する相対パスを取り出す。
     * 例: rootDocId = "primary:Documents", parentFolderKey = "primary:Documents/74ロジック" -> "74ロジック"
     */
    private fun extractRelativeFolderPath(
        doc: DocumentEntity,
        rootDocIdsByTreeUri: Map<String, String>,
        prependRootNameWhenMultiple: Boolean,
        folders: List<FolderEntity>
    ): String {
        val rawFolderKey = doc.seriesId?.substringBefore("::", "") ?: ""
        if (rawFolderKey.isBlank() || rawFolderKey == "standalone") return ""

        val rootDocId = rootDocIdsByTreeUri[doc.folderUri] ?: ""
        val relative = when {
            rootDocId.isNotEmpty() && rawFolderKey == rootDocId -> ""
            rootDocId.isNotEmpty() && rawFolderKey.startsWith("$rootDocId/") -> {
                rawFolderKey.removePrefix("$rootDocId/").trim('/')
            }
            rawFolderKey.startsWith("smb://", ignoreCase = true) -> {
                ""
            }
            rawFolderKey.contains(':') -> {
                // "primary:Documents/トランジスタ" -> 最初のセグメント(Documents)を除いた残りを相対パスとする
                val afterColon = rawFolderKey.substringAfter(':')
                if (afterColon.contains('/')) {
                    afterColon.substringAfter('/').trim('/')
                } else {
                    ""
                }
            }
            else -> rawFolderKey.trim('/')
        }

        if (!prependRootNameWhenMultiple) return relative
        val rootDisplay = folders.firstOrNull { it.treeUri == doc.folderUri }?.displayName ?: return relative
        return if (relative.isEmpty()) rootDisplay else "$rootDisplay/$relative"
    }

    private fun buildBreadcrumbs(relativePath: String): List<BreadcrumbCrumb> {
        val crumbs = mutableListOf(BreadcrumbCrumb(label = "ホーム", targetPath = ""))
        if (relativePath.isBlank()) return crumbs
        val parts = relativePath.split('/').filter { it.isNotEmpty() }
        var acc = ""
        for (part in parts) {
            acc = if (acc.isEmpty()) part else "$acc/$part"
            crumbs.add(BreadcrumbCrumb(label = part, targetPath = acc))
        }
        return crumbs
    }

    private fun buildSeriesStacks(sortedDocs: List<DocumentEntity>): List<SeriesStackItem> {
        val grouped = sortedDocs.groupBy { it.seriesId ?: it.uri }
        val stackItems = grouped.map { (seriesKey, groupDocs) ->
            val orderedVolumes = groupDocs.sortedWith { a, b ->
                val vCmp = a.volumeIndex.compareTo(b.volumeIndex)
                if (vCmp != 0) vCmp else NaturalOrderComparator.compare(a.title, b.title)
            }
            val representative = orderedVolumes.first()
            val displaySeriesTitle = if (orderedVolumes.size > 1) {
                SeriesGroupingParser.extractSeriesDisplayTitle(seriesKey, representative.title)
            } else {
                representative.title
            }
            SeriesStackItem(
                seriesId = seriesKey,
                seriesTitle = displaySeriesTitle,
                representativeDocument = representative,
                volumes = orderedVolumes
            )
        }
        return stackItems.sortedWith { a, b ->
            NaturalOrderComparator.compare(a.seriesTitle, b.seriesTitle)
        }
    }

    fun toggleViewMode() {
        _viewMode.value = when (_viewMode.value) {
            LibraryViewMode.GRID -> LibraryViewMode.LIST
            LibraryViewMode.LIST -> LibraryViewMode.GRID
        }
    }

    fun setFolderHierarchyEnabled(enabled: Boolean) {
        _isFolderHierarchyEnabled.value = enabled
        if (!enabled) {
            _currentRelativePath.value = ""
        }
    }

    fun navigateToSubfolder(relativePath: String) {
        _currentRelativePath.value = relativePath
    }

    /**
     * 1つ上のフォルダ階層へ戻る（戻れた場合は true、既にルートの場合は false）
     */
    fun navigateFolderUp(): Boolean {
        val cur = _currentRelativePath.value
        if (cur.isEmpty()) return false
        _currentRelativePath.value = if (cur.contains('/')) {
            cur.substringBeforeLast('/')
        } else {
            ""
        }
        return true
    }

    fun setSeriesStackEnabled(enabled: Boolean) {
        _isSeriesStackEnabled.value = enabled
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectFolder(folderUri: String?) {
        _selectedFolderUri.value = folderUri
        _currentRelativePath.value = ""
    }

    fun openSeriesStack(seriesId: String) {
        _expandedSeriesId.value = seriesId
    }

    fun closeSeriesStack() {
        _expandedSeriesId.value = null
    }

    fun addFolderFromTreeUri(treeUri: Uri, includeSubfolders: Boolean = true) {
        viewModelScope.launch {
            _scanProgress.value = ScanProgressState(isScanning = true)
            try {
                repository.registerFolderAndScan(
                    treeUri = treeUri,
                    includeSubfolders = includeSubfolders
                ) { current, total, title ->
                    _scanProgress.value = ScanProgressState(
                        isScanning = true,
                        currentIndex = current,
                        totalCount = total,
                        currentTitle = title
                    )
                }
            } finally {
                _scanProgress.value = ScanProgressState(isScanning = false)
            }
        }
    }

    /**
     * NAS (SMB) ネットワーク共有フォルダ（例: "smb://192.168.1.10/share/"）を追加・スキャンする
     */
    fun addSmbFolder(
        rawSmbUrl: String,
        username: String = "",
        password: String = "",
        domain: String = "",
        includeSubfolders: Boolean = true
    ) {
        viewModelScope.launch {
            _scanProgress.value = ScanProgressState(
                isScanning = true,
                currentTitle = "NAS ($rawSmbUrl) へ接続中..."
            )
            try {
                repository.registerSmbFolderAndScan(
                    rawSmbUrl = rawSmbUrl,
                    username = username,
                    password = password,
                    domain = domain,
                    includeSubfolders = includeSubfolders
                ) { current, total, title ->
                    _scanProgress.value = ScanProgressState(
                        isScanning = true,
                        currentIndex = current,
                        totalCount = total,
                        currentTitle = title
                    )
                }.onSuccess { folder ->
                    _filerStatusMessage.value = "NASフォルダを追加しました: ${folder.displayName}"
                }.onFailure { err ->
                    _filerStatusMessage.value = "NAS接続エラー: ${err.message ?: "接続に失敗しました"}"
                }
            } finally {
                _scanProgress.value = ScanProgressState(isScanning = false)
            }
        }
    }

    fun openStandalonePdfUri(uri: Uri, onReady: (String) -> Unit) {
        viewModelScope.launch {
            _scanProgress.value = ScanProgressState(isScanning = true, currentTitle = "PDFを読み込み中...")
            try {
                val entity = repository.registerSinglePdfUri(uri)
                onReady(entity.uri)
            } finally {
                _scanProgress.value = ScanProgressState(isScanning = false)
            }
        }
    }

    fun toggleSubfolderRecursion(folder: FolderEntity, includeSubfolders: Boolean) {
        viewModelScope.launch {
            _scanProgress.value = ScanProgressState(isScanning = true)
            try {
                repository.toggleFolderSubfolders(
                    folder = folder,
                    includeSubfolders = includeSubfolders
                ) { current, total, title ->
                    _scanProgress.value = ScanProgressState(
                        isScanning = true,
                        currentIndex = current,
                        totalCount = total,
                        currentTitle = title
                    )
                }
            } finally {
                _scanProgress.value = ScanProgressState(isScanning = false)
            }
        }
    }

    fun refreshFolders() {
        viewModelScope.launch {
            _scanProgress.value = ScanProgressState(isScanning = true)
            try {
                repository.refreshAllFolders { current, total, title ->
                    _scanProgress.value = ScanProgressState(
                        isScanning = true,
                        currentIndex = current,
                        totalCount = total,
                        currentTitle = title
                    )
                }
            } finally {
                _scanProgress.value = ScanProgressState(isScanning = false)
            }
        }
    }

    fun removeFolder(treeUri: String) {
        viewModelScope.launch {
            if (_selectedFolderUri.value == treeUri) {
                _selectedFolderUri.value = null
            }
            repository.removeFolder(treeUri)
        }
    }

    // =========================================================================
    // 軽量ファイラーアクション（リネーム・フォルダ作成・フォルダ間移動・削除）
    // =========================================================================

    fun clearFilerStatusMessage() {
        _filerStatusMessage.value = null
    }

    fun renameDocument(doc: DocumentEntity, newName: String) {
        viewModelScope.launch {
            repository.renamePdfDocument(doc, newName)
                .onSuccess { updated ->
                    _filerStatusMessage.value = "「${updated.title}」にリネームしました（読書位置・設定を引き継ぎ済み）"
                }
                .onFailure { e ->
                    _filerStatusMessage.value = "リネーム失敗: ${e.message ?: "書き込み権限を確認してください"}"
                }
        }
    }

    fun moveDocument(doc: DocumentEntity, targetRelativePath: String) {
        viewModelScope.launch {
            repository.movePdfDocumentToRelativeFolder(doc, targetRelativePath)
                .onSuccess {
                    val destLabel = if (targetRelativePath.isEmpty()) "ルート（ホーム）" else targetRelativePath
                    _filerStatusMessage.value = "「$destLabel」へ移動しました（読書位置・設定を引き継ぎ済み）"
                }
                .onFailure { e ->
                    _filerStatusMessage.value = "移動失敗: ${e.message ?: "書き込み権限を確認してください"}"
                }
        }
    }

    fun deleteDocument(doc: DocumentEntity) {
        viewModelScope.launch {
            repository.deletePdfDocument(doc)
                .onSuccess {
                    _filerStatusMessage.value = "「${doc.title}」とキャッシュを削除しました"
                }
                .onFailure { e ->
                    _filerStatusMessage.value = "削除失敗: ${e.message ?: "書き込み権限を確認してください"}"
                }
        }
    }

    fun createNewSubfolder(newFolderName: String) {
        viewModelScope.launch {
            val parentRel = _currentRelativePath.value
            val selFolder = _selectedFolderUri.value
            repository.createSubfolder(selFolder, parentRel, newFolderName)
                .onSuccess { createdRelPath ->
                    _createdEmptySubfolders.value = _createdEmptySubfolders.value + createdRelPath
                    _filerStatusMessage.value = "フォルダ「$newFolderName」を作成しました"
                }
                .onFailure { e ->
                    _filerStatusMessage.value = "フォルダ作成失敗: ${e.message ?: "書き込み権限を確認してください"}"
                }
        }
    }

    fun renameSubfolder(subfolder: SubfolderGridItem, newFolderName: String) {
        viewModelScope.launch {
            val selFolder = _selectedFolderUri.value
            repository.renameSubfolder(selFolder, subfolder.fullPath, newFolderName)
                .onSuccess {
                    _createdEmptySubfolders.value = _createdEmptySubfolders.value - subfolder.fullPath
                    _filerStatusMessage.value = "フォルダ「$newFolderName」にリネームしました"
                }
                .onFailure { e ->
                    _filerStatusMessage.value = "フォルダリネーム失敗: ${e.message}"
                }
        }
    }

    fun deleteSubfolder(subfolder: SubfolderGridItem) {
        viewModelScope.launch {
            val selFolder = _selectedFolderUri.value
            repository.deleteSubfolder(selFolder, subfolder.fullPath)
                .onSuccess {
                    _createdEmptySubfolders.value = _createdEmptySubfolders.value - subfolder.fullPath
                    _filerStatusMessage.value = "フォルダ「${subfolder.name}」を削除しました"
                }
                .onFailure { e ->
                    _filerStatusMessage.value = "フォルダ削除失敗: ${e.message}"
                }
        }
    }

    class Factory(private val repository: DocumentRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return LibraryViewModel(repository) as T
        }
    }
}

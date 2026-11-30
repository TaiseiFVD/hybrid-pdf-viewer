package com.example.hybridpdf.ui.library

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AutoAwesomeMotion
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.hybridpdf.data.local.entity.DocumentEntity
import com.example.hybridpdf.data.local.entity.FolderEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    uiState: LibraryUiState,
    onSelectFolder: (String?) -> Unit,
    onAddFolderUri: (Uri) -> Unit,
    onAddSmbFolder: (String, String, String, String) -> Unit,
    onOpenSinglePdfUri: (Uri) -> Unit,
    onToggleSubfolders: (FolderEntity, Boolean) -> Unit,
    onRemoveFolder: (String) -> Unit,
    onRefreshFolders: () -> Unit,
    onToggleViewMode: () -> Unit,
    onToggleFolderHierarchy: (Boolean) -> Unit,
    onNavigateToSubfolder: (String) -> Unit,
    onNavigateFolderUp: () -> Boolean,
    onToggleSeriesStack: (Boolean) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onOpenSeriesStack: (String) -> Unit,
    onCloseSeriesStack: () -> Unit,
    onOpenDocument: (String) -> Unit,
    onRenameDocument: (DocumentEntity, String) -> Unit,
    onMoveDocument: (DocumentEntity, String) -> Unit,
    onDeleteDocument: (DocumentEntity) -> Unit,
    onCreateNewSubfolder: (String) -> Unit,
    onRenameSubfolder: (SubfolderGridItem, String) -> Unit,
    onDeleteSubfolder: (SubfolderGridItem) -> Unit,
    onClearFilerStatusMessage: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var showFolderManagerDialog by remember { mutableStateOf(false) }
    var showAddSmbDialog by remember { mutableStateOf(false) }
    var isSearchVisible by remember { mutableStateOf(false) }

    // 軽量ファイラー用の状態保持
    var actionTargetDoc by remember { mutableStateOf<DocumentEntity?>(null) }
    var renameTargetDoc by remember { mutableStateOf<DocumentEntity?>(null) }
    var moveTargetDoc by remember { mutableStateOf<DocumentEntity?>(null) }
    var deleteTargetDoc by remember { mutableStateOf<DocumentEntity?>(null) }

    var actionTargetSubfolder by remember { mutableStateOf<SubfolderGridItem?>(null) }
    var renameTargetSubfolder by remember { mutableStateOf<SubfolderGridItem?>(null) }
    var deleteTargetSubfolder by remember { mutableStateOf<SubfolderGridItem?>(null) }
    var showCreateSubfolderDialog by remember { mutableStateOf(false) }

    // ファイラー操作結果のスナックバー表示
    LaunchedEffect(uiState.filerStatusMessage) {
        val msg = uiState.filerStatusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            onClearFilerStatusMessage()
        }
    }

    // サブフォルダ階層に入っている時は端末の戻るボタンで1つ上のフォルダ階層へ戻る
    BackHandler(enabled = uiState.canNavigateFolderUp) {
        onNavigateFolderUp()
    }

    // SAF ACTION_OPEN_DOCUMENT_TREE ランチャー
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            onAddFolderUri(treeUri)
        }
    }

    // 単一PDF選択ランチャー
    val singlePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { docUri: Uri? ->
        if (docUri != null) {
            onOpenSinglePdfUri(docUri)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (uiState.canNavigateFolderUp && !isSearchVisible) {
                        IconButton(onClick = { onNavigateFolderUp() }) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "上のフォルダへ戻る"
                            )
                        }
                    }
                },
                title = {
                    if (isSearchVisible) {
                        OutlinedTextField(
                            value = uiState.searchQuery,
                            onValueChange = onSearchQueryChange,
                            placeholder = { Text("タイトル・シリーズ名で検索...") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            trailingIcon = {
                                IconButton(onClick = {
                                    onSearchQueryChange("")
                                    isSearchVisible = false
                                }) {
                                    Icon(Icons.Default.Close, contentDescription = "検索を閉じる")
                                }
                            }
                        )
                    } else {
                        val currentFolderTitle = if (uiState.currentRelativePath.isNotEmpty()) {
                            uiState.currentRelativePath.substringAfterLast('/')
                        } else {
                            "Hybrid PDF ライブラリ"
                        }
                        Column {
                            Text(
                                text = currentFolderTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = buildSubtitleSummary(uiState),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                actions = {
                    if (!isSearchVisible) {
                        IconButton(onClick = { isSearchVisible = true }) {
                            Icon(Icons.Default.Search, contentDescription = "検索")
                        }
                    }
                    // フォルダ別グリッド表示モード ON/OFF トグル
                    IconButton(
                        onClick = { onToggleFolderHierarchy(!uiState.isFolderHierarchyEnabled) }
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = "フォルダ階層表示切替",
                            tint = if (uiState.isFolderHierarchyEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    // タイトル別スタック表示 ON/OFF トグル
                    IconButton(
                        onClick = { onToggleSeriesStack(!uiState.isSeriesStackEnabled) }
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesomeMotion,
                            contentDescription = "タイトル別スタック表示切替",
                            tint = if (uiState.isSeriesStackEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    // グリッド / リスト詳細表示切り替え
                    IconButton(onClick = onToggleViewMode) {
                        Icon(
                            imageVector = if (uiState.viewMode == LibraryViewMode.GRID) {
                                Icons.AutoMirrored.Filled.ViewList
                            } else {
                                Icons.Default.GridView
                            },
                            contentDescription = "表示モード切替"
                        )
                    }
                    // フォルダ管理・サブフォルダ再帰設定ダイアログ
                    IconButton(onClick = { showFolderManagerDialog = true }) {
                        Icon(Icons.Default.AccountTree, contentDescription = "フォルダ管理")
                    }
                    // 再スキャン
                    IconButton(onClick = onRefreshFolders) {
                        Icon(Icons.Default.Refresh, contentDescription = "再読み込み")
                    }
                }
            )
        },
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState)
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { folderPickerLauncher.launch(null) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("フォルダ追加")
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // スキャン進捗バー
            if (uiState.scanProgress.isScanning) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        val progressText = if (uiState.scanProgress.totalCount > 0) {
                            "サムネイルキャッシュ生成中 (${uiState.scanProgress.currentIndex}/${uiState.scanProgress.totalCount}): ${uiState.scanProgress.currentTitle}"
                        } else {
                            "フォルダ走査中..."
                        }
                        Text(
                            text = progressText,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        if (uiState.scanProgress.totalCount > 0) {
                            LinearProgressIndicator(
                                progress = {
                                    uiState.scanProgress.currentIndex.toFloat() /
                                        uiState.scanProgress.totalCount.coerceAtLeast(1).toFloat()
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            // フォルダフィルタ＆表示切替チップバー
            FolderFilterBar(
                folders = uiState.folders,
                selectedFolderUri = uiState.selectedFolderUri,
                isFolderHierarchyEnabled = uiState.isFolderHierarchyEnabled,
                isSeriesStackEnabled = uiState.isSeriesStackEnabled,
                onSelectFolder = onSelectFolder,
                onToggleFolderHierarchy = onToggleFolderHierarchy,
                onToggleSeriesStack = onToggleSeriesStack,
                onCreateSubfolder = { showCreateSubfolderDialog = true },
                onAddSmbFolderClick = { showAddSmbDialog = true },
                onOpenFolderManager = { showFolderManagerDialog = true },
                onPickSinglePdf = {
                    singlePdfLauncher.launch(
                        arrayOf(
                            "application/pdf",
                            "image/jpeg",
                            "image/png",
                            "image/bmp",
                            "image/x-ms-bmp",
                            "image/webp"
                        )
                    )
                }
            )

            // フォルダ階層パンくずリスト（例: ホーム > Lundahl > Line output）
            if (uiState.isFolderHierarchyEnabled && uiState.searchQuery.isBlank() &&
                (uiState.breadcrumbs.size > 1 || uiState.childSubfolders.isNotEmpty())
            ) {
                FolderBreadcrumbBar(
                    breadcrumbs = uiState.breadcrumbs,
                    onClickCrumb = onNavigateToSubfolder
                )
            }

            HorizontalDivider()

            // メイン一覧領域（サブフォルダグリッド ＋ PDFファイル群）
            val isEmptyAll = uiState.childSubfolders.isEmpty() && uiState.allDocumentsSorted.isEmpty()
            if (isEmptyAll && !uiState.scanProgress.isScanning) {
                EmptyLibraryPlaceholder(
                    onPickFolder = { folderPickerLauncher.launch(null) },
                    onAddSmbFolder = { showAddSmbDialog = true },
                    onPickSinglePdf = {
                        singlePdfLauncher.launch(
                            arrayOf(
                                "application/pdf",
                                "image/jpeg",
                                "image/png",
                                "image/bmp",
                                "image/x-ms-bmp",
                                "image/webp"
                            )
                        )
                    }
                )
            } else {
                when (uiState.viewMode) {
                    LibraryViewMode.GRID -> {
                        CombinedFolderAndDocumentGridView(
                            subfolders = uiState.childSubfolders,
                            isSeriesStackEnabled = uiState.isSeriesStackEnabled,
                            stacks = uiState.seriesStacks,
                            documents = uiState.allDocumentsSorted,
                            onSubfolderClick = { sub -> onNavigateToSubfolder(sub.fullPath) },
                            onSubfolderLongClick = { sub -> actionTargetSubfolder = sub },
                            onStackClick = { stack ->
                                if (stack.isStack) {
                                    onOpenSeriesStack(stack.seriesId)
                                } else {
                                    onOpenDocument(stack.representativeDocument.uri)
                                }
                            },
                            onStackLongClick = { stack ->
                                if (stack.isStack) {
                                    onOpenSeriesStack(stack.seriesId)
                                } else {
                                    actionTargetDoc = stack.representativeDocument
                                }
                            },
                            onDocumentClick = { doc -> onOpenDocument(doc.uri) },
                            onDocumentLongClick = { doc -> actionTargetDoc = doc }
                        )
                    }
                    LibraryViewMode.LIST -> {
                        CombinedFolderAndDocumentListView(
                            subfolders = uiState.childSubfolders,
                            isSeriesStackEnabled = uiState.isSeriesStackEnabled,
                            stacks = uiState.seriesStacks,
                            documents = uiState.allDocumentsSorted,
                            onSubfolderClick = { sub -> onNavigateToSubfolder(sub.fullPath) },
                            onSubfolderLongClick = { sub -> actionTargetSubfolder = sub },
                            onStackClick = { stack ->
                                if (stack.isStack) {
                                    onOpenSeriesStack(stack.seriesId)
                                } else {
                                    onOpenDocument(stack.representativeDocument.uri)
                                }
                            },
                            onStackLongClick = { stack ->
                                if (stack.isStack) {
                                    onOpenSeriesStack(stack.seriesId)
                                } else {
                                    actionTargetDoc = stack.representativeDocument
                                }
                            },
                            onDocumentClick = { doc -> onOpenDocument(doc.uri) },
                            onDocumentLongClick = { doc -> actionTargetDoc = doc }
                        )
                    }
                }
            }
        }
    }

    // タイトル別スタックの巻一覧展開ボトムシート（仕様3.1-3）
    val expandedStack = uiState.expandedSeriesStack
    if (expandedStack != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onCloseSeriesStack,
            sheetState = sheetState
        ) {
            SeriesVolumesBottomSheetContent(
                stack = expandedStack,
                viewMode = uiState.viewMode,
                onSelectVolume = { doc ->
                    onCloseSeriesStack()
                    onOpenDocument(doc.uri)
                },
                onVolumeLongClick = { doc ->
                    actionTargetDoc = doc
                }
            )
        }
    }

    // =========================================================================
    // 軽量ファイラー用のボトムシート・ダイアログ群
    // =========================================================================

    val currentActionDoc = actionTargetDoc
    if (currentActionDoc != null) {
        DocumentFilerActionSheet(
            doc = currentActionDoc,
            onRenameClick = { renameTargetDoc = currentActionDoc },
            onMoveClick = { moveTargetDoc = currentActionDoc },
            onDeleteClick = { deleteTargetDoc = currentActionDoc },
            onDismiss = { actionTargetDoc = null }
        )
    }

    val currentRenameDoc = renameTargetDoc
    if (currentRenameDoc != null) {
        TextInputFilerDialog(
            title = "ファイル名の変更 (リネーム)",
            description = "新しいファイル名を入力してください（読書位置・表示設定・サムネイルは自動で引き継がれます）。",
            initialValue = currentRenameDoc.title,
            label = "ファイル名 (拡張子不要)",
            confirmText = "変更する",
            onConfirm = { newName ->
                val target = currentRenameDoc
                renameTargetDoc = null
                onRenameDocument(target, newName)
            },
            onDismiss = { renameTargetDoc = null }
        )
    }

    val currentMoveDoc = moveTargetDoc
    if (currentMoveDoc != null) {
        MoveDocumentDestinationDialog(
            doc = currentMoveDoc,
            availableSubfolderPaths = uiState.allAvailableSubfolderPaths,
            currentRelativePath = uiState.currentRelativePath,
            onConfirmMove = { destRelPath ->
                val target = currentMoveDoc
                moveTargetDoc = null
                onMoveDocument(target, destRelPath)
            },
            onCreateNewSubfolderAndMove = { newFolderName ->
                val target = currentMoveDoc
                moveTargetDoc = null
                val destRelPath = if (uiState.currentRelativePath.isEmpty()) {
                    newFolderName
                } else {
                    "${uiState.currentRelativePath}/$newFolderName"
                }
                onCreateNewSubfolder(newFolderName)
                onMoveDocument(target, destRelPath)
            },
            onDismiss = { moveTargetDoc = null }
        )
    }

    val currentDeleteDoc = deleteTargetDoc
    if (currentDeleteDoc != null) {
        ConfirmDeleteFilerDialog(
            targetName = currentDeleteDoc.title,
            isFolder = false,
            onConfirmDelete = {
                val target = currentDeleteDoc
                deleteTargetDoc = null
                onDeleteDocument(target)
            },
            onDismiss = { deleteTargetDoc = null }
        )
    }

    val currentActionSubfolder = actionTargetSubfolder
    if (currentActionSubfolder != null) {
        SubfolderFilerActionSheet(
            subfolder = currentActionSubfolder,
            onRenameClick = { renameTargetSubfolder = currentActionSubfolder },
            onDeleteClick = { deleteTargetSubfolder = currentActionSubfolder },
            onDismiss = { actionTargetSubfolder = null }
        )
    }

    val currentRenameSubfolder = renameTargetSubfolder
    if (currentRenameSubfolder != null) {
        TextInputFilerDialog(
            title = "フォルダ名の変更",
            description = "フォルダ名を変更すると、配下の全PDFの読書位置・設定・サムネイルも一括で新しいフォルダへ引き継がれます。",
            initialValue = currentRenameSubfolder.name,
            label = "フォルダ名",
            confirmText = "変更する",
            onConfirm = { newName ->
                val target = currentRenameSubfolder
                renameTargetSubfolder = null
                onRenameSubfolder(target, newName)
            },
            onDismiss = { renameTargetSubfolder = null }
        )
    }

    val currentDeleteSubfolder = deleteTargetSubfolder
    if (currentDeleteSubfolder != null) {
        ConfirmDeleteFilerDialog(
            targetName = currentDeleteSubfolder.name,
            isFolder = true,
            onConfirmDelete = {
                val target = currentDeleteSubfolder
                deleteTargetSubfolder = null
                onDeleteSubfolder(target)
            },
            onDismiss = { deleteTargetSubfolder = null }
        )
    }

    if (showCreateSubfolderDialog) {
        val parentLabel = if (uiState.currentRelativePath.isEmpty()) {
            "ホーム（ルート直下）"
        } else {
            uiState.currentRelativePath
        }
        TextInputFilerDialog(
            title = "新規サブフォルダ作成",
            description = "「$parentLabel」の中に新しいフォルダを作成します。",
            initialValue = "",
            label = "新しいフォルダ名",
            confirmText = "作成",
            onConfirm = { folderName ->
                showCreateSubfolderDialog = false
                onCreateNewSubfolder(folderName)
            },
            onDismiss = { showCreateSubfolderDialog = false }
        )
    }

    // フォルダ管理・サブフォルダ再帰探索ON/OFFダイアログ（仕様3.1-1, 3.1-2）
    if (showFolderManagerDialog) {
        FolderManagementDialog(
            folders = uiState.folders,
            onAddFolder = {
                showFolderManagerDialog = false
                folderPickerLauncher.launch(null)
            },
            onAddSmbFolder = {
                showFolderManagerDialog = false
                showAddSmbDialog = true
            },
            onToggleSubfolders = onToggleSubfolders,
            onRemoveFolder = onRemoveFolder,
            onDismiss = { showFolderManagerDialog = false }
        )
    }

    if (showAddSmbDialog) {
        AddSmbFolderDialog(
            onConfirmAdd = { smbUrl, user, pass, domain ->
                showAddSmbDialog = false
                onAddSmbFolder(smbUrl, user, pass, domain)
            },
            onDismiss = { showAddSmbDialog = false }
        )
    }
}

private fun buildSubtitleSummary(uiState: LibraryUiState): String {
    val folderPart = if (uiState.childSubfolders.isNotEmpty()) {
        "${uiState.childSubfolders.size} フォルダ"
    } else ""
    val docPart = if (uiState.isSeriesStackEnabled) {
        "${uiState.seriesStacks.size} アイテム (${uiState.allDocumentsSorted.size} PDF)"
    } else {
        "${uiState.allDocumentsSorted.size} PDF"
    }
    return when {
        folderPart.isNotEmpty() && uiState.allDocumentsSorted.isNotEmpty() -> "$folderPart • $docPart"
        folderPart.isNotEmpty() -> folderPart
        else -> docPart
    }
}

@Composable
private fun FolderBreadcrumbBar(
    breadcrumbs: List<BreadcrumbCrumb>,
    onClickCrumb: (String) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(breadcrumbs.size) { idx ->
                val crumb = breadcrumbs[idx]
                val isLast = idx == breadcrumbs.lastIndex
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = crumb.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isLast) FontWeight.Bold else FontWeight.Medium,
                        color = if (isLast) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onClickCrumb(crumb.targetPath) }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                    if (!isLast) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderFilterBar(
    folders: List<FolderEntity>,
    selectedFolderUri: String?,
    isFolderHierarchyEnabled: Boolean,
    isSeriesStackEnabled: Boolean,
    onSelectFolder: (String?) -> Unit,
    onToggleFolderHierarchy: (Boolean) -> Unit,
    onToggleSeriesStack: (Boolean) -> Unit,
    onCreateSubfolder: () -> Unit,
    onAddSmbFolderClick: () -> Unit,
    onOpenFolderManager: () -> Unit,
    onPickSinglePdf: () -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        item {
            FilterChip(
                selected = isFolderHierarchyEnabled,
                onClick = { onToggleFolderHierarchy(!isFolderHierarchyEnabled) },
                leadingIcon = {
                    Icon(
                        Icons.Default.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = {
                    Text(if (isFolderHierarchyEnabled) "フォルダ階層: ON" else "フラット全件表示")
                }
            )
        }
        item {
            AssistChip(
                onClick = onAddSmbFolderClick,
                leadingIcon = {
                    Icon(
                        Icons.Default.AccountTree,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = { Text("NAS (SMB) 追加") }
            )
        }
        if (folders.isNotEmpty()) {
            item {
                AssistChip(
                    onClick = onCreateSubfolder,
                    leadingIcon = {
                        Icon(
                            Icons.Default.CreateNewFolder,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("新規サブフォルダ") }
                )
            }
        }
        if (folders.size > 1) {
            item {
                FilterChip(
                    selected = selectedFolderUri == null,
                    onClick = { onSelectFolder(null) },
                    label = { Text("すべて") }
                )
            }
            items(folders, key = { it.treeUri }) { folder ->
                FilterChip(
                    selected = selectedFolderUri == folder.treeUri,
                    onClick = { onSelectFolder(folder.treeUri) },
                    leadingIcon = {
                        Icon(
                            Icons.Default.Folder,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text(folder.displayName) }
                )
            }
        }
        item {
            FilterChip(
                selected = isSeriesStackEnabled,
                onClick = { onToggleSeriesStack(!isSeriesStackEnabled) },
                label = { Text(if (isSeriesStackEnabled) "巻スタック: ON" else "巻スタック: OFF") }
            )
        }
        item {
            AssistChip(
                onClick = onPickSinglePdf,
                leadingIcon = {
                    Icon(
                        Icons.Default.Description,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = { Text("単一PDFを開く") }
            )
        }
        if (folders.isNotEmpty()) {
            item {
                AssistChip(
                    onClick = onOpenFolderManager,
                    label = { Text("フォルダ設定") }
                )
            }
        }
    }
}

/**
 * フォルダカードとPDF（またはシリーズスタック）を同一グリッド上で自然順に表示するコンポーネント
 */
@Composable
private fun CombinedFolderAndDocumentGridView(
    subfolders: List<SubfolderGridItem>,
    isSeriesStackEnabled: Boolean,
    stacks: List<SeriesStackItem>,
    documents: List<DocumentEntity>,
    onSubfolderClick: (SubfolderGridItem) -> Unit,
    onSubfolderLongClick: (SubfolderGridItem) -> Unit,
    onStackClick: (SeriesStackItem) -> Unit,
    onStackLongClick: (SeriesStackItem) -> Unit,
    onDocumentClick: (DocumentEntity) -> Unit,
    onDocumentLongClick: (DocumentEntity) -> Unit
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 144.dp),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // 1. サブフォルダグリッドセクション
        if (subfolders.isNotEmpty()) {
            item(
                key = "header_subfolders",
                span = { GridItemSpan(maxLineSpan) }
            ) {
                Text(
                    text = "フォルダ (${subfolders.size}) • 長押しでフォルダ編集",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }

            items(subfolders, key = { "folder_${it.fullPath}" }) { subfolder ->
                SubfolderGridCard(
                    subfolder = subfolder,
                    onClick = { onSubfolderClick(subfolder) },
                    onLongClick = { onSubfolderLongClick(subfolder) }
                )
            }
        }

        // 2. この階層直下のPDFファイルセクション
        val hasFiles = if (isSeriesStackEnabled) stacks.isNotEmpty() else documents.isNotEmpty()
        if (hasFiles && subfolders.isNotEmpty()) {
            item(
                key = "header_files",
                span = { GridItemSpan(maxLineSpan) }
            ) {
                Text(
                    text = "PDFファイル (${documents.size}) • 長押しでリネーム・移動・削除",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                )
            }
        }

        if (isSeriesStackEnabled) {
            items(stacks, key = { "stack_${it.seriesId}" }) { stack ->
                SeriesStackGridCard(
                    stack = stack,
                    onClick = { onStackClick(stack) },
                    onLongClick = { onStackLongClick(stack) }
                )
            }
        } else {
            items(documents, key = { "doc_${it.uri}" }) { doc ->
                DocumentGridCard(
                    doc = doc,
                    onClick = { onDocumentClick(doc) },
                    onLongClick = { onDocumentLongClick(doc) }
                )
            }
        }
    }
}

/**
 * フォルダをグリッド表示するカードコンポーネント
 * フォルダ内の代表PDFのWebPサムネイルプレビュー＋フォルダアイコンバッジ＋フォルダ名＋ファイル数を表示
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SubfolderGridCard(
    subfolder: SubfolderGridItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
        )
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.85f)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (!subfolder.coverThumbnailPath.isNullOrBlank()) {
                    CachedWebpThumbnail(
                        thumbnailPath = subfolder.coverThumbnailPath,
                        modifier = Modifier.fillMaxSize()
                    )
                    // 下部グラデーションオーバーレイでフォルダらしさを強調
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Black.copy(alpha = 0.15f),
                                        Color.Black.copy(alpha = 0.65f)
                                    )
                                )
                            )
                    )
                }

                // 中央または左下のフォルダアイコン
                Icon(
                    imageVector = Icons.Default.Folder,
                    contentDescription = null,
                    tint = if (subfolder.coverThumbnailPath != null) {
                        Color(0xFFFFCA28)
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier
                        .size(if (subfolder.coverThumbnailPath != null) 42.dp else 60.dp)
                        .align(
                            if (subfolder.coverThumbnailPath != null) {
                                Alignment.BottomStart
                            } else {
                                Alignment.Center
                            }
                        )
                        .padding(if (subfolder.coverThumbnailPath != null) 8.dp else 0.dp)
                )

                // 右上の冊数・ファイル数バッジ
                Surface(
                    color = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(bottomStart = 8.dp),
                    modifier = Modifier.align(Alignment.TopEnd)
                ) {
                    Text(
                        text = "${subfolder.totalRecursivePdfCount} 件",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Column(modifier = Modifier.padding(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = subfolder.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        minLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onLongClick,
                        modifier = Modifier.size(22.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "フォルダメニュー",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                val detailLabel = if (subfolder.childSubfolderCount > 0) {
                    "サブフォルダ ${subfolder.childSubfolderCount} • PDF ${subfolder.totalRecursivePdfCount}件"
                } else {
                    "PDF ${subfolder.directPdfCount} ファイル"
                }
                Text(
                    text = detailLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SeriesStackGridCard(
    stack: SeriesStackItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val rep = stack.representativeDocument
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.72f)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                CachedWebpThumbnail(
                    thumbnailPath = rep.thumbnailPath,
                    modifier = Modifier.fillMaxSize()
                )
                if (stack.isStack) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(bottomStart = 8.dp),
                        modifier = Modifier.align(Alignment.TopEnd)
                    ) {
                        Text(
                            text = "全${stack.volumeCount}巻",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                val progress = calculateProgressFraction(rep)
                if (progress > 0f) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .align(Alignment.BottomCenter)
                    )
                }
            }
            Column(modifier = Modifier.padding(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = stack.seriesTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        minLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onLongClick,
                        modifier = Modifier.size(22.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "ファイルメニュー",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (stack.isStack) {
                        "タップして巻一覧を展開 (${stack.volumeCount}冊)"
                    } else if (rep.totalPages > 0) {
                        "${rep.lastReadPage + 1} / ${rep.totalPages} P (${(calculateProgressFraction(rep) * 100).toInt()}%)"
                    } else {
                        formatFileSize(rep.fileSize)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentGridCard(
    doc: DocumentEntity,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.72f)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                CachedWebpThumbnail(
                    thumbnailPath = doc.thumbnailPath,
                    modifier = Modifier.fillMaxSize()
                )
                val progress = calculateProgressFraction(doc)
                if (progress > 0f) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .align(Alignment.BottomCenter)
                    )
                }
            }
            Column(modifier = Modifier.padding(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = doc.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        minLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onLongClick,
                        modifier = Modifier.size(22.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "ファイルメニュー",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (doc.totalPages > 0) {
                        "${doc.lastReadPage + 1}/${doc.totalPages}P (${(calculateProgressFraction(doc) * 100).toInt()}%)"
                    } else {
                        formatFileSize(doc.fileSize)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CombinedFolderAndDocumentListView(
    subfolders: List<SubfolderGridItem>,
    isSeriesStackEnabled: Boolean,
    stacks: List<SeriesStackItem>,
    documents: List<DocumentEntity>,
    onSubfolderClick: (SubfolderGridItem) -> Unit,
    onSubfolderLongClick: (SubfolderGridItem) -> Unit,
    onStackClick: (SeriesStackItem) -> Unit,
    onStackLongClick: (SeriesStackItem) -> Unit,
    onDocumentClick: (DocumentEntity) -> Unit,
    onDocumentLongClick: (DocumentEntity) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(subfolders, key = { "list_folder_${it.fullPath}" }) { sub ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = { onSubfolderClick(sub) },
                        onLongClick = { onSubfolderLongClick(sub) }
                    ),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        tint = Color(0xFFFFB300),
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = sub.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (sub.childSubfolderCount > 0) {
                                "サブフォルダ ${sub.childSubfolderCount} 件 • PDF合計 ${sub.totalRecursivePdfCount} 件"
                            } else {
                                "PDF ${sub.directPdfCount} ファイル"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    IconButton(onClick = { onSubfolderLongClick(sub) }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "フォルダ操作"
                        )
                    }
                }
            }
        }

        if (isSeriesStackEnabled) {
            items(stacks, key = { "list_stack_${it.seriesId}" }) { stack ->
                if (stack.isStack) {
                    val rep = stack.representativeDocument
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onStackClick(stack) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 60.dp, height = 82.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                CachedWebpThumbnail(
                                    thumbnailPath = rep.thumbnailPath,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Badge(containerColor = MaterialTheme.colorScheme.primary) {
                                        Text(
                                            "スタック 全${stack.volumeCount}巻",
                                            modifier = Modifier.padding(horizontal = 4.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stack.seriesTitle,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                val totalBytes = stack.volumes.sumOf { it.fileSize }
                                Text(
                                    text = "合計サイズ: ${formatFileSize(totalBytes)} / 総ページ数: ${stack.totalPagesAllVolumes} P",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "最終閲覧: ${formatTimestamp(stack.lastReadTimestamp)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    DocumentDetailRow(
                        doc = stack.representativeDocument,
                        onClick = { onStackClick(stack) },
                        onLongClick = { onStackLongClick(stack) }
                    )
                }
            }
        } else {
            items(documents, key = { "list_doc_${it.uri}" }) { doc ->
                DocumentDetailRow(
                    doc = doc,
                    onClick = { onDocumentClick(doc) },
                    onLongClick = { onDocumentLongClick(doc) }
                )
            }
        }
    }
}

/**
 * 仕様3.1-4 リスト（詳細）表示アイテム:
 * サムネイル小＋タイトル、ファイルサイズ、総ページ数、進捗率、最終閲覧日時を表示
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentDetailRow(
    doc: DocumentEntity,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val progress = calculateProgressFraction(doc)
    val progressPercent = (progress * 100).toInt()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(width = 56.dp, height = 78.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                CachedWebpThumbnail(
                    thumbnailPath = doc.thumbnailPath,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = doc.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "サイズ: ${formatFileSize(doc.fileSize)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "総ページ: ${if (doc.totalPages > 0) "${doc.totalPages}P" else "未取得"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "進捗: $progressPercent% (${if (doc.totalPages > 0) "${doc.lastReadPage + 1}/${doc.totalPages}" else "-"})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "最終閲覧日時: ${formatTimestamp(doc.lastReadTimestamp)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (progress > 0f) {
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                    )
                }
            }
            IconButton(onClick = onLongClick) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = "ファイル操作"
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SeriesVolumesBottomSheetContent(
    stack: SeriesStackItem,
    viewMode: LibraryViewMode,
    onSelectVolume: (DocumentEntity) -> Unit,
    onVolumeLongClick: (DocumentEntity) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(
            text = stack.seriesTitle,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "全 ${stack.volumeCount} 巻（長押しでリネーム・移動・削除）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider()
        Spacer(modifier = Modifier.height(8.dp))

        if (viewMode == LibraryViewMode.GRID) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 128.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.height(460.dp)
            ) {
                items(stack.volumes, key = { it.uri }) { vol ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { onSelectVolume(vol) },
                                onLongClick = { onVolumeLongClick(vol) }
                            )
                    ) {
                        Column {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.72f)
                            ) {
                                CachedWebpThumbnail(
                                    thumbnailPath = vol.thumbnailPath,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text(
                                    text = vol.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (vol.totalPages > 0) "${vol.lastReadPage + 1}/${vol.totalPages}P" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.height(460.dp)
            ) {
                items(stack.volumes, key = { it.uri }) { vol ->
                    DocumentDetailRow(
                        doc = vol,
                        onClick = { onSelectVolume(vol) },
                        onLongClick = { onVolumeLongClick(vol) }
                    )
                }
            }
        }
    }
}

@Composable
private fun FolderManagementDialog(
    folders: List<FolderEntity>,
    onAddFolder: () -> Unit,
    onAddSmbFolder: () -> Unit,
    onToggleSubfolders: (FolderEntity, Boolean) -> Unit,
    onRemoveFolder: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("指定フォルダ管理・再帰探索設定") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "SAF（端末内）および NAS (SMB) で登録されたフォルダの一覧と、サブフォルダ再帰探索のON/OFFを設定できます。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (folders.isEmpty()) {
                    Text(
                        text = "登録されているフォルダはありません。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    folders.forEach { folder ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = folder.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = { onRemoveFolder(folder.treeUri) }) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "登録解除",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "サブフォルダ再帰探索",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Switch(
                                        checked = folder.includeSubfolders,
                                        onCheckedChange = { checked ->
                                            onToggleSubfolders(folder, checked)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onAddSmbFolder) {
                    Text("NAS (SMB) 追加")
                }
                TextButton(onClick = onAddFolder) {
                    Text("端末フォルダ追加")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("閉じる")
            }
        }
    )
}

@Composable
private fun EmptyLibraryPlaceholder(
    onPickFolder: () -> Unit,
    onAddSmbFolder: () -> Unit,
    onPickSinglePdf: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.PictureAsPdf,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "PDFフォルダが選択されていません",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "「フォルダ追加」または「NAS (SMB) 追加」から漫画・書籍・データシートの入ったフォルダを選択してください。\n初回読み込み時にWebPサムネイルがキャッシュされます。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = onPickFolder,
                    leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                    label = { Text("端末フォルダ (SAF)") }
                )
                AssistChip(
                    onClick = onAddSmbFolder,
                    leadingIcon = { Icon(Icons.Default.AccountTree, contentDescription = null) },
                    label = { Text("NAS (SMB) 追加") }
                )
            }
            AssistChip(
                onClick = onPickSinglePdf,
                leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) },
                label = { Text("単一ファイルを開く") }
            )
        }
    }
}

/**
 * 内部ストレージにキャッシュされたWebPサムネイルのみを非同期デコードして表示するコンポーネント。
 * 一覧スクロール時にはPDF自体を一切開かず、高速なスクロールを維持する。
 */
@Composable
fun CachedWebpThumbnail(
    thumbnailPath: String?,
    modifier: Modifier = Modifier
) {
    val imageBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = thumbnailPath) {
        value = if (thumbnailPath.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(thumbnailPath)
                    if (file.exists()) {
                        BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
                    } else null
                }.getOrNull()
            }
        }
    }

    if (imageBitmap != null) {
        Image(
            bitmap = imageBitmap!!,
            contentDescription = "表紙サムネイル",
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        Box(
            modifier = modifier.background(Color(0xFF2B2D30)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.PictureAsPdf,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.5f),
                modifier = Modifier.size(36.dp)
            )
        }
    }
}

private fun calculateProgressFraction(doc: DocumentEntity): Float {
    if (doc.totalPages <= 0) return 0f
    if (doc.lastReadTimestamp <= 0L && doc.lastReadPage <= 0) return 0f
    return ((doc.lastReadPage + 1).toFloat() / doc.totalPages.toFloat()).coerceIn(0f, 1f)
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "-"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        else -> String.format(Locale.US, "%.0f KB", kb)
    }
}

private fun formatTimestamp(timestamp: Long): String {
    if (timestamp <= 0L) return "未読"
    val sdf = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.JAPAN)
    return sdf.format(Date(timestamp))
}

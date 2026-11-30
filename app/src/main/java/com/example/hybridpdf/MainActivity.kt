package com.example.hybridpdf

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.hybridpdf.ui.library.LibraryScreen
import com.example.hybridpdf.ui.library.LibraryViewModel
import com.example.hybridpdf.ui.theme.HybridPdfTheme
import com.example.hybridpdf.ui.viewer.ViewerScreen
import com.example.hybridpdf.ui.viewer.ViewerViewModel
import com.example.hybridpdf.ui.viewer.VolumeKeyEvent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

class MainActivity : ComponentActivity() {

    private val hardwareVolumeEvents = MutableSharedFlow<VolumeKeyEvent>(extraBufferCapacity = 8)

    /**
     * 物理音量キー（Volume Up / Down）によるページめくり操作対応（仕様3.2-2）
     * ビューワー画面表示中は音量キーイベントをインターセプトしてページ送り・戻りに割り当てる。
     */
    @Volatile
    private var interceptVolumeKeysForViewer: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as HybridPdfApplication
        val repository = app.documentRepository
        val initialViewIntentUri: Uri? = if (intent?.action == Intent.ACTION_VIEW) {
            intent.data
        } else null

        setContent {
            HybridPdfTheme {
                HybridPdfAppNavHost(
                    app = app,
                    repository = repository,
                    hardwareVolumeEvents = hardwareVolumeEvents.asSharedFlow(),
                    initialExternalPdfUri = initialViewIntentUri,
                    onViewerActiveChanged = { active ->
                        interceptVolumeKeysForViewer = active
                    }
                )
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (interceptVolumeKeysForViewer) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    hardwareVolumeEvents.tryEmit(VolumeKeyEvent.NEXT_PAGE)
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    hardwareVolumeEvents.tryEmit(VolumeKeyEvent.PREV_PAGE)
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}

@Composable
private fun HybridPdfAppNavHost(
    app: HybridPdfApplication,
    repository: com.example.hybridpdf.data.repository.DocumentRepository,
    hardwareVolumeEvents: SharedFlow<VolumeKeyEvent>,
    initialExternalPdfUri: Uri?,
    onViewerActiveChanged: (Boolean) -> Unit
) {
    val navController = rememberNavController()
    val libraryViewModel: LibraryViewModel = viewModel(
        factory = LibraryViewModel.Factory(repository)
    )

    // 外部ファイラー等から ACTION_VIEW で直接PDFが開かれた場合
    LaunchedEffect(initialExternalPdfUri) {
        if (initialExternalPdfUri != null) {
            libraryViewModel.openStandalonePdfUri(initialExternalPdfUri) { registeredUri ->
                val encoded = encodeUriForNavRoute(registeredUri)
                navController.navigate("viewer/$encoded")
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = "library"
    ) {
        composable("library") {
            DisposableEffect(Unit) {
                onViewerActiveChanged(false)
                onDispose {}
            }
            val uiState by libraryViewModel.uiState.collectAsStateWithLifecycle()

            LibraryScreen(
                uiState = uiState,
                onSelectFolder = libraryViewModel::selectFolder,
                onAddFolderUri = { uri -> libraryViewModel.addFolderFromTreeUri(uri) },
                onAddSmbFolder = { url, user, pass, domain ->
                    libraryViewModel.addSmbFolder(url, user, pass, domain)
                },
                onOpenSinglePdfUri = { uri ->
                    libraryViewModel.openStandalonePdfUri(uri) { registeredUri ->
                        val encoded = encodeUriForNavRoute(registeredUri)
                        navController.navigate("viewer/$encoded")
                    }
                },
                onToggleSubfolders = libraryViewModel::toggleSubfolderRecursion,
                onRemoveFolder = libraryViewModel::removeFolder,
                onRefreshFolders = libraryViewModel::refreshFolders,
                onToggleViewMode = libraryViewModel::toggleViewMode,
                onToggleFolderHierarchy = libraryViewModel::setFolderHierarchyEnabled,
                onNavigateToSubfolder = libraryViewModel::navigateToSubfolder,
                onNavigateFolderUp = libraryViewModel::navigateFolderUp,
                onToggleSeriesStack = libraryViewModel::setSeriesStackEnabled,
                onSearchQueryChange = libraryViewModel::setSearchQuery,
                onOpenSeriesStack = libraryViewModel::openSeriesStack,
                onCloseSeriesStack = libraryViewModel::closeSeriesStack,
                onOpenDocument = { docUri ->
                    val encoded = encodeUriForNavRoute(docUri)
                    navController.navigate("viewer/$encoded")
                },
                onRenameDocument = libraryViewModel::renameDocument,
                onMoveDocument = libraryViewModel::moveDocument,
                onDeleteDocument = libraryViewModel::deleteDocument,
                onCreateNewSubfolder = libraryViewModel::createNewSubfolder,
                onRenameSubfolder = libraryViewModel::renameSubfolder,
                onDeleteSubfolder = libraryViewModel::deleteSubfolder,
                onClearFilerStatusMessage = libraryViewModel::clearFilerStatusMessage
            )
        }

        composable(
            route = "viewer/{docUri}",
            arguments = listOf(navArgument("docUri") { type = NavType.StringType })
        ) { backStackEntry ->
            val encodedUri = backStackEntry.arguments?.getString("docUri") ?: ""
            val decodedUri = decodeUriFromNavRoute(encodedUri)

            val viewerViewModel: ViewerViewModel = viewModel(
                key = "viewer_$decodedUri",
                factory = ViewerViewModel.Factory(
                    appContext = app.applicationContext,
                    repository = repository,
                    documentUri = decodedUri
                )
            )

            DisposableEffect(Unit) {
                onViewerActiveChanged(true)
                onDispose {
                    onViewerActiveChanged(false)
                }
            }

            // Activity からの音量キー入力を ViewModel へ転送
            LaunchedEffect(hardwareVolumeEvents) {
                hardwareVolumeEvents.collect { keyEvent ->
                    viewerViewModel.dispatchVolumeKey(keyEvent)
                }
            }

            val viewerState by viewerViewModel.uiState.collectAsStateWithLifecycle()

            ViewerScreen(
                uiState = viewerState,
                volumeKeyEvents = viewerViewModel.volumeKeyEvents,
                onBack = { navController.popBackStack() },
                onViewportSizeChanged = viewerViewModel::updateViewportSize,
                onPageChanged = viewerViewModel::onPageChanged,
                onRequestRenderPage = viewerViewModel::getOrRenderPageBitmap,
                onRequestRenderTile = viewerViewModel::renderHighResViewportTile,
                onSetReadingDirection = viewerViewModel::setReadingDirection,
                onRotateCurrentPage90 = viewerViewModel::rotateCurrentPageClockwise90,
                onRotateAllPages90 = viewerViewModel::rotateAllPagesClockwise90,
                onToggleSplitSpreadCurrentPage = viewerViewModel::toggleSplitSpreadCurrentPage,
                onToggleSplitSpreadAllPages = viewerViewModel::toggleSplitSpreadAllPages,
                onToggleJoinWithPreviousPage = viewerViewModel::toggleJoinWithPreviousPage,
                onToggleJoinWithNextPage = viewerViewModel::toggleJoinWithNextPage,
                onSetSpreadConfig = viewerViewModel::setSpreadConfig,
                onSetCropConfig = viewerViewModel::setCropConfig,
                onSetSearchBarVisible = viewerViewModel::setSearchBarVisible,
                onSearchQueryChange = viewerViewModel::updateSearchQuery,
                onNavigateSearchHit = viewerViewModel::navigateSearchHit,
                onTogglePinCurrentPage = viewerViewModel::togglePinCurrentPage,
                onUnpinPage = viewerViewModel::unpinPage,
                onToggleSplitViewMode = viewerViewModel::toggleSplitViewMode,
                onSaveZoomAndPan = viewerViewModel::saveZoomAndPan,
                onToggleHud = viewerViewModel::toggleHud,
                onOpenAdjacentVolume = viewerViewModel::openAdjacentVolume,
                onClearVolumeTransitionNotice = viewerViewModel::clearVolumeTransitionNotice
            )
        }
    }
}

/**
 * Navigation Compose がパスパラメータを内部で1回 Uri.decode してしまうことによる
 * SAF Document URI の二重デコード破損（%3A や %2F の消失）を防ぐため、
 * URL-Safe Base64 でエンコード・デコードして正確に受け渡す。
 */
private fun encodeUriForNavRoute(uriString: String): String {
    return Base64.encodeToString(
        uriString.toByteArray(Charsets.UTF_8),
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
    )
}

private fun decodeUriFromNavRoute(encoded: String): String {
    return runCatching {
        String(
            Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
            Charsets.UTF_8
        )
    }.getOrDefault(encoded)
}

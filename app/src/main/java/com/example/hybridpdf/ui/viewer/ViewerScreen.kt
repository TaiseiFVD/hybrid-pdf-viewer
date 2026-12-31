package com.example.hybridpdf.ui.viewer

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.Toc
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.hybridpdf.util.SpreadPageCalculator
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    uiState: ViewerUiState,
    volumeKeyEvents: SharedFlow<VolumeKeyEvent>,
    onBack: () -> Unit,
    onViewportSizeChanged: (Int, Int) -> Unit,
    onPageChanged: (Int) -> Unit,
    onRequestRenderPage: suspend (Int, SpreadPageCalculator.PageHalf, Int?) -> Bitmap?,
    onRequestRenderTile: suspend (Int, RectF, Int, Int, Int, SpreadPageCalculator.PageHalf, Int?) -> Bitmap?,
    onSetReadingDirection: (ReadingDirection) -> Unit,
    onRotateCurrentPage90: () -> Unit,
    onRotateAllPages90: () -> Unit,
    onToggleSplitSpreadCurrentPage: () -> Unit,
    onToggleSplitSpreadAllPages: () -> Unit,
    onToggleJoinWithPreviousPage: () -> Unit,
    onToggleJoinWithNextPage: () -> Unit,
    onSetSpreadConfig: (Boolean, Boolean) -> Unit,
    onSetCropConfig: (Boolean, Float) -> Unit,
    onSetSearchBarVisible: (Boolean) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onNavigateSearchHit: (Boolean) -> Unit,
    onTogglePinCurrentPage: () -> Unit,
    onUnpinPage: () -> Unit,
    onToggleSplitViewMode: () -> Unit,
    onSaveZoomAndPan: (Float, Float, Float) -> Unit,
    onToggleHud: () -> Unit,
    onOpenAdjacentVolume: (Boolean) -> Unit,
    onClearVolumeTransitionNotice: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val outlineDrawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    var showPageJumpDialog by remember { mutableStateOf(false) }
    var showProfileSettingsSheet by remember { mutableStateOf(false) }

    // 画面タップでメニュー(HUD)を非表示にした際、システム標準の下部ホームバー・上部ステータスバーも連動して非表示にする
    val view = LocalView.current
    LaunchedEffect(uiState.isHudVisible, view) {
        val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
        val insetsController = WindowCompat.getInsetsController(window, view)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (uiState.isHudVisible) {
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        } else {
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(view) {
        onDispose {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    // 仕様3.3-1: 端末横向き時（かつ縦連続スクロール・スプリットビューでない場合）に見開き2ページ並列描画を有効化
    val isSpreadActive = isLandscape &&
        uiState.isSpreadEnabled &&
        !uiState.isSplitViewMode &&
        uiState.readingDirection != ReadingDirection.VERTICAL

    // 仕様3.3-1, 3.3-2 + 50:50ページ分割 + ページ連結: スロット一覧を計算
    val spreadSlots = remember(
        uiState.totalPages,
        isSpreadActive,
        uiState.isCoverOffset,
        uiState.readingDirection,
        uiState.isAllPagesSplitSpread,
        uiState.pageSpecificSplitSpreads,
        uiState.joinedPairStartPages
    ) {
        SpreadPageCalculator.buildSlots(
            totalPages = uiState.totalPages.coerceAtLeast(1),
            isSpreadActive = isSpreadActive,
            isCoverOffset = uiState.isCoverOffset,
            isRtl = uiState.readingDirection == ReadingDirection.RTL,
            isPageSplitSpread = { pageIdx -> uiState.isPageSplitSpread(pageIdx) },
            isPageJoinedWithNext = { pageIdx -> uiState.isPageJoinedWithNext(pageIdx) }
        )
    }

    val currentSlotIndex = remember(spreadSlots, uiState.currentPage) {
        SpreadPageCalculator.findSlotIndexForPage(spreadSlots, uiState.currentPage)
    }

    val slotCount = spreadSlots.size.coerceAtLeast(1)
    val pagerState = rememberPagerState(
        initialPage = currentSlotIndex.coerceIn(0, slotCount - 1),
        pageCount = { slotCount }
    )
    val verticalListState = rememberLazyListState(
        initialFirstVisibleItemIndex = currentSlotIndex.coerceIn(0, slotCount - 1)
    )

    // 巻跨ぎ遷移通知スナックバー表示
    LaunchedEffect(uiState.volumeTransitionNotice) {
        val msg = uiState.volumeTransitionNotice
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            onClearVolumeTransitionNotice()
        }
    }

    val latestCurrentPage by rememberUpdatedState(uiState.currentPage)

    // Pager / LazyColumn の初期レジューム位置合わせと、ユーザーのページめくりによる currentPage 反映を直列実行
    // （ロード直後に pagerState.currentPage == 0 が先に発火してレジューム位置を 0 に上書きしてしまう競合を防止）
    LaunchedEffect(
        pagerState,
        verticalListState,
        spreadSlots,
        uiState.readingDirection,
        uiState.isLoading,
        uiState.documentUri
    ) {
        if (uiState.isLoading || uiState.totalPages <= 0 || spreadSlots.isEmpty()) {
            return@LaunchedEffect
        }
        val targetSlot = SpreadPageCalculator.findSlotIndexForPage(spreadSlots, latestCurrentPage)
            .coerceIn(0, spreadSlots.lastIndex)

        if (uiState.readingDirection == ReadingDirection.VERTICAL) {
            val curSlot = spreadSlots.getOrNull(verticalListState.firstVisibleItemIndex)
            if (curSlot == null || !curSlot.containsPage(latestCurrentPage)) {
                verticalListState.scrollToItem(targetSlot)
            }
            snapshotFlow { verticalListState.firstVisibleItemIndex }
                .distinctUntilChanged()
                .collect { slotIdx ->
                    val slot = spreadSlots.getOrNull(slotIdx)
                    if (slot != null && !slot.containsPage(latestCurrentPage)) {
                        onPageChanged(slot.primaryPageIndex)
                    }
                }
        } else {
            val curSlot = spreadSlots.getOrNull(pagerState.currentPage)
            if (curSlot == null || !curSlot.containsPage(latestCurrentPage)) {
                pagerState.scrollToPage(targetSlot)
            }
            snapshotFlow { pagerState.currentPage }
                .distinctUntilChanged()
                .collect { slotIdx ->
                    val slot = spreadSlots.getOrNull(slotIdx)
                    if (slot != null && !slot.containsPage(latestCurrentPage)) {
                        onPageChanged(slot.primaryPageIndex)
                    }
                }
        }
    }

    // シークバー・目次・ページ番号ジャンプなど、外部操作による currentPage 変更時に Pager を追従させる
    // ※タップやスワイプによる animateScrollToPage 実行中（isScrollInProgress）は中断させない
    LaunchedEffect(uiState.currentPage) {
        if (!uiState.isLoading && uiState.totalPages > 0 && spreadSlots.isNotEmpty()) {
            val targetSlot = SpreadPageCalculator.findSlotIndexForPage(spreadSlots, uiState.currentPage)
                .coerceIn(0, spreadSlots.lastIndex)
            if (uiState.readingDirection == ReadingDirection.VERTICAL) {
                if (!verticalListState.isScrollInProgress) {
                    val curVisibleSlot = spreadSlots.getOrNull(verticalListState.firstVisibleItemIndex)
                    if (curVisibleSlot == null || !curVisibleSlot.containsPage(uiState.currentPage)) {
                        verticalListState.scrollToItem(targetSlot)
                    }
                }
            } else {
                if (!pagerState.isScrollInProgress) {
                    val curPagerSlot = spreadSlots.getOrNull(pagerState.currentPage)
                    if (curPagerSlot == null || !curPagerSlot.containsPage(uiState.currentPage)) {
                        pagerState.scrollToPage(targetSlot)
                    }
                }
            }
        }
    }

    val navigateNextPage: () -> Unit = {
        coroutineScope.launch {
            if (uiState.readingDirection == ReadingDirection.VERTICAL) {
                val curSlot = verticalListState.firstVisibleItemIndex
                if (curSlot < spreadSlots.lastIndex) {
                    val nextSlot = curSlot + 1
                    verticalListState.animateScrollToItem(nextSlot)
                } else if (uiState.hasNextVolume) {
                    onOpenAdjacentVolume(true)
                }
            } else {
                val curSlot = pagerState.currentPage
                if (curSlot < spreadSlots.lastIndex) {
                    val nextSlot = curSlot + 1
                    pagerState.animateScrollToPage(
                        page = nextSlot,
                        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
                    )
                } else if (uiState.hasNextVolume) {
                    onOpenAdjacentVolume(true)
                }
            }
        }
    }

    val navigatePrevPage: () -> Unit = {
        coroutineScope.launch {
            if (uiState.readingDirection == ReadingDirection.VERTICAL) {
                val curSlot = verticalListState.firstVisibleItemIndex
                if (curSlot > 0) {
                    val prevSlot = curSlot - 1
                    verticalListState.animateScrollToItem(prevSlot)
                } else if (uiState.hasPrevVolume) {
                    onOpenAdjacentVolume(false)
                }
            } else {
                val curSlot = pagerState.currentPage
                if (curSlot > 0) {
                    val prevSlot = curSlot - 1
                    pagerState.animateScrollToPage(
                        page = prevSlot,
                        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
                    )
                } else if (uiState.hasPrevVolume) {
                    onOpenAdjacentVolume(false)
                }
            }
        }
    }

    // 物理音量キー連動（仕様3.2-2）
    LaunchedEffect(volumeKeyEvents) {
        volumeKeyEvents.collect { event ->
            when (event) {
                VolumeKeyEvent.NEXT_PAGE -> navigateNextPage()
                VolumeKeyEvent.PREV_PAGE -> navigatePrevPage()
            }
        }
    }

    // 仕様3.4-3: サイドドロワーで目次（Outline / しおり）ツリーを表示
    ModalNavigationDrawer(
        drawerState = outlineDrawerState,
        gesturesEnabled = outlineDrawerState.isOpen,
        drawerContent = {
            OutlineTreeDrawerSheet(
                outlineNodes = uiState.outlineNodes,
                currentPage = uiState.currentPage,
                onJumpToPage = { pageIdx ->
                    coroutineScope.launch { outlineDrawerState.close() }
                    onPageChanged(pageIdx)
                },
                onCloseDrawer = {
                    coroutineScope.launch { outlineDrawerState.close() }
                }
            )
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF141517))
                .onSizeChanged { size ->
                    onViewportSizeChanged(size.width, size.height)
                }
        ) {
            when {
                uiState.isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                uiState.errorMessage != null -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = uiState.errorMessage,
                                color = Color.White,
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            TextButton(onClick = onBack) {
                                Text("ライブラリへ戻る")
                            }
                        }
                    }
                }
                else -> {
                    // 仕様3.4-5: スプリットビューが有効な場合は画面を2分割して片方にピン留めページ、もう片方にメインビューワーを表示
                    val pinnedIdx = uiState.pinnedPageIndex
                    if (pinnedIdx != null && uiState.isSplitViewMode) {
                        if (isLandscape) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                PinnedSplitPane(
                                    pinnedPageIndex = pinnedIdx,
                                    uiState = uiState,
                                    onRequestRenderPage = onRequestRenderPage,
                                    onRequestRenderTile = onRequestRenderTile,
                                    onExitSplitMode = onToggleSplitViewMode,
                                    onUnpin = onUnpinPage,
                                    modifier = Modifier
                                        .weight(0.45f)
                                        .fillMaxHeight()
                                )
                                VerticalDivider(color = MaterialTheme.colorScheme.primary, thickness = 2.dp)
                                Box(
                                    modifier = Modifier
                                        .weight(0.55f)
                                        .fillMaxHeight()
                                ) {
                                    MainDocumentPagerContent(
                                        uiState = uiState,
                                        spreadSlots = spreadSlots,
                                        pagerState = pagerState,
                                        verticalListState = verticalListState,
                                        onRequestRenderPage = onRequestRenderPage,
                                        onRequestRenderTile = onRequestRenderTile,
                                        navigatePrevPage = navigatePrevPage,
                                        navigateNextPage = navigateNextPage,
                                        onToggleHud = onToggleHud,
                                        onSaveZoomAndPan = onSaveZoomAndPan
                                    )
                                }
                            }
                        } else {
                            Column(modifier = Modifier.fillMaxSize()) {
                                PinnedSplitPane(
                                    pinnedPageIndex = pinnedIdx,
                                    uiState = uiState,
                                    onRequestRenderPage = onRequestRenderPage,
                                    onRequestRenderTile = onRequestRenderTile,
                                    onExitSplitMode = onToggleSplitViewMode,
                                    onUnpin = onUnpinPage,
                                    modifier = Modifier
                                        .weight(0.42f)
                                        .fillMaxWidth()
                                )
                                HorizontalDivider(color = MaterialTheme.colorScheme.primary, thickness = 2.dp)
                                Box(
                                    modifier = Modifier
                                        .weight(0.58f)
                                        .fillMaxWidth()
                                ) {
                                    MainDocumentPagerContent(
                                        uiState = uiState,
                                        spreadSlots = spreadSlots,
                                        pagerState = pagerState,
                                        verticalListState = verticalListState,
                                        onRequestRenderPage = onRequestRenderPage,
                                        onRequestRenderTile = onRequestRenderTile,
                                        navigatePrevPage = navigatePrevPage,
                                        navigateNextPage = navigateNextPage,
                                        onToggleHud = onToggleHud,
                                        onSaveZoomAndPan = onSaveZoomAndPan
                                    )
                                }
                            }
                        }
                    } else {
                        MainDocumentPagerContent(
                            uiState = uiState,
                            spreadSlots = spreadSlots,
                            pagerState = pagerState,
                            verticalListState = verticalListState,
                            onRequestRenderPage = onRequestRenderPage,
                            onRequestRenderTile = onRequestRenderTile,
                            navigatePrevPage = navigatePrevPage,
                            navigateNextPage = navigateNextPage,
                            onToggleHud = onToggleHud,
                            onSaveZoomAndPan = onSaveZoomAndPan
                        )
                    }

                    // 仕様3.4-5: フローティング小窓ピン留め表示（スプリットモードでない場合）
                    if (pinnedIdx != null && !uiState.isSplitViewMode) {
                        PinnedReferenceFloatingWindow(
                            pinnedPageIndex = pinnedIdx,
                            documentUri = uiState.documentUri,
                            rotationAngle = uiState.effectiveRotationForPage(pinnedIdx),
                            cacheRevision = uiState.cacheRevision,
                            isSplitScreenMode = uiState.isSplitViewMode,
                            onRequestRenderPage = { p ->
                                onRequestRenderPage(p, SpreadPageCalculator.PageHalf.FULL, null)
                            },
                            onJumpToPinnedPage = onPageChanged,
                            onToggleSplitMode = onToggleSplitViewMode,
                            onUnpin = onUnpinPage,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 80.dp, end = 12.dp)
                        )
                    }
                }
            }

            val activeSlotIndex = if (uiState.readingDirection == ReadingDirection.VERTICAL) {
                verticalListState.firstVisibleItemIndex.coerceIn(0, (spreadSlots.size - 1).coerceAtLeast(0))
            } else {
                pagerState.currentPage.coerceIn(0, (spreadSlots.size - 1).coerceAtLeast(0))
            }
            val activeSlot = spreadSlots.getOrNull(activeSlotIndex) ?: spreadSlots.getOrNull(currentSlotIndex)

            // 上部オーバーレイバー + インクリメンタル検索バー
            Column(modifier = Modifier.align(Alignment.TopCenter)) {
                AnimatedVisibility(
                    visible = uiState.isHudVisible,
                    enter = fadeIn() + slideInVertically { -it },
                    exit = fadeOut() + slideOutVertically { -it }
                ) {
                    val curEffectiveRot = uiState.effectiveRotationForPage(uiState.currentPage)
                    val isCurrentPagePinned = uiState.pinnedPageIndex == uiState.currentPage
                    val isCurrentPageSplitSpread = uiState.isPageSplitSpread(uiState.currentPage)
                    val isCurrentPageJoined = uiState.isPageInJoinedPair(uiState.currentPage)

                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Black.copy(alpha = 0.80f),
                            titleContentColor = Color.White,
                            navigationIconContentColor = Color.White,
                            actionIconContentColor = Color.White
                        ),
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
                            }
                        },
                        title = {
                            Column {
                                Text(
                                    text = uiState.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val modeBadge = when {
                                    isCurrentPageJoined -> " • ページ連結"
                                    isCurrentPageSplitSpread -> " • 50:50分割"
                                    else -> ""
                                }
                                Text(
                                    text = "${uiState.readingDirection.code} • 回転 ${curEffectiveRot}°$modeBadge • P.${activeSlot?.displayPageNumbers() ?: (uiState.currentPage + 1)}/${uiState.totalPages}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.78f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        },
                        actions = {
                            // 仕様3.4-3: 目次（Outline / しおり）サイドドロワー起動
                            IconButton(
                                onClick = {
                                    coroutineScope.launch {
                                        if (outlineDrawerState.isOpen) {
                                            outlineDrawerState.close()
                                        } else {
                                            outlineDrawerState.open()
                                        }
                                    }
                                }
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Toc, contentDescription = "目次ツリー")
                            }

                            // 仕様3.4-4: インクリメンタルテキスト検索バー起動
                            IconButton(
                                onClick = { onSetSearchBarVisible(!uiState.isSearchBarVisible) }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = "テキスト検索",
                                    tint = if (uiState.isSearchBarVisible) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color.White
                                    }
                                )
                            }

                            // 仕様3.4-5: 現在ページをリファレンス小窓へピン留めトグル
                            IconButton(onClick = onTogglePinCurrentPage) {
                                Icon(
                                    imageVector = Icons.Default.PushPin,
                                    contentDescription = "このページをピン留め",
                                    tint = if (isCurrentPagePinned) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color.White
                                    }
                                )
                            }

                            // 仕様3.4-2: 現在ページのみの90度回転トグル
                            IconButton(onClick = onRotateCurrentPage90) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.RotateRight,
                                    contentDescription = "現在ページを90度回転",
                                    tint = if ((uiState.pageSpecificRotations[uiState.currentPage] ?: 0) != 0) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color.White
                                    }
                                )
                            }

                            // 50:50 固定ページ分割トグル（見開きスキャンを50:50で片方ずつ表示）
                            IconButton(onClick = onToggleSplitSpreadCurrentPage) {
                                Icon(
                                    imageVector = Icons.Default.ContentCut,
                                    contentDescription = "50:50ページ分割表示",
                                    tint = if (isCurrentPageSplitSpread) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color.White
                                    }
                                )
                            }

                            // ページ連結トグル（デフォルトで1つ前のページと連結して1画面表示）
                            IconButton(onClick = onToggleJoinWithPreviousPage) {
                                Icon(
                                    imageVector = Icons.Default.Link,
                                    contentDescription = "1つ前のページと連結表示",
                                    tint = if (isCurrentPageJoined) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color.White
                                    }
                                )
                            }

                            // 横画面時の見開き / 表紙単独オフセット切替
                            if (isLandscape && uiState.readingDirection != ReadingDirection.VERTICAL) {
                                IconButton(
                                    onClick = {
                                        when {
                                            uiState.isSpreadEnabled && uiState.isCoverOffset -> {
                                                onSetSpreadConfig(true, false)
                                            }
                                            uiState.isSpreadEnabled && !uiState.isCoverOffset -> {
                                                onSetSpreadConfig(false, true)
                                            }
                                            else -> {
                                                onSetSpreadConfig(true, true)
                                            }
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (uiState.isSpreadEnabled) {
                                            Icons.Default.AutoStories
                                        } else {
                                            Icons.AutoMirrored.Filled.MenuBook
                                        },
                                        contentDescription = "見開き・表紙オフセット切替",
                                        tint = if (uiState.isSpreadEnabled) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            Color.White
                                        }
                                    )
                                }
                            }

                            // 設定ボトムシート起動
                            IconButton(onClick = { showProfileSettingsSheet = true }) {
                                Icon(Icons.Default.Settings, contentDescription = "表示プロファイル設定")
                            }
                        }
                    )
                }

                // 仕様3.4-4: インクリメンタル検索バー
                AnimatedVisibility(
                    visible = uiState.isSearchBarVisible,
                    enter = fadeIn() + slideInVertically { -it },
                    exit = fadeOut() + slideOutVertically { -it }
                ) {
                    DatasheetIncrementalSearchBar(
                        query = uiState.searchQuery,
                        isSearching = uiState.isSearchingText,
                        searchResults = uiState.searchHits,
                        activeResultIndex = uiState.activeSearchHitIndex,
                        onQueryChange = onSearchQueryChange,
                        onPrevHit = { onNavigateSearchHit(false) },
                        onNextHit = { onNavigateSearchHit(true) },
                        onCloseSearch = { onSetSearchBarVisible(false) }
                    )
                }
            }

            // 下部シークバー＆巻移動オーバーレイ
            AnimatedVisibility(
                visible = uiState.isHudVisible && uiState.totalPages > 0,
                enter = fadeIn() + slideInVertically { it },
                exit = fadeOut() + slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                ViewerBottomSeekBar(
                    currentPage = uiState.currentPage,
                    pageLabel = activeSlot?.displayPageNumbers() ?: "${uiState.currentPage + 1}",
                    totalPages = uiState.totalPages,
                    readingDirection = uiState.readingDirection,
                    hasPrevVolume = uiState.hasPrevVolume,
                    hasNextVolume = uiState.hasNextVolume,
                    nextVolumeTitle = uiState.nextVolumeTitle,
                    onSeekToPage = onPageChanged,
                    onOpenPageJumpDialog = { showPageJumpDialog = true },
                    onPrevVolume = { onOpenAdjacentVolume(false) },
                    onNextVolume = { onOpenAdjacentVolume(true) }
                )
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 112.dp)
            )
        }
    }

    if (showPageJumpDialog && uiState.totalPages > 0) {
        PageJumpDialog(
            currentPageOneBased = uiState.currentPage + 1,
            totalPages = uiState.totalPages,
            onConfirmJump = { targetOneBased ->
                showPageJumpDialog = false
                onPageChanged((targetOneBased - 1).coerceIn(0, uiState.totalPages - 1))
            },
            onDismiss = { showPageJumpDialog = false }
        )
    }

    if (showProfileSettingsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showProfileSettingsSheet = false }
        ) {
            ViewerProfileSettingsSheet(
                uiState = uiState,
                onSelectDirection = onSetReadingDirection,
                onSetSpreadConfig = onSetSpreadConfig,
                onSetCropConfig = onSetCropConfig,
                onRotateCurrentPage90 = onRotateCurrentPage90,
                onRotateAllPages90 = onRotateAllPages90,
                onToggleSplitSpreadCurrentPage = onToggleSplitSpreadCurrentPage,
                onToggleSplitSpreadAllPages = onToggleSplitSpreadAllPages,
                onToggleJoinWithPreviousPage = onToggleJoinWithPreviousPage,
                onToggleJoinWithNextPage = onToggleJoinWithNextPage,
                onOpenJumpDialog = {
                    showProfileSettingsSheet = false
                    showPageJumpDialog = true
                }
            )
        }
    }
}

@Composable
private fun MainDocumentPagerContent(
    uiState: ViewerUiState,
    spreadSlots: List<SpreadPageCalculator.SpreadSlot>,
    pagerState: androidx.compose.foundation.pager.PagerState,
    verticalListState: androidx.compose.foundation.lazy.LazyListState,
    onRequestRenderPage: suspend (Int, SpreadPageCalculator.PageHalf, Int?) -> Bitmap?,
    onRequestRenderTile: suspend (Int, RectF, Int, Int, Int, SpreadPageCalculator.PageHalf, Int?) -> Bitmap?,
    navigatePrevPage: () -> Unit,
    navigateNextPage: () -> Unit,
    onToggleHud: () -> Unit,
    onSaveZoomAndPan: (Float, Float, Float) -> Unit
) {
    if (uiState.readingDirection == ReadingDirection.VERTICAL) {
        LazyColumn(
            state = verticalListState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            items(
                count = spreadSlots.size,
                key = { slotIdx ->
                    val slot = spreadSlots[slotIdx]
                    "${uiState.documentUri}_v_${slot.primaryPageIndex}_${slot.pageHalf.code}"
                }
            ) { slotIdx ->
                val slot = spreadSlots[slotIdx]
                PdfSpreadOrSinglePageView(
                    slot = slot,
                    uiState = uiState,
                    onRequestRenderPage = onRequestRenderPage,
                    onRequestRenderTile = onRequestRenderTile,
                    onTapLeftEdge = navigatePrevPage,
                    onTapRightEdge = navigateNextPage,
                    onTapCenter = onToggleHud,
                    onZoomChanged = { _, _, _ -> },
                    isVerticalMode = true
                )
            }
        }
    } else {
        val layoutDir = if (uiState.readingDirection == ReadingDirection.RTL) {
            LayoutDirection.Rtl
        } else {
            LayoutDirection.Ltr
        }
        CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize()
            ) { slotIdx ->
                val slot = spreadSlots.getOrNull(slotIdx)
                    ?: SpreadPageCalculator.SpreadSlot(0, 0, null)

                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    PdfSpreadOrSinglePageView(
                        slot = slot,
                        uiState = uiState,
                        onRequestRenderPage = onRequestRenderPage,
                        onRequestRenderTile = onRequestRenderTile,
                        onTapLeftEdge = {
                            if (uiState.readingDirection == ReadingDirection.RTL) {
                                navigateNextPage()
                            } else {
                                navigatePrevPage()
                            }
                        },
                        onTapRightEdge = {
                            if (uiState.readingDirection == ReadingDirection.RTL) {
                                navigatePrevPage()
                            } else {
                                navigateNextPage()
                            }
                        },
                        onTapCenter = onToggleHud,
                        onZoomChanged = onSaveZoomAndPan,
                        isVerticalMode = false
                    )
                }
            }
        }
    }
}

/**
 * 仕様3.4-5: スプリットビュー（2画面分割表示）時のピン留めサブ画面ペイン
 * ディープズーム（タイルドレンダリング）にも対応し、ピン配置図やブロック図を常時高精細に表示する。
 */
@Composable
private fun PinnedSplitPane(
    pinnedPageIndex: Int,
    uiState: ViewerUiState,
    onRequestRenderPage: suspend (Int, SpreadPageCalculator.PageHalf, Int?) -> Bitmap?,
    onRequestRenderTile: suspend (Int, RectF, Int, Int, Int, SpreadPageCalculator.PageHalf, Int?) -> Bitmap?,
    onExitSplitMode: () -> Unit,
    onUnpin: () -> Unit,
    modifier: Modifier = Modifier
) {
    val effectiveRot = uiState.effectiveRotationForPage(pinnedPageIndex)
    val baseBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = uiState.documentUri,
        key2 = pinnedPageIndex,
        key3 = effectiveRot * 10000 + uiState.cacheRevision
    ) {
        value = onRequestRenderPage(pinnedPageIndex, SpreadPageCalculator.PageHalf.FULL, null)
    }

    Column(
        modifier = modifier.background(Color(0xFF1A1C20))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF282C34))
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.PushPin,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "リファレンス固定表示: P.${pinnedPageIndex + 1} (ディープズーム対応)",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            }
            Row {
                TextButton(
                    onClick = onExitSplitMode,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(28.dp)
                ) {
                    Text("小窓化", style = MaterialTheme.typography.labelSmall)
                }
                IconButton(
                    onClick = onUnpin,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "ピン留め解除",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val bmp = baseBitmap
            if (bmp != null && !bmp.isRecycled) {
                DeepZoomTiledPageCanvas(
                    baseBitmap = bmp,
                    pageIndex = pinnedPageIndex,
                    rotationAngle = effectiveRot,
                    highlightRectsNormalized = emptyList(),
                    activeHighlightRectsNormalized = emptyList(),
                    onRequestRenderTile = { pIdx, normRect, w, h, rot ->
                        onRequestRenderTile(
                            pIdx,
                            normRect,
                            w,
                            h,
                            rot,
                            SpreadPageCalculator.PageHalf.FULL,
                            null
                        )
                    },
                    onTapLeftEdge = {},
                    onTapRightEdge = {},
                    onTapCenter = {},
                    onZoomChanged = { _, _, _ -> }
                )
            } else {
                CircularProgressIndicator(color = Color.White)
            }
        }
    }
}

@Composable
private fun PdfSpreadOrSinglePageView(
    slot: SpreadPageCalculator.SpreadSlot,
    uiState: ViewerUiState,
    onRequestRenderPage: suspend (Int, SpreadPageCalculator.PageHalf, Int?) -> Bitmap?,
    onRequestRenderTile: suspend (Int, RectF, Int, Int, Int, SpreadPageCalculator.PageHalf, Int?) -> Bitmap?,
    onTapLeftEdge: () -> Unit,
    onTapRightEdge: () -> Unit,
    onTapCenter: () -> Unit,
    onZoomChanged: (Float, Float, Float) -> Unit,
    isVerticalMode: Boolean
) {
    val primaryPage = slot.primaryPageIndex
    val secondaryPage = slot.secondaryPageIndex
    val primaryHalf = slot.pageHalf
    val primaryRot = uiState.effectiveRotationForPage(primaryPage)
    val secondaryRot = if (secondaryPage != null) uiState.effectiveRotationForPage(secondaryPage) else 0

    // 単ページ・50:50分割ページ・2ページ連結（見開き）のすべてを統合Bitmapとして取得
    val combinedOrSingleBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = uiState.documentUri,
        key2 = "${primaryPage}_${secondaryPage ?: -1}_${primaryHalf.code}_${uiState.readingDirection.code}",
        key3 = primaryRot * 10000 + secondaryRot * 100 + uiState.cacheRevision
    ) {
        value = onRequestRenderPage(primaryPage, primaryHalf, secondaryPage)
    }

    // このページ内のテキスト検索ハイライト座標リスト（仕様3.4-4）
    val pageHighlights = remember(uiState.searchHits, primaryPage, primaryHalf, secondaryPage) {
        if (primaryHalf != SpreadPageCalculator.PageHalf.FULL || secondaryPage != null) {
            emptyList()
        } else {
            uiState.searchHits
                .filter { it.pageIndex == primaryPage }
                .flatMap { it.boundsNormalized }
        }
    }
    val activeHighlight = remember(uiState.searchHits, uiState.activeSearchHitIndex, primaryPage, primaryHalf, secondaryPage) {
        if (primaryHalf != SpreadPageCalculator.PageHalf.FULL || secondaryPage != null) {
            emptyList()
        } else {
            val activeHit = uiState.searchHits.getOrNull(uiState.activeSearchHitIndex)
            if (activeHit != null && activeHit.pageIndex == primaryPage) {
                activeHit.boundsNormalized
            } else {
                emptyList()
            }
        }
    }

    val bmp = combinedOrSingleBitmap

    if (!isVerticalMode) {
        // 横スライド（RTL / LTR）時は単ページ・50:50分割・ページ連結（見開き）のいずれも
        // DeepZoomTiledPageCanvas で隙間なく画面サイズにフィット＆ディープズーム・スライド遷移対応
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            if (bmp != null && !bmp.isRecycled) {
                DeepZoomTiledPageCanvas(
                    baseBitmap = bmp,
                    pageIndex = primaryPage,
                    rotationAngle = primaryRot,
                    highlightRectsNormalized = pageHighlights,
                    activeHighlightRectsNormalized = activeHighlight,
                    onRequestRenderTile = { pIdx, normRect, w, h, rot ->
                        onRequestRenderTile(pIdx, normRect, w, h, rot, primaryHalf, secondaryPage)
                    },
                    onTapLeftEdge = onTapLeftEdge,
                    onTapRightEdge = onTapRightEdge,
                    onTapCenter = onTapCenter,
                    onZoomChanged = onZoomChanged
                )
            } else {
                CircularProgressIndicator(color = Color.White)
            }
        }
        return
    }

    // 縦連続スクロール時
    var scale by remember(uiState.documentUri, slot.slotIndex) { mutableFloatStateOf(1f) }
    var offsetX by remember(uiState.documentUri, slot.slotIndex) { mutableFloatStateOf(0f) }
    var offsetY by remember(uiState.documentUri, slot.slotIndex) { mutableFloatStateOf(0f) }
    var verticalZoomRevision by remember(uiState.documentUri, slot.slotIndex) { mutableStateOf(0) }
    val latestOnZoomChanged by rememberUpdatedState(onZoomChanged)
    val verticalImageBitmap = remember(bmp) {
        if (bmp != null && !bmp.isRecycled) bmp.asImageBitmap() else null
    }

    LaunchedEffect(verticalZoomRevision) {
        if (verticalZoomRevision > 0) {
            kotlinx.coroutines.delay(350L)
            latestOnZoomChanged(scale, offsetX, offsetY)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(uiState.readingDirection, slot.slotIndex) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        if (scale > 1.05f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            val targetScale = 2.5f
                            val (nextX, nextY) = calculateAnchoredZoomOffset(
                                currentOffsetX = offsetX,
                                currentOffsetY = offsetY,
                                oldScale = scale,
                                newScale = targetScale,
                                pivotX = tapOffset.x,
                                pivotY = tapOffset.y,
                                containerWidth = size.width.toFloat(),
                                containerHeight = size.height.toFloat()
                            )
                            val maxDx = (size.width * (targetScale - 1f)) / 2f
                            val maxDy = (size.height * (targetScale - 1f)) / 2f
                            scale = targetScale
                            offsetX = nextX.coerceIn(-maxDx, maxDx)
                            offsetY = nextY.coerceIn(-maxDy, maxDy)
                        }
                        latestOnZoomChanged(scale, offsetX, offsetY)
                    },
                    onTap = { tapOffset: Offset ->
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val ratioX = tapOffset.x / width
                        when {
                            ratioX < 0.28f -> onTapLeftEdge()
                            ratioX > 0.72f -> onTapRightEdge()
                            else -> onTapCenter()
                        }
                    }
                )
            }
            .then(
                if (scale > 1.01f) {
                    Modifier.pointerInput(slot.slotIndex) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            val oldScale = scale
                            val newScale = (oldScale * zoom).coerceIn(1f, 8f)
                            scale = newScale
                            if (newScale > 1.01f) {
                                val prevPivotX = centroid.x - pan.x
                                val prevPivotY = centroid.y - pan.y
                                val (rawX, rawY) = calculateAnchoredZoomOffset(
                                    currentOffsetX = offsetX,
                                    currentOffsetY = offsetY,
                                    oldScale = oldScale,
                                    newScale = newScale,
                                    pivotX = prevPivotX,
                                    pivotY = prevPivotY,
                                    containerWidth = size.width.toFloat(),
                                    containerHeight = size.height.toFloat(),
                                    panX = pan.x,
                                    panY = pan.y
                                )
                                val maxDx = (size.width * (newScale - 1f)) / 2f
                                val maxDy = (size.height * (newScale - 1f)) / 2f
                                offsetX = rawX.coerceIn(-maxDx, maxDx)
                                offsetY = rawY.coerceIn(-maxDy, maxDy)
                            } else {
                                offsetX = 0f
                                offsetY = 0f
                            }
                            verticalZoomRevision++
                        }
                    }
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        if (verticalImageBitmap != null && bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = verticalImageBitmap,
                contentDescription = "Page ${slot.displayPageNumbers()}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                    }
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(480.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = Color.White)
            }
        }
    }
}

@Composable
private fun ViewerBottomSeekBar(
    currentPage: Int,
    pageLabel: String,
    totalPages: Int,
    readingDirection: ReadingDirection,
    hasPrevVolume: Boolean,
    hasNextVolume: Boolean,
    nextVolumeTitle: String?,
    onSeekToPage: (Int) -> Unit,
    onOpenPageJumpDialog: () -> Unit,
    onPrevVolume: () -> Unit,
    onNextVolume: () -> Unit
) {
    Surface(
        color = Color.Black.copy(alpha = 0.84f),
        contentColor = Color.White,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            if (currentPage >= totalPages - 2 && hasNextVolume && !nextVolumeTitle.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "最終ページの後、次ページ操作で「$nextVolumeTitle」へ連続遷移します",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        TextButton(onClick = onNextVolume) {
                            Text("今すぐ次巻へ", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onPrevVolume,
                    enabled = hasPrevVolume
                ) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("前巻")
                }

                FilterChip(
                    selected = true,
                    onClick = onOpenPageJumpDialog,
                    label = {
                        Text(
                            text = "$pageLabel / $totalPages P (番号指定)",
                            fontWeight = FontWeight.Bold
                        )
                    }
                )

                TextButton(
                    onClick = onNextVolume,
                    enabled = hasNextVolume
                ) {
                    Text("次巻")
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(Icons.Default.SkipNext, contentDescription = null)
                }
            }

            val sliderDir = if (readingDirection == ReadingDirection.RTL) {
                LayoutDirection.Rtl
            } else {
                LayoutDirection.Ltr
            }
            CompositionLocalProvider(LocalLayoutDirection provides sliderDir) {
                val maxIndex = (totalPages - 1).coerceAtLeast(1)
                Slider(
                    value = currentPage.coerceIn(0, maxIndex).toFloat(),
                    onValueChange = { value ->
                        onSeekToPage(value.roundToInt().coerceIn(0, maxIndex))
                    },
                    valueRange = 0f..maxIndex.toFloat(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun PageJumpDialog(
    currentPageOneBased: Int,
    totalPages: Int,
    onConfirmJump: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var inputText by remember { mutableStateOf(currentPageOneBased.toString()) }
    val parsedPage = inputText.toIntOrNull()
    val isValid = parsedPage != null && parsedPage in 1..totalPages

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ページ番号指定ジャンプ") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "移動先のページ番号を入力してください (1 〜 $totalPages)",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { value ->
                        inputText = value.filter { it.isDigit() }
                    },
                    label = { Text("ページ番号") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = inputText.isNotEmpty() && !isValid,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (parsedPage != null) onConfirmJump(parsedPage) },
                enabled = isValid
            ) {
                Text("ジャンプ")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("キャンセル")
            }
        }
    )
}

@Composable
private fun ViewerProfileSettingsSheet(
    uiState: ViewerUiState,
    onSelectDirection: (ReadingDirection) -> Unit,
    onSetSpreadConfig: (Boolean, Boolean) -> Unit,
    onSetCropConfig: (Boolean, Float) -> Unit,
    onRotateCurrentPage90: () -> Unit,
    onRotateAllPages90: () -> Unit,
    onToggleSplitSpreadCurrentPage: () -> Unit,
    onToggleSplitSpreadAllPages: () -> Unit,
    onToggleJoinWithPreviousPage: () -> Unit,
    onToggleJoinWithNextPage: () -> Unit,
    onOpenJumpDialog: () -> Unit
) {
    val curPageOffset = uiState.pageSpecificRotations[uiState.currentPage] ?: 0
    val curEffective = uiState.effectiveRotationForPage(uiState.currentPage)
    val isCurPageSplit = uiState.isPageSplitSpread(uiState.currentPage)
    val joinedPairStart = uiState.findJoinedPairStartForPage(uiState.currentPage)
    val isJoinedWithPrev = joinedPairStart != null && joinedPairStart == uiState.currentPage - 1
    val isJoinedWithNext = joinedPairStart != null && joinedPairStart == uiState.currentPage

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "ハイブリッド表示プロファイル設定",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            OutlinedButton(onClick = onOpenJumpDialog) {
                Icon(Icons.Default.EditLocationAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("ページジャンプ")
            }
        }

        HorizontalDivider()

        Text(
            text = "ページめくり方向",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        ReadingDirection.entries.forEach { dir ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = uiState.readingDirection == dir,
                    onClick = { onSelectDirection(dir) }
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = dir.label,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        HorizontalDivider()

        // 仕様3.4-2: ページ単位の90度回転トグル ＆ 全ページ回転
        Text(
            text = "回路図・図面向け 90度回転（現在合成角度: ${curEffective}°）",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                onClick = onRotateCurrentPage90,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("現在ページのみ (+${curPageOffset}°)")
            }
            OutlinedButton(
                onClick = onRotateAllPages90,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("全ページ (${uiState.rotationAngle}°)")
            }
        }

        HorizontalDivider()

        // 50:50 固定ページ分割（見開きスキャンを50:50で左右片方ずつ画面サイズに合わせて表示）
        Text(
            text = "ページ分割表示（50:50固定で片方ずつ表示）",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                onClick = onToggleSplitSpreadCurrentPage,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("現在ページのみ (${if (isCurPageSplit) "ON" else "OFF"})")
            }
            OutlinedButton(
                onClick = onToggleSplitSpreadAllPages,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("全ページ (${if (uiState.isAllPagesSplitSpread) "ON" else "OFF"})")
            }
        }

        HorizontalDivider()

        // ページ連結（デフォルトで1つ前のページと連結して1画面表示）
        val joinStatusText = if (joinedPairStart != null) {
            "（連結中: P.${joinedPairStart + 1}-${joinedPairStart + 2}）"
        } else {
            "（標準: 前のページと連結）"
        }
        Text(
            text = "ページ連結表示 $joinStatusText",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                onClick = onToggleJoinWithPreviousPage,
                enabled = uiState.totalPages >= 2 && (uiState.currentPage >= 1 || joinedPairStart != null),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("前のページと連結 (${if (isJoinedWithPrev) "ON" else "OFF"})")
            }
            OutlinedButton(
                onClick = onToggleJoinWithNextPage,
                enabled = uiState.currentPage + 1 < uiState.totalPages,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("次のページと連結 (${if (isJoinedWithNext) "ON" else "OFF"})")
            }
        }

        HorizontalDivider()

        // 仕様3.3-1, 3.3-2: 見開き・表紙オフセット
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("横画面時の見開き（2ページ）表示", fontWeight = FontWeight.Medium)
                Text(
                    "端末横向き時に自動で2ページ並列描画",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = uiState.isSpreadEnabled,
                onCheckedChange = { enabled ->
                    onSetSpreadConfig(enabled, uiState.isCoverOffset)
                }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("表紙単独オフセット", fontWeight = FontWeight.Medium)
                Text(
                    "1ページ目（表紙）を単独表示し、2-3ページ目から見開きにする",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = uiState.isCoverOffset,
                enabled = uiState.isSpreadEnabled,
                onCheckedChange = { offset ->
                    onSetSpreadConfig(uiState.isSpreadEnabled, offset)
                }
            )
        }

        HorizontalDivider()

        // 仕様3.3-4: 余白トリミング（Crop）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("スキャン余白の自動トリミング (Auto Crop)", fontWeight = FontWeight.Medium)
                Text(
                    "ページ周囲の白余白を自動検出してクリップ",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = uiState.isAutoCropEnabled,
                onCheckedChange = { autoCrop ->
                    onSetCropConfig(autoCrop, uiState.manualCropMargin)
                }
            )
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "手動アスペクト比余白クリップ",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "${(uiState.manualCropMargin * 100).roundToInt()}%",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }
            Slider(
                value = uiState.manualCropMargin,
                onValueChange = { margin ->
                    onSetCropConfig(uiState.isAutoCropEnabled, margin)
                },
                valueRange = 0f..0.18f,
                steps = 17,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

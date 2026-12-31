package com.example.hybridpdf.ui.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.hybridpdf.data.local.entity.DocumentEntity
import com.example.hybridpdf.data.local.entity.ViewerProfileEntity
import com.example.hybridpdf.data.repository.DocumentRepository
import com.example.hybridpdf.data.smb.SmbClientManager
import com.example.hybridpdf.data.smb.SmbNasCacheManager
import com.example.hybridpdf.data.smb.SmbNasCacheSpec
import com.example.hybridpdf.pdf.PdfOutlineNode
import com.example.hybridpdf.pdf.PdfRenderSession
import com.example.hybridpdf.pdf.PdfSearchHit
import com.example.hybridpdf.util.MarginCropDetector
import com.example.hybridpdf.util.SpreadPageCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ページめくり方向（仕様3.2-1）
 */
enum class ReadingDirection(val code: String, val label: String) {
    RTL("RTL", "右開き (漫画・縦書き)"),
    LTR("LTR", "左開き (洋書・データシート)"),
    VERTICAL("VERTICAL", "縦連続スクロール");

    companion object {
        fun fromCode(code: String?): ReadingDirection {
            return entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: RTL
        }
    }
}

enum class VolumeKeyEvent {
    NEXT_PAGE,
    PREV_PAGE
}

data class ViewerUiState(
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val documentUri: String = "",
    val title: String = "",
    val totalPages: Int = 0,
    val currentPage: Int = 0,
    val readingDirection: ReadingDirection = ReadingDirection.RTL,
    val isSpreadEnabled: Boolean = true,
    val isCoverOffset: Boolean = true,
    val rotationAngle: Int = 0,                       // 全ページ共通ベース回転角度 (0, 90, 180, 270)
    val pageSpecificRotations: Map<Int, Int> = emptyMap(), // ページ単位の個別回転オフセット (仕様3.4-2)
    val isAllPagesSplitSpread: Boolean = false,       // 全ページ共通の50:50ページ分割モード
    val pageSpecificSplitSpreads: Set<Int> = emptySet(), // ページ単位の50:50ページ分割トグル差分
    val joinedPairStartPages: Set<Int> = emptySet(),  // ページ連結の開始ページ集合（K が含まれる場合、Page K と Page K+1 を連結表示）
    val zoomScale: Float = 1.0f,
    val panOffsetX: Float = 0.0f,
    val panOffsetY: Float = 0.0f,
    val isAutoCropEnabled: Boolean = false,
    val manualCropMargin: Float = 0.0f,
    // Phase 3: データシート・回路図・取説モード特化状態
    val outlineNodes: List<PdfOutlineNode> = emptyList(),
    val isSearchBarVisible: Boolean = false,
    val searchQuery: String = "",
    val isSearchingText: Boolean = false,
    val searchHits: List<PdfSearchHit> = emptyList(),
    val activeSearchHitIndex: Int = 0,
    val pinnedPageIndex: Int? = null,                 // リファレンス用ピン留めページ（仕様3.4-5）
    val isSplitViewMode: Boolean = false,             // 小窓 or スプリットビュー切替
    val isHudVisible: Boolean = true,
    val hasNextVolume: Boolean = false,
    val hasPrevVolume: Boolean = false,
    val nextVolumeTitle: String? = null,
    val prevVolumeTitle: String? = null,
    val volumeTransitionNotice: String? = null,
    val cacheRevision: Int = 0
) {
    /**
     * 指定ページの合成回転角度（全体回転 ＋ ページ個別回転）を返す（0, 90, 180, 270）
     */
    fun effectiveRotationForPage(pageIndex: Int): Int {
        val pageOffset = pageSpecificRotations[pageIndex] ?: 0
        return ((rotationAngle + pageOffset) % 360 + 360) % 360
    }

    /**
     * 指定ページが50:50ページ分割（左右を片方ずつ画面サイズに合わせて表示）対象かどうかを返す
     */
    fun isPageSplitSpread(pageIndex: Int): Boolean {
        if (isPageInJoinedPair(pageIndex)) return false
        return if (pageIndex in pageSpecificSplitSpreads) {
            !isAllPagesSplitSpread
        } else {
            isAllPagesSplitSpread
        }
    }

    /**
     * 指定ページが次のページ (pageIndex + 1) と連結指定されているかどうかを返す
     */
    fun isPageJoinedWithNext(pageIndex: Int): Boolean {
        return pageIndex in joinedPairStartPages
    }

    /**
     * 指定ページが含まれる連結ペア (K, K+1) の開始ページインデックス K を返す（未連結なら null）
     */
    fun findJoinedPairStartForPage(pageIndex: Int): Int? {
        return when {
            pageIndex in joinedPairStartPages -> pageIndex
            (pageIndex - 1) in joinedPairStartPages -> pageIndex - 1
            else -> null
        }
    }

    fun isPageInJoinedPair(pageIndex: Int): Boolean {
        return findJoinedPairStartForPage(pageIndex) != null
    }
}

class ViewerViewModel(
    private val appContext: Context,
    private val repository: DocumentRepository,
    initialDocumentUri: String
) : ViewModel() {

    private val _uiState = MutableStateFlow(ViewerUiState(documentUri = initialDocumentUri))
    val uiState: StateFlow<ViewerUiState> = _uiState.asStateFlow()

    private val _volumeKeyEvents = MutableSharedFlow<VolumeKeyEvent>(extraBufferCapacity = 8)
    val volumeKeyEvents: SharedFlow<VolumeKeyEvent> = _volumeKeyEvents.asSharedFlow()

    private var renderSession: PdfRenderSession? = null
    private var seriesVolumes: List<DocumentEntity> = emptyList()
    private var currentLastReadTimestamp: Long = 0L
    private var hasPendingNasSync: Boolean = false
    private var latestZoomScale: Float = 1.0f
    private var latestPanOffsetX: Float = 0.0f
    private var latestPanOffsetY: Float = 0.0f
    private var prefetchJob: Job? = null
    private var searchJob: Job? = null
    private var nasSyncDebounceJob: Job? = null
    private var zoomPersistDebounceJob: Job? = null

    companion object {
        // 操作停止後に NAS へ軽量 JSON（読書位置＋表示設定）を書き出すまでのデバウンス時間
        private const val NAS_SYNC_DEBOUNCE_MS = 5_000L
        // ピンチ・パン操作後のプロファイルDB保存デバウンス時間
        private const val ZOOM_PERSIST_DEBOUNCE_MS = 400L
    }

    private var viewportWidthPx: Int = 1080
    private var viewportHeightPx: Int = 1920

    /**
     * 先読み（プリレンダリング）用 Bitmap キャッシュ（仕様4-3 & OOM対策 仕様4-1）
     */
    private val maxCacheKb = (Runtime.getRuntime().maxMemory() / 1024 / 6).toInt().coerceAtLeast(16 * 1024)
    private val pageBitmapCache = object : LruCache<String, Bitmap>(maxCacheKb) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    init {
        loadDocument(initialDocumentUri)
    }

    fun loadDocument(
        documentUri: String,
        startFromLastPage: Boolean = false,
        startFromFirstPage: Boolean = false,
        transitionMessage: String? = null
    ) {
        viewModelScope.launch {
            // 別ドキュメントへ切り替える前に、未永続化のズーム状態・NAS未送信変更をフラッシュ
            flushPendingZoomPersist()
            flushPendingNasSync()

            _uiState.update {
                it.copy(
                    isLoading = true,
                    errorMessage = null,
                    documentUri = documentUri,
                    volumeTransitionNotice = transitionMessage,
                    searchHits = emptyList(),
                    activeSearchHitIndex = 0,
                    outlineNodes = emptyList()
                )
            }

            prefetchJob?.cancel()
            searchJob?.cancel()
            nasSyncDebounceJob?.cancel()
            zoomPersistDebounceJob?.cancel()
            hasPendingNasSync = false
            currentLastReadTimestamp = 0L
            latestZoomScale = 1.0f
            latestPanOffsetX = 0.0f
            latestPanOffsetY = 0.0f
            synchronized(pageBitmapCache) {
                pageBitmapCache.evictAll()
            }
            withContext(Dispatchers.IO) {
                renderSession?.close()
                renderSession = null
            }

            val parsedUri = Uri.parse(documentUri)
            val docEntity = repository.getDocumentByUri(documentUri)
                ?: repository.registerSinglePdfUri(parsedUri)
            val localProfile = repository.getOrCreateViewerProfile(documentUri)

            val session = PdfRenderSession.open(appContext, parsedUri)
            if (session == null || session.pageCount <= 0) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "PDFファイルを開けませんでした。"
                    )
                }
                return@launch
            }
            renderSession = session

            val totalPages = session.pageCount
            val isSmbDoc = SmbClientManager.isSmbUri(documentUri)

            // NAS (SMB) ファイルの場合、NAS 上の軽量 JSON (読書位置 + 表示設定) とタイムスタンプを比較して新旧判定
            var effectiveProfile = localProfile
            var effectiveLastReadPage = docEntity.lastReadPage
            var effectiveTimestamp = docEntity.lastReadTimestamp
            var shouldPushToNas = false

            if (isSmbDoc) {
                val nasState = SmbNasCacheManager.loadSyncState(appContext, parsedUri)
                when (SmbNasCacheSpec.resolveSyncDirection(docEntity.lastReadTimestamp, nasState)) {
                    SmbNasCacheSpec.SyncDirection.APPLY_NAS_TO_LOCAL -> {
                        val remote = nasState!!
                        effectiveProfile = SmbNasCacheManager.toViewerProfileEntity(documentUri, remote)
                        effectiveLastReadPage = remote.lastReadPage
                        effectiveTimestamp = remote.lastReadTimestamp
                        // NAS 側の最新設定を端末 DB へ取り込む
                        repository.updateViewerProfile(effectiveProfile)
                    }
                    SmbNasCacheSpec.SyncDirection.PUSH_LOCAL_TO_NAS -> {
                        if (effectiveTimestamp <= 0L) {
                            effectiveTimestamp = System.currentTimeMillis()
                        }
                        shouldPushToNas = true
                    }
                    SmbNasCacheSpec.SyncDirection.ALREADY_IN_SYNC -> {
                        // 既に同期済みのため追加の NAS 書き込みは不要
                    }
                }
            } else {
                effectiveTimestamp = System.currentTimeMillis()
            }

            val resumePage = when {
                startFromFirstPage -> 0
                startFromLastPage -> (totalPages - 1).coerceAtLeast(0)
                else -> effectiveLastReadPage.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
            }

            // 巻跨ぎ等で開始ページが明示変更された場合は現在時刻で上書き同期対象とする
            if (isSmbDoc && (startFromFirstPage || startFromLastPage) && resumePage != effectiveLastReadPage) {
                effectiveTimestamp = System.currentTimeMillis()
                shouldPushToNas = true
            }
            currentLastReadTimestamp = effectiveTimestamp

            val volumes = if (!docEntity.seriesId.isNullOrBlank()) {
                repository.getSeriesVolumes(docEntity.seriesId)
            } else {
                emptyList()
            }
            seriesVolumes = volumes
            val currentVolIdx = volumes.indexOfFirst { it.uri == documentUri }
            val prevVol = if (currentVolIdx > 0) volumes[currentVolIdx - 1] else null
            val nextVol = if (currentVolIdx >= 0 && currentVolIdx < volumes.lastIndex) {
                volumes[currentVolIdx + 1]
            } else null

            val parsedPageRotations = parsePageRotations(effectiveProfile.pageRotationsJson)
            val (parsedSplitAll, parsedSplitPages, parsedJoinPages) = parseSplitAndJoinConfig(effectiveProfile.pageRotationsJson)
            val restoredPin = if (effectiveProfile.pinnedPageIndex in 0 until totalPages) {
                effectiveProfile.pinnedPageIndex
            } else null
            latestZoomScale = effectiveProfile.zoomScale
            latestPanOffsetX = effectiveProfile.panOffsetX
            latestPanOffsetY = effectiveProfile.panOffsetY

            _uiState.update {
                it.copy(
                    isLoading = false,
                    documentUri = documentUri,
                    title = docEntity.title,
                    totalPages = totalPages,
                    currentPage = resumePage,
                    readingDirection = ReadingDirection.fromCode(effectiveProfile.readingDirection),
                    isSpreadEnabled = effectiveProfile.isSpreadEnabled,
                    isCoverOffset = effectiveProfile.isCoverOffset,
                    rotationAngle = effectiveProfile.rotationAngle,
                    pageSpecificRotations = parsedPageRotations,
                    isAllPagesSplitSpread = parsedSplitAll,
                    pageSpecificSplitSpreads = parsedSplitPages,
                    joinedPairStartPages = parsedJoinPages,
                    zoomScale = effectiveProfile.zoomScale,
                    panOffsetX = effectiveProfile.panOffsetX,
                    panOffsetY = effectiveProfile.panOffsetY,
                    isAutoCropEnabled = effectiveProfile.isAutoCropEnabled,
                    manualCropMargin = effectiveProfile.manualCropMargin,
                    pinnedPageIndex = restoredPin,
                    hasPrevVolume = prevVol != null,
                    hasNextVolume = nextVol != null,
                    prevVolumeTitle = prevVol?.title,
                    nextVolumeTitle = nextVol?.title
                )
            }

            repository.saveReadingProgress(documentUri, resumePage, effectiveTimestamp)
            triggerPrefetchAround(resumePage)

            if (isSmbDoc && shouldPushToNas) {
                scheduleDebouncedNasSync()
            }

            // バックグラウンドで目次（Outline）ツリーを抽出（仕様3.4-3）
            launch(Dispatchers.IO) {
                val outlines = session.extractOutlineTree()
                _uiState.update { it.copy(outlineNodes = outlines) }
            }
        }
    }

    fun clearVolumeTransitionNotice() {
        _uiState.update { it.copy(volumeTransitionNotice = null) }
    }

    fun updateViewportSize(widthPx: Int, heightPx: Int) {
        if (widthPx > 0 && heightPx > 0) {
            viewportWidthPx = widthPx
            viewportHeightPx = heightPx
            triggerPrefetchAround(_uiState.value.currentPage)
        }
    }

    fun onPageChanged(newPageIndex: Int) {
        val state = _uiState.value
        if (state.isLoading || state.totalPages <= 0) return
        val clamped = newPageIndex.coerceIn(0, state.totalPages - 1)
        if (clamped == state.currentPage) return

        val now = System.currentTimeMillis()
        currentLastReadTimestamp = now
        _uiState.update { it.copy(currentPage = clamped) }
        viewModelScope.launch {
            repository.saveReadingProgress(state.documentUri, clamped, now)
        }
        triggerPrefetchAround(clamped)
        if (SmbClientManager.isSmbUri(state.documentUri)) {
            scheduleDebouncedNasSync()
        }
    }

    /**
     * NAS (SMB) 上のPDFに対する読書位置・表示設定のデバウンス保存。
     * ページめくりのたびに書き込まず、操作が止まって数秒後 (5秒後) に1回だけ軽量 JSON を NAS へ保存する。
     */
    private fun scheduleDebouncedNasSync() {
        val state = _uiState.value
        val docUri = state.documentUri
        if (!SmbClientManager.isSmbUri(docUri) || state.isLoading || state.totalPages <= 0) return

        hasPendingNasSync = true
        nasSyncDebounceJob?.cancel()
        nasSyncDebounceJob = viewModelScope.launch(Dispatchers.IO) {
            delay(NAS_SYNC_DEBOUNCE_MS)
            val latestState = _uiState.value
            if (latestState.documentUri != docUri || latestState.isLoading || latestState.totalPages <= 0) {
                return@launch
            }
            val ts = currentLastReadTimestamp.takeIf { it > 0L } ?: System.currentTimeMillis()
            val profile = buildCurrentViewerProfile(latestState)
            val saved = SmbNasCacheManager.saveSyncState(
                context = appContext,
                smbUri = Uri.parse(docUri),
                lastReadPage = latestState.currentPage,
                lastReadTimestamp = ts,
                profile = profile
            )
            if (saved && _uiState.value.documentUri == docUri && currentLastReadTimestamp == ts) {
                hasPendingNasSync = false
            }
        }
    }

    /**
     * ビューワー終了時や別ファイル切替時に、未送信の変更があれば専用 IO スコープで確実に NAS へフラッシュする。
     */
    private fun flushPendingNasSync() {
        if (!hasPendingNasSync) return
        val state = _uiState.value
        val docUri = state.documentUri
        if (!SmbClientManager.isSmbUri(docUri) || state.isLoading || state.totalPages <= 0) {
            hasPendingNasSync = false
            return
        }
        nasSyncDebounceJob?.cancel()
        hasPendingNasSync = false
        val ts = currentLastReadTimestamp.takeIf { it > 0L } ?: System.currentTimeMillis()
        val profile = buildCurrentViewerProfile(state)
        SmbNasCacheManager.saveSyncStateAsync(
            context = appContext,
            smbUri = Uri.parse(docUri),
            lastReadPage = state.currentPage,
            lastReadTimestamp = ts,
            profile = profile
        )
    }

    /**
     * 前後ページをバックグラウンドスレッドで先行レンダリング（仕様4-3）
     */
    private fun triggerPrefetchAround(centerPage: Int) {
        val session = renderSession ?: return
        val state = _uiState.value
        val total = state.totalPages
        if (total <= 0) return

        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch(Dispatchers.IO) {
            val pagesToPrefetch = buildList {
                add(centerPage)
                add(centerPage + 1)
                add(centerPage - 1)
                add(centerPage + 2)
                add(centerPage - 2)
                state.pinnedPageIndex?.let { add(it) }
            }.filter { it in 0 until total }.distinct()

            for (pageIdx in pagesToPrefetch) {
                val effectiveRot = state.effectiveRotationForPage(pageIdx)
                val key = cacheKey(
                    uri = state.documentUri,
                    pageIndex = pageIdx,
                    rotation = effectiveRot,
                    autoCrop = state.isAutoCropEnabled,
                    manualMargin = state.manualCropMargin
                )
                val cached = synchronized(pageBitmapCache) { pageBitmapCache.get(key) }
                if (cached == null || cached.isRecycled) {
                    val rendered = renderAndCropPageInternal(
                        session = session,
                        pageIndex = pageIdx,
                        rotationAngle = effectiveRot,
                        isAutoCropEnabled = state.isAutoCropEnabled,
                        manualCropMargin = state.manualCropMargin
                    )
                    if (rendered != null) {
                        synchronized(pageBitmapCache) {
                            pageBitmapCache.put(key, rendered)
                        }
                        _uiState.update { it.copy(cacheRevision = it.cacheRevision + 1) }
                    }
                }
            }
        }
    }

    /**
     * 指定ページ（または50:50ページ分割時の左半分/右半分、またはページ連結時の結合Bitmap）のベースBitmapを取得
     */
    suspend fun getOrRenderPageBitmap(
        pageIndex: Int,
        pageHalf: SpreadPageCalculator.PageHalf = SpreadPageCalculator.PageHalf.FULL,
        secondaryPageIndex: Int? = null
    ): Bitmap? {
        val state = _uiState.value
        val session = renderSession ?: return null

        // 2ページ連結（または見開きペア）の隙間なしシームレス結合Bitmap生成
        if (secondaryPageIndex != null) {
            val isRtl = state.readingDirection == ReadingDirection.RTL
            val leftPage = if (isRtl) secondaryPageIndex else pageIndex
            val rightPage = if (isRtl) pageIndex else secondaryPageIndex
            val leftRot = state.effectiveRotationForPage(leftPage)
            val rightRot = state.effectiveRotationForPage(rightPage)
            val joinedKey = cacheKey(
                uri = state.documentUri,
                pageIndex = leftPage,
                rotation = leftRot,
                autoCrop = state.isAutoCropEnabled,
                manualMargin = state.manualCropMargin
            ) + "#joined_${rightPage}_r$rightRot"

            synchronized(pageBitmapCache) {
                val cachedJoined = pageBitmapCache.get(joinedKey)
                if (cachedJoined != null && !cachedJoined.isRecycled) {
                    return cachedJoined
                }
            }

            val leftBmp = getOrRenderPageBitmap(leftPage, SpreadPageCalculator.PageHalf.FULL, null)
                ?: return null
            val rightBmp = getOrRenderPageBitmap(rightPage, SpreadPageCalculator.PageHalf.FULL, null)
                ?: return leftBmp

            val stitched = stitchTwoPagesHorizontally(leftBmp, rightBmp)
            synchronized(pageBitmapCache) {
                pageBitmapCache.put(joinedKey, stitched)
            }
            return stitched
        }

        val effectiveRot = state.effectiveRotationForPage(pageIndex)
        val fullKey = cacheKey(
            uri = state.documentUri,
            pageIndex = pageIndex,
            rotation = effectiveRot,
            autoCrop = state.isAutoCropEnabled,
            manualMargin = state.manualCropMargin
        )

        val halfKey = if (pageHalf == SpreadPageCalculator.PageHalf.FULL) {
            fullKey
        } else {
            "$fullKey#half=${pageHalf.code}"
        }

        synchronized(pageBitmapCache) {
            val cached = pageBitmapCache.get(halfKey)
            if (cached != null && !cached.isRecycled) {
                return cached
            }
        }

        // まず全体ページを取得またはレンダリング
        val fullBitmap = synchronized(pageBitmapCache) {
            pageBitmapCache.get(fullKey)?.takeIf { !it.isRecycled }
        } ?: renderAndCropPageInternal(
            session = session,
            pageIndex = pageIndex,
            rotationAngle = effectiveRot,
            isAutoCropEnabled = state.isAutoCropEnabled,
            manualCropMargin = state.manualCropMargin
        )?.also { rendered ->
            synchronized(pageBitmapCache) {
                pageBitmapCache.put(fullKey, rendered)
            }
        } ?: return null

        if (pageHalf == SpreadPageCalculator.PageHalf.FULL) {
            return fullBitmap
        }

        // 50:50 固定で指定された片側（左半分または右半分）を切り出す
        val halfBitmap = MarginCropDetector.cropPageHalf(
            source = fullBitmap,
            pageHalf = pageHalf
        )
        if (halfBitmap !== fullBitmap) {
            synchronized(pageBitmapCache) {
                pageBitmapCache.put(halfKey, halfBitmap)
            }
        }
        return halfBitmap
    }

    private fun stitchTwoPagesHorizontally(leftBmp: Bitmap, rightBmp: Bitmap): Bitmap {
        val baseH = maxOf(leftBmp.height, rightBmp.height).coerceAtLeast(1)
        val leftScaledW = (leftBmp.width.toFloat() * (baseH.toFloat() / leftBmp.height.coerceAtLeast(1).toFloat()))
            .toInt().coerceAtLeast(1)
        val rightScaledW = (rightBmp.width.toFloat() * (baseH.toFloat() / rightBmp.height.coerceAtLeast(1).toFloat()))
            .toInt().coerceAtLeast(1)
        val rawTotalW = leftScaledW + rightScaledW

        // OOM防止のため長辺を最大2048px以内に収める
        val maxDim = 2048f
        val downScale = minOf(1f, maxDim / maxOf(rawTotalW, baseH).toFloat())
        val outLeftW = (leftScaledW * downScale).toInt().coerceAtLeast(1)
        val outRightW = (rightScaledW * downScale).toInt().coerceAtLeast(1)
        val outTotalW = outLeftW + outRightW
        val outH = (baseH * downScale).toInt().coerceAtLeast(1)

        val combined = Bitmap.createBitmap(outTotalW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(combined)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

        canvas.drawBitmap(
            leftBmp,
            null,
            Rect(0, 0, outLeftW, outH),
            paint
        )
        canvas.drawBitmap(
            rightBmp,
            null,
            Rect(outLeftW, 0, outTotalW, outH),
            paint
        )
        return combined
    }

    /**
     * ディープズーム（タイルドレンダリング）用：
     * 画面内の可視矩形領域（Viewportタイル）のみを高解像度でレンダリングして返す（仕様3.4-1）
     * - 50:50ページ分割時（LEFT_HALF / RIGHT_HALF）は半ページ内の正規化座標を元ページの 0.0..0.5 / 0.5..1.0 へ変換。
     * - ページ連結・見開きペア時（secondaryPageIndex != null）は左半分 (0..0.5) を左ページ、右半分 (0.5..1.0) を右ページから高解像度描画。
     */
    suspend fun renderHighResViewportTile(
        pageIndex: Int,
        normRect: RectF,
        tileWidthPx: Int,
        tileHeightPx: Int,
        rotationAngle: Int,
        pageHalf: SpreadPageCalculator.PageHalf = SpreadPageCalculator.PageHalf.FULL,
        secondaryPageIndex: Int? = null
    ): Bitmap? {
        val session = renderSession ?: return null
        val state = _uiState.value

        if (secondaryPageIndex != null) {
            val isRtl = state.readingDirection == ReadingDirection.RTL
            val leftPage = if (isRtl) secondaryPageIndex else pageIndex
            val rightPage = if (isRtl) pageIndex else secondaryPageIndex
            val leftRot = state.effectiveRotationForPage(leftPage)
            val rightRot = state.effectiveRotationForPage(rightPage)

            if (normRect.right <= 0.50f) {
                val leftNorm = RectF(
                    (normRect.left * 2f).coerceIn(0f, 1f),
                    normRect.top.coerceIn(0f, 1f),
                    (normRect.right * 2f).coerceIn(0.01f, 1f),
                    normRect.bottom.coerceIn(0.01f, 1f)
                )
                return session.renderTile(leftPage, leftNorm, tileWidthPx, tileHeightPx, leftRot)
            }
            if (normRect.left >= 0.50f) {
                val rightNorm = RectF(
                    ((normRect.left - 0.50f) * 2f).coerceIn(0f, 1f),
                    normRect.top.coerceIn(0f, 1f),
                    ((normRect.right - 0.50f) * 2f).coerceIn(0.01f, 1f),
                    normRect.bottom.coerceIn(0.01f, 1f)
                )
                return session.renderTile(rightPage, rightNorm, tileWidthPx, tileHeightPx, rightRot)
            }

            // 連結境界 (x = 0.50f) を跨ぐ拡大タイルの場合は左右それぞれのページタイルを描画して合成
            val safeW = tileWidthPx.coerceIn(64, 1536)
            val safeH = tileHeightPx.coerceIn(64, 1536)
            val totalSpan = (normRect.right - normRect.left).coerceAtLeast(0.001f)
            val leftFraction = ((0.50f - normRect.left) / totalSpan).coerceIn(0.05f, 0.95f)
            val leftTileW = (safeW * leftFraction).toInt().coerceIn(32, safeW - 32)
            val rightTileW = (safeW - leftTileW).coerceAtLeast(32)

            val leftNorm = RectF(
                (normRect.left * 2f).coerceIn(0f, 0.99f),
                normRect.top.coerceIn(0f, 1f),
                1.0f,
                normRect.bottom.coerceIn(0.01f, 1f)
            )
            val rightNorm = RectF(
                0.0f,
                normRect.top.coerceIn(0f, 1f),
                ((normRect.right - 0.50f) * 2f).coerceIn(0.01f, 1f),
                normRect.bottom.coerceIn(0.01f, 1f)
            )

            val leftTileBmp = session.renderTile(leftPage, leftNorm, leftTileW, safeH, leftRot)
            val rightTileBmp = session.renderTile(rightPage, rightNorm, rightTileW, safeH, rightRot)
            if (leftTileBmp == null && rightTileBmp == null) return null

            val combinedTile = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(combinedTile)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            if (leftTileBmp != null) {
                canvas.drawBitmap(leftTileBmp, null, Rect(0, 0, leftTileW, safeH), paint)
                leftTileBmp.recycle()
            }
            if (rightTileBmp != null) {
                canvas.drawBitmap(rightTileBmp, null, Rect(leftTileW, 0, safeW, safeH), paint)
                rightTileBmp.recycle()
            }
            return combinedTile
        }

        val mappedRect = when (pageHalf) {
            SpreadPageCalculator.PageHalf.FULL -> normRect
            SpreadPageCalculator.PageHalf.LEFT_HALF -> {
                RectF(
                    (normRect.left * 0.50f).coerceIn(0f, 0.50f),
                    normRect.top.coerceIn(0f, 1f),
                    (normRect.right * 0.50f).coerceIn(0.01f, 0.50f),
                    normRect.bottom.coerceIn(0.01f, 1f)
                )
            }
            SpreadPageCalculator.PageHalf.RIGHT_HALF -> {
                RectF(
                    (0.50f + normRect.left * 0.50f).coerceIn(0.50f, 1f),
                    normRect.top.coerceIn(0f, 1f),
                    (0.50f + normRect.right * 0.50f).coerceIn(0.51f, 1f),
                    normRect.bottom.coerceIn(0.01f, 1f)
                )
            }
        }
        return session.renderTile(
            pageIndex = pageIndex,
            normRect = mappedRect,
            tileWidthPx = tileWidthPx,
            tileHeightPx = tileHeightPx,
            rotationAngle = rotationAngle
        )
    }

    private suspend fun renderAndCropPageInternal(
        session: PdfRenderSession,
        pageIndex: Int,
        rotationAngle: Int,
        isAutoCropEnabled: Boolean,
        manualCropMargin: Float
    ): Bitmap? {
        val rawBitmap = session.renderPage(
            pageIndex = pageIndex,
            targetWidthPx = viewportWidthPx,
            targetHeightPx = viewportHeightPx,
            rotationAngle = rotationAngle
        ) ?: return null

        if (!isAutoCropEnabled && manualCropMargin <= 0.001f) {
            return rawBitmap
        }

        val cropped = MarginCropDetector.applyCrop(
            source = rawBitmap,
            isAutoCropEnabled = isAutoCropEnabled,
            manualCropMargin = manualCropMargin
        )
        if (cropped !== rawBitmap) {
            rawBitmap.recycle()
        }
        return cropped
    }

    fun setReadingDirection(direction: ReadingDirection) {
        _uiState.update { it.copy(readingDirection = direction) }
        persistCurrentViewerProfile()
    }

    /**
     * 仕様3.4-2: 現在ページのみを90度回転するトグル（横向き回路図・ブロック図用）
     */
    fun rotateCurrentPageClockwise90() {
        val curPage = _uiState.value.currentPage
        val curMap = _uiState.value.pageSpecificRotations.toMutableMap()
        val nextOffset = ((curMap[curPage] ?: 0) + 90) % 360
        if (nextOffset == 0) {
            curMap.remove(curPage)
        } else {
            curMap[curPage] = nextOffset
        }
        _uiState.update {
            it.copy(
                pageSpecificRotations = curMap,
                cacheRevision = it.cacheRevision + 1
            )
        }
        persistCurrentViewerProfile()
        triggerPrefetchAround(curPage)
    }

    /**
     * 仕様3.4-2: 全ページ共通で90度回転するトグル
     */
    fun rotateAllPagesClockwise90() {
        val nextAngle = (_uiState.value.rotationAngle + 90) % 360
        _uiState.update {
            it.copy(
                rotationAngle = nextAngle,
                cacheRevision = it.cacheRevision + 1
            )
        }
        persistCurrentViewerProfile()
        triggerPrefetchAround(_uiState.value.currentPage)
    }

    /**
     * 50:50ページ分割: 現在ページのみ左右分割（片方ずつ画面サイズに合わせて表示）をトグル
     */
    fun toggleSplitSpreadCurrentPage() {
        val curPage = _uiState.value.currentPage
        val nextSplitSet = _uiState.value.pageSpecificSplitSpreads.toMutableSet()
        val nextJoinSet = _uiState.value.joinedPairStartPages.toMutableSet()
        // 分割を有効化する場合はこのページを含む連結を解除
        _uiState.value.findJoinedPairStartForPage(curPage)?.let { nextJoinSet.remove(it) }

        if (curPage in nextSplitSet) {
            nextSplitSet.remove(curPage)
        } else {
            nextSplitSet.add(curPage)
        }
        _uiState.update {
            it.copy(
                pageSpecificSplitSpreads = nextSplitSet,
                joinedPairStartPages = nextJoinSet,
                cacheRevision = it.cacheRevision + 1
            )
        }
        persistCurrentViewerProfile()
    }

    /**
     * 50:50ページ分割: 全ページ共通で左右分割（片方ずつ画面サイズに合わせて表示）をトグル
     */
    fun toggleSplitSpreadAllPages() {
        val nextAll = !_uiState.value.isAllPagesSplitSpread
        _uiState.update {
            it.copy(
                isAllPagesSplitSpread = nextAll,
                pageSpecificSplitSpreads = emptySet(),
                cacheRevision = it.cacheRevision + 1
            )
        }
        persistCurrentViewerProfile()
    }

    /**
     * ページ連結（デフォルト：1つ前のページと連結）トグル
     * - 現在ページが既に連結ペアに含まれている場合は連結を解除する。
     * - 未連結の場合は、デフォルトで「1つ前のページ (curPage - 1) と現在ページ (curPage)」を連結する
     *   （ただし1ページ目 [curPage == 0] の場合は次のページ [0 と 1] を連結）。
     */
    fun toggleJoinWithPreviousPage() {
        val state = _uiState.value
        if (state.totalPages < 2) return
        val curPage = state.currentPage
        val nextJoinSet = state.joinedPairStartPages.toMutableSet()

        val existingPairStart = state.findJoinedPairStartForPage(curPage)
        if (existingPairStart != null) {
            nextJoinSet.remove(existingPairStart)
        } else {
            val pairStart = if (curPage >= 1) curPage - 1 else 0
            // 隣接ページとの重複連結を整理してから追加
            nextJoinSet.remove(pairStart - 1)
            nextJoinSet.remove(pairStart + 1)
            nextJoinSet.add(pairStart)
        }

        _uiState.update {
            it.copy(
                joinedPairStartPages = nextJoinSet,
                cacheRevision = it.cacheRevision + 1
            )
        }
        persistCurrentViewerProfile()
        triggerPrefetchAround(curPage)
    }

    /**
     * ページ連結（次のページと連結）トグル（設定シートからの明示指定用）
     */
    fun toggleJoinWithNextPage() {
        val state = _uiState.value
        val curPage = state.currentPage
        if (curPage + 1 >= state.totalPages) return
        val nextJoinSet = state.joinedPairStartPages.toMutableSet()

        if (curPage in nextJoinSet) {
            nextJoinSet.remove(curPage)
        } else {
            nextJoinSet.remove(curPage - 1)
            nextJoinSet.remove(curPage + 1)
            nextJoinSet.add(curPage)
        }

        _uiState.update {
            it.copy(
                joinedPairStartPages = nextJoinSet,
                cacheRevision = it.cacheRevision + 1
            )
        }
        persistCurrentViewerProfile()
        triggerPrefetchAround(curPage)
    }

    fun setSpreadConfig(isSpreadEnabled: Boolean, isCoverOffset: Boolean) {
        _uiState.update {
            it.copy(
                isSpreadEnabled = isSpreadEnabled,
                isCoverOffset = isCoverOffset
            )
        }
        persistCurrentViewerProfile()
    }

    fun setCropConfig(isAutoCropEnabled: Boolean, manualCropMargin: Float) {
        val clampedMargin = manualCropMargin.coerceIn(0f, 0.20f)
        _uiState.update {
            it.copy(
                isAutoCropEnabled = isAutoCropEnabled,
                manualCropMargin = clampedMargin,
                cacheRevision = it.cacheRevision + 1
            )
        }
        persistCurrentViewerProfile()
        triggerPrefetchAround(_uiState.value.currentPage)
    }

    /**
     * 仕様3.4-4: インクリメンタルテキスト検索（ピン名・型番・レジスタ名等のハイライト＆次/前へジャンプ）
     */
    fun setSearchBarVisible(visible: Boolean) {
        _uiState.update {
            it.copy(
                isSearchBarVisible = visible,
                searchQuery = if (!visible) "" else it.searchQuery,
                searchHits = if (!visible) emptyList() else it.searchHits,
                isSearchingText = false
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.update {
                it.copy(
                    isSearchingText = false,
                    searchHits = emptyList(),
                    activeSearchHitIndex = 0
                )
            }
            return
        }

        val session = renderSession ?: return
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearchingText = true) }
            // インクリメンタル入力のデバウンス
            delay(260)
            val hits = session.searchDocumentText(query)
            val curPage = _uiState.value.currentPage
            // 現在ページ以降で最初にヒットした箇所を初期選択にする
            val bestIdx = hits.indexOfFirst { it.pageIndex >= curPage }.takeIf { it >= 0 } ?: 0
            _uiState.update {
                it.copy(
                    isSearchingText = false,
                    searchHits = hits,
                    activeSearchHitIndex = bestIdx
                )
            }
            hits.getOrNull(bestIdx)?.let { hit ->
                onPageChanged(hit.pageIndex)
            }
        }
    }

    fun navigateSearchHit(next: Boolean) {
        val hits = _uiState.value.searchHits
        if (hits.isEmpty()) return
        val currentIdx = _uiState.value.activeSearchHitIndex
        val newIdx = if (next) {
            (currentIdx + 1) % hits.size
        } else {
            (currentIdx - 1 + hits.size) % hits.size
        }
        _uiState.update { it.copy(activeSearchHitIndex = newIdx) }
        val targetHit = hits[newIdx]
        onPageChanged(targetHit.pageIndex)
    }

    /**
     * 仕様3.4-5: リファレンス用ピン留め（スプリットビュー / サブ画面）
     */
    fun togglePinCurrentPage() {
        val cur = _uiState.value.currentPage
        val currentPin = _uiState.value.pinnedPageIndex
        val nextPin = if (currentPin == cur) null else cur
        _uiState.update {
            it.copy(
                pinnedPageIndex = nextPin,
                isSplitViewMode = if (nextPin == null) false else it.isSplitViewMode
            )
        }
        persistCurrentViewerProfile()
        if (nextPin != null) {
            triggerPrefetchAround(cur)
        }
    }

    fun unpinPage() {
        _uiState.update {
            it.copy(
                pinnedPageIndex = null,
                isSplitViewMode = false
            )
        }
        persistCurrentViewerProfile()
    }

    fun toggleSplitViewMode() {
        _uiState.update { it.copy(isSplitViewMode = !it.isSplitViewMode) }
    }

    /**
     * ズーム倍率・パン位置の保存。
     * UI表示には使われないため _uiState.update による画面全体 Recomposition を起こさず、
     * ViewModel内フィールドに保持したうえで 400ms デバウンスして DB へ永続化する。
     */
    fun saveZoomAndPan(scale: Float, offsetX: Float, offsetY: Float) {
        latestZoomScale = scale
        latestPanOffsetX = offsetX
        latestPanOffsetY = offsetY
        zoomPersistDebounceJob?.cancel()
        zoomPersistDebounceJob = viewModelScope.launch {
            delay(ZOOM_PERSIST_DEBOUNCE_MS)
            persistCurrentViewerProfile()
        }
    }

    private fun flushPendingZoomPersist() {
        val job = zoomPersistDebounceJob
        if (job != null && job.isActive) {
            job.cancel()
            val s = _uiState.value
            if (s.documentUri.isNotBlank() && !s.isLoading && s.totalPages > 0) {
                val profile = buildCurrentViewerProfile(s)
                val isSmb = SmbClientManager.isSmbUri(s.documentUri)
                if (isSmb) {
                    currentLastReadTimestamp = System.currentTimeMillis()
                    hasPendingNasSync = true
                }
                val ts = currentLastReadTimestamp
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    runCatching {
                        repository.updateViewerProfile(profile)
                        if (isSmb && ts > 0L) {
                            repository.saveReadingProgress(s.documentUri, s.currentPage, ts)
                        }
                    }
                }
            }
        }
        zoomPersistDebounceJob = null
    }

    fun toggleHud() {
        _uiState.update { it.copy(isHudVisible = !it.isHudVisible) }
    }

    fun dispatchVolumeKey(event: VolumeKeyEvent) {
        _volumeKeyEvents.tryEmit(event)
    }

    fun openAdjacentVolume(next: Boolean) {
        val curUri = _uiState.value.documentUri
        val idx = seriesVolumes.indexOfFirst { it.uri == curUri }
        if (idx < 0) return
        val target = if (next) {
            seriesVolumes.getOrNull(idx + 1)
        } else {
            seriesVolumes.getOrNull(idx - 1)
        } ?: return

        val notice = if (next) {
            "次巻「${target.title}」の1ページ目へ移動しました"
        } else {
            "前巻「${target.title}」の最終ページへ移動しました"
        }

        loadDocument(
            documentUri = target.uri,
            startFromLastPage = !next,
            startFromFirstPage = next,
            transitionMessage = notice
        )
    }

    private fun buildCurrentViewerProfile(s: ViewerUiState): ViewerProfileEntity {
        return ViewerProfileEntity(
            documentUri = s.documentUri,
            readingDirection = s.readingDirection.code,
            isSpreadEnabled = s.isSpreadEnabled,
            isCoverOffset = s.isCoverOffset,
            rotationAngle = s.rotationAngle,
            pageRotationsJson = serializePageRotationsAndSplits(
                rotations = s.pageSpecificRotations,
                isAllPagesSplit = s.isAllPagesSplitSpread,
                splitPages = s.pageSpecificSplitSpreads,
                joinPages = s.joinedPairStartPages
            ),
            zoomScale = latestZoomScale,
            panOffsetX = latestPanOffsetX,
            panOffsetY = latestPanOffsetY,
            isAutoCropEnabled = s.isAutoCropEnabled,
            manualCropMargin = s.manualCropMargin,
            pinnedPageIndex = s.pinnedPageIndex ?: -1
        )
    }

    private fun persistCurrentViewerProfile() {
        val s = _uiState.value
        if (s.documentUri.isBlank()) return
        val profile = buildCurrentViewerProfile(s)
        val isSmb = SmbClientManager.isSmbUri(s.documentUri)
        val updatedTimestamp = if (isSmb) System.currentTimeMillis() else null
        if (updatedTimestamp != null) {
            currentLastReadTimestamp = updatedTimestamp
        }
        viewModelScope.launch {
            repository.updateViewerProfile(profile)
            if (updatedTimestamp != null) {
                repository.saveReadingProgress(s.documentUri, s.currentPage, updatedTimestamp)
            }
        }
        if (isSmb) {
            scheduleDebouncedNasSync()
        }
    }

    private fun serializePageRotationsAndSplits(
        rotations: Map<Int, Int>,
        isAllPagesSplit: Boolean,
        splitPages: Set<Int>,
        joinPages: Set<Int>
    ): String {
        val rotPart = rotations.entries.joinToString(",") { "${it.key}:${it.value}" }
        if (!isAllPagesSplit && splitPages.isEmpty() && joinPages.isEmpty()) {
            return rotPart
        }
        val splitPagesPart = splitPages.sorted().joinToString(",")
        val joinPagesPart = joinPages.sorted().joinToString(",")
        return "$rotPart|splitAll=${if (isAllPagesSplit) 1 else 0}|splitPages=$splitPagesPart|joinPages=$joinPagesPart"
    }

    private fun parsePageRotations(serialized: String): Map<Int, Int> {
        if (serialized.isBlank()) return emptyMap()
        val rotPart = serialized.substringBefore('|')
        if (rotPart.isBlank()) return emptyMap()
        val result = mutableMapOf<Int, Int>()
        rotPart.split(",").forEach { token ->
            val parts = token.split(":")
            if (parts.size == 2) {
                val p = parts[0].toIntOrNull()
                val r = parts[1].toIntOrNull()
                if (p != null && r != null && r % 360 != 0) {
                    result[p] = ((r % 360) + 360) % 360
                }
            }
        }
        return result
    }

    private fun parseSplitAndJoinConfig(serialized: String): Triple<Boolean, Set<Int>, Set<Int>> {
        if (!serialized.contains('|')) return Triple(false, emptySet(), emptySet())
        var splitAll = false
        val splitPages = mutableSetOf<Int>()
        val joinPages = mutableSetOf<Int>()
        serialized.split('|').drop(1).forEach { segment ->
            when {
                segment.startsWith("splitAll=") -> {
                    splitAll = segment.substringAfter("splitAll=") == "1"
                }
                segment.startsWith("splitPages=") -> {
                    val listStr = segment.substringAfter("splitPages=")
                    if (listStr.isNotBlank()) {
                        listStr.split(',').mapNotNull { it.toIntOrNull() }.forEach {
                            splitPages.add(it)
                        }
                    }
                }
                segment.startsWith("joinPages=") -> {
                    val listStr = segment.substringAfter("joinPages=")
                    if (listStr.isNotBlank()) {
                        listStr.split(',').mapNotNull { it.toIntOrNull() }.forEach {
                            joinPages.add(it)
                        }
                    }
                }
            }
        }
        return Triple(splitAll, splitPages, joinPages)
    }

    private fun cacheKey(
        uri: String,
        pageIndex: Int,
        rotation: Int,
        autoCrop: Boolean,
        manualMargin: Float
    ): String {
        val marginInt = (manualMargin * 1000).toInt()
        return "$uri#p=$pageIndex#r=$rotation#ac=$autoCrop#mm=$marginInt"
    }

    override fun onCleared() {
        super.onCleared()
        // ビューワーを閉じたタイミングで未永続化のズーム状態・NAS未送信変更を確実にフラッシュ
        flushPendingZoomPersist()
        flushPendingNasSync()
        prefetchJob?.cancel()
        searchJob?.cancel()
        nasSyncDebounceJob?.cancel()
        zoomPersistDebounceJob?.cancel()
        renderSession?.close()
        renderSession = null
        synchronized(pageBitmapCache) {
            pageBitmapCache.evictAll()
        }
    }

    class Factory(
        private val appContext: Context,
        private val repository: DocumentRepository,
        private val documentUri: String
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ViewerViewModel(appContext, repository, documentUri) as T
        }
    }
}

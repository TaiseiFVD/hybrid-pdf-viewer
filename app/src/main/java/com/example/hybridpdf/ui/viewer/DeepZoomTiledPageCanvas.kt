package com.example.hybridpdf.ui.viewer

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class CachedTile(
    val normRect: RectF,
    val bitmap: Bitmap,
    val imageBitmap: ImageBitmap
)

private data class TileViewportSnapshot(
    val isGestureActive: Boolean,
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float
)

/**
 * 仕様3.4-1 & 4.1: ディープズーム（タイルドレンダリング）＋ テキスト検索ハイライト描画コンポーネント
 *
 * パフォーマンス最適化:
 * - ズーム・パン変形は Modifier.graphicsLayer に委譲し、ピンチ・パン中の Recomposition と
 *   Canvas の Draw 再記録をゼロにして GPU のみで 60fps 追従させる。
 * - ImageBitmap はベース画像・タイルとも生成時に1回だけ変換してキャッシュする。
 * - ジェスチャー中（指が触れている間）は高解像度タイル生成を一切行わず、
 *   指を離して 180ms 後に可視領域のタイルのみをレンダリングする。
 * - タイル解放時は RenderThread との競合を防ぐため即時 recycle() せずマップから外して GC 回収に委ねる。
 * - onZoomChanged はピンチ・パン中の毎フレームではなく、ジェスチャー終了時およびダブルタップ時のみ通知する。
 *
 * スワイプ操作とピンチズームの両立：
 * - 等倍表示時（scale <= 1.02f）に指1本でドラッグ（スワイプ）した場合はポインターイベントを一切消費（consume）せず、
 *   親の HorizontalPager にスワイプによるページ遷移を行わせる。
 * - 指2本以上（ピンチイン・ピンチアウト）または拡大中（scale > 1.02f）のドラッグのみを消費してパン・ディープズームを行う。
 */
@Composable
fun DeepZoomTiledPageCanvas(
    baseBitmap: Bitmap,
    pageIndex: Int,
    rotationAngle: Int,
    highlightRectsNormalized: List<RectF>,
    activeHighlightRectsNormalized: List<RectF>,
    onRequestRenderTile: suspend (pageIndex: Int, normRect: RectF, tileW: Int, tileH: Int, rotation: Int) -> Bitmap?,
    onTapLeftEdge: () -> Unit,
    onTapRightEdge: () -> Unit,
    onTapCenter: () -> Unit,
    onZoomChanged: (Float, Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestOnRequestRenderTile by rememberUpdatedState(onRequestRenderTile)
    val latestOnTapLeftEdge by rememberUpdatedState(onTapLeftEdge)
    val latestOnTapRightEdge by rememberUpdatedState(onTapRightEdge)
    val latestOnTapCenter by rememberUpdatedState(onTapCenter)
    val latestOnZoomChanged by rememberUpdatedState(onZoomChanged)

    // ベース画像の ImageBitmap 変換をキャッシュ（毎フレームの生成を廃止）
    val baseImageBitmap = remember(baseBitmap) { baseBitmap.asImageBitmap() }

    var containerW by remember { mutableIntStateOf(1) }
    var containerH by remember { mutableIntStateOf(1) }

    var scale by remember(pageIndex, rotationAngle) { mutableFloatStateOf(1f) }
    var offsetX by remember(pageIndex, rotationAngle) { mutableFloatStateOf(0f) }
    var offsetY by remember(pageIndex, rotationAngle) { mutableFloatStateOf(0f) }
    var isGestureActive by remember(pageIndex, rotationAngle) { mutableStateOf(false) }

    // タイルキャッシュ: key = "grid_gx_gy" -> CachedTile（ImageBitmap を生成時に1回だけ変換して保持）
    val activeTiles = remember(pageIndex, rotationAngle) {
        mutableStateMapOf<String, CachedTile>()
    }

    // ページ切り替え・破棄時はマップをクリアして参照を外す（即時 recycle() は RenderThread 競合防止のため行わない）
    DisposableEffect(pageIndex, rotationAngle) {
        onDispose {
            activeTiles.clear()
        }
    }

    // ベースページがコンテナ内で占める基本表示矩形（scale = 1.0 時）を計算
    val bmpRatio = baseBitmap.width.toFloat().coerceAtLeast(1f) /
        baseBitmap.height.toFloat().coerceAtLeast(1f)
    val viewRatio = containerW.toFloat().coerceAtLeast(1f) /
        containerH.toFloat().coerceAtLeast(1f)

    val fitW: Float
    val fitH: Float
    if (bmpRatio > viewRatio) {
        fitW = containerW.toFloat()
        fitH = fitW / bmpRatio
    } else {
        fitH = containerH.toFloat()
        fitW = fitH * bmpRatio
    }

    // ジェスチャー終了後に可視領域の高解像度タイルのみをレンダリング（Composable本体で scale 等を読まず Recomposition ゼロ）
    LaunchedEffect(pageIndex, rotationAngle, fitW, fitH, containerW, containerH) {
        snapshotFlow {
            TileViewportSnapshot(
                isGestureActive = isGestureActive,
                scale = scale,
                offsetX = offsetX,
                offsetY = offsetY
            )
        }.collectLatest { snap ->
            // ジェスチャー中（指が触れている間）はタイル生成を一切行わない
            if (snap.isGestureActive) return@collectLatest

            val gridN = when {
                snap.scale < 1.55f -> 0
                snap.scale < 3.0f -> 2
                snap.scale < 5.5f -> 4
                else -> 8
            }

            if (gridN == 0 || fitW <= 1f || fitH <= 1f) {
                if (activeTiles.isNotEmpty()) {
                    activeTiles.clear()
                }
                return@collectLatest
            }

            // 指を離した後の安定待ちデバウンス（連続ジェスチャー中の無駄なレンダリングを防止）
            delay(180L)

            val scaledW = fitW * snap.scale
            val scaledH = fitH * snap.scale
            val pageLeft = (containerW - scaledW) / 2f + snap.offsetX
            val pageTop = (containerH - scaledH) / 2f + snap.offsetY

            // 画面(0..containerW, 0..containerH)がページ内のどの正規化座標(0..1)に対応するか算出
            val visLeftNorm = ((0f - pageLeft) / scaledW).coerceIn(0f, 1f)
            val visTopNorm = ((0f - pageTop) / scaledH).coerceIn(0f, 1f)
            val visRightNorm = ((containerW.toFloat() - pageLeft) / scaledW).coerceIn(0f, 1f)
            val visBottomNorm = ((containerH.toFloat() - pageTop) / scaledH).coerceIn(0f, 1f)

            if (visRightNorm <= visLeftNorm || visBottomNorm <= visTopNorm) return@collectLatest

            val minGx = (visLeftNorm * gridN).toInt().coerceIn(0, gridN - 1)
            val maxGx = (visRightNorm * gridN).toInt().coerceIn(0, gridN - 1)
            val minGy = (visTopNorm * gridN).toInt().coerceIn(0, gridN - 1)
            val maxGy = (visBottomNorm * gridN).toInt().coerceIn(0, gridN - 1)

            val neededKeys = HashSet<String>((maxGx - minGx + 1) * (maxGy - minGy + 1))
            for (gy in minGy..maxGy) {
                for (gx in minGx..maxGx) {
                    neededKeys.add("${gridN}_${gx}_${gy}")
                }
            }

            // 画面外や別グリッド階層のタイルをマップから外す（即時 recycle() は行わず GC に委ねる）
            val keysToRemove = activeTiles.keys.filter { it !in neededKeys }
            for (k in keysToRemove) {
                activeTiles.remove(k)
            }

            // 可視領域の未描画タイルを高解像度レンダリング（テクスチャ転送負荷を抑えるため上限 768px）
            val tilePixelW = ((scaledW / gridN).roundToInt()).coerceIn(256, 768)
            val tilePixelH = ((scaledH / gridN).roundToInt()).coerceIn(256, 768)

            for (gy in minGy..maxGy) {
                for (gx in minGx..maxGx) {
                    val key = "${gridN}_${gx}_${gy}"
                    val existing = activeTiles[key]
                    if (existing != null && !existing.bitmap.isRecycled) continue

                    val normRect = RectF(
                        gx.toFloat() / gridN.toFloat(),
                        gy.toFloat() / gridN.toFloat(),
                        (gx + 1).toFloat() / gridN.toFloat(),
                        (gy + 1).toFloat() / gridN.toFloat()
                    )

                    val tileBmp = latestOnRequestRenderTile(
                        pageIndex,
                        normRect,
                        tilePixelW,
                        tilePixelH,
                        rotationAngle
                    )
                    if (tileBmp != null && !tileBmp.isRecycled) {
                        activeTiles[key] = CachedTile(
                            normRect = normRect,
                            bitmap = tileBmp,
                            imageBitmap = tileBmp.asImageBitmap()
                        )
                    }
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { sz ->
                containerW = max(1, sz.width)
                containerH = max(1, sz.height)
            }
            .pointerInput(pageIndex, rotationAngle, fitW, fitH) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        // ダブルタップで 1.0x -> 3.0x -> 6.0x -> 1.0x の段階ディープズーム（タップ位置基準）
                        val targetScale = when {
                            scale < 2.2f -> 3.0f
                            scale < 4.8f -> 6.0f
                            else -> 1f
                        }
                        if (targetScale <= 1.02f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            val (nextX, nextY) = calculateAnchoredZoomOffset(
                                currentOffsetX = offsetX,
                                currentOffsetY = offsetY,
                                oldScale = scale,
                                newScale = targetScale,
                                pivotX = tapOffset.x,
                                pivotY = tapOffset.y,
                                containerWidth = size.width.toFloat(),
                                containerHeight = size.height.toFloat(),
                                panX = 0f,
                                panY = 0f
                            )
                            val maxDx = (fitW * targetScale - min(fitW, size.width.toFloat())).coerceAtLeast(0f) / 2f
                            val maxDy = (fitH * targetScale - min(fitH, size.height.toFloat())).coerceAtLeast(0f) / 2f
                            scale = targetScale
                            offsetX = nextX.coerceIn(-maxDx, maxDx)
                            offsetY = nextY.coerceIn(-maxDy, maxDy)
                        }
                        latestOnZoomChanged(scale, offsetX, offsetY)
                    },
                    onTap = { tapOffset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val ratioX = tapOffset.x / w
                        when {
                            ratioX < 0.25f && scale <= 1.05f -> latestOnTapLeftEdge()
                            ratioX > 0.75f && scale <= 1.05f -> latestOnTapRightEdge()
                            else -> latestOnTapCenter()
                        }
                    }
                )
            }
            .pointerInput(pageIndex, rotationAngle, fitW, fitH) {
                // Pager の横スワイプを邪魔しないカスタムマルチタッチ/パン処理
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    isGestureActive = true
                    var zoomOrPanModified = false
                    try {
                        do {
                            val event = awaitPointerEvent()
                            val canceled = event.changes.any { it.isConsumed }
                            if (!canceled) {
                                val pointerCount = event.changes.count { it.pressed }
                                if (pointerCount >= 2) {
                                    // 2本指以上のピンチズーム操作はタッチ2点間中心（centroid）を基準に拡大縮小
                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    if (zoomChange != 1f || panChange != Offset.Zero) {
                                        val oldScale = scale
                                        val newScale = (oldScale * zoomChange).coerceIn(1f, 12f)
                                        val prevCentroid = event.calculateCentroid(useCurrent = false)
                                        val fallbackCenterX = size.width / 2f
                                        val fallbackCenterY = size.height / 2f
                                        val pivotX = if (prevCentroid != Offset.Unspecified) prevCentroid.x else fallbackCenterX
                                        val pivotY = if (prevCentroid != Offset.Unspecified) prevCentroid.y else fallbackCenterY

                                        scale = newScale
                                        if (newScale > 1.02f) {
                                            val (rawOffsetX, rawOffsetY) = calculateAnchoredZoomOffset(
                                                currentOffsetX = offsetX,
                                                currentOffsetY = offsetY,
                                                oldScale = oldScale,
                                                newScale = newScale,
                                                pivotX = pivotX,
                                                pivotY = pivotY,
                                                containerWidth = size.width.toFloat(),
                                                containerHeight = size.height.toFloat(),
                                                panX = panChange.x,
                                                panY = panChange.y
                                            )
                                            val maxDx = (fitW * newScale - min(fitW, size.width.toFloat())).coerceAtLeast(0f) / 2f + size.width * 0.15f
                                            val maxDy = (fitH * newScale - min(fitH, size.height.toFloat())).coerceAtLeast(0f) / 2f + size.height * 0.15f
                                            offsetX = rawOffsetX.coerceIn(-maxDx, maxDx)
                                            offsetY = rawOffsetY.coerceIn(-maxDy, maxDy)
                                        } else {
                                            offsetX = 0f
                                            offsetY = 0f
                                        }
                                        zoomOrPanModified = true
                                    }
                                    event.changes.forEach { change ->
                                        if (change.positionChanged()) {
                                            change.consume()
                                        }
                                    }
                                } else if (pointerCount == 1 && scale > 1.02f) {
                                    // 拡大中（scale > 1.02f）の1本指ドラッグ：
                                    // 端に達していない場合はパン移動として消費し、端に達してさらに外側へスワイプした場合はPagerへ委譲する
                                    val panChange = event.calculatePan()
                                    val maxDx = (fitW * scale - min(fitW, size.width.toFloat())).coerceAtLeast(0f) / 2f
                                    val maxDy = (fitH * scale - min(fitH, size.height.toFloat())).coerceAtLeast(0f) / 2f
                                    val nextX = (offsetX + panChange.x).coerceIn(-maxDx, maxDx)
                                    val nextY = (offsetY + panChange.y).coerceAtLeast(-maxDy).coerceAtMost(maxDy)

                                    val consumedX = abs(nextX - offsetX) > 0.5f
                                    val consumedY = abs(nextY - offsetY) > 0.5f
                                    if (consumedX || consumedY) {
                                        offsetX = nextX
                                        offsetY = nextY
                                        zoomOrPanModified = true
                                    }

                                    if (consumedX || consumedY || abs(panChange.y) > abs(panChange.x)) {
                                        event.changes.forEach { change ->
                                            if (change.positionChanged()) {
                                                change.consume()
                                            }
                                        }
                                    }
                                }
                                // pointerCount == 1 かつ scale <= 1.02f（通常表示時）は何も consume しない
                                // -> HorizontalPager がそのまま1本指スワイプを受け取ってスムーズにページ遷移する
                            }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        isGestureActive = false
                        if (zoomOrPanModified) {
                            latestOnZoomChanged(scale, offsetX, offsetY)
                        }
                    }
                }
            }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    // GPU レイヤー変換（TransformOrigin.Center 基準）：
                    // scale / offsetX / offsetY をここでのみ読むことで、ピンチ・パン中の Recomposition を完全にゼロにする
                    scaleX = scale
                    scaleY = scale
                    translationX = offsetX
                    translationY = offsetY
                }
        ) {
            if (baseBitmap.isRecycled) return@Canvas

            // 等倍基準座標（fitW x fitH の固定矩形）に対して描画し、拡大・移動は GPU (graphicsLayer) に任せる
            val baseLeft = (size.width - fitW) / 2f
            val baseTop = (size.height - fitH) / 2f

            // 1. ベース画像の描画
            drawImage(
                image = baseImageBitmap,
                dstOffset = IntOffset(baseLeft.roundToInt(), baseTop.roundToInt()),
                dstSize = IntSize(fitW.roundToInt().coerceAtLeast(1), fitH.roundToInt().coerceAtLeast(1))
            )

            // 2. ディープズーム時の高解像度ベクタータイルの重ね描き（仕様3.4-1）
            for ((_, tile) in activeTiles) {
                if (!tile.bitmap.isRecycled) {
                    val normRect = tile.normRect
                    val tileLeft = baseLeft + normRect.left * fitW
                    val tileTop = baseTop + normRect.top * fitH
                    val tileW = normRect.width() * fitW
                    val tileH = normRect.height() * fitH

                    drawImage(
                        image = tile.imageBitmap,
                        dstOffset = IntOffset(tileLeft.roundToInt(), tileTop.roundToInt()),
                        dstSize = IntSize(
                            ceil(tileW).toInt().coerceAtLeast(1),
                            ceil(tileH).toInt().coerceAtLeast(1)
                        )
                    )
                }
            }

            // 3. テキスト検索ヒット箇所のハイライト描画（仕様3.4-4）
            for (rect in highlightRectsNormalized) {
                val hlLeft = baseLeft + rect.left * fitW
                val hlTop = baseTop + rect.top * fitH
                val hlW = (rect.width() * fitW).coerceAtLeast(4f)
                val hlH = (rect.height() * fitH).coerceAtLeast(4f)

                drawRect(
                    color = Color(0x66FFEB3B),
                    topLeft = Offset(hlLeft, hlTop),
                    size = Size(hlW, hlH)
                )
            }

            // 現在フォーカス中の検索ヒット箇所（オレンジ枠＋濃いハイライト）
            for (rect in activeHighlightRectsNormalized) {
                val hlLeft = baseLeft + rect.left * fitW
                val hlTop = baseTop + rect.top * fitH
                val hlW = (rect.width() * fitW).coerceAtLeast(6f)
                val hlH = (rect.height() * fitH).coerceAtLeast(6f)

                drawRect(
                    color = Color(0x88FF9800),
                    topLeft = Offset(hlLeft, hlTop),
                    size = Size(hlW, hlH)
                )
                drawRect(
                    color = Color(0xFFFF5722),
                    topLeft = Offset(hlLeft, hlTop),
                    size = Size(hlW, hlH),
                    style = Stroke(width = 2.5f)
                )
            }
        }
    }
}

/**
 * 指定ピボット座標（タッチ2点間の中心またはダブルタップ座標）の真下にあるページ上の点が、
 * 倍率変更 ([oldScale] -> [newScale]) とパン移動 ([panX], [panY]) の後も
 * 同じ指の位置に追従するよう新しいオフセット (offsetX, offsetY) を算出する。
 */
internal fun calculateAnchoredZoomOffset(
    currentOffsetX: Float,
    currentOffsetY: Float,
    oldScale: Float,
    newScale: Float,
    pivotX: Float,
    pivotY: Float,
    containerWidth: Float,
    containerHeight: Float,
    panX: Float = 0f,
    panY: Float = 0f
): Pair<Float, Float> {
    val safeOldScale = oldScale.coerceAtLeast(0.001f)
    val scaleFactor = newScale / safeOldScale
    val relPivotX = pivotX - containerWidth / 2f
    val relPivotY = pivotY - containerHeight / 2f
    val nextOffsetX = (currentOffsetX - relPivotX) * scaleFactor + relPivotX + panX
    val nextOffsetY = (currentOffsetY - relPivotY) * scaleFactor + relPivotY + panY
    return nextOffsetX to nextOffsetY
}

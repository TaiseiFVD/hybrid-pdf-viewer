package com.example.hybridpdf.ui.viewer

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 仕様3.4-1 & 4.1: ディープズーム（タイルドレンダリング）＋ テキスト検索ハイライト描画コンポーネント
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
    var containerW by remember { mutableIntStateOf(1) }
    var containerH by remember { mutableIntStateOf(1) }

    var scale by remember(pageIndex, rotationAngle) { mutableFloatStateOf(1f) }
    var offsetX by remember(pageIndex, rotationAngle) { mutableFloatStateOf(0f) }
    var offsetY by remember(pageIndex, rotationAngle) { mutableFloatStateOf(0f) }

    // タイルキャッシュ: key = "grid_gx_gy" -> pair(normRect, Bitmap)
    val activeTiles = remember(pageIndex, rotationAngle) {
        mutableStateMapOf<String, Pair<RectF, Bitmap>>()
    }

    // コンポーネント破棄時またはページ切り替え時に全タイルBitmapを確実に recycle() してOOMを防止（仕様4.1）
    DisposableEffect(pageIndex, rotationAngle) {
        onDispose {
            val bitmapsToRecycle = activeTiles.values.map { it.second }
            activeTiles.clear()
            bitmapsToRecycle.forEach { bmp ->
                if (!bmp.isRecycled) {
                    bmp.recycle()
                }
            }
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

    // 現在のズーム倍率に応じた分割グリッド数
    val gridN = when {
        scale < 1.55f -> 0
        scale < 3.0f -> 2
        scale < 5.5f -> 4
        else -> 8
    }

    // スケールまたはパン位置が変わった際、Viewport内の可視タイルのみをレンダリングし、画面外タイルを即座に recycle()
    LaunchedEffect(scale, offsetX, offsetY, gridN, pageIndex, rotationAngle, fitW, fitH) {
        if (gridN == 0 || fitW <= 1f || fitH <= 1f) {
            if (activeTiles.isNotEmpty()) {
                val oldBitmaps = activeTiles.values.map { it.second }
                activeTiles.clear()
                oldBitmaps.forEach { bmp ->
                    if (!bmp.isRecycled) bmp.recycle()
                }
            }
            return@LaunchedEffect
        }

        // パン操作中の連続生成を抑えるため短いデバウンスを入れる
        delay(90)

        val scaledW = fitW * scale
        val scaledH = fitH * scale
        val pageLeft = (containerW - scaledW) / 2f + offsetX
        val pageTop = (containerH - scaledH) / 2f + offsetY

        // 画面(0..containerW, 0..containerH)がページ内のどの正規化座標(0..1)に対応するか算出
        val visLeftNorm = ((0f - pageLeft) / scaledW).coerceIn(0f, 1f)
        val visTopNorm = ((0f - pageTop) / scaledH).coerceIn(0f, 1f)
        val visRightNorm = ((containerW.toFloat() - pageLeft) / scaledW).coerceIn(0f, 1f)
        val visBottomNorm = ((containerH.toFloat() - pageTop) / scaledH).coerceIn(0f, 1f)

        if (visRightNorm <= visLeftNorm || visBottomNorm <= visTopNorm) return@LaunchedEffect

        val minGx = (visLeftNorm * gridN).toInt().coerceIn(0, gridN - 1)
        val maxGx = (visRightNorm * gridN).toInt().coerceIn(0, gridN - 1)
        val minGy = (visTopNorm * gridN).toInt().coerceIn(0, gridN - 1)
        val maxGy = (visBottomNorm * gridN).toInt().coerceIn(0, gridN - 1)

        val neededKeys = mutableSetOf<String>()
        for (gy in minGy..maxGy) {
            for (gx in minGx..maxGx) {
                neededKeys.add("${gridN}_${gx}_${gy}")
            }
        }

        // 仕様4.1: 画面外になったタイルや別グリッド階層のタイルを即座に Bitmap.recycle()
        val keysToRemove = activeTiles.keys.filter { it !in neededKeys }
        for (k in keysToRemove) {
            activeTiles.remove(k)?.second?.let { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
        }

        // 可視領域の未描画タイルを高解像度レンダリング
        val tilePixelW = ((scaledW / gridN).roundToInt()).coerceIn(256, 1024)
        val tilePixelH = ((scaledH / gridN).roundToInt()).coerceIn(256, 1024)

        for (gy in minGy..maxGy) {
            for (gx in minGx..maxGx) {
                val key = "${gridN}_${gx}_${gy}"
                val existing = activeTiles[key]
                if (existing != null && !existing.second.isRecycled) continue

                val normRect = RectF(
                    gx.toFloat() / gridN.toFloat(),
                    gy.toFloat() / gridN.toFloat(),
                    (gx + 1).toFloat() / gridN.toFloat(),
                    (gy + 1).toFloat() / gridN.toFloat()
                )

                val tileBmp = onRequestRenderTile(
                    pageIndex,
                    normRect,
                    tilePixelW,
                    tilePixelH,
                    rotationAngle
                )
                if (tileBmp != null && !tileBmp.isRecycled) {
                    activeTiles[key] = normRect to tileBmp
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { sz ->
                containerW = max(1, sz.width)
                containerH = max(1, sz.height)
            }
            .pointerInput(pageIndex, rotationAngle) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        // ダブルタップで 1.0x -> 3.0x -> 6.0x -> 1.0x の段階ディープズーム
                        if (scale < 2.2f) {
                            val targetScale = 3.0f
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            offsetX = ((cx - tapOffset.x) * (targetScale - 1f)).coerceIn(
                                -size.width * (targetScale - 1f) / 2f,
                                size.width * (targetScale - 1f) / 2f
                            )
                            offsetY = ((cy - tapOffset.y) * (targetScale - 1f)).coerceIn(
                                -size.height * (targetScale - 1f) / 2f,
                                size.height * (targetScale - 1f) / 2f
                            )
                            scale = targetScale
                        } else if (scale < 4.8f) {
                            scale = 6.0f
                        } else {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        }
                        onZoomChanged(scale, offsetX, offsetY)
                    },
                    onTap = { tapOffset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val ratioX = tapOffset.x / w
                        when {
                            ratioX < 0.25f && scale <= 1.05f -> onTapLeftEdge()
                            ratioX > 0.75f && scale <= 1.05f -> onTapRightEdge()
                            else -> onTapCenter()
                        }
                    }
                )
            }
            .pointerInput(pageIndex, rotationAngle, fitW, fitH) {
                // Pager の横スワイプを邪魔しないカスタムマルチタッチ/パン処理
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val canceled = event.changes.any { it.isConsumed }
                        if (!canceled) {
                            val pointerCount = event.changes.count { it.pressed }
                            if (pointerCount >= 2) {
                                // 2本指以上のピンチズーム操作は常に処理してイベント消費
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                if (zoomChange != 1f || panChange != Offset.Zero) {
                                    val newScale = (scale * zoomChange).coerceIn(1f, 12f)
                                    scale = newScale
                                    if (newScale > 1.02f) {
                                        val maxDx = (fitW * newScale - min(fitW, size.width.toFloat())).coerceAtLeast(0f) / 2f + size.width * 0.15f
                                        val maxDy = (fitH * newScale - min(fitH, size.height.toFloat())).coerceAtLeast(0f) / 2f + size.height * 0.15f
                                        offsetX = (offsetX + panChange.x).coerceIn(-maxDx, maxDx)
                                        offsetY = (offsetY + panChange.y).coerceIn(-maxDy, maxDy)
                                    } else {
                                        offsetX = 0f
                                        offsetY = 0f
                                    }
                                    onZoomChanged(scale, offsetX, offsetY)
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
                                val nextY = (offsetY + panChange.y).coerceIn(-maxDy, maxDy)

                                val consumedX = abs(nextX - offsetX) > 0.5f
                                val consumedY = abs(nextY - offsetY) > 0.5f
                                offsetX = nextX
                                offsetY = nextY
                                onZoomChanged(scale, offsetX, offsetY)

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
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (baseBitmap.isRecycled) return@Canvas

            val scaledW = fitW * scale
            val scaledH = fitH * scale
            val pageLeft = (size.width - scaledW) / 2f + offsetX
            val pageTop = (size.height - scaledH) / 2f + offsetY

            // 1. ベース画像の描画
            drawImage(
                image = baseBitmap.asImageBitmap(),
                dstOffset = IntOffset(pageLeft.roundToInt(), pageTop.roundToInt()),
                dstSize = IntSize(scaledW.roundToInt().coerceAtLeast(1), scaledH.roundToInt().coerceAtLeast(1))
            )

            // 2. ディープズーム時の高解像度ベクタータイルの重ね描き（仕様3.4-1）
            if (scale >= 1.55f) {
                for ((_, pair) in activeTiles) {
                    val (normRect, tileBmp) = pair
                    if (!tileBmp.isRecycled) {
                        val tileLeft = pageLeft + normRect.left * scaledW
                        val tileTop = pageTop + normRect.top * scaledH
                        val tileW = normRect.width() * scaledW
                        val tileH = normRect.height() * scaledH

                        drawImage(
                            image = tileBmp.asImageBitmap(),
                            dstOffset = IntOffset(tileLeft.roundToInt(), tileTop.roundToInt()),
                            dstSize = IntSize(
                                tileW.roundToInt().coerceAtLeast(1),
                                tileH.roundToInt().coerceAtLeast(1)
                            )
                        )
                    }
                }
            }

            // 3. テキスト検索ヒット箇所のハイライト描画（仕様3.4-4）
            for (rect in highlightRectsNormalized) {
                val hlLeft = pageLeft + rect.left * scaledW
                val hlTop = pageTop + rect.top * scaledH
                val hlW = (rect.width() * scaledW).coerceAtLeast(6f)
                val hlH = (rect.height() * scaledH).coerceAtLeast(6f)

                drawRect(
                    color = Color(0x66FFEB3B),
                    topLeft = Offset(hlLeft, hlTop),
                    size = Size(hlW, hlH)
                )
            }

            // 現在フォーカス中の検索ヒット箇所（オレンジ枠＋濃いハイライト）
            for (rect in activeHighlightRectsNormalized) {
                val hlLeft = pageLeft + rect.left * scaledW
                val hlTop = pageTop + rect.top * scaledH
                val hlW = (rect.width() * scaledW).coerceAtLeast(8f)
                val hlH = (rect.height() * scaledH).coerceAtLeast(8f)

                drawRect(
                    color = Color(0x88FF9800),
                    topLeft = Offset(hlLeft, hlTop),
                    size = Size(hlW, hlH)
                )
                drawRect(
                    color = Color(0xFFFF5722),
                    topLeft = Offset(hlLeft, hlTop),
                    size = Size(hlW, hlH),
                    style = Stroke(width = 3f)
                )
            }
        }
    }
}

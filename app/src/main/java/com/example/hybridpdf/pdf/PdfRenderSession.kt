package com.example.hybridpdf.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import android.system.Os
import android.system.OsConstants
import android.util.Size
import com.example.hybridpdf.data.smb.SmbClientManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.FileInputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * PDF目次（Outline / Bookmark）ノード（仕様3.4-3）
 */
data class PdfOutlineNode(
    val title: String,
    val pageIndex: Int,
    val children: List<PdfOutlineNode> = emptyList()
)

/**
 * テキスト検索ヒット結果（正規化座標 0.0f〜1.0f）（仕様3.4-4）
 */
data class PdfSearchHit(
    val pageIndex: Int,
    val matchIndexInPage: Int,
    val snippet: String,
    val boundsNormalized: List<RectF>
)

/**
 * ハイブリッドPDF＆画像レンダリングセッション。
 * - PDF に加え、単ページ画像（JPEG / PNG / BMP / WebP）も同じインターフェースでシームレスに描画。
 * - メモリ安全性（OOM対策）のため、同時レンダリングをMutexで直列化し、巨大Bitmapの一括生成を防止。
 * - 通常ページ描画に加え、拡大領域（Viewport）のみを高解像度で部分描画するタイルドレンダリング API を提供（仕様3.4-1）。
 * - 目次（Outline / しおり）ツリー抽出（仕様3.4-3）およびインクリメンタルテキスト検索＆ハイライト座標抽出（仕様3.4-4）をサポート。
 */
class PdfRenderSession private constructor(
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer?,
    private val imageDimensions: Size?,
    val uri: Uri
) : Closeable {

    private val renderMutex = Mutex()
    private val pageDimensionsCache = mutableMapOf<Int, Size>()
    private val pageTextCache = mutableMapOf<Int, String>()
    private var cachedOutlineTree: List<PdfOutlineNode>? = null
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

    val isImageDocument: Boolean
        get() = renderer == null && imageDimensions != null

    @Volatile
    private var isClosed = false

    val pageCount: Int
        get() = when {
            isClosed -> 0
            renderer != null -> renderer.pageCount
            imageDimensions != null -> 1
            else -> 0
        }

    /**
     * Android 15 (API 35 / SDK Extension 13+) の PDFium 拡張APIが利用可能か判定
     */
    private fun isPdfiumExtensionAvailable(): Boolean {
        return Build.VERSION.SDK_INT >= 35 ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13)
    }

    /**
     * 指定ページの元サイズ（ポイントまたはピクセル単位）を取得する
     */
    suspend fun getPageSize(pageIndex: Int): Size = withContext(Dispatchers.IO) {
        renderMutex.withLock {
            if (isClosed || pageIndex !in 0 until pageCount) {
                return@withLock Size(1, 1)
            }
            imageDimensions?.let { return@withLock it }
            pageDimensionsCache[pageIndex]?.let { return@withLock it }
            val pdfRenderer = renderer ?: return@withLock Size(1, 1)
            pdfRenderer.openPage(pageIndex).use { page ->
                val size = Size(page.width.coerceAtLeast(1), page.height.coerceAtLeast(1))
                pageDimensionsCache[pageIndex] = size
                size
            }
        }
    }

    /**
     * 1ページ全体を指定された最大幅・最大高さ以内に収まる解像度でレンダリングする。
     * OOM対策として最大長辺を maxDimensionPx（デフォルト 2048px）に制限する。
     */
    suspend fun renderPage(
        pageIndex: Int,
        targetWidthPx: Int,
        targetHeightPx: Int,
        rotationAngle: Int = 0,
        maxDimensionPx: Int = 2048
    ): Bitmap? = withContext(Dispatchers.IO) {
        renderMutex.withLock {
            if (isClosed || pageIndex !in 0 until pageCount) return@withLock null

            val imgSize = imageDimensions
            if (imgSize != null) {
                return@withLock renderImagePageLocked(
                    imgSize = imgSize,
                    targetWidthPx = targetWidthPx,
                    targetHeightPx = targetHeightPx,
                    rotationAngle = rotationAngle,
                    maxDimensionPx = maxDimensionPx
                )
            }

            val pdfRenderer = renderer ?: return@withLock null
            pdfRenderer.openPage(pageIndex).use { page ->
                val rawW = page.width.coerceAtLeast(1)
                val rawH = page.height.coerceAtLeast(1)
                pageDimensionsCache[pageIndex] = Size(rawW, rawH)

                val normalizedRot = ((rotationAngle % 360) + 360) % 360
                val isRotated90or270 = normalizedRot == 90 || normalizedRot == 270
                val pageW = if (isRotated90or270) rawH else rawW
                val pageH = if (isRotated90or270) rawW else rawH

                val scaleW = targetWidthPx.coerceAtLeast(1).toFloat() / pageW.toFloat()
                val scaleH = targetHeightPx.coerceAtLeast(1).toFloat() / pageH.toFloat()
                var scale = minOf(scaleW, scaleH)

                val maxSideAfterScale = maxOf(pageW * scale, pageH * scale)
                if (maxSideAfterScale > maxDimensionPx) {
                    scale *= (maxDimensionPx.toFloat() / maxSideAfterScale)
                }

                val outW = (pageW * scale).toInt().coerceAtLeast(1)
                val outH = (pageH * scale).toInt().coerceAtLeast(1)

                val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.WHITE)

                val matrix = buildTransformMatrix(
                    rawWidth = rawW.toFloat(),
                    rawHeight = rawH.toFloat(),
                    outWidth = outW.toFloat(),
                    outHeight = outH.toFloat(),
                    rotationAngle = normalizedRot
                )

                page.render(
                    bitmap,
                    Rect(0, 0, outW, outH),
                    matrix,
                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                )
                bitmap
            }
        }
    }

    /**
     * ディープズーム（タイルドレンダリング）用（仕様3.4-1）：
     * ページ全体の正規化矩形領域 [normRect] (0.0f..1.0f) のみを
     * [tileWidthPx] x [tileHeightPx] の高解像度Bitmapとして部分描画する。
     * これにより巨大Bitmap全体を一括生成することなく（OOM回避）、
     * 回路図・データシートのベクター線や高解像度画像を鮮明に描画する。
     */
    suspend fun renderTile(
        pageIndex: Int,
        normRect: RectF,
        tileWidthPx: Int,
        tileHeightPx: Int,
        rotationAngle: Int = 0
    ): Bitmap? = withContext(Dispatchers.IO) {
        renderMutex.withLock {
            if (isClosed || pageIndex !in 0 until pageCount) return@withLock null

            val imgSize = imageDimensions
            if (imgSize != null) {
                return@withLock renderImageTileLocked(
                    imgSize = imgSize,
                    normRect = normRect,
                    tileWidthPx = tileWidthPx,
                    tileHeightPx = tileHeightPx,
                    rotationAngle = rotationAngle
                )
            }

            val pdfRenderer = renderer ?: return@withLock null
            pdfRenderer.openPage(pageIndex).use { page ->
                val rawW = page.width.coerceAtLeast(1).toFloat()
                val rawH = page.height.coerceAtLeast(1).toFloat()

                val safeW = tileWidthPx.coerceIn(64, 1536)
                val safeH = tileHeightPx.coerceIn(64, 1536)

                val bitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.WHITE)

                val normalizedRot = ((rotationAngle % 360) + 360) % 360

                // フル仮想ページ上での拡大サイズ
                val virtualFullW = safeW / normRect.width().coerceAtLeast(0.001f)
                val virtualFullH = safeH / normRect.height().coerceAtLeast(0.001f)

                val matrix = buildTransformMatrix(
                    rawWidth = rawW,
                    rawHeight = rawH,
                    outWidth = virtualFullW,
                    outHeight = virtualFullH,
                    rotationAngle = normalizedRot
                )

                // 表示対象タイルの左上オフセット分だけ平行移動
                matrix.postTranslate(
                    -normRect.left * virtualFullW,
                    -normRect.top * virtualFullH
                )

                page.render(
                    bitmap,
                    Rect(0, 0, safeW, safeH),
                    matrix,
                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                )
                bitmap
            }
        }
    }

    /**
     * 画像ファイル（JPEG / PNG / BMP / WebP）の全体ページ描画
     */
    private fun renderImagePageLocked(
        imgSize: Size,
        targetWidthPx: Int,
        targetHeightPx: Int,
        rotationAngle: Int,
        maxDimensionPx: Int
    ): Bitmap? {
        val rawW = imgSize.width.coerceAtLeast(1)
        val rawH = imgSize.height.coerceAtLeast(1)

        val normalizedRot = ((rotationAngle % 360) + 360) % 360
        val isRotated90or270 = normalizedRot == 90 || normalizedRot == 270
        val pageW = if (isRotated90or270) rawH else rawW
        val pageH = if (isRotated90or270) rawW else rawH

        val scaleW = targetWidthPx.coerceAtLeast(1).toFloat() / pageW.toFloat()
        val scaleH = targetHeightPx.coerceAtLeast(1).toFloat() / pageH.toFloat()
        var scale = minOf(scaleW, scaleH)

        val maxSideAfterScale = maxOf(pageW * scale, pageH * scale)
        if (maxSideAfterScale > maxDimensionPx) {
            scale *= (maxDimensionPx.toFloat() / maxSideAfterScale)
        }

        val outW = (pageW * scale).toInt().coerceAtLeast(1)
        val outH = (pageH * scale).toInt().coerceAtLeast(1)

        val desiredRawW = if (isRotated90or270) outH else outW
        val desiredRawH = if (isRotated90or270) outW else outH

        val sampleSize = calculateInSampleSize(rawW, rawH, desiredRawW, desiredRawH)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        rewindFileDescriptor()
        val decoded = BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, opts)
            ?: return null

        val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val matrix = buildTransformMatrix(
            rawWidth = decoded.width.coerceAtLeast(1).toFloat(),
            rawHeight = decoded.height.coerceAtLeast(1).toFloat(),
            outWidth = outW.toFloat(),
            outHeight = outH.toFloat(),
            rotationAngle = normalizedRot
        )
        canvas.drawBitmap(decoded, matrix, bitmapPaint)
        decoded.recycle()
        return bitmap
    }

    /**
     * 画像ファイル（JPEG / PNG / BMP / WebP）のディープズーム用タイル部分描画。
     * BitmapRegionDecoder 対応フォーマット（JPEG / PNG / WebP）では拡大領域のみを切り出してデコードし、
     * 非対応フォーマット（BMP等）では安全なサブサンプリングBitmapから該当領域を切り出して描画する。
     */
    private fun renderImageTileLocked(
        imgSize: Size,
        normRect: RectF,
        tileWidthPx: Int,
        tileHeightPx: Int,
        rotationAngle: Int
    ): Bitmap? {
        val rawW = imgSize.width.coerceAtLeast(1).toFloat()
        val rawH = imgSize.height.coerceAtLeast(1).toFloat()

        val safeW = tileWidthPx.coerceIn(64, 1536)
        val safeH = tileHeightPx.coerceIn(64, 1536)

        val normalizedRot = ((rotationAngle % 360) + 360) % 360
        val virtualFullW = safeW / normRect.width().coerceAtLeast(0.001f)
        val virtualFullH = safeH / normRect.height().coerceAtLeast(0.001f)

        // 元画像座標 (0..rawW, 0..rawH) -> タイルCanvas座標 (0..safeW, 0..safeH) の変換行列
        val fullToTileMatrix = buildTransformMatrix(
            rawWidth = rawW,
            rawHeight = rawH,
            outWidth = virtualFullW,
            outHeight = virtualFullH,
            rotationAngle = normalizedRot
        ).apply {
            postTranslate(
                -normRect.left * virtualFullW,
                -normRect.top * virtualFullH
            )
        }

        // 逆行列でタイル領域 (0..safeW, 0..safeH) が元画像のどの矩形領域に対応するかを算出
        val inverseMatrix = Matrix()
        if (!fullToTileMatrix.invert(inverseMatrix)) {
            return null
        }
        val srcRectF = RectF(0f, 0f, safeW.toFloat(), safeH.toFloat())
        inverseMatrix.mapRect(srcRectF)

        val srcRect = Rect(
            srcRectF.left.toInt().coerceIn(0, imgSize.width - 1),
            srcRectF.top.toInt().coerceIn(0, imgSize.height - 1),
            srcRectF.right.roundToInt().coerceIn(1, imgSize.width),
            srcRectF.bottom.roundToInt().coerceIn(1, imgSize.height)
        )
        if (srcRect.width() <= 0 || srcRect.height() <= 0) {
            return null
        }

        val outBitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBitmap)
        canvas.drawColor(Color.WHITE)

        // 1. BitmapRegionDecoder (JPEG / PNG / WebP) で対象領域のみ高解像度デコードを試行
        val regionRendered = runCatching {
            rewindFileDescriptor()
            val regDec = BitmapRegionDecoder.newInstance(pfd) ?: return@runCatching false
            try {
                val sampleSize = calculateInSampleSize(
                    srcRect.width(),
                    srcRect.height(),
                    safeW,
                    safeH
                )
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val regionBitmap = regDec.decodeRegion(srcRect, opts) ?: return@runCatching false
                try {
                    val scaleX = srcRect.width().toFloat() / regionBitmap.width.coerceAtLeast(1).toFloat()
                    val scaleY = srcRect.height().toFloat() / regionBitmap.height.coerceAtLeast(1).toFloat()
                    val regionToTileMatrix = Matrix().apply {
                        postScale(scaleX, scaleY)
                        postTranslate(srcRect.left.toFloat(), srcRect.top.toFloat())
                        postConcat(fullToTileMatrix)
                    }
                    canvas.drawBitmap(regionBitmap, regionToTileMatrix, bitmapPaint)
                    true
                } finally {
                    regionBitmap.recycle()
                }
            } finally {
                regDec.recycle()
            }
        }.getOrDefault(false)

        if (regionRendered) {
            return outBitmap
        }

        // 2. BMP等の BitmapRegionDecoder 非対応画像向けフォールバック描画
        val fallbackRendered = runCatching {
            rewindFileDescriptor()
            val sampleSize = calculateInSampleSize(imgSize.width, imgSize.height, 3072, 3072)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val fullDecoded = BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, opts)
                ?: return@runCatching false
            try {
                val scaleX = rawW / fullDecoded.width.coerceAtLeast(1).toFloat()
                val scaleY = rawH / fullDecoded.height.coerceAtLeast(1).toFloat()
                val drawMatrix = Matrix().apply {
                    postScale(scaleX, scaleY)
                    postConcat(fullToTileMatrix)
                }
                canvas.drawBitmap(fullDecoded, drawMatrix, bitmapPaint)
                true
            } finally {
                fullDecoded.recycle()
            }
        }.getOrDefault(false)

        if (!fallbackRendered) {
            outBitmap.recycle()
            return null
        }
        return outBitmap
    }

    private fun rewindFileDescriptor() {
        runCatching {
            Os.lseek(pfd.fileDescriptor, 0L, OsConstants.SEEK_SET)
        }
    }

    private fun calculateInSampleSize(
        rawWidth: Int,
        rawHeight: Int,
        reqWidth: Int,
        reqHeight: Int
    ): Int {
        var inSampleSize = 1
        val safeReqW = reqWidth.coerceAtLeast(1)
        val safeReqH = reqHeight.coerceAtLeast(1)
        if (rawHeight > safeReqH || rawWidth > safeReqW) {
            val halfHeight = rawHeight / 2
            val halfWidth = rawWidth / 2
            while ((halfHeight / inSampleSize) >= safeReqH &&
                (halfWidth / inSampleSize) >= safeReqW
            ) {
                inSampleSize *= 2
            }
        }
        // 超高解像度画像でも長辺が4096pxを超えないよう安全上限を適用
        while (max(rawWidth / inSampleSize, rawHeight / inSampleSize) > 4096) {
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }

    /**
     * 目次（Outline / しおり）ツリーを抽出する（仕様3.4-3）
     * 1. PDFページ内の内部ジャンプ情報（GotoLinks）および見出しテキストから階層構造を構築
     * 2. バイナリ辞書内の /Outlines エントリまたは各章見出しをフォールバック解析
     */
    suspend fun extractOutlineTree(): List<PdfOutlineNode> = withContext(Dispatchers.IO) {
        cachedOutlineTree?.let { return@withContext it }

        val extracted = mutableListOf<PdfOutlineNode>()

        renderMutex.withLock {
            if (isClosed) return@withLock
            if (imageDimensions != null) {
                extracted.add(
                    PdfOutlineNode(
                        title = "画像 (${imageDimensions.width} × ${imageDimensions.height} px)",
                        pageIndex = 0
                    )
                )
                return@withLock
            }
            val pdfRenderer = renderer ?: return@withLock
            val total = pdfRenderer.pageCount

            // 1. Android PDFium (API 35 / Extension 13+) の getGotoLinks & getTextContents による目次ページ解析
            if (isPdfiumExtensionAvailable()) {
                runCatching {
                    val maxTocPages = min(total, 15)
                    for (pIdx in 0 until maxTocPages) {
                        pdfRenderer.openPage(pIdx).use { page ->
                            @Suppress("NewApi")
                            val gotoLinks = page.gotoLinks
                            @Suppress("NewApi")
                            val textContents = page.textContents
                            val pageText = textContents.joinToString("\n") { it.text }
                            if (pageText.isNotBlank()) {
                                pageTextCache[pIdx] = pageText
                            }

                            if (gotoLinks.isNotEmpty()) {
                                val lines = pageText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                                gotoLinks.forEachIndexed { idx, link ->
                                    @Suppress("NewApi")
                                    val destPage = link.destination.pageNumber.coerceIn(0, total - 1)
                                    val label = lines.getOrNull(idx)?.take(60)
                                        ?: "セクション ${extracted.size + 1} (P.${destPage + 1})"
                                    extracted.add(
                                        PdfOutlineNode(
                                            title = label,
                                            pageIndex = destPage
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. GotoLinks が無い場合、PDF生バイト列の /Title (...) または先頭ページ群の章見出しパターンからツリーを構築
            if (extracted.isEmpty()) {
                val rawTitles = parsePdfBinaryOutlineTitles()
                if (rawTitles.isNotEmpty()) {
                    extracted.addAll(rawTitles)
                }
            }

            // 3. ページ内テキストから章・節（Chapter / Section / 第N章 / 1.1 等）を自動検出して階層化
            if (extracted.isEmpty() && isPdfiumExtensionAvailable()) {
                val scanLimit = min(total, 80)
                val chapterHeadingRegex = Regex(
                    """^(?:第\s*[0-9０-９一二三四五六七八九十]+\s*[章節部編]|Chapter\s+\d+|SECTION\s+\d+|\d+(?:\.\d+){0,2}\s+[A-Zァ-ヶ亜-熙]).*$""",
                    RegexOption.IGNORE_CASE
                )
                for (pIdx in 0 until scanLimit) {
                    runCatching {
                        val pageText = pageTextCache[pIdx] ?: pdfRenderer.openPage(pIdx).use { page ->
                            @Suppress("NewApi")
                            page.textContents.joinToString("\n") { it.text }.also {
                                pageTextCache[pIdx] = it
                            }
                        }
                        val firstHeading = pageText.lineSequence()
                            .map { it.trim() }
                            .firstOrNull { line ->
                                line.length in 3..70 && chapterHeadingRegex.matches(line)
                            }
                        if (firstHeading != null) {
                            extracted.add(
                                PdfOutlineNode(
                                    title = firstHeading,
                                    pageIndex = pIdx
                                )
                            )
                        }
                    }
                }
            }

            // 4. ラスターPDF等でテキストもリンクも存在しない場合でもジャンプしやすいようセクションインデックスを生成
            if (extracted.isEmpty() && total > 0) {
                val step = when {
                    total <= 10 -> 1
                    total <= 50 -> 5
                    total <= 200 -> 10
                    else -> 25
                }
                val sectionNodes = mutableListOf<PdfOutlineNode>()
                var p = 0
                while (p < total) {
                    val endP = min(p + step - 1, total - 1)
                    val children = if (step > 1) {
                        (p..endP).map { subP ->
                            PdfOutlineNode(
                                title = "ページ ${subP + 1}",
                                pageIndex = subP
                            )
                        }
                    } else emptyList()

                    sectionNodes.add(
                        PdfOutlineNode(
                            title = if (step > 1) "ページ ${p + 1} 〜 ${endP + 1}" else "ページ ${p + 1}",
                            pageIndex = p,
                            children = children
                        )
                    )
                    p += step
                }
                extracted.addAll(sectionNodes)
            }
        }

        val deduplicated = extracted.distinctBy { "${it.pageIndex}_${it.title}" }
        cachedOutlineTree = deduplicated
        deduplicated
    }

    /**
     * インクリメンタルテキスト検索（仕様3.4-4）：
     * 指定クエリに一致する全ページ内の箇所を検索し、
     * スニペットとページ正規化座標（0.0f..1.0f のハイライト矩形リスト）を返す。
     */
    suspend fun searchDocumentText(
        query: String,
        maxResults: Int = 200
    ): List<PdfSearchHit> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val hits = mutableListOf<PdfSearchHit>()
        renderMutex.withLock {
            if (isClosed) return@withLock
            val pdfRenderer = renderer ?: return@withLock
            val total = pdfRenderer.pageCount
            if (!isPdfiumExtensionAvailable()) return@withLock

            for (pageIdx in 0 until total) {
                if (hits.size >= maxResults) break
                runCatching {
                    pdfRenderer.openPage(pageIdx).use { page ->
                        val pageW = page.width.coerceAtLeast(1).toFloat()
                        val pageH = page.height.coerceAtLeast(1).toFloat()

                        @Suppress("NewApi")
                        val matches = page.searchText(trimmed)
                        if (matches.isNotEmpty()) {
                            val fullText = pageTextCache[pageIdx] ?: run {
                                @Suppress("NewApi")
                                val txt = page.textContents.joinToString(" ") { it.text }
                                pageTextCache[pageIdx] = txt
                                txt
                            }

                            matches.forEachIndexed { matchIdx, matchBounds ->
                                if (hits.size >= maxResults) return@forEachIndexed
                                @Suppress("NewApi")
                                val rawRects = matchBounds.bounds
                                val normRects = rawRects.map { rect ->
                                    RectF(
                                        (rect.left / pageW).coerceIn(0f, 1f),
                                        (rect.top / pageH).coerceIn(0f, 1f),
                                        (rect.right / pageW).coerceIn(0f, 1f),
                                        (rect.bottom / pageH).coerceIn(0f, 1f)
                                    )
                                }
                                @Suppress("NewApi")
                                val startIdx = matchBounds.textStartIndex
                                val snippet = buildSnippet(fullText, trimmed, startIdx)
                                hits.add(
                                    PdfSearchHit(
                                        pageIndex = pageIdx,
                                        matchIndexInPage = matchIdx,
                                        snippet = snippet,
                                        boundsNormalized = normRects
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
        hits
    }

    private fun buildSnippet(fullText: String, query: String, startIndex: Int): String {
        if (fullText.isBlank()) return "P. 該当箇所: \"$query\""
        val cleanText = fullText.replace(Regex("\\s+"), " ")
        val idx = if (startIndex in cleanText.indices) {
            startIndex
        } else {
            cleanText.indexOf(query, ignoreCase = true).coerceAtLeast(0)
        }
        val from = (idx - 20).coerceAtLeast(0)
        val to = (idx + query.length + 28).coerceAtMost(cleanText.length)
        val prefix = if (from > 0) "..." else ""
        val suffix = if (to < cleanText.length) "..." else ""
        return prefix + cleanText.substring(from, to).trim() + suffix
    }

    private fun parsePdfBinaryOutlineTitles(): List<PdfOutlineNode> {
        return runCatching {
            val pdfRenderer = renderer ?: return emptyList()
            val maxReadBytes = 2 * 1024 * 1024 // 先頭・末尾ではなく最大2MB走査
            val buffer = ByteArray(min(pfd.statSize.coerceAtLeast(0L), maxReadBytes.toLong()).toInt())
            if (buffer.isEmpty()) return emptyList()
            Os.pread(pfd.fileDescriptor, buffer, 0, buffer.size, 0L)
            val content = String(buffer, Charsets.ISO_8859_1)
            val titleRegex = Regex("""/Title\s*\(([^()]{2,80})\)""")
            val matches = titleRegex.findAll(content).map { it.groupValues[1].trim() }
                .filter { it.isNotBlank() && !it.startsWith("Microsoft") && !it.endsWith(".pdf", true) }
                .distinct()
                .take(40)
                .toList()

            if (matches.size < 2) return emptyList()
            val total = pdfRenderer.pageCount.coerceAtLeast(1)
            matches.mapIndexed { idx, rawTitle ->
                val estimatedPage = ((idx.toFloat() / matches.size.toFloat()) * total).toInt()
                    .coerceIn(0, total - 1)
                PdfOutlineNode(
                    title = rawTitle,
                    pageIndex = estimatedPage
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun buildTransformMatrix(
        rawWidth: Float,
        rawHeight: Float,
        outWidth: Float,
        outHeight: Float,
        rotationAngle: Int
    ): Matrix {
        val matrix = Matrix()
        when (rotationAngle) {
            90 -> {
                matrix.postRotate(90f)
                matrix.postTranslate(rawHeight, 0f)
                matrix.postScale(outWidth / rawHeight, outHeight / rawWidth)
            }
            180 -> {
                matrix.postRotate(180f)
                matrix.postTranslate(rawWidth, rawHeight)
                matrix.postScale(outWidth / rawWidth, outHeight / rawHeight)
            }
            270 -> {
                matrix.postRotate(270f)
                matrix.postTranslate(0f, rawWidth)
                matrix.postScale(outWidth / rawHeight, outHeight / rawWidth)
            }
            else -> {
                matrix.postScale(outWidth / rawWidth, outHeight / rawHeight)
            }
        }
        return matrix
    }

    override fun close() {
        if (!isClosed) {
            isClosed = true
            runCatching { renderer?.close() }
            runCatching { pfd.close() }
        }
    }

    companion object {
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "bmp", "webp")

        fun isLikelyImageUri(context: Context, uri: Uri): Boolean {
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
            if (mime.startsWith("image/", ignoreCase = true)) return true
            val decoded = Uri.decode(uri.toString())
            val ext = decoded.substringAfterLast('.', "").lowercase()
            return ext in IMAGE_EXTENSIONS
        }

        suspend fun open(context: Context, uri: Uri): PdfRenderSession? = withContext(Dispatchers.IO) {
            runCatching {
                val pfd = openSeekableFileDescriptor(context, uri) ?: return@runCatching null
                val preferImage = isLikelyImageUri(context, uri)

                if (preferImage) {
                    val imgSize = decodeImageBounds(pfd)
                    if (imgSize != null) {
                        return@runCatching PdfRenderSession(
                            pfd = pfd,
                            renderer = null,
                            imageDimensions = imgSize,
                            uri = uri
                        )
                    }
                }

                // PDFとしてオープンを試行し、失敗した場合は画像としてフォールバック判定
                val pdfRenderer = runCatching {
                    Os.lseek(pfd.fileDescriptor, 0L, OsConstants.SEEK_SET)
                    PdfRenderer(pfd)
                }.getOrNull()

                if (pdfRenderer != null) {
                    PdfRenderSession(
                        pfd = pfd,
                        renderer = pdfRenderer,
                        imageDimensions = null,
                        uri = uri
                    )
                } else {
                    val imgSize = decodeImageBounds(pfd)
                    if (imgSize != null) {
                        PdfRenderSession(
                            pfd = pfd,
                            renderer = null,
                            imageDimensions = imgSize,
                            uri = uri
                        )
                    } else {
                        runCatching { pfd.close() }
                        null
                    }
                }
            }.onFailure { e ->
                android.util.Log.e("PdfRenderSession", "Failed to open document URI: $uri", e)
            }.getOrNull()
        }

        private fun decodeImageBounds(pfd: ParcelFileDescriptor): Size? {
            return runCatching {
                Os.lseek(pfd.fileDescriptor, 0L, OsConstants.SEEK_SET)
                val opts = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, opts)
                if (opts.outWidth > 0 && opts.outHeight > 0) {
                    Size(opts.outWidth, opts.outHeight)
                } else {
                    null
                }
            }.getOrNull()
        }

        private suspend fun openSeekableFileDescriptor(
            context: Context,
            uri: Uri
        ): ParcelFileDescriptor? {
            // NAS (SMB) ファイルの場合はローカルLRUキャッシュへ取得してシーク可能なFileDescriptorを開く
            if (SmbClientManager.isSmbUri(uri)) {
                val cachedFile = SmbClientManager.getOrDownloadToLocalCache(context, uri)
                    ?: return null
                return runCatching {
                    ParcelFileDescriptor.open(cachedFile, ParcelFileDescriptor.MODE_READ_ONLY)
                }.getOrNull()
            }

            val resolver = context.contentResolver
            val directPfd = runCatching { resolver.openFileDescriptor(uri, "r") }.getOrNull()
            if (directPfd != null && directPfd.statSize > 0L) {
                return directPfd
            }
            // パイプ等で statSize が取れないプロバイダの場合、一時キャッシュファイルへコピーして開く
            return runCatching {
                directPfd?.close()
                val tempFile = java.io.File(context.cacheDir, "temp_active_doc.bin")
                resolver.openInputStream(uri)?.use { input ->
                    java.io.FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                    }
                } ?: return@runCatching null
                ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }.getOrNull()
        }
    }
}

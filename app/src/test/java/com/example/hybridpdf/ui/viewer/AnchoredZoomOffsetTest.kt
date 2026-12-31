package com.example.hybridpdf.ui.viewer

import org.junit.Assert.assertEquals
import org.junit.Test

class AnchoredZoomOffsetTest {

    @Test
    fun pinchZoomOutAndIn_keepsContentUnderPivotStationary() {
        val containerW = 1000f
        val containerH = 2000f
        val pivotX = 750f // 中心(500)から +250
        val pivotY = 600f // 中心(1000)から -400

        // 1.0x -> 3.0x へピンチアウト
        val (ox1, oy1) = calculateAnchoredZoomOffset(
            currentOffsetX = 0f,
            currentOffsetY = 0f,
            oldScale = 1f,
            newScale = 3f,
            pivotX = pivotX,
            pivotY = pivotY,
            containerWidth = containerW,
            containerHeight = containerH
        )
        // 拡大前に pivot の真下にあったページ上の点 (u = +250, v = -400) が拡大後も pivot に一致すること
        val screenXAfterZoomOut = containerW / 2f + ox1 + 250f * 3f
        val screenYAfterZoomOut = containerH / 2f + oy1 + (-400f) * 3f
        assertEquals(pivotX, screenXAfterZoomOut, 0.01f)
        assertEquals(pivotY, screenYAfterZoomOut, 0.01f)

        // 3.0x -> 1.0x へ同じピボットでピンチインすると元(0, 0)へ戻ること
        val (ox2, oy2) = calculateAnchoredZoomOffset(
            currentOffsetX = ox1,
            currentOffsetY = oy1,
            oldScale = 3f,
            newScale = 1f,
            pivotX = pivotX,
            pivotY = pivotY,
            containerWidth = containerW,
            containerHeight = containerH
        )
        assertEquals(0f, ox2, 0.01f)
        assertEquals(0f, oy2, 0.01f)
    }

    @Test
    fun pinchZoomWithPan_followsMovedCentroid() {
        val containerW = 1000f
        val containerH = 1000f
        val prevPivotX = 300f // 中心(500)から -200
        val prevPivotY = 700f // 中心(500)から +200
        val panX = 40f
        val panY = -30f

        val (ox, oy) = calculateAnchoredZoomOffset(
            currentOffsetX = 50f,
            currentOffsetY = -20f,
            oldScale = 2f,
            newScale = 4f,
            pivotX = prevPivotX,
            pivotY = prevPivotY,
            containerWidth = containerW,
            containerHeight = containerH,
            panX = panX,
            panY = panY
        )

        // 拡大前に prevPivot にあったページ上の点 (u, v)
        val u = ((prevPivotX - containerW / 2f) - 50f) / 2f
        val v = ((prevPivotY - containerH / 2f) - (-20f)) / 2f

        // 拡大・パン後には prevPivot + pan の位置に来ること
        assertEquals(prevPivotX + panX, containerW / 2f + ox + u * 4f, 0.01f)
        assertEquals(prevPivotY + panY, containerH / 2f + oy + v * 4f, 0.01f)
    }
}

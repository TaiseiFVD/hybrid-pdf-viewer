package com.example.hybridpdf.util

import org.junit.Assert.assertEquals
import org.junit.Test

class NaturalSortAndSeriesGroupingTest {

    @Test
    fun naturalSortOrder_sortsNumericVolumesProperly() {
        val raw = listOf(
            "Manga_vol_10.pdf",
            "Manga_vol_2.pdf",
            "Manga_vol_1.pdf",
            "Manga_vol_20.pdf",
            "Manga_vol_03.pdf"
        )
        val sorted = raw.sortedWith(NaturalOrderComparator)
        assertEquals(
            listOf(
                "Manga_vol_1.pdf",
                "Manga_vol_2.pdf",
                "Manga_vol_03.pdf",
                "Manga_vol_10.pdf",
                "Manga_vol_20.pdf"
            ),
            sorted
        )
    }

    @Test
    fun seriesGroupingParser_extractsSeriesIdAndVolumeIndex() {
        val p1 = SeriesGroupingParser.parse("ダンジョン飯 第01巻.pdf", "folderA")
        val p2 = SeriesGroupingParser.parse("ダンジョン飯 第02巻.pdf", "folderA")
        val p10 = SeriesGroupingParser.parse("ダンジョン飯 第10巻.pdf", "folderA")

        assertEquals(p1.seriesId, p2.seriesId)
        assertEquals(p2.seriesId, p10.seriesId)
        assertEquals(1, p1.volumeIndex)
        assertEquals(2, p2.volumeIndex)
        assertEquals(10, p10.volumeIndex)
        assertEquals("ダンジョン飯", SeriesGroupingParser.extractSeriesDisplayTitle(p1.seriesId, p1.cleanTitle))
    }

    @Test
    fun seriesGroupingParser_handlesVolAndBracketNotations() {
        val v1 = SeriesGroupingParser.parse("Circuit_Manual_vol.1.pdf", "root")
        val v2 = SeriesGroupingParser.parse("Circuit_Manual_vol.2.pdf", "root")
        assertEquals(v1.seriesId, v2.seriesId)
        assertEquals(1, v1.volumeIndex)
        assertEquals(2, v2.volumeIndex)

        val b1 = SeriesGroupingParser.parse("Book Title (01).pdf", "root")
        val b12 = SeriesGroupingParser.parse("Book Title (12).pdf", "root")
        assertEquals(b1.seriesId, b12.seriesId)
        assertEquals(1, b1.volumeIndex)
        assertEquals(12, b12.volumeIndex)
    }

    @Test
    fun spreadPageCalculator_respectsCoverOffsetAndSingleMode() {
        // 表紙単独オフセットON: Slot 0 = [0], Slot 1 = [1, 2], Slot 2 = [3, 4]
        val slotsWithOffset = SpreadPageCalculator.buildSlots(
            totalPages = 5,
            isSpreadActive = true,
            isCoverOffset = true
        )
        assertEquals(3, slotsWithOffset.size)
        assertEquals(0, slotsWithOffset[0].primaryPageIndex)
        assertEquals(null, slotsWithOffset[0].secondaryPageIndex)
        assertEquals("1", slotsWithOffset[0].displayPageNumbers())

        assertEquals(1, slotsWithOffset[1].primaryPageIndex)
        assertEquals(2, slotsWithOffset[1].secondaryPageIndex)
        assertEquals("2-3", slotsWithOffset[1].displayPageNumbers())

        assertEquals(3, slotsWithOffset[2].primaryPageIndex)
        assertEquals(4, slotsWithOffset[2].secondaryPageIndex)
        assertEquals("4-5", slotsWithOffset[2].displayPageNumbers())

        // 表紙単独オフセットOFF: Slot 0 = [0, 1], Slot 1 = [2, 3], Slot 2 = [4]
        val slotsNoOffset = SpreadPageCalculator.buildSlots(
            totalPages = 5,
            isSpreadActive = true,
            isCoverOffset = false
        )
        assertEquals(3, slotsNoOffset.size)
        assertEquals(0, slotsNoOffset[0].primaryPageIndex)
        assertEquals(1, slotsNoOffset[0].secondaryPageIndex)
        assertEquals("1-2", slotsNoOffset[0].displayPageNumbers())

        assertEquals(4, slotsNoOffset[2].primaryPageIndex)
        assertEquals(null, slotsNoOffset[2].secondaryPageIndex)
    }

    @Test
    fun effectiveRotationForPage_combinesGlobalAndPerPageRotation() {
        val state = com.example.hybridpdf.ui.viewer.ViewerUiState(
            rotationAngle = 90,
            pageSpecificRotations = mapOf(2 to 90, 4 to 270)
        )
        assertEquals(90, state.effectiveRotationForPage(0))
        assertEquals(180, state.effectiveRotationForPage(2))
        assertEquals(0, state.effectiveRotationForPage(4))
    }
}

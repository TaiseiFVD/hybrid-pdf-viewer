package com.example.hybridpdf.util

/**
 * 漫画・書籍モードの見開き（2ページ並列描画）スロット計算ユーティリティ（仕様3.3-1, 3.3-2）
 *
 * - 見開き無効時（縦画面など）: 1スロット = 1ページ
 * - 見開き有効 ＆ 表紙単独オフセットON:
 *     Slot 0 -> [Page 0] (表紙単独)
 *     Slot 1 -> [Page 1, Page 2] (2-3ページ目を見開きペア)
 *     Slot 2 -> [Page 3, Page 4] (4-5ページ目を見開きペア)
 * - 見開き有効 ＆ 表紙単独オフセットOFF:
 *     Slot 0 -> [Page 0, Page 1] (1-2ページ目を見開きペア)
 *     Slot 1 -> [Page 2, Page 3] (3-4ページ目を見開きペア)
 */
object SpreadPageCalculator {

    /**
     * 見開きスキャンされたページを中央で左右分割して片方ずつ表示する際の対象領域
     */
    enum class PageHalf(val code: Int, val labelSuffix: String) {
        FULL(0, ""),
        LEFT_HALF(1, "左"),
        RIGHT_HALF(2, "右")
    }

    data class SpreadSlot(
        val slotIndex: Int,
        val primaryPageIndex: Int,
        val secondaryPageIndex: Int? = null,
        val pageHalf: PageHalf = PageHalf.FULL
    ) {
        val isTwoPageSpread: Boolean get() = secondaryPageIndex != null
        val isHalfSplitPage: Boolean get() = pageHalf != PageHalf.FULL

        fun containsPage(pageIndex: Int): Boolean {
            return primaryPageIndex == pageIndex || secondaryPageIndex == pageIndex
        }

        /**
         * 表示用のページ番号ラベル（1始まり、例: "2-3", "1(右)", "1(左)", "1"）
         */
        fun displayPageNumbers(): String {
            return when {
                secondaryPageIndex != null -> "${primaryPageIndex + 1}-${secondaryPageIndex + 1}"
                pageHalf != PageHalf.FULL -> "${primaryPageIndex + 1}(${pageHalf.labelSuffix})"
                else -> "${primaryPageIndex + 1}"
            }
        }
    }

    /**
     * 全ページ数・見開き設定・表紙オフセット設定・50:50ページ分割設定・ページ連結設定からスロット一覧を生成する
     */
    fun buildSlots(
        totalPages: Int,
        isSpreadActive: Boolean,
        isCoverOffset: Boolean,
        isRtl: Boolean = true,
        isPageSplitSpread: (Int) -> Boolean = { false },
        isPageJoinedWithNext: (Int) -> Boolean = { false }
    ): List<SpreadSlot> {
        if (totalPages <= 0) return emptyList()

        val firstHalf = if (isRtl) PageHalf.RIGHT_HALF else PageHalf.LEFT_HALF
        val secondHalf = if (isRtl) PageHalf.LEFT_HALF else PageHalf.RIGHT_HALF

        val slots = mutableListOf<SpreadSlot>()
        var currentPage = 0
        var slotIdx = 0

        if (!isSpreadActive) {
            while (currentPage < totalPages) {
                if (isPageJoinedWithNext(currentPage) && currentPage + 1 < totalPages) {
                    slots.add(
                        SpreadSlot(
                            slotIndex = slotIdx++,
                            primaryPageIndex = currentPage,
                            secondaryPageIndex = currentPage + 1,
                            pageHalf = PageHalf.FULL
                        )
                    )
                    currentPage += 2
                } else if (isPageSplitSpread(currentPage)) {
                    slots.add(
                        SpreadSlot(
                            slotIndex = slotIdx++,
                            primaryPageIndex = currentPage,
                            secondaryPageIndex = null,
                            pageHalf = firstHalf
                        )
                    )
                    slots.add(
                        SpreadSlot(
                            slotIndex = slotIdx++,
                            primaryPageIndex = currentPage,
                            secondaryPageIndex = null,
                            pageHalf = secondHalf
                        )
                    )
                    currentPage++
                } else {
                    slots.add(
                        SpreadSlot(
                            slotIndex = slotIdx++,
                            primaryPageIndex = currentPage,
                            secondaryPageIndex = null,
                            pageHalf = PageHalf.FULL
                        )
                    )
                    currentPage++
                }
            }
            return slots
        }

        // 横画面の見開き有効時（ただし0ページ目が明示的に1ページ目と連結されている場合は連結を優先）
        if (isCoverOffset && currentPage < totalPages && !isPageJoinedWithNext(0)) {
            if (isPageSplitSpread(0)) {
                slots.add(
                    SpreadSlot(
                        slotIndex = slotIdx++,
                        primaryPageIndex = 0,
                        secondaryPageIndex = null,
                        pageHalf = firstHalf
                    )
                )
                slots.add(
                    SpreadSlot(
                        slotIndex = slotIdx++,
                        primaryPageIndex = 0,
                        secondaryPageIndex = null,
                        pageHalf = secondHalf
                    )
                )
            } else {
                // 1ページ目（インデックス0）は表紙として単独表示
                slots.add(
                    SpreadSlot(
                        slotIndex = slotIdx++,
                        primaryPageIndex = 0,
                        secondaryPageIndex = null,
                        pageHalf = PageHalf.FULL
                    )
                )
            }
            currentPage = 1
        }

        while (currentPage < totalPages) {
            if (isPageJoinedWithNext(currentPage) && currentPage + 1 < totalPages) {
                slots.add(
                    SpreadSlot(
                        slotIndex = slotIdx++,
                        primaryPageIndex = currentPage,
                        secondaryPageIndex = currentPage + 1,
                        pageHalf = PageHalf.FULL
                    )
                )
                currentPage += 2
            } else if (isPageSplitSpread(currentPage)) {
                slots.add(
                    SpreadSlot(
                        slotIndex = slotIdx++,
                        primaryPageIndex = currentPage,
                        secondaryPageIndex = null,
                        pageHalf = firstHalf
                    )
                )
                slots.add(
                    SpreadSlot(
                        slotIndex = slotIdx++,
                        primaryPageIndex = currentPage,
                        secondaryPageIndex = null,
                        pageHalf = secondHalf
                    )
                )
                currentPage++
            } else {
                val nextCandidate = currentPage + 1
                // 次のページが「さらにその次のページと明示的に連結」または「分割指定」されている場合は単独にする
                val secondPage = if (
                    nextCandidate < totalPages &&
                    !isPageSplitSpread(nextCandidate) &&
                    !isPageJoinedWithNext(nextCandidate)
                ) {
                    nextCandidate
                } else {
                    null
                }
                slots.add(
                    SpreadSlot(
                        slotIndex = slotIdx++,
                        primaryPageIndex = currentPage,
                        secondaryPageIndex = secondPage,
                        pageHalf = PageHalf.FULL
                    )
                )
                currentPage += if (secondPage != null) 2 else 1
            }
        }

        return slots
    }

    /**
     * 指定されたページインデックス（0始まり）が含まれるスロットインデックスを返す
     */
    fun findSlotIndexForPage(slots: List<SpreadSlot>, pageIndex: Int): Int {
        if (slots.isEmpty()) return 0
        val found = slots.indexOfFirst { it.containsPage(pageIndex) }
        return if (found >= 0) found else 0
    }
}

package com.example.hybridpdf.util

/**
 * ファイル名から「作品シリーズ名（seriesId）」と「巻数（volumeIndex）」を解析するユーティリティ。
 *
 * 対応パターン例:
 * - "作品名 第01巻.pdf" -> seriesTitle="作品名", volumeIndex=1
 * - "作品名 第2話.pdf" -> seriesTitle="作品名", volumeIndex=2
 * - "Manga_Title_vol.10.pdf" -> seriesTitle="Manga_Title", volumeIndex=10
 * - "Manga Title v03.pdf" -> seriesTitle="Manga Title", volumeIndex=3
 * - "SeriesName (12).pdf" -> seriesTitle="SeriesName", volumeIndex=12
 * - "SeriesName [04].pdf" -> seriesTitle="SeriesName", volumeIndex=4
 * - "SeriesName_005.pdf" -> seriesTitle="SeriesName", volumeIndex=5
 */
object SeriesGroupingParser {

    data class ParsedSeriesInfo(
        val cleanTitle: String,
        val seriesId: String,
        val volumeIndex: Int
    )

    private val VOLUME_PATTERNS = listOf(
        // 第1巻, 第02話, 第3章, 第4部, 第5号
        Regex("""^(.*?)[\s_\-　]*第\s*([0-9０-９]{1,4})\s*[巻話章部号冊集].*$""", RegexOption.IGNORE_CASE),
        // vol.1, vol_02, volume 3, v04
        Regex("""^(.*?)[\s_\-\.　]+(?:vol(?:ume)?\.?|v)\s*([0-9０-９]{1,4})(?:\D.*)?$""", RegexOption.IGNORE_CASE),
        // (01), [01], （01）, 【01】
        Regex("""^(.*?)[\s_\-　]*[\(\[（【]\s*([0-9０-９]{1,4})\s*[\)\]）】](?:\D.*)?$"""),
        // 末尾の区切り文字 + 数字: Title_01, Title - 02, Title 03
        Regex("""^(.*?)[\s_\-　]+([0-9０-９]{1,4})$"""),
        // タイトル直後の数字 + 巻: Title 1巻
        Regex("""^(.*?)[\s_\-　]*([0-9０-９]{1,4})\s*巻.*$""")
    )

    fun parse(fileName: String, parentFolderKey: String = ""): ParsedSeriesInfo {
        val withoutExt = fileName.substringBeforeLast('.', fileName).trim()
        val normalized = normalizeDigits(withoutExt)

        for (pattern in VOLUME_PATTERNS) {
            val match = pattern.matchEntire(normalized)
            if (match != null) {
                val rawPrefix = match.groupValues[1].trim(' ', '_', '-', '.', '　')
                val volStr = match.groupValues[2]
                val volume = volStr.toIntOrNull()
                if (rawPrefix.isNotEmpty() && volume != null) {
                    val seriesKey = if (parentFolderKey.isNotBlank()) {
                        "$parentFolderKey::$rawPrefix"
                    } else {
                        rawPrefix
                    }
                    return ParsedSeriesInfo(
                        cleanTitle = withoutExt,
                        seriesId = seriesKey,
                        volumeIndex = volume
                    )
                }
            }
        }

        // パターンに一致しない場合はファイル名そのものを単一シリーズとして扱う
        val fallbackKey = if (parentFolderKey.isNotBlank()) {
            "$parentFolderKey::$withoutExt"
        } else {
            withoutExt
        }
        return ParsedSeriesInfo(
            cleanTitle = withoutExt,
            seriesId = fallbackKey,
            volumeIndex = 1
        )
    }

    /**
     * seriesId から画面表示用のシリーズタイトルを取り出す
     */
    fun extractSeriesDisplayTitle(seriesId: String?, fallbackTitle: String): String {
        if (seriesId.isNullOrBlank()) return fallbackTitle
        return seriesId.substringAfter("::", seriesId).ifBlank { fallbackTitle }
    }

    private fun normalizeDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            if (ch in '０'..'９') {
                sb.append((ch.code - '０'.code + '0'.code).toChar())
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }
}

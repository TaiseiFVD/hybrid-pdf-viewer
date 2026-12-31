package com.example.hybridpdf.data.smb

import java.security.MessageDigest

/**
 * NAS (SMB) 上に保存する「読書位置・表示設定同期用」の軽量 JSON キャッシュ規約。
 *
 * 方針:
 * - サムネイル画像 (WebP) や PDF 本体キャッシュは NAS に置かず端末内のみで管理する。
 * - NAS 側には読書進捗 (lastReadPage, lastReadTimestamp) と表示設定 (ViewerProfileEntity 相当) の
 *   軽量 JSON テキストのみを保存し、複数端末間でシームレスに同期する。
 *
 * 配置規約:
 *   対象PDF:   smb://host/share/dir/book.pdf
 *   同期JSON:  smb://host/share/dir/.hybridpdf_cache/state_<sha256(fileName).take(24)>.json
 *
 * ※ ドット始まりのディレクトリ (.hybridpdf_cache) は既存の SmbClientManager 走査で自動除外される。
 * ※ ファイル名ベースのキーにより、NASのIP変更や別端末マウント時でも共有できる。
 */
object SmbNasCacheSpec {

    const val CACHE_DIR_NAME = ".hybridpdf_cache"
    const val CURRENT_SCHEMA_VERSION = 1

    enum class SyncDirection {
        /** NAS 側の方が新しいため、NAS の読書位置・表示設定を端末へ取り込む */
        APPLY_NAS_TO_LOCAL,
        /** 端末側の方が新しい（または NAS に未保存）ため、端末の状態を NAS へ書き出す */
        PUSH_LOCAL_TO_NAS,
        /** タイムスタンプが一致しており同期済み */
        ALREADY_IN_SYNC
    }

    data class NasCachePaths(
        val parentDirUrl: String,
        val cacheDirUrl: String,
        val fileName: String,
        val docKey: String,
        val stateFileUrl: String
    ) {
        val stateFileName: String
            get() = "state_${docKey}.json"
    }

    /**
     * NAS に保存する軽量同期データ（読書位置 ＋ ViewerProfileEntity 相当）
     */
    data class NasReadingSyncState(
        val version: Int = CURRENT_SCHEMA_VERSION,
        val fileName: String = "",
        val lastReadPage: Int = 0,
        val lastReadTimestamp: Long = 0L,
        val readingDirection: String = "RTL",
        val isSpreadEnabled: Boolean = true,
        val isCoverOffset: Boolean = true,
        val rotationAngle: Int = 0,
        val pageRotationsJson: String = "",
        val zoomScale: Float = 1.0f,
        val panOffsetX: Float = 0.0f,
        val panOffsetY: Float = 0.0f,
        val isAutoCropEnabled: Boolean = false,
        val manualCropMargin: Float = 0.0f,
        val pinnedPageIndex: Int = -1
    )

    /**
     * 端末側の更新日時と NAS 側の同期状態を比較し、同期方向（競合解決）を決定する。
     * - NAS 側の lastReadTimestamp > 端末側の lastReadTimestamp -> APPLY_NAS_TO_LOCAL
     * - 端末側の lastReadTimestamp > NAS 側の lastReadTimestamp（または NAS 未保存）-> PUSH_LOCAL_TO_NAS
     * - 同値 -> ALREADY_IN_SYNC
     */
    fun resolveSyncDirection(
        localTimestamp: Long,
        nasState: NasReadingSyncState?
    ): SyncDirection {
        if (nasState == null || nasState.version != CURRENT_SCHEMA_VERSION) {
            return SyncDirection.PUSH_LOCAL_TO_NAS
        }
        return when {
            nasState.lastReadTimestamp > localTimestamp -> SyncDirection.APPLY_NAS_TO_LOCAL
            localTimestamp > nasState.lastReadTimestamp -> SyncDirection.PUSH_LOCAL_TO_NAS
            else -> SyncDirection.ALREADY_IN_SYNC
        }
    }

    /**
     * SMBファイルのURLから対応するNAS同期JSONパスを解決する。
     * SMB URLでない場合や親ディレクトリ・ファイル名を解決できない場合は null を返す。
     */
    fun resolvePaths(smbFileUrl: String): NasCachePaths? {
        val cleaned = smbFileUrl.trim().trimEnd('/')
        if (!cleaned.startsWith("smb://", ignoreCase = true)) return null

        val withoutScheme = cleaned.substring(6)
        val lastSlash = withoutScheme.lastIndexOf('/')
        // 最低限 host/share/file の構造が必要
        if (lastSlash <= 0) return null
        val firstSlash = withoutScheme.indexOf('/')
        if (firstSlash < 0 || firstSlash == lastSlash) return null

        val fileName = withoutScheme.substring(lastSlash + 1)
        if (fileName.isBlank()) return null

        val parentDirUrl = "smb://" + withoutScheme.substring(0, lastSlash)
        val cacheDirUrl = "$parentDirUrl/$CACHE_DIR_NAME/"
        val docKey = computeDocKey(fileName)

        return NasCachePaths(
            parentDirUrl = parentDirUrl,
            cacheDirUrl = cacheDirUrl,
            fileName = fileName,
            docKey = docKey,
            stateFileUrl = "${cacheDirUrl}state_${docKey}.json"
        )
    }

    fun computeDocKey(fileName: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(fileName.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(24)
        for (i in 0 until 12) {
            sb.append(String.format("%02x", digest[i]))
        }
        return sb.toString()
    }

    // =========================================================================
    // 依存ライブラリ不要の軽量 JSON シリアライザ / パーサ（JVMユニットテスト対応）
    // =========================================================================

    fun serializeState(state: NasReadingSyncState): String {
        val sb = StringBuilder(320)
        sb.append('{')
        sb.append("\"version\":").append(state.version).append(',')
        sb.append("\"fileName\":").append(quoteJsonString(state.fileName)).append(',')
        sb.append("\"lastReadPage\":").append(state.lastReadPage).append(',')
        sb.append("\"lastReadTimestamp\":").append(state.lastReadTimestamp).append(',')
        sb.append("\"readingDirection\":").append(quoteJsonString(state.readingDirection)).append(',')
        sb.append("\"isSpreadEnabled\":").append(state.isSpreadEnabled).append(',')
        sb.append("\"isCoverOffset\":").append(state.isCoverOffset).append(',')
        sb.append("\"rotationAngle\":").append(state.rotationAngle).append(',')
        sb.append("\"pageRotationsJson\":").append(quoteJsonString(state.pageRotationsJson)).append(',')
        sb.append("\"zoomScale\":").append(state.zoomScale).append(',')
        sb.append("\"panOffsetX\":").append(state.panOffsetX).append(',')
        sb.append("\"panOffsetY\":").append(state.panOffsetY).append(',')
        sb.append("\"isAutoCropEnabled\":").append(state.isAutoCropEnabled).append(',')
        sb.append("\"manualCropMargin\":").append(state.manualCropMargin).append(',')
        sb.append("\"pinnedPageIndex\":").append(state.pinnedPageIndex)
        sb.append('}')
        return sb.toString()
    }

    fun deserializeState(json: String): NasReadingSyncState? {
        return runCatching {
            val parser = SimpleJsonParser(json)
            val root = parser.parseValue() as? Map<*, *> ?: return null
            val version = (root["version"] as? Number)?.toInt() ?: return null
            NasReadingSyncState(
                version = version,
                fileName = root["fileName"] as? String ?: "",
                lastReadPage = (root["lastReadPage"] as? Number)?.toInt()?.coerceAtLeast(0) ?: 0,
                lastReadTimestamp = (root["lastReadTimestamp"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
                readingDirection = root["readingDirection"] as? String ?: "RTL",
                isSpreadEnabled = root["isSpreadEnabled"] as? Boolean ?: true,
                isCoverOffset = root["isCoverOffset"] as? Boolean ?: true,
                rotationAngle = (root["rotationAngle"] as? Number)?.toInt() ?: 0,
                pageRotationsJson = root["pageRotationsJson"] as? String ?: "",
                zoomScale = (root["zoomScale"] as? Number)?.toFloat() ?: 1.0f,
                panOffsetX = (root["panOffsetX"] as? Number)?.toFloat() ?: 0.0f,
                panOffsetY = (root["panOffsetY"] as? Number)?.toFloat() ?: 0.0f,
                isAutoCropEnabled = root["isAutoCropEnabled"] as? Boolean ?: false,
                manualCropMargin = (root["manualCropMargin"] as? Number)?.toFloat() ?: 0.0f,
                pinnedPageIndex = (root["pinnedPageIndex"] as? Number)?.toInt() ?: -1
            )
        }.getOrNull()
    }

    private fun quoteJsonString(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format("\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private class SimpleJsonParser(private val src: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) return null
            return when (val ch = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> error("Unexpected char '$ch' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> error("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> error("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) error("Unterminated escape")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = src.substring(pos, pos + 4)
                                pos += 4
                                sb.append(hex.toInt(16).toChar())
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            error("Unterminated string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek() == '-') pos++
            while (pos < src.length && src[pos].isDigit()) pos++
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLong()
        }

        private fun parseLiteral(expected: String, result: Any?): Any? {
            if (!src.startsWith(expected, pos)) {
                error("Expected '$expected' at $pos")
            }
            pos += expected.length
            return result
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun peek(): Char? = if (pos < src.length) src[pos] else null

        private fun expect(expected: Char) {
            if (pos >= src.length || src[pos] != expected) {
                error("Expected '$expected' at $pos")
            }
            pos++
        }
    }
}

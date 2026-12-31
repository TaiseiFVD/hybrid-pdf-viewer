package com.example.hybridpdf.data.smb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SmbNasCacheSpecTest {

    @Test
    fun resolvePaths_buildsHiddenSyncJsonPathAndDeterministicKey() {
        val paths = SmbNasCacheSpec.resolvePaths("smb://192.168.1.10/share/comics/Book 01.pdf")
        assertNotNull(paths)
        paths!!

        assertEquals("smb://192.168.1.10/share/comics", paths.parentDirUrl)
        assertEquals("smb://192.168.1.10/share/comics/.hybridpdf_cache/", paths.cacheDirUrl)
        assertEquals("Book 01.pdf", paths.fileName)
        assertEquals(24, paths.docKey.length)
        assertEquals(
            "smb://192.168.1.10/share/comics/.hybridpdf_cache/state_${paths.docKey}.json",
            paths.stateFileUrl
        )

        // 別ホスト名・別IPでも同じファイル名なら同じ docKey になる（複数端末・IP変更時の共有）
        val otherHostPaths = SmbNasCacheSpec.resolvePaths("smb://nas.local/share/comics/Book 01.pdf")
        assertNotNull(otherHostPaths)
        assertEquals(paths.docKey, otherHostPaths!!.docKey)
    }

    @Test
    fun resolvePaths_returnsNullForNonSmbOrInvalidUrls() {
        assertNull(SmbNasCacheSpec.resolvePaths("content://com.android.externalstorage/doc/1"))
        assertNull(SmbNasCacheSpec.resolvePaths("smb://192.168.1.10/"))
        assertNull(SmbNasCacheSpec.resolvePaths("smb://192.168.1.10/share/"))
        assertNull(SmbNasCacheSpec.resolvePaths(""))
    }

    @Test
    fun serializeAndDeserializeState_roundTripsReadingProgressAndViewerProfile() {
        val original = SmbNasCacheSpec.NasReadingSyncState(
            version = SmbNasCacheSpec.CURRENT_SCHEMA_VERSION,
            fileName = "電子回路 \"データシート\"\\Rev1.pdf",
            lastReadPage = 42,
            lastReadTimestamp = 1_733_820_123_456L,
            readingDirection = "LTR",
            isSpreadEnabled = false,
            isCoverOffset = false,
            rotationAngle = 90,
            pageRotationsJson = "2:90,5:270|splitAll=1|splitPages=3,4|joinPages=7",
            zoomScale = 1.75f,
            panOffsetX = -12.5f,
            panOffsetY = 34.25f,
            isAutoCropEnabled = true,
            manualCropMargin = 0.08f,
            pinnedPageIndex = 10
        )

        val json = SmbNasCacheSpec.serializeState(original)
        val restored = SmbNasCacheSpec.deserializeState(json)

        assertNotNull(restored)
        assertEquals(original, restored)
    }

    @Test
    fun resolveSyncDirection_preventsRegressionAcrossDevices() {
        val nasOlder = SmbNasCacheSpec.NasReadingSyncState(
            version = SmbNasCacheSpec.CURRENT_SCHEMA_VERSION,
            fileName = "manga.pdf",
            lastReadPage = 10,
            lastReadTimestamp = 1_000L
        )
        val nasNewer = nasOlder.copy(lastReadPage = 25, lastReadTimestamp = 2_000L)

        // NAS 側が新しい -> NAS の読書位置・表示設定を端末へ取り込む
        assertEquals(
            SmbNasCacheSpec.SyncDirection.APPLY_NAS_TO_LOCAL,
            SmbNasCacheSpec.resolveSyncDirection(localTimestamp = 1_000L, nasState = nasNewer)
        )
        // 未読端末 (localTimestamp == 0) で NAS に履歴がある -> NAS を取り込む
        assertEquals(
            SmbNasCacheSpec.SyncDirection.APPLY_NAS_TO_LOCAL,
            SmbNasCacheSpec.resolveSyncDirection(localTimestamp = 0L, nasState = nasOlder)
        )
        // 端末側が新しい -> 端末側を優先して NAS へ上書き
        assertEquals(
            SmbNasCacheSpec.SyncDirection.PUSH_LOCAL_TO_NAS,
            SmbNasCacheSpec.resolveSyncDirection(localTimestamp = 2_000L, nasState = nasOlder)
        )
        // NAS 未作成 -> 端末側を NAS へ書き出す
        assertEquals(
            SmbNasCacheSpec.SyncDirection.PUSH_LOCAL_TO_NAS,
            SmbNasCacheSpec.resolveSyncDirection(localTimestamp = 1_000L, nasState = null)
        )
        // タイムスタンプ完全一致 -> 同期済み（不要な書き込みをスキップ）
        assertEquals(
            SmbNasCacheSpec.SyncDirection.ALREADY_IN_SYNC,
            SmbNasCacheSpec.resolveSyncDirection(localTimestamp = 2_000L, nasState = nasNewer)
        )
        // 非互換スキーマバージョン -> 端末側で上書き
        assertEquals(
            SmbNasCacheSpec.SyncDirection.PUSH_LOCAL_TO_NAS,
            SmbNasCacheSpec.resolveSyncDirection(
                localTimestamp = 1_000L,
                nasState = nasNewer.copy(version = 999)
            )
        )
    }
}

package com.example.hybridpdf.data.smb

import android.content.Context
import android.net.Uri
import com.example.hybridpdf.data.local.entity.ViewerProfileEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * NAS (SMB) 上の軽量 JSON 同期マネージャー。
 *
 * - サムネイル画像や PDF 本体は端末内ローカルキャッシュのみで管理し、
 *   NAS 上の `.hybridpdf_cache/state_<docKey>.json` には「読書位置 (lastReadPage, lastReadTimestamp)」と
 *   「表示設定 (ViewerProfileEntity 相当)」の軽量 JSON テキストのみを保存する。
 * - NAS 書き込みはベストエフォートで行い、読み取り専用共有やオフライン時でもアプリ動作を阻害しない。
 * - ビューワー終了時のフラッシュが ViewModel 破棄でキャンセルされないよう、専用の IO スコープで実行する。
 */
object SmbNasCacheManager {

    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateMutexMap = ConcurrentHashMap<String, Mutex>()

    private fun mutexFor(key: String): Mutex {
        return stateMutexMap.getOrPut(key) { Mutex() }
    }

    /**
     * NAS 上の軽量 JSON (`state_<docKey>.json`) を読み込む。
     * 未作成・読み取り失敗・バージョン不一致時は null を返す。
     */
    suspend fun loadSyncState(
        context: Context,
        smbUri: Uri
    ): SmbNasCacheSpec.NasReadingSyncState? = withContext(Dispatchers.IO) {
        val paths = SmbNasCacheSpec.resolvePaths(smbUri.toString()) ?: return@withContext null
        val bytes = SmbClientManager.readSmbFileBytes(
            context = context,
            smbUrl = paths.stateFileUrl,
            maxBytes = 256 * 1024 // 軽量JSONのみ（上限256KB）
        ) ?: return@withContext null
        SmbNasCacheSpec.deserializeState(bytes.toString(Charsets.UTF_8))
    }

    /**
     * 読書位置と表示設定を NAS 上の軽量 JSON (`state_<docKey>.json`) へ保存する。
     */
    suspend fun saveSyncState(
        context: Context,
        smbUri: Uri,
        lastReadPage: Int,
        lastReadTimestamp: Long,
        profile: ViewerProfileEntity
    ): Boolean = withContext(Dispatchers.IO) {
        val paths = SmbNasCacheSpec.resolvePaths(smbUri.toString()) ?: return@withContext false
        val state = buildSyncState(
            fileName = paths.fileName,
            lastReadPage = lastReadPage,
            lastReadTimestamp = lastReadTimestamp,
            profile = profile
        )
        mutexFor(paths.stateFileUrl).withLock {
            val jsonBytes = SmbNasCacheSpec.serializeState(state).toByteArray(Charsets.UTF_8)
            SmbClientManager.writeSmbFileBytes(
                context = context,
                smbUrl = paths.stateFileUrl,
                data = jsonBytes
            )
        }
    }

    /**
     * ビューワーを閉じる直前や別ドキュメント切替時など、ViewModel スコープがキャンセルされる
     * タイミングでも確実に NAS へ書き出すための非同期フラッシュ API。
     */
    fun saveSyncStateAsync(
        context: Context,
        smbUri: Uri,
        lastReadPage: Int,
        lastReadTimestamp: Long,
        profile: ViewerProfileEntity
    ) {
        val appCtx = context.applicationContext
        syncScope.launch {
            runCatching {
                saveSyncState(
                    context = appCtx,
                    smbUri = smbUri,
                    lastReadPage = lastReadPage,
                    lastReadTimestamp = lastReadTimestamp,
                    profile = profile
                )
            }
        }
    }

    fun buildSyncState(
        fileName: String,
        lastReadPage: Int,
        lastReadTimestamp: Long,
        profile: ViewerProfileEntity
    ): SmbNasCacheSpec.NasReadingSyncState {
        return SmbNasCacheSpec.NasReadingSyncState(
            version = SmbNasCacheSpec.CURRENT_SCHEMA_VERSION,
            fileName = fileName,
            lastReadPage = lastReadPage.coerceAtLeast(0),
            lastReadTimestamp = lastReadTimestamp.coerceAtLeast(0L),
            readingDirection = profile.readingDirection,
            isSpreadEnabled = profile.isSpreadEnabled,
            isCoverOffset = profile.isCoverOffset,
            rotationAngle = profile.rotationAngle,
            pageRotationsJson = profile.pageRotationsJson,
            zoomScale = profile.zoomScale,
            panOffsetX = profile.panOffsetX,
            panOffsetY = profile.panOffsetY,
            isAutoCropEnabled = profile.isAutoCropEnabled,
            manualCropMargin = profile.manualCropMargin,
            pinnedPageIndex = profile.pinnedPageIndex
        )
    }

    fun toViewerProfileEntity(
        documentUri: String,
        state: SmbNasCacheSpec.NasReadingSyncState
    ): ViewerProfileEntity {
        return ViewerProfileEntity(
            documentUri = documentUri,
            readingDirection = state.readingDirection,
            isSpreadEnabled = state.isSpreadEnabled,
            isCoverOffset = state.isCoverOffset,
            rotationAngle = state.rotationAngle,
            pageRotationsJson = state.pageRotationsJson,
            zoomScale = state.zoomScale,
            panOffsetX = state.panOffsetX,
            panOffsetY = state.panOffsetY,
            isAutoCropEnabled = state.isAutoCropEnabled,
            manualCropMargin = state.manualCropMargin,
            pinnedPageIndex = state.pinnedPageIndex
        )
    }

    /**
     * SMB ファイルリネーム時に、同一フォルダ内の同期 JSON を新しいファイル名キーへ移行する。
     */
    suspend fun migrateNasCacheOnRename(
        context: Context,
        oldSmbUrl: String,
        newSmbUrl: String
    ) = withContext(Dispatchers.IO) {
        val oldPaths = SmbNasCacheSpec.resolvePaths(oldSmbUrl) ?: return@withContext
        val newPaths = SmbNasCacheSpec.resolvePaths(newSmbUrl) ?: return@withContext
        if (oldPaths.docKey == newPaths.docKey && oldPaths.cacheDirUrl == newPaths.cacheDirUrl) {
            return@withContext
        }

        runCatching {
            val oldBytes = SmbClientManager.readSmbFileBytes(
                context = context,
                smbUrl = oldPaths.stateFileUrl,
                maxBytes = 256 * 1024
            )
            val existingState = oldBytes?.let {
                SmbNasCacheSpec.deserializeState(it.toString(Charsets.UTF_8))
            }
            if (existingState != null) {
                val updated = existingState.copy(fileName = newPaths.fileName)
                val jsonBytes = SmbNasCacheSpec.serializeState(updated).toByteArray(Charsets.UTF_8)
                SmbClientManager.writeSmbFileBytes(context, newPaths.stateFileUrl, jsonBytes)
                SmbClientManager.deleteSmbFileQuietly(context, oldPaths.stateFileUrl)
            } else {
                SmbClientManager.renameSmbFileQuietly(context, oldPaths.stateFileUrl, newPaths.stateFileUrl)
            }
        }
    }

    /**
     * SMB ファイル移動時に、移動元フォルダの同期 JSON を移動先フォルダの `.hybridpdf_cache/` へ移行する。
     */
    suspend fun migrateNasCacheOnMove(
        context: Context,
        oldSmbUrl: String,
        newSmbUrl: String
    ) {
        migrateNasCacheOnRename(context, oldSmbUrl, newSmbUrl)
    }

    /**
     * SMB ファイル削除時に、対応する NAS 側の同期 JSON を削除する。
     */
    suspend fun deleteNasCacheForDocument(
        context: Context,
        smbUrl: String
    ) = withContext(Dispatchers.IO) {
        val paths = SmbNasCacheSpec.resolvePaths(smbUrl) ?: return@withContext
        SmbClientManager.deleteSmbFileQuietly(context, paths.stateFileUrl)
    }
}

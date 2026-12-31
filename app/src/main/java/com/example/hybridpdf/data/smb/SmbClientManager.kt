package com.example.hybridpdf.data.smb

import android.content.Context
import android.net.Uri
import com.example.hybridpdf.data.scanner.SafFolderScanner
import com.example.hybridpdf.util.NaturalOrderComparator
import com.example.hybridpdf.util.SeriesGroupingParser
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbAuthException
import jcifs.smb.SmbFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Properties

/**
 * NAS (SMB1 / SMB2 / SMB3) ネットワーク共有フォルダへの接続・走査・キャッシュ・軽量ファイラー操作を管理するクラス。
 * - URL例: "smb://192.168.1.10/share/"
 * - ゲスト／匿名自動フォールバック認証およびユーザー名・パスワード認証の両方に対応。
 * - 閲覧・サムネイル生成時は内部キャッシュディレクトリ (最大256MBのLRU) にストリーミング取得することで、
 *   ストレージを圧迫せずローカルファイル同等の60fpsディープズーム＆高速ページめくりを実現する。
 */
object SmbClientManager {

    private const val PREFS_NAME = "hybrid_pdf_smb_credentials"
    private const val MAX_SMB_CACHE_BYTES = 256L * 1024L * 1024L // 最大 256MB で古いキャッシュを自動破棄

    data class SmbCredentials(
        val username: String = "",
        val password: String = "",
        val domain: String = ""
    ) {
        val isGuestOrAnonymous: Boolean
            get() = username.isBlank() && password.isBlank()
    }

    fun isSmbUri(uriString: String?): Boolean {
        return uriString?.startsWith("smb://", ignoreCase = true) == true
    }

    fun isSmbUri(uri: Uri?): Boolean {
        return uri?.scheme?.equals("smb", ignoreCase = true) == true
    }

    /**
     * ユーザー入力のSMBパス（"smb://192.168.1.10/share", "\\192.168.179.17\test" 等）を
     * 正規化されたディレクトリURL（末尾 "/" 付き "smb://192.168.1.10/share/"）へ変換する
     */
    fun normalizeSmbFolderUrl(rawInput: String): String {
        var cleaned = rawInput.trim().replace('\\', '/')
        if (cleaned.startsWith("//")) {
            cleaned = "smb:$cleaned"
        } else if (!cleaned.startsWith("smb://", ignoreCase = true)) {
            cleaned = "smb://${cleaned.trimStart('/')}"
        } else if (!cleaned.startsWith("smb://")) {
            cleaned = "smb://" + cleaned.substring(6)
        }
        if (!cleaned.endsWith('/')) {
            cleaned += "/"
        }
        return cleaned
    }

    /**
     * SMBフォルダURLから表示名（例: "test (192.168.179.17)"）を生成する
     */
    fun resolveDisplayName(smbFolderUrl: String): String {
        val trimmed = smbFolderUrl.trimEnd('/')
        val withoutScheme = trimmed.removePrefix("smb://")
        val host = withoutScheme.substringBefore('/')
        val folderName = withoutScheme.substringAfterLast('/', host).ifBlank { host }
        return if (folderName == host) {
            "NAS ($host)"
        } else {
            "$folderName ($host)"
        }
    }

    /**
     * ホスト単位でSMB認証情報を保存する
     */
    fun saveCredentialsForUrl(context: Context, smbUrl: String, credentials: SmbCredentials) {
        val hostKey = extractHostKey(smbUrl)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString("${hostKey}_user", credentials.username.trim())
            .putString("${hostKey}_pass", credentials.password)
            .putString("${hostKey}_domain", credentials.domain.trim())
            .apply()
    }

    fun getCredentialsForUrl(context: Context, smbUrl: String): SmbCredentials {
        val hostKey = extractHostKey(smbUrl)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return SmbCredentials(
            username = prefs.getString("${hostKey}_user", "") ?: "",
            password = prefs.getString("${hostKey}_pass", "") ?: "",
            domain = prefs.getString("${hostKey}_domain", "") ?: ""
        )
    }

    private fun extractHostKey(smbUrl: String): String {
        return smbUrl.removePrefix("smb://").substringBefore('/').lowercase()
    }

    private fun createBaseCifsContext(): CIFSContext {
        val props = Properties().apply {
            setProperty("jcifs.smb.client.enableSMB2", "true")
            setProperty("jcifs.smb.client.disableSMB1", "false")
            setProperty("jcifs.smb.client.ipcSigningEnforced", "false")
            setProperty("jcifs.smb.client.dfs.disabled", "true")
            setProperty("jcifs.smb.client.connTimeout", "8000")
            setProperty("jcifs.smb.client.soTimeout", "15000")
            setProperty("jcifs.smb.client.responseTimeout", "12000")
        }
        return BaseContext(PropertyConfiguration(props))
    }

    /**
     * 認証フォールバック付きで SMB 操作を実行する。
     * ゲスト接続時は Anonymous -> Guest -> 空NTLM の順に自動試行し、Samba/Windows/NAS各種設定に対応する。
     */
    private fun <T> withAuthenticatedSmbFile(
        context: Context,
        smbUrl: String,
        action: (SmbFile, CIFSContext) -> T
    ): T {
        val creds = getCredentialsForUrl(context, smbUrl)
        val baseCtx = createBaseCifsContext()

        if (!creds.isGuestOrAnonymous) {
            val auth = NtlmPasswordAuthenticator(
                creds.domain.ifBlank { null },
                creds.username,
                creds.password
            )
            val authCtx = baseCtx.withCredentials(auth)
            return SmbFile(smbUrl, authCtx).use { smbFile ->
                action(smbFile, authCtx)
            }
        }

        // ゲスト・匿名アクセス時は 1. Anonymous, 2. Guest, 3. 空認証 の順で自動フォールバック
        val contextsToTry = listOf(
            baseCtx.withAnonymousCredentials(),
            baseCtx.withGuestCrendentials(),
            baseCtx.withCredentials(NtlmPasswordAuthenticator("", "", ""))
        )

        var lastError: Throwable? = null
        for (cifsCtx in contextsToTry) {
            try {
                return SmbFile(smbUrl, cifsCtx).use { smbFile ->
                    action(smbFile, cifsCtx)
                }
            } catch (e: SmbAuthException) {
                lastError = e
            } catch (e: Throwable) {
                lastError = e
                // 認証以外のネットワーク到達エラーでも次の認証方式で通るSamba構成があるため続行
            }
        }
        throw (lastError ?: IllegalStateException("SMBサーバーへ接続できませんでした: $smbUrl"))
    }

    /**
     * 指定されたSMBフォルダへの接続テストを行う
     */
    suspend fun verifyConnection(context: Context, smbFolderUrl: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val normalized = normalizeSmbFolderUrl(smbFolderUrl)
                withAuthenticatedSmbFile(context, normalized) { dir, _ ->
                    // listFiles() を呼んで実際に読み取り可能か検証
                    dir.listFiles()
                    Unit
                }
            }
        }

    /**
     * SMBフォルダ配下のPDF・画像ファイルを走査する
     */
    suspend fun scanFolder(
        context: Context,
        smbFolderUrl: String,
        includeSubfolders: Boolean
    ): List<SafFolderScanner.ScannedPdfItem> = withContext(Dispatchers.IO) {
        val normalizedRoot = normalizeSmbFolderUrl(smbFolderUrl)
        val rootPathKey = normalizedRoot.trimEnd('/')
        val results = mutableListOf<SafFolderScanner.ScannedPdfItem>()

        runCatching {
            withAuthenticatedSmbFile(context, normalizedRoot) { rootDir, cifsCtx ->
                traverseSmbDirectory(
                    dir = rootDir,
                    cifsCtx = cifsCtx,
                    parentPathKey = rootPathKey,
                    includeSubfolders = includeSubfolders,
                    outList = results
                )
            }
        }.onFailure { e ->
            android.util.Log.e("SmbClientManager", "Failed to scan SMB folder: $normalizedRoot", e)
        }

        results.sortedWith { a, b ->
            NaturalOrderComparator.compare(a.title, b.title)
        }
    }

    private fun traverseSmbDirectory(
        dir: SmbFile,
        cifsCtx: CIFSContext,
        parentPathKey: String,
        includeSubfolders: Boolean,
        outList: MutableList<SafFolderScanner.ScannedPdfItem>
    ) {
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        val subDirs = mutableListOf<Pair<SmbFile, String>>()

        for (child in children) {
            val rawName = child.name?.trimEnd('/') ?: continue
            if (rawName.isEmpty() || rawName.startsWith(".")) continue

            val isDir = runCatching { child.isDirectory }.getOrDefault(rawName != child.name)
            if (isDir) {
                if (includeSubfolders) {
                    subDirs.add(child to "$parentPathKey/$rawName")
                }
            } else if (SafFolderScanner.isSupportedDocumentFile(rawName)) {
                val fileUrl = "$parentPathKey/$rawName"
                val size = runCatching { child.length() }.getOrDefault(0L)
                val lastMod = runCatching { child.lastModified() }.getOrDefault(0L)
                val parsed = SeriesGroupingParser.parse(
                    fileName = rawName,
                    parentFolderKey = parentPathKey
                )
                outList.add(
                    SafFolderScanner.ScannedPdfItem(
                        uri = Uri.parse(fileUrl),
                        fileName = rawName,
                        title = parsed.cleanTitle,
                        seriesId = parsed.seriesId,
                        volumeIndex = parsed.volumeIndex,
                        fileSize = size,
                        lastModified = lastMod,
                        parentFolderKey = parentPathKey
                    )
                )
            }
        }

        subDirs
            .sortedWith { a, b -> NaturalOrderComparator.compare(a.second, b.second) }
            .forEach { (subDirFile, subPathKey) ->
                subDirFile.use { sub ->
                    traverseSmbDirectory(
                        dir = sub,
                        cifsCtx = cifsCtx,
                        parentPathKey = subPathKey,
                        includeSubfolders = includeSubfolders,
                        outList = outList
                    )
                }
            }
    }

    /**
     * SMB上のファイルをローカルのLRUキャッシュファイルへ取得して返す。
     * PdfRenderer や BitmapRegionDecoder がシーク可能な FileDescriptor を必要とするため、
     * 1度取得したファイルはローカルキャッシュから即座にオープンし、最大容量(256MB)超過時は古い順に自動削除する。
     */
    suspend fun getOrDownloadToLocalCache(context: Context, smbUri: Uri): File? =
        withContext(Dispatchers.IO) {
            val smbUrl = smbUri.toString()
            val cacheDir = getSmbCacheDir(context)
            val hash = sha256Hex(smbUrl)
            val targetFile = File(cacheDir, "smb_$hash.bin")

            if (targetFile.exists() && targetFile.length() > 0L) {
                // 最終アクセス時刻を更新（LRU維持）
                targetFile.setLastModified(System.currentTimeMillis())
                return@withContext targetFile
            }

            val tempFile = File(cacheDir, "smb_${hash}_downloading.tmp")
            val downloaded = runCatching {
                withAuthenticatedSmbFile(context, smbUrl) { smbFile, _ ->
                    smbFile.inputStream.use { input ->
                        FileOutputStream(tempFile).use { output ->
                            input.copyTo(output, bufferSize = 64 * 1024)
                            output.flush()
                        }
                    }
                }
                if (tempFile.exists() && tempFile.length() > 0L) {
                    if (targetFile.exists()) targetFile.delete()
                    tempFile.renameTo(targetFile)
                    true
                } else {
                    tempFile.delete()
                    false
                }
            }.onFailure { e ->
                android.util.Log.e("SmbClientManager", "Failed to download SMB file: $smbUrl", e)
                runCatching { tempFile.delete() }
            }.getOrDefault(false)

            if (!downloaded || !targetFile.exists()) {
                return@withContext null
            }

            enforceCacheSizeLimit(cacheDir, keepFile = targetFile)
            targetFile
        }

    // =========================================================================
    // NAS (SMB) 上での軽量ファイラー操作（リネーム・移動・削除・サブフォルダ作成）
    // =========================================================================

    suspend fun renameSmbFile(
        context: Context,
        oldSmbUrl: String,
        newFileName: String
    ): String = withContext(Dispatchers.IO) {
        val parentUrl = oldSmbUrl.trimEnd('/').substringBeforeLast('/')
        val newSmbUrl = "$parentUrl/$newFileName"
        if (oldSmbUrl == newSmbUrl) return@withContext newSmbUrl

        withAuthenticatedSmbFile(context, oldSmbUrl) { oldFile, cifsCtx ->
            SmbFile(newSmbUrl, cifsCtx).use { destFile ->
                oldFile.renameTo(destFile)
            }
        }
        migrateLocalCacheFile(context, oldSmbUrl, newSmbUrl)
        SmbNasCacheManager.migrateNasCacheOnRename(context, oldSmbUrl, newSmbUrl)
        newSmbUrl
    }

    suspend fun moveSmbFile(
        context: Context,
        sourceSmbUrl: String,
        targetFolderSmbUrl: String
    ): String = withContext(Dispatchers.IO) {
        val fileName = sourceSmbUrl.trimEnd('/').substringAfterLast('/')
        val cleanTargetFolder = targetFolderSmbUrl.trimEnd('/')
        val destSmbUrl = "$cleanTargetFolder/$fileName"
        if (sourceSmbUrl.trimEnd('/') == destSmbUrl) return@withContext destSmbUrl

        withAuthenticatedSmbFile(context, sourceSmbUrl) { srcFile, cifsCtx ->
            SmbFile(destSmbUrl, cifsCtx).use { destFile ->
                srcFile.renameTo(destFile)
            }
        }
        migrateLocalCacheFile(context, sourceSmbUrl, destSmbUrl)
        SmbNasCacheManager.migrateNasCacheOnMove(context, sourceSmbUrl, destSmbUrl)
        destSmbUrl
    }

    suspend fun deleteSmbFile(context: Context, smbUrl: String) = withContext(Dispatchers.IO) {
        withAuthenticatedSmbFile(context, smbUrl) { smbFile, _ ->
            if (smbFile.exists()) {
                smbFile.delete()
            }
        }
        deleteLocalCacheFile(context, smbUrl)
        SmbNasCacheManager.deleteNasCacheForDocument(context, smbUrl)
    }

    suspend fun createSmbSubfolder(
        context: Context,
        parentFolderSmbUrl: String,
        newFolderName: String
    ) = withContext(Dispatchers.IO) {
        val targetUrl = "${parentFolderSmbUrl.trimEnd('/')}/$newFolderName/"
        withAuthenticatedSmbFile(context, targetUrl) { dirFile, _ ->
            if (!dirFile.exists()) {
                dirFile.mkdir()
            }
        }
    }

    suspend fun renameSmbSubfolder(
        context: Context,
        oldFolderSmbUrl: String,
        newFolderName: String
    ): String = withContext(Dispatchers.IO) {
        val cleanOld = oldFolderSmbUrl.trimEnd('/')
        val parentUrl = cleanOld.substringBeforeLast('/')
        val newFolderClean = "$parentUrl/$newFolderName"
        val oldDirUrl = "$cleanOld/"
        val newDirUrl = "$newFolderClean/"

        withAuthenticatedSmbFile(context, oldDirUrl) { oldDir, cifsCtx ->
            SmbFile(newDirUrl, cifsCtx).use { newDir ->
                oldDir.renameTo(newDir)
            }
        }
        newFolderClean
    }

    suspend fun deleteSmbSubfolder(
        context: Context,
        targetFolderSmbUrl: String
    ) = withContext(Dispatchers.IO) {
        val dirUrl = "${targetFolderSmbUrl.trimEnd('/')}/"
        withAuthenticatedSmbFile(context, dirUrl) { dirFile, _ ->
            // jcifs-ng の SmbFile.delete() は末尾 '/' 付きディレクトリに対して再帰削除を実行する
            if (dirFile.exists()) {
                dirFile.delete()
            }
        }
    }

    // =========================================================================
    // NAS (SMB) キャッシュ読み書き用 低レベル I/O ヘルパー（ベストエフォート）
    // =========================================================================

    /**
     * SMB上の軽量ファイル（JSON・WebP等）をバイト配列として読み込む。
     * 存在しない場合や読み取り失敗時は null を返す。
     */
    suspend fun readSmbFileBytes(
        context: Context,
        smbUrl: String,
        maxBytes: Int = 8 * 1024 * 1024
    ): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            withAuthenticatedSmbFile(context, smbUrl) { smbFile, _ ->
                if (!smbFile.exists() || smbFile.isDirectory) return@withAuthenticatedSmbFile null
                val len = runCatching { smbFile.length() }.getOrDefault(0L)
                if (len <= 0L || len > maxBytes) return@withAuthenticatedSmbFile null
                smbFile.inputStream.use { input ->
                    input.readBytes()
                }
            }
        }.getOrNull()
    }

    /**
     * SMB上の指定URLへバイト配列を書き込む（必要に応じて親ディレクトリを自動作成）。
     * 読み取り専用共有やネットワーク障害時は例外を外に投げず false を返す。
     */
    suspend fun writeSmbFileBytes(
        context: Context,
        smbUrl: String,
        data: ByteArray,
        createParentDir: Boolean = true
    ): Boolean = withContext(Dispatchers.IO) {
        if (data.isEmpty()) return@withContext false
        runCatching {
            val cleanUrl = smbUrl.trimEnd('/')
            val parentDirUrl = "${cleanUrl.substringBeforeLast('/')}/"
            withAuthenticatedSmbFile(context, cleanUrl) { targetFile, cifsCtx ->
                if (createParentDir) {
                    SmbFile(parentDirUrl, cifsCtx).use { parentDir ->
                        if (!parentDir.exists()) {
                            parentDir.mkdirs()
                        }
                    }
                }
                val tempUrl = "$cleanUrl.tmp"
                val wroteViaTemp = runCatching {
                    SmbFile(tempUrl, cifsCtx).use { tmpFile ->
                        tmpFile.outputStream.use { out ->
                            out.write(data)
                            out.flush()
                        }
                        if (targetFile.exists()) {
                            runCatching { targetFile.delete() }
                        }
                        tmpFile.renameTo(targetFile)
                    }
                    true
                }.getOrDefault(false)

                if (!wroteViaTemp) {
                    // 一部NASでrenameTo上書きが制限される場合のフォールバック直接書き込み
                    runCatching {
                        SmbFile(tempUrl, cifsCtx).use { tmp ->
                            if (tmp.exists()) tmp.delete()
                        }
                    }
                    targetFile.outputStream.use { out ->
                        out.write(data)
                        out.flush()
                    }
                }
                true
            }
        }.onFailure { e ->
            android.util.Log.d("SmbClientManager", "NAS cache write skipped ($smbUrl): ${e.message}")
        }.getOrDefault(false)
    }

    /**
     * SMB上のファイルを静かに削除する（存在しない・失敗時は false）
     */
    suspend fun deleteSmbFileQuietly(context: Context, smbUrl: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                withAuthenticatedSmbFile(context, smbUrl) { smbFile, _ ->
                    if (smbFile.exists() && !smbFile.isDirectory) {
                        smbFile.delete()
                        true
                    } else {
                        false
                    }
                }
            }.getOrDefault(false)
        }

    /**
     * SMB上のファイルを静かにリネーム・移動する（必要に応じて移動先親ディレクトリも作成）
     */
    suspend fun renameSmbFileQuietly(
        context: Context,
        oldSmbUrl: String,
        newSmbUrl: String,
        createDestParentDir: Boolean = true
    ): Boolean = withContext(Dispatchers.IO) {
        if (oldSmbUrl == newSmbUrl) return@withContext true
        runCatching {
            val destParentUrl = "${newSmbUrl.trimEnd('/').substringBeforeLast('/')}/"
            withAuthenticatedSmbFile(context, oldSmbUrl) { oldFile, cifsCtx ->
                if (!oldFile.exists()) return@withAuthenticatedSmbFile false
                if (createDestParentDir) {
                    SmbFile(destParentUrl, cifsCtx).use { parentDir ->
                        if (!parentDir.exists()) {
                            parentDir.mkdirs()
                        }
                    }
                }
                SmbFile(newSmbUrl, cifsCtx).use { destFile ->
                    if (destFile.exists()) {
                        runCatching { destFile.delete() }
                    }
                    oldFile.renameTo(destFile)
                }
                true
            }
        }.getOrDefault(false)
    }

    /**
     * 自動ガベージコレクション連動：
     * DBに登録されていないSMBファイルのローカル一時キャッシュおよび上限超過分を掃除する
     */
    fun pruneOrphanSmbCache(context: Context, validUris: Set<String>) {
        runCatching {
            val cacheDir = getSmbCacheDir(context)
            val validFileNames = validUris
                .filter { isSmbUri(it) }
                .mapTo(HashSet()) { "smb_${sha256Hex(it)}.bin" }

            cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name !in validFileNames) {
                    file.delete()
                }
            }
            enforceCacheSizeLimit(cacheDir, keepFile = null)
        }
    }

    private fun migrateLocalCacheFile(context: Context, oldSmbUrl: String, newSmbUrl: String) {
        runCatching {
            val cacheDir = getSmbCacheDir(context)
            val oldFile = File(cacheDir, "smb_${sha256Hex(oldSmbUrl)}.bin")
            val newFile = File(cacheDir, "smb_${sha256Hex(newSmbUrl)}.bin")
            if (oldFile.exists()) {
                oldFile.renameTo(newFile)
            }
        }
    }

    private fun deleteLocalCacheFile(context: Context, smbUrl: String) {
        runCatching {
            val cacheDir = getSmbCacheDir(context)
            val file = File(cacheDir, "smb_${sha256Hex(smbUrl)}.bin")
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun enforceCacheSizeLimit(cacheDir: File, keepFile: File?) {
        runCatching {
            val files = cacheDir.listFiles()?.filter { it.isFile } ?: return
            var totalBytes = files.sumOf { it.length() }
            if (totalBytes <= MAX_SMB_CACHE_BYTES) return

            // 最終アクセス（更新日時）の古い順に削除して 256MB 以内に収める
            val sortedOldestFirst = files.sortedBy { it.lastModified() }
            for (f in sortedOldestFirst) {
                if (totalBytes <= MAX_SMB_CACHE_BYTES) break
                if (keepFile != null && f.absolutePath == keepFile.absolutePath) continue
                val len = f.length()
                if (f.delete()) {
                    totalBytes -= len
                }
            }
        }
    }

    private fun getSmbCacheDir(context: Context): File {
        return File(context.cacheDir, "smb_file_cache").apply {
            if (!exists()) mkdirs()
        }
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }
}

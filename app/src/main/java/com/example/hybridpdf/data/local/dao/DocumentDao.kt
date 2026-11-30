package com.example.hybridpdf.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import com.example.hybridpdf.data.local.entity.DocumentEntity
import com.example.hybridpdf.data.local.entity.FolderEntity
import com.example.hybridpdf.data.local.entity.ViewerProfileEntity

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents")
    fun observeAllDocuments(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents")
    suspend fun getAllDocuments(): List<DocumentEntity>

    @Query("SELECT * FROM documents WHERE uri = :uri LIMIT 1")
    suspend fun getDocumentByUri(uri: String): DocumentEntity?

    @Query("SELECT * FROM documents WHERE seriesId = :seriesId ORDER BY volumeIndex ASC, title ASC")
    suspend fun getDocumentsBySeriesId(seriesId: String): List<DocumentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDocument(document: DocumentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDocuments(documents: List<DocumentEntity>)

    @Query("UPDATE documents SET lastReadPage = :lastReadPage, lastReadTimestamp = :timestamp WHERE uri = :uri")
    suspend fun updateReadingProgress(uri: String, lastReadPage: Int, timestamp: Long)

    @Query("UPDATE documents SET totalPages = :totalPages, thumbnailPath = COALESCE(:thumbnailPath, thumbnailPath) WHERE uri = :uri")
    suspend fun updateMetadata(uri: String, totalPages: Int, thumbnailPath: String?)

    @Query("DELETE FROM documents WHERE folderUri = :folderUri")
    suspend fun deleteDocumentsByFolder(folderUri: String)

    @Query("DELETE FROM documents WHERE uri IN (:uris)")
    suspend fun deleteDocumentsByUris(uris: List<String>)

    @Query("DELETE FROM documents WHERE uri = :uri")
    suspend fun deleteDocumentByUri(uri: String)

    // ViewerProfile
    @Query("SELECT * FROM viewer_profiles WHERE documentUri = :documentUri LIMIT 1")
    fun observeViewerProfile(documentUri: String): Flow<ViewerProfileEntity?>

    @Query("SELECT * FROM viewer_profiles WHERE documentUri = :documentUri LIMIT 1")
    suspend fun getViewerProfile(documentUri: String): ViewerProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertViewerProfile(profile: ViewerProfileEntity)

    @Query("DELETE FROM viewer_profiles WHERE documentUri = :documentUri")
    suspend fun deleteViewerProfileByUri(documentUri: String)

    @Query("DELETE FROM viewer_profiles WHERE documentUri IN (:uris)")
    suspend fun deleteViewerProfilesByUris(uris: List<String>)

    @Query("DELETE FROM viewer_profiles WHERE documentUri NOT IN (SELECT uri FROM documents)")
    suspend fun pruneOrphanViewerProfiles()

    // Folders
    @Query("SELECT * FROM folders ORDER BY addedTimestamp DESC")
    fun observeFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders ORDER BY addedTimestamp DESC")
    suspend fun getFolders(): List<FolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolder(folder: FolderEntity)

    @Query("UPDATE folders SET includeSubfolders = :includeSubfolders WHERE treeUri = :treeUri")
    suspend fun updateFolderRecursive(treeUri: String, includeSubfolders: Boolean)

    @Query("UPDATE folders SET defaultReadingDirection = :direction WHERE treeUri = :treeUri")
    suspend fun updateFolderDefaultDirection(treeUri: String, direction: String)

    @Query("DELETE FROM folders WHERE treeUri = :treeUri")
    suspend fun deleteFolder(treeUri: String)
}

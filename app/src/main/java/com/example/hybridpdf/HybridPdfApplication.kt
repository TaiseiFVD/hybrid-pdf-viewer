package com.example.hybridpdf

import android.app.Application
import com.example.hybridpdf.data.local.AppDatabase
import com.example.hybridpdf.data.repository.DocumentRepository
import com.example.hybridpdf.data.scanner.SafFolderScanner
import com.example.hybridpdf.pdf.ThumbnailCacheManager

class HybridPdfApplication : Application() {

    val database: AppDatabase by lazy {
        AppDatabase.getInstance(this)
    }

    val folderScanner: SafFolderScanner by lazy {
        SafFolderScanner(this)
    }

    val thumbnailCacheManager: ThumbnailCacheManager by lazy {
        ThumbnailCacheManager(this)
    }

    val documentRepository: DocumentRepository by lazy {
        DocumentRepository(
            context = this,
            documentDao = database.documentDao(),
            folderScanner = folderScanner,
            thumbnailCacheManager = thumbnailCacheManager
        )
    }
}

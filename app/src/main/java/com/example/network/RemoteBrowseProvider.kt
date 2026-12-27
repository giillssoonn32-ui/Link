package com.example.network

import android.os.Build
import com.example.data.AuthorizedDocumentStream
import com.example.data.AuthorizedFolderStore
import com.example.data.RecoveryRepository
import com.example.model.FileCategory
import com.example.model.LocalSharedFile
import com.example.model.RemoteBrowseEntry
import com.example.model.RemoteBrowseResult

class RemoteBrowseProvider(
    private val repository: RecoveryRepository,
    private val folderStore: AuthorizedFolderStore
) {
    companion object {
        const val AUTO_APPS_ID = "apps_auto"
    }

    suspend fun buildBrowseResult(
        folderId: String,
        documentId: String,
        sharedFiles: List<LocalSharedFile>
    ): RemoteBrowseResult {
        val deviceName = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        val cleanFolderId = folderId.trim()
        val cleanDocId = documentId.trim()

        if (cleanFolderId.isEmpty()) {
            val entries = buildList {
                // Persisted authorized folders first (DCIM, Download, Pictures, etc.)
                addAll(folderStore.listRootFolderEntries())

                // Auto-generated installed apps list so the broken phone doesn't need extra taps
                val hasManualAppsList = sharedFiles.any { it.category == FileCategory.APP_LIST }
                if (!hasManualAppsList) {
                    add(
                        RemoteBrowseEntry(
                            id = AUTO_APPS_ID,
                            name = "lista_apps_${Build.MODEL.replace(" ", "_").take(16)}.json",
                            isDirectory = false,
                            mimeType = "application/json",
                            sizeBytes = 0L,
                            category = FileCategory.APP_LIST
                        )
                    )
                }

                // Any manually selected files from Photos / Docs pickers
                sharedFiles.forEach { file ->
                    add(
                        RemoteBrowseEntry(
                            id = file.id,
                            name = file.displayName,
                            isDirectory = false,
                            mimeType = file.mimeType,
                            sizeBytes = file.sizeBytes,
                            category = file.category,
                            sha256 = file.sha256
                        )
                    )
                }
            }
            return RemoteBrowseResult(
                deviceName = deviceName,
                androidVersion = Build.VERSION.RELEASE,
                folderId = "",
                documentId = "",
                currentTitle = "Início",
                entries = entries
            )
        }

        val folder = folderStore.getValidFolders().firstOrNull { it.id == cleanFolderId }
        val title = when {
            folder == null -> "Pasta"
            cleanDocId.isBlank() -> folder.displayName
            else -> cleanDocId.substringAfterLast('/').ifBlank { folder.displayName }
        }
        val children = folderStore.listChildren(cleanFolderId, cleanDocId.ifBlank { null })
        return RemoteBrowseResult(
            deviceName = deviceName,
            androidVersion = Build.VERSION.RELEASE,
            folderId = cleanFolderId,
            documentId = cleanDocId,
            currentTitle = title,
            entries = children
        )
    }

    suspend fun openRemoteFile(
        fileId: String,
        sharedFiles: List<LocalSharedFile>
    ): AuthorizedDocumentStream? {
        if (fileId == AUTO_APPS_ID) {
            val manifestFile = repository.buildAppsManifestFile()
            val stream = repository.openSharedFileStream(manifestFile) ?: return null
            return AuthorizedDocumentStream(
                displayName = manifestFile.displayName,
                mimeType = manifestFile.mimeType,
                sizeBytes = manifestFile.sizeBytes,
                category = manifestFile.category,
                sha256 = manifestFile.sha256,
                stream = stream
            )
        }

        sharedFiles.firstOrNull { it.id == fileId }?.let { local ->
            val stream = repository.openSharedFileStream(local) ?: return null
            return AuthorizedDocumentStream(
                displayName = local.displayName,
                mimeType = local.mimeType,
                sizeBytes = local.sizeBytes,
                category = local.category,
                sha256 = local.sha256,
                stream = stream
            )
        }

        return folderStore.openDocumentByRemoteId(fileId)
    }
}

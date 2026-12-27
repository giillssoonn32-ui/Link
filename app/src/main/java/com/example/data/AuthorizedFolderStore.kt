package com.example.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Base64
import com.example.model.AuthorizedFolder
import com.example.model.FileCategory
import com.example.model.RemoteBrowseEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.util.UUID

data class AuthorizedDocumentStream(
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val category: FileCategory,
    val sha256: String,
    val stream: InputStream
)

/**
 * Persists user-authorized SAF folder trees (zero broad storage permissions)
 * so the secondary device can automatically expose entire folders as soon as
 * an invite is accepted.
 */
class AuthorizedFolderStore(private val context: Context) {

    companion object {
        private const val PREFS_NAME = "nexolocal_authorized_folders"
        private const val KEY_FOLDERS = "folders_json"
        private const val DOC_ID_PREFIX = "doc:"

        internal fun isRootTreeDocId(treeDocId: String): Boolean {
            val cleaned = treeDocId.substringAfter(":", treeDocId).trim('/')
            return cleaned.isBlank()
        }

        internal fun friendlyFolderName(treeDocId: String): String {
            val cleaned = treeDocId.substringAfter(":", treeDocId).trim('/')
            return cleaned.substringAfterLast('/').ifBlank { "Pasta autorizada" }
        }

        internal fun encodeDocId(folderId: String, documentId: String): String {
            val encoded = Base64.encodeToString(
                documentId.toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            return "$DOC_ID_PREFIX$folderId:$encoded"
        }

        internal fun decodeDocId(remoteId: String): Pair<String, String>? {
            if (!remoteId.startsWith(DOC_ID_PREFIX)) return null
            val body = remoteId.removePrefix(DOC_ID_PREFIX)
            val sep = body.indexOf(':')
            if (sep <= 0 || sep >= body.lastIndex) return null
            val folderId = body.substring(0, sep)
            val encodedDoc = body.substring(sep + 1)
            return runCatching {
                val decoded = String(
                    Base64.decode(encodedDoc, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
                    Charsets.UTF_8
                )
                folderId to decoded
            }.getOrNull()
        }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val sessionAuthorizedUris = java.util.concurrent.CopyOnWriteArraySet<String>()
    private val _folders = MutableStateFlow(loadValidFolders())
    val folders: StateFlow<List<AuthorizedFolder>> = _folders.asStateFlow()

    fun addFolder(treeUri: Uri): Result<AuthorizedFolder> = runCatching {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        if (isRootTreeDocId(treeDocId)) {
            error("Escolha uma subpasta (como DCIM, Download ou Pictures) — o Android não libera a pasta raiz inteira.")
        }
        val displayName = friendlyFolderName(treeDocId)
        val existing = loadValidFolders()
        val uriString = treeUri.toString()
        sessionAuthorizedUris.add(uriString.removeSuffix("/"))
        val match = existing.firstOrNull { it.treeUri.removeSuffix("/") == uriString.removeSuffix("/") }
        if (match != null) {
            _folders.value = existing
            return@runCatching match
        }

        val entry = AuthorizedFolder(
            id = "fld_${UUID.randomUUID().toString().replace("-", "").take(8)}",
            displayName = displayName,
            treeUri = uriString
        )
        val updated = existing + entry
        saveFolders(updated)
        _folders.value = updated
        entry
    }

    fun removeFolder(folderId: String) {
        val current = loadValidFolders()
        val removed = current.firstOrNull { it.id == folderId }
        if (removed != null) {
            sessionAuthorizedUris.remove(removed.treeUri.removeSuffix("/"))
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(removed.treeUri),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        val updated = current.filterNot { it.id == folderId }
        saveFolders(updated)
        _folders.value = updated
    }

    fun getValidFolders(): List<AuthorizedFolder> {
        val valid = loadValidFolders()
        if (valid != _folders.value) {
            _folders.value = valid
        }
        return valid
    }

    fun listRootFolderEntries(): List<RemoteBrowseEntry> {
        return getValidFolders().map { folder ->
            val rootDocId = runCatching {
                DocumentsContract.getTreeDocumentId(Uri.parse(folder.treeUri))
            }.getOrDefault("")
            RemoteBrowseEntry(
                id = folder.id,
                name = folder.displayName,
                isDirectory = true,
                mimeType = DocumentsContract.Document.MIME_TYPE_DIR,
                sizeBytes = 0L,
                category = FileCategory.DOCUMENT,
                folderId = folder.id,
                documentId = rootDocId
            )
        }
    }

    suspend fun listChildren(folderId: String, parentDocumentId: String?): List<RemoteBrowseEntry> =
        withContext(Dispatchers.IO) {
            val folder = getValidFolders().firstOrNull { it.id == folderId } ?: return@withContext emptyList()
            val treeUri = Uri.parse(folder.treeUri)
            val resolvedParentDocId = parentDocumentId?.takeIf { it.isNotBlank() }
                ?: runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                ?: return@withContext emptyList()

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, resolvedParentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )

            val entries = mutableListOf<RemoteBrowseEntry>()
            runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)

                    while (cursor.moveToNext()) {
                        val docId = if (idIdx >= 0 && !cursor.isNull(idIdx)) cursor.getString(idIdx) else continue
                        val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) cursor.getString(nameIdx) else docId
                        val mime = if (mimeIdx >= 0 && !cursor.isNull(mimeIdx)) {
                            cursor.getString(mimeIdx) ?: "application/octet-stream"
                        } else "application/octet-stream"
                        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                        val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                        val category = when {
                            isDir -> FileCategory.DOCUMENT
                            mime.startsWith("image/") -> FileCategory.PHOTO
                            mime.startsWith("video/") -> FileCategory.VIDEO
                            name.endsWith(".apk", ignoreCase = true) -> FileCategory.APK
                            else -> FileCategory.DOCUMENT
                        }

                        entries.add(
                            RemoteBrowseEntry(
                                id = if (isDir) "dir:$folderId:$docId" else encodeDocId(folderId, docId),
                                name = name,
                                isDirectory = isDir,
                                mimeType = mime,
                                sizeBytes = if (isDir) 0L else size,
                                category = category,
                                folderId = folderId,
                                documentId = docId
                            )
                        )
                    }
                }
            }

            entries.sortedWith(compareByDescending<RemoteBrowseEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
        }

    fun openDocumentByRemoteId(remoteId: String): AuthorizedDocumentStream? {
        val (folderId, docId) = decodeDocId(remoteId) ?: return null
        val folder = getValidFolders().firstOrNull { it.id == folderId } ?: return null
        val treeUri = Uri.parse(folder.treeUri)
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)

        var displayName = docId.substringAfterLast('/')
        var mimeType = "application/octet-stream"
        var sizeBytes = 0L
        runCatching {
            context.contentResolver.query(
                docUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE
                ),
                null,
                null,
                null
            )?.use { c ->
                if (c.moveToFirst()) {
                    if (!c.isNull(0)) displayName = c.getString(0)
                    if (!c.isNull(1)) mimeType = c.getString(1)
                    if (!c.isNull(2)) sizeBytes = c.getLong(2)
                }
            }
        }

        val stream = runCatching { context.contentResolver.openInputStream(docUri) }.getOrNull() ?: return null
        val category = when {
            mimeType.startsWith("image/") -> FileCategory.PHOTO
            mimeType.startsWith("video/") -> FileCategory.VIDEO
            displayName.endsWith(".apk", ignoreCase = true) -> FileCategory.APK
            else -> FileCategory.DOCUMENT
        }
        return AuthorizedDocumentStream(
            displayName = displayName,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            category = category,
            sha256 = "",
            stream = stream
        )
    }

    private fun loadValidFolders(): List<AuthorizedFolder> {
        val raw = prefs.getString(KEY_FOLDERS, null) ?: return emptyList()
        val persisted = runCatching {
            context.contentResolver.persistedUriPermissions
                .filter { it.isReadPermission }
                .map { it.uri.toString().removeSuffix("/") }
                .toSet()
        }.getOrDefault(emptySet())

        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val uri = obj.optString("treeUri", "")
                    if (uri.isBlank()) continue
                    val normalizedUri = uri.removeSuffix("/")
                    if (persisted.isNotEmpty() && normalizedUri !in persisted && normalizedUri !in sessionAuthorizedUris) {
                        continue
                    }
                    add(
                        AuthorizedFolder(
                            id = obj.getString("id"),
                            displayName = obj.optString("displayName", "Pasta"),
                            treeUri = uri
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveFolders(list: List<AuthorizedFolder>) {
        val arr = JSONArray()
        list.forEach { f ->
            arr.put(
                JSONObject().apply {
                    put("id", f.id)
                    put("displayName", f.displayName)
                    put("treeUri", f.treeUri)
                }
            )
        }
        prefs.edit().putString(KEY_FOLDERS, arr.toString()).apply()
    }
}

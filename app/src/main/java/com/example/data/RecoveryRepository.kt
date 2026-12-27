package com.example.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.example.data.local.RecoveryDao
import com.example.data.local.SavedPeerEntity
import com.example.data.local.TransferRecord
import com.example.model.FileCategory
import com.example.model.InstalledAppEntry
import com.example.model.LocalSharedFile
import com.example.model.TransportProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID

data class SaveResult(
    val savedUri: String,
    val bytesWritten: Long,
    val sha256Hex: String
)

class RecoveryRepository(
    private val context: Context,
    private val dao: RecoveryDao
) {
    val transferHistory: Flow<List<TransferRecord>> = dao.observeAllTransfers()
    val savedPeers: Flow<List<SavedPeerEntity>> = dao.observeSavedPeers()

    suspend fun logTransfer(record: TransferRecord) = withContext(Dispatchers.IO) {
        dao.insertTransfer(record)
    }

    suspend fun deleteTransfer(id: Long) = withContext(Dispatchers.IO) {
        dao.deleteTransfer(id)
    }

    suspend fun clearHistory() = withContext(Dispatchers.IO) {
        dao.clearAllTransfers()
    }

    suspend fun savePeer(
        addressKey: String,
        label: String,
        protocol: TransportProtocol,
        host: String,
        port: Int = 8473
    ) = withContext(Dispatchers.IO) {
        dao.upsertPeer(
            SavedPeerEntity(
                addressKey = addressKey,
                label = label,
                protocol = protocol.name,
                host = host,
                port = port,
                lastConnectedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deletePeer(addressKey: String) = withContext(Dispatchers.IO) {
        dao.deletePeer(addressKey)
    }

    suspend fun resolveLocalSharedFiles(uris: List<Uri>, forcedCategory: FileCategory? = null): List<LocalSharedFile> =
        withContext(Dispatchers.IO) {
            uris.mapNotNull { uri ->
                val cr = context.contentResolver
                var displayName = "arquivo_${System.currentTimeMillis()}"
                var size = 0L
                val mimeType = cr.getType(uri) ?: "application/octet-stream"

                runCatching {
                    cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                        ?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                                    displayName = cursor.getString(nameIdx)
                                }
                                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                                    size = cursor.getLong(sizeIdx)
                                }
                            }
                        }
                }

                val category = forcedCategory ?: when {
                    mimeType.startsWith("image/") -> FileCategory.PHOTO
                    mimeType.startsWith("video/") -> FileCategory.VIDEO
                    displayName.endsWith(".apk", ignoreCase = true) -> FileCategory.APK
                    else -> FileCategory.DOCUMENT
                }

                val digest = computeSha256(uri)

                LocalSharedFile(
                    id = UUID.randomUUID().toString().replace("-", "").take(12),
                    displayName = displayName,
                    mimeType = mimeType,
                    sizeBytes = size,
                    category = category,
                    uri = uri,
                    sha256 = digest
                )
            }
        }

    suspend fun getInstalledLauncherApps(): List<InstalledAppEntry> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, android.content.pm.PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                val label = info.loadLabel(pm)?.toString() ?: pkg
                val version = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getPackageInfo(pkg, android.content.pm.PackageManager.PackageInfoFlags.of(0)).versionName
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(pkg, 0).versionName
                    }
                }.getOrNull().orEmpty()
                InstalledAppEntry(appName = label, packageName = pkg, versionName = version)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.appName.lowercase() }
    }

    suspend fun buildAppsManifestFile(): LocalSharedFile = withContext(Dispatchers.IO) {
        val apps = getInstalledLauncherApps()
        val arr = JSONArray()
        apps.forEach { app ->
            arr.put(
                JSONObject().apply {
                    put("nome", app.appName)
                    put("pacote", app.packageName)
                    put("versao", app.versionName)
                    put("playStoreUrl", "https://play.google.com/store/apps/details?id=${app.packageName}")
                }
            )
        }
        val payload = JSONObject().apply {
            put("dispositivo", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("android", Build.VERSION.RELEASE)
            put("totalAplicativos", apps.size)
            put("aplicativos", arr)
        }.toString(2).toByteArray(Charsets.UTF_8)

        val sha = computeSha256(payload)
        val fileName = "lista_apps_${Build.MODEL.replace(" ", "_").take(16)}.json"
        LocalSharedFile(
            id = "apps_${UUID.randomUUID().toString().replace("-", "").take(8)}",
            displayName = fileName,
            mimeType = "application/json",
            sizeBytes = payload.size.toLong(),
            category = FileCategory.APP_LIST,
            rawBytes = payload,
            sha256 = sha
        )
    }

    fun openSharedFileStream(file: LocalSharedFile): InputStream? {
        return when {
            file.rawBytes != null -> file.rawBytes.inputStream()
            file.uri != null -> context.contentResolver.openInputStream(file.uri)
            else -> null
        }
    }

    suspend fun saveStreamToStorage(
        fileName: String,
        mimeType: String,
        category: FileCategory,
        inputStream: InputStream,
        expectedBytes: Long,
        onProgress: (Long) -> Unit
    ): SaveResult = withContext(Dispatchers.IO) {
        val safeName = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank {
            "resgate_${System.currentTimeMillis()}"
        }
        val md = MessageDigest.getInstance("SHA-256")
        val digestIn = DigestInputStream(inputStream, md)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val (collection, relativePath) = when (category) {
                FileCategory.PHOTO -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_PICTURES}/ResgateLink"
                FileCategory.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_MOVIES}/ResgateLink"
                FileCategory.DOCUMENT, FileCategory.APP_LIST, FileCategory.APK ->
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_DOWNLOADS}/ResgateLink"
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType.ifBlank { "application/octet-stream" })
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val resolver = context.contentResolver
            val targetUri = resolver.insert(collection, values)
                ?: error("Não foi possível criar destino no armazenamento local.")

            var totalWritten = 0L
            try {
                resolver.openOutputStream(targetUri)?.use { out ->
                    totalWritten = copyWithProgress(digestIn, out, expectedBytes, onProgress)
                } ?: error("Não foi possível abrir fluxo de escrita local.")

                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(targetUri, values, null, null)
            } catch (e: Exception) {
                resolver.delete(targetUri, null, null)
                throw e
            }

            val hashHex = md.digest().joinToString("") { "%02x".format(it) }
            SaveResult(targetUri.toString(), totalWritten, hashHex)
        } else {
            val subDir = when (category) {
                FileCategory.PHOTO -> Environment.DIRECTORY_PICTURES
                FileCategory.VIDEO -> Environment.DIRECTORY_MOVIES
                else -> Environment.DIRECTORY_DOWNLOADS
            }
            val dir = File(context.getExternalFilesDir(subDir), "ResgateLink").apply { mkdirs() }
            val outFile = File(dir, safeName)
            var totalWritten = 0L
            FileOutputStream(outFile).use { out ->
                totalWritten = copyWithProgress(digestIn, out, expectedBytes, onProgress)
            }
            val hashHex = md.digest().joinToString("") { "%02x".format(it) }
            SaveResult(Uri.fromFile(outFile).toString(), totalWritten, hashHex)
        }
    }

    private fun copyWithProgress(
        input: InputStream,
        output: OutputStream,
        expectedBytes: Long,
        onProgress: (Long) -> Unit
    ): Long {
        val buffer = ByteArray(32 * 1024)
        var total = 0L
        var lastReportTime = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
            total += read
            val now = System.currentTimeMillis()
            if (now - lastReportTime >= 100L || (expectedBytes > 0L && total >= expectedBytes)) {
                lastReportTime = now
                onProgress(total)
            }
        }
        output.flush()
        onProgress(total)
        return total
    }

    private fun computeSha256(uri: Uri): String {
        return runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val r = stream.read(buf)
                    if (r <= 0) break
                    md.update(buf, 0, r)
                }
            } ?: return ""
            md.digest().joinToString("") { "%02x".format(it) }
        }.getOrDefault("")
    }

    suspend fun readAppListFromUri(uriString: String): Result<com.example.model.RecoveredAppsReport> =
        withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(uriString)
                val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                    stream.readBytes().toString(Charsets.UTF_8)
                } ?: error("Não foi possível abrir o arquivo de lista de aplicativos.")
                com.example.model.AppsManifestParser.parse(raw).getOrThrow()
            }
        }

    private fun computeSha256(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

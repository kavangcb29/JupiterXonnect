package dev.jupiter.xonnect.backup

import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class DriveFileMeta(
    val id: String,
    val name: String,
    val modifiedTime: String = "",
    val sizeBytes: Long = 0L,
)

class DriveUnauthorizedException(message: String) : Exception(message)

class DriveHttpException(val statusCode: Int, val detail: String) : Exception("Drive HTTP $statusCode: $detail")

data class DriveHttpResponse(
    val code: Int,
    val body: String = "",
)

interface DriveHttpTransport {
    fun requestJson(
        method: String,
        url: String,
        accessToken: String,
        jsonBody: String? = null,
    ): DriveHttpResponse

    fun uploadMultipart(
        method: String,
        url: String,
        accessToken: String,
        metadataJson: String,
        mimeType: String,
        contentFile: File,
    ): DriveHttpResponse

    fun downloadToFile(
        url: String,
        accessToken: String,
        destFile: File,
    ): Int
}

object DefaultDriveHttpTransport : DriveHttpTransport {

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 180_000

    override fun requestJson(
        method: String,
        url: String,
        accessToken: String,
        jsonBody: String?,
    ): DriveHttpResponse {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            useCaches = false
            setRequestProperty("Authorization", "Bearer $accessToken")
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
        }
        return try {
            if (jsonBody != null) {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
            readResponse(conn)
        } finally {
            conn.disconnect()
        }
    }

    override fun uploadMultipart(
        method: String,
        url: String,
        accessToken: String,
        metadataJson: String,
        mimeType: String,
        contentFile: File,
    ): DriveHttpResponse {
        val boundary = "jx_drive_${System.currentTimeMillis()}"
        val totalBytes = computeMultipartContentLength(boundary, metadataJson, mimeType, contentFile.length())
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            doInput = true
            useCaches = false
            setFixedLengthStreamingMode(totalBytes)
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
        }
        return try {
            BufferedOutputStream(conn.outputStream).use { os ->
                writeMultipartBody(os, boundary, metadataJson, mimeType, contentFile)
            }
            readResponse(conn)
        } finally {
            conn.disconnect()
        }
    }

    override fun downloadToFile(url: String, accessToken: String, destFile: File): Int {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            useCaches = false
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        return try {
            val code = conn.responseCode
            if (code in 200..299) {
                conn.inputStream.use { input ->
                    FileOutputStream(destFile).use { output -> input.copyTo(output) }
                }
            }
            code
        } finally {
            conn.disconnect()
        }
    }

    private fun readResponse(conn: HttpURLConnection): DriveHttpResponse {
        val code = conn.responseCode
        val stream: InputStream? = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        return DriveHttpResponse(code = code, body = body)
    }

    private data class MultipartFraming(
        val part1Header: ByteArray,
        val metadataBytes: ByteArray,
        val part2Header: ByteArray,
        val footer: ByteArray,
    )

    private fun multipartFraming(boundary: String, metadataJson: String, mimeType: String): MultipartFraming =
        MultipartFraming(
            part1Header = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray(Charsets.UTF_8),
            metadataBytes = metadataJson.toByteArray(Charsets.UTF_8),
            part2Header = "\r\n--$boundary\r\nContent-Type: $mimeType\r\n\r\n".toByteArray(Charsets.UTF_8),
            footer = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8),
        )

    internal fun computeMultipartContentLength(
        boundary: String,
        metadataJson: String,
        mimeType: String,
        contentLengthBytes: Long,
    ): Long {
        val f = multipartFraming(boundary, metadataJson, mimeType)
        return f.part1Header.size.toLong() +
            f.metadataBytes.size.toLong() +
            f.part2Header.size.toLong() +
            contentLengthBytes +
            f.footer.size.toLong()
    }

    internal fun writeMultipartBody(
        os: OutputStream,
        boundary: String,
        metadataJson: String,
        mimeType: String,
        contentFile: File,
    ) {
        val f = multipartFraming(boundary, metadataJson, mimeType)
        os.write(f.part1Header)
        os.write(f.metadataBytes)
        os.write(f.part2Header)
        FileInputStream(contentFile).use { input ->
            val buf = ByteArray(8192)
            var read: Int
            while (input.read(buf).also { read = it } != -1) {
                os.write(buf, 0, read)
            }
        }
        os.write(f.footer)
        os.flush()
    }
}

/**
 * Pure REST API v3 client for Google Drive (`drive.file` scope).
 * Stores & updates backups cleanly inside a dedicated visible `JupiterXonnect Backups/` folder.
 */
class GoogleDriveRestClient(
    private val transport: DriveHttpTransport = DefaultDriveHttpTransport,
) {
    fun ensureBackupFolder(accessToken: String, cachedFolderId: String? = null): String {
        val candidate = cachedFolderId?.trim()?.takeIf { it.isNotBlank() }
        if (candidate != null) {
            val checkUrl = "$FILES_URL/${encode(candidate)}?fields=id,trashed"
            val check = transport.requestJson("GET", checkUrl, accessToken)
            checkAuthOrThrow(check)
            if (check.code in 200..299) {
                val obj = JSONObject(check.body)
                if (!obj.optBoolean("trashed", false)) return obj.optString("id", candidate)
            }
        }

        val query = "mimeType='$FOLDER_MIME' and name='$BACKUP_FOLDER_NAME' and trashed=false"
        val listUrl = "$FILES_URL?spaces=drive&q=${encode(query)}&fields=files(id,name)&pageSize=5"
        val listResp = transport.requestJson("GET", listUrl, accessToken)
        checkAuthOrThrow(listResp)
        if (listResp.code !in 200..299) {
            throw DriveHttpException(listResp.code, listResp.body)
        }
        val filesArr = JSONObject(listResp.body).optJSONArray("files")
        if (filesArr != null && filesArr.length() > 0) {
            return filesArr.getJSONObject(0).getString("id")
        }

        val createMeta = JSONObject().apply {
            put("name", BACKUP_FOLDER_NAME)
            put("mimeType", FOLDER_MIME)
        }
        val createResp = transport.requestJson("POST", "$FILES_URL?fields=id", accessToken, createMeta.toString())
        checkAuthOrThrow(createResp)
        if (createResp.code !in 200..299) {
            throw DriveHttpException(createResp.code, createResp.body)
        }
        return JSONObject(createResp.body).getString("id")
    }

    fun findFileInFolder(
        accessToken: String,
        folderId: String,
        fileName: String,
    ): DriveFileMeta? {
        val query = "name='${fileName.replace("'", "\\'")}' and '$folderId' in parents and trashed=false"
        val url = "$FILES_URL?spaces=drive&q=${encode(query)}&orderBy=modifiedTime%20desc&fields=files(id,name,modifiedTime,size)&pageSize=5"
        val resp = transport.requestJson("GET", url, accessToken)
        checkAuthOrThrow(resp)
        if (resp.code !in 200..299) {
            throw DriveHttpException(resp.code, resp.body)
        }
        val arr = JSONObject(resp.body).optJSONArray("files") ?: return null
        if (arr.length() == 0) return null
        val obj = arr.getJSONObject(0)
        return DriveFileMeta(
            id = obj.getString("id"),
            name = obj.optString("name", fileName),
            modifiedTime = obj.optString("modifiedTime", ""),
            sizeBytes = obj.optString("size", "0").toLongOrNull() ?: 0L,
        )
    }

    fun upsertFile(
        accessToken: String,
        folderId: String,
        existingFileId: String?,
        fileName: String,
        mimeType: String,
        contentFile: File,
    ): DriveFileMeta {
        val targetId = existingFileId?.takeIf { it.isNotBlank() }
            ?: findFileInFolder(accessToken, folderId, fileName)?.id

        if (targetId != null) {
            // NOTE: PATCH metadata in Drive API v3 MUST omit "parents" (otherwise Drive returns 400/403).
            val patchMeta = JSONObject().put("name", fileName).toString()
            val patchUrl = "$UPLOAD_URL/${encode(targetId)}?uploadType=multipart&fields=id,name,modifiedTime,size"
            val patchResp = transport.uploadMultipart("PATCH", patchUrl, accessToken, patchMeta, mimeType, contentFile)
            checkAuthOrThrow(patchResp)
            if (patchResp.code in 200..299) {
                return parseFileMeta(patchResp.body, fileName, contentFile.length())
            }
            if (patchResp.code != 404) {
                throw DriveHttpException(patchResp.code, patchResp.body)
            }
        }

        val createMeta = JSONObject().apply {
            put("name", fileName)
            put("parents", org.json.JSONArray().put(folderId))
        }.toString()
        val createResp = transport.uploadMultipart(
            method = "POST",
            url = "$UPLOAD_URL?uploadType=multipart&fields=id,name,modifiedTime,size",
            accessToken = accessToken,
            metadataJson = createMeta,
            mimeType = mimeType,
            contentFile = contentFile,
        )
        checkAuthOrThrow(createResp)
        if (createResp.code !in 200..299) {
            throw DriveHttpException(createResp.code, createResp.body)
        }
        return parseFileMeta(createResp.body, fileName, contentFile.length())
    }

    fun downloadLatestZip(
        accessToken: String,
        cachedFolderId: String?,
        cachedZipFileId: String?,
        destFile: File,
    ): DriveFileMeta? {
        val candidateZipId = cachedZipFileId?.takeIf { it.isNotBlank() }
        if (candidateZipId != null) {
            val code = transport.downloadToFile("$FILES_URL/${encode(candidateZipId)}?alt=media", accessToken, destFile)
            if (code == 401) throw DriveUnauthorizedException("Drive token expired (401)")
            if (code in 200..299 && destFile.exists() && destFile.length() > 0L) {
                return DriveFileMeta(candidateZipId, BACKUP_ZIP_NAME, sizeBytes = destFile.length())
            }
        }

        val folderId = ensureBackupFolder(accessToken, cachedFolderId)
        val found = findFileInFolder(accessToken, folderId, BACKUP_ZIP_NAME) ?: return null
        val code = transport.downloadToFile("$FILES_URL/${encode(found.id)}?alt=media", accessToken, destFile)
        if (code == 401) throw DriveUnauthorizedException("Drive token expired (401)")
        if (code !in 200..299) throw DriveHttpException(code, "Download failed")
        return found
    }

    private fun parseFileMeta(jsonText: String, fallbackName: String, fallbackSize: Long): DriveFileMeta {
        val obj = JSONObject(jsonText)
        return DriveFileMeta(
            id = obj.getString("id"),
            name = obj.optString("name", fallbackName),
            modifiedTime = obj.optString("modifiedTime", ""),
            sizeBytes = obj.optString("size", fallbackSize.toString()).toLongOrNull() ?: fallbackSize,
        )
    }

    private fun checkAuthOrThrow(resp: DriveHttpResponse) {
        if (resp.code == 401) {
            throw DriveUnauthorizedException("Google Drive authorization expired (401)")
        }
    }

    private fun encode(v: String): String = URLEncoder.encode(v, "UTF-8")

    companion object {
        const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
        const val BACKUP_FOLDER_NAME = "JupiterXonnect Backups"
        const val BACKUP_ZIP_NAME = "jupiter_xonnect_backup_latest.zip"
        const val TRIPS_CSV_NAME = "jupiter_trips_full_ecu.csv"
        const val FUEL_CSV_NAME = "fuelio_logs.csv"

        private const val FOLDER_MIME = "application/vnd.google-apps.folder"
        private const val FILES_URL = "https://www.googleapis.com/drive/v3/files"
        private const val UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"
    }
}

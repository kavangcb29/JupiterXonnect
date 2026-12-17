package dev.jupiter.xonnect.backup

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class GoogleDriveRestClientTest {

    private data class RecordedCall(
        val method: String,
        val url: String,
        val accessToken: String,
        val jsonBody: String? = null,
        val metadataJson: String? = null,
        val mimeType: String? = null,
    )

    private class FakeDriveTransport(
        private val jsonHandler: (RecordedCall) -> DriveHttpResponse = { DriveHttpResponse(200, "{}") },
        private val uploadHandler: (RecordedCall, File) -> DriveHttpResponse = { _, _ ->
            DriveHttpResponse(200, """{"id":"file-1","name":"test","size":"4"}""")
        },
        private val downloadHandler: (String, String, File) -> Int = { _, _, _ -> 404 },
    ) : DriveHttpTransport {
        val calls = mutableListOf<RecordedCall>()

        override fun requestJson(
            method: String,
            url: String,
            accessToken: String,
            jsonBody: String?,
        ): DriveHttpResponse {
            val call = RecordedCall(method, url, accessToken, jsonBody = jsonBody)
            calls += call
            return jsonHandler(call)
        }

        override fun uploadMultipart(
            method: String,
            url: String,
            accessToken: String,
            metadataJson: String,
            mimeType: String,
            contentFile: File,
        ): DriveHttpResponse {
            val call = RecordedCall(method, url, accessToken, metadataJson = metadataJson, mimeType = mimeType)
            calls += call
            return uploadHandler(call, contentFile)
        }

        override fun downloadToFile(url: String, accessToken: String, destFile: File): Int {
            calls += RecordedCall("DOWNLOAD", url, accessToken)
            return downloadHandler(url, accessToken, destFile)
        }
    }

    @Test
    fun `ensureBackupFolder reuses cached active folder without searching or creating`() {
        val transport = FakeDriveTransport(
            jsonHandler = { call ->
                assertTrue(call.method == "GET" && call.url.contains("folder-cached"))
                DriveHttpResponse(200, """{"id":"folder-cached","trashed":false}""")
            }
        )
        val client = GoogleDriveRestClient(transport)
        val folderId = client.ensureBackupFolder("tok-1", cachedFolderId = "folder-cached")
        assertEquals("folder-cached", folderId)
        assertEquals(1, transport.calls.size)
    }

    @Test
    fun `ensureBackupFolder searches then creates JupiterXonnect Backups folder when absent`() {
        val transport = FakeDriveTransport(
            jsonHandler = { call ->
                when (call.method) {
                    "GET" -> DriveHttpResponse(200, """{"files":[]}""")
                    "POST" -> {
                        val meta = JSONObject(call.jsonBody!!)
                        assertEquals(GoogleDriveRestClient.BACKUP_FOLDER_NAME, meta.getString("name"))
                        assertEquals("application/vnd.google-apps.folder", meta.getString("mimeType"))
                        DriveHttpResponse(200, """{"id":"folder-new-9"}""")
                    }
                    else -> error("Unexpected method ${call.method}")
                }
            }
        )
        val client = GoogleDriveRestClient(transport)
        val folderId = client.ensureBackupFolder("tok-2")
        assertEquals("folder-new-9", folderId)
        assertEquals(2, transport.calls.size)
    }

    @Test
    fun `upsertFile creates via POST with parents then updates via PATCH without parents`() {
        val tmp = File.createTempFile("drive_test_", ".zip")
        try {
            tmp.writeText("PK_ZIP_BYTES")
            val transport = FakeDriveTransport(
                jsonHandler = { _ -> DriveHttpResponse(200, """{"files":[]}""") },
                uploadHandler = { call, file ->
                    assertEquals(tmp.absolutePath, file.absolutePath)
                    if (call.method == "POST") {
                        val meta = JSONObject(call.metadataJson!!)
                        assertEquals(GoogleDriveRestClient.BACKUP_ZIP_NAME, meta.getString("name"))
                        assertEquals("folder-1", meta.getJSONArray("parents").getString(0))
                        DriveHttpResponse(200, """{"id":"zip-101","name":"${GoogleDriveRestClient.BACKUP_ZIP_NAME}","size":"12"}""")
                    } else {
                        assertEquals("PATCH", call.method)
                        val meta = JSONObject(call.metadataJson!!)
                        assertEquals(GoogleDriveRestClient.BACKUP_ZIP_NAME, meta.getString("name"))
                        assertFalse("PATCH metadata must omit parents", meta.has("parents"))
                        DriveHttpResponse(200, """{"id":"zip-101","name":"${GoogleDriveRestClient.BACKUP_ZIP_NAME}","size":"12"}""")
                    }
                }
            )
            val client = GoogleDriveRestClient(transport)

            val created = client.upsertFile(
                accessToken = "tok",
                folderId = "folder-1",
                existingFileId = null,
                fileName = GoogleDriveRestClient.BACKUP_ZIP_NAME,
                mimeType = "application/zip",
                contentFile = tmp,
            )
            assertEquals("zip-101", created.id)

            val updated = client.upsertFile(
                accessToken = "tok",
                folderId = "folder-1",
                existingFileId = "zip-101",
                fileName = GoogleDriveRestClient.BACKUP_ZIP_NAME,
                mimeType = "application/zip",
                contentFile = tmp,
            )
            assertEquals("zip-101", updated.id)
            assertEquals(listOf("GET", "POST", "PATCH"), transport.calls.map { it.method })
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `upsertFile recreates file when cached file id returns 404 on PATCH`() {
        val tmp = File.createTempFile("drive_404_", ".csv")
        try {
            tmp.writeText("col1,col2\n1,2\n")
            val transport = FakeDriveTransport(
                uploadHandler = { call, _ ->
                    if (call.method == "PATCH") {
                        DriveHttpResponse(404, """{"error":{"code":404}}""")
                    } else {
                        DriveHttpResponse(200, """{"id":"csv-recreated","name":"fuelio_logs.csv","size":"14"}""")
                    }
                }
            )
            val client = GoogleDriveRestClient(transport)
            val meta = client.upsertFile(
                accessToken = "tok",
                folderId = "folder-1",
                existingFileId = "stale-id",
                fileName = GoogleDriveRestClient.FUEL_CSV_NAME,
                mimeType = "text/csv",
                contentFile = tmp,
            )
            assertEquals("csv-recreated", meta.id)
            assertEquals(listOf("PATCH", "POST"), transport.calls.map { it.method })
        } finally {
            tmp.delete()
        }
    }

    @Test(expected = DriveUnauthorizedException::class)
    fun `upsertFile throws DriveUnauthorizedException on 401`() {
        val tmp = File.createTempFile("drive_401_", ".zip")
        try {
            tmp.writeText("bytes")
            val transport = FakeDriveTransport(
                uploadHandler = { _, _ -> DriveHttpResponse(401, "Invalid Credentials") }
            )
            val client = GoogleDriveRestClient(transport)
            client.upsertFile(
                accessToken = "expired-tok",
                folderId = "folder-1",
                existingFileId = "zip-1",
                fileName = GoogleDriveRestClient.BACKUP_ZIP_NAME,
                mimeType = "application/zip",
                contentFile = tmp,
            )
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `downloadLatestZip searches backup folder when cached id misses and writes content`() {
        val dest = File.createTempFile("drive_dl_", ".zip")
        try {
            val transport = FakeDriveTransport(
                jsonHandler = { call ->
                    when {
                        call.url.contains("spaces=drive") && call.url.contains("JupiterXonnect") ->
                            DriveHttpResponse(200, """{"files":[{"id":"folder-99","name":"JupiterXonnect Backups"}]}""")
                        call.url.contains("spaces=drive") ->
                            DriveHttpResponse(200, """{"files":[{"id":"zip-fresh","name":"${GoogleDriveRestClient.BACKUP_ZIP_NAME}","size":"11"}]}""")
                        else -> DriveHttpResponse(404, "{}")
                    }
                },
                downloadHandler = { url, _, out ->
                    if (url.contains("zip-stale")) {
                        404
                    } else {
                        out.writeText("RESTORED_ZIP")
                        200
                    }
                }
            )
            val client = GoogleDriveRestClient(transport)
            val meta = client.downloadLatestZip(
                accessToken = "tok",
                cachedFolderId = null,
                cachedZipFileId = "zip-stale",
                destFile = dest,
            )
            assertNotNull(meta)
            assertEquals("zip-fresh", meta!!.id)
            assertEquals("RESTORED_ZIP", dest.readText())
        } finally {
            dest.delete()
        }
    }

    @Test
    fun `downloadLatestZip returns null when folder has no backup archive`() {
        val dest = File.createTempFile("drive_empty_", ".zip")
        try {
            val transport = FakeDriveTransport(
                jsonHandler = { call ->
                    if (call.url.contains("folder-ok")) {
                        DriveHttpResponse(200, """{"id":"folder-ok","trashed":false}""")
                    } else {
                        DriveHttpResponse(200, """{"files":[]}""")
                    }
                }
            )
            val client = GoogleDriveRestClient(transport)
            val meta = client.downloadLatestZip(
                accessToken = "tok",
                cachedFolderId = "folder-ok",
                cachedZipFileId = null,
                destFile = dest,
            )
            assertNull(meta)
        } finally {
            dest.delete()
        }
    }

    @Test
    fun `formatAuthError surfaces actionable package and SHA-1 hint on developer error codes`() {
        val msg10 = GoogleDriveSyncScheduler.formatAuthError(10, "Developer error")
        assertTrue(msg10.contains("dev.jupiter.xonnect"))
        assertTrue(msg10.contains(GoogleDriveSyncScheduler.DEBUG_SHA1))

        val msg12500 = GoogleDriveSyncScheduler.formatAuthError(12500, "Sign in failed")
        assertTrue(msg12500.contains("dev.jupiter.xonnect"))
        assertTrue(msg12500.contains(GoogleDriveSyncScheduler.DEBUG_SHA1))

        val canceled = GoogleDriveSyncScheduler.formatAuthError(16, null)
        assertTrue(canceled.contains("canceled", ignoreCase = true))
    }

    @Test
    fun `computeMultipartContentLength matches writeMultipartBody byte-for-byte`() {
        val payload = File.createTempFile("multipart_len_", ".bin")
        try {
            payload.writeBytes("HELLO_DRIVE_PAYLOAD_12345".toByteArray(Charsets.UTF_8))
            val boundary = "jx_test_boundary"
            val meta = """{"name":"backup.zip"}"""
            val mime = "application/zip"
            val expectedLen = DefaultDriveHttpTransport.computeMultipartContentLength(
                boundary = boundary,
                metadataJson = meta,
                mimeType = mime,
                contentLengthBytes = payload.length(),
            )
            val baos = ByteArrayOutputStream()
            DefaultDriveHttpTransport.writeMultipartBody(baos, boundary, meta, mime, payload)
            assertEquals(expectedLen, baos.size().toLong())
            val rendered = baos.toString(Charsets.UTF_8.name())
            assertTrue(rendered.contains("--$boundary\r\nContent-Type: application/json"))
            assertTrue(rendered.contains("HELLO_DRIVE_PAYLOAD_12345"))
            assertTrue(rendered.endsWith("--$boundary--\r\n"))
        } finally {
            payload.delete()
        }
    }
}

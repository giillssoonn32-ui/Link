package com.example

import com.example.model.AppsManifestParser
import com.example.model.FileCategory
import com.example.model.RemoteFileItem
import com.example.model.RemoteManifest
import com.example.model.formatByteSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RecoveryCoreTests {

    @Test
    fun formatByteSize_formatsUnitsCorrectly() {
        assertEquals("0 B", formatByteSize(0))
        assertEquals("512 B", formatByteSize(512))
        assertEquals("1.0 KB", formatByteSize(1024))
        assertEquals("1.5 MB", formatByteSize((1.5 * 1024 * 1024).toLong()))
        assertEquals("2.0 GB", formatByteSize(2L * 1024 * 1024 * 1024))
    }

    @Test
    fun remoteManifest_roundTripsJsonWithPortugueseCharacters() {
        val original = RemoteManifest(
            deviceName = "Samsung Galaxy A54",
            deviceModel = "SM-A546E",
            androidVersion = "14",
            items = listOf(
                RemoteFileItem(
                    id = "abc123",
                    displayName = "Férias_Ceará_2026.jpg",
                    mimeType = "image/jpeg",
                    sizeBytes = 2_450_000L,
                    category = FileCategory.PHOTO,
                    sha256 = "deadbeef"
                ),
                RemoteFileItem(
                    id = "def456",
                    displayName = "vídeo_aniversário.mp4",
                    mimeType = "video/mp4",
                    sizeBytes = 48_000_000L,
                    category = FileCategory.VIDEO,
                    sha256 = "cafebabe"
                )
            )
        )

        val serialized = original.toJson().toString()
        val parsed = RemoteManifest.fromJson(serialized)

        assertEquals(original.deviceName, parsed.deviceName)
        assertEquals(original.androidVersion, parsed.androidVersion)
        assertEquals(2, parsed.items.size)
        assertEquals("Férias_Ceará_2026.jpg", parsed.items[0].displayName)
        assertEquals(FileCategory.VIDEO, parsed.items[1].category)
        assertEquals("cafebabe", parsed.items[1].sha256)
    }

    @Test
    fun appsManifestParser_parsesAndSortsRecoveredApps() {
        val raw = """
            {
              "dispositivo": "Motorola Moto G84",
              "android": "14",
              "aplicativos": [
                { "nome": "WhatsApp", "pacote": "com.whatsapp", "versao": "2.24.1" },
                { "nome": "Banco", "pacote": "br.com.banco", "versao": "5.0.0" }
              ]
            }
        """.trimIndent()

        val result = AppsManifestParser.parse(raw)
        assertTrue(result.isSuccess)
        val report = result.getOrThrow()
        assertEquals("Motorola Moto G84", report.sourceDevice)
        assertEquals(2, report.apps.size)
        assertEquals("Banco", report.apps[0].appName)
        assertEquals("WhatsApp", report.apps[1].appName)
        assertEquals("https://play.google.com/store/apps/details?id=com.whatsapp", report.apps[1].playStoreUrl)
    }

    @Test
    fun appsManifestParser_handlesMalformedJsonGracefully() {
        val result = AppsManifestParser.parse("not-valid-json{{{")
        assertTrue(result.isFailure)
    }

    @Test
    fun inviteCoordinator_acceptIssuesTokenAndRevokeInvalidatesIt() {
        val coordinator = com.example.network.InviteCoordinator().apply {
            requirePinAfterAccept = false
        }
        val pending = coordinator.createOrGetInvite(
            requestId = "req_accept_001",
            requesterName = "Galaxy S23",
            requesterAddress = "192.168.0.22",
            protocol = com.example.model.TransportProtocol.WIFI
        )
        assertEquals(com.example.model.InviteStatus.PENDING, pending.status)
        assertEquals(1, coordinator.pendingInvites.value.size)

        val accepted = coordinator.respondToInvite("req_accept_001", accept = true)!!
        assertEquals(com.example.model.InviteStatus.ACCEPTED, accepted.status)
        assertEquals(false, accepted.pinRequired)
        val token = accepted.sessionToken!!
        assertTrue(coordinator.isTokenValid(token))
        assertEquals(0, coordinator.pendingInvites.value.size)
        assertEquals(1, coordinator.authorizedSessions.value.size)

        coordinator.revokeSession(token)
        assertEquals(false, coordinator.isTokenValid(token))
        assertEquals(0, coordinator.authorizedSessions.value.size)
    }

    @Test
    fun inviteCoordinator_requirePinAfterAcceptDoesNotIssueToken() {
        val coordinator = com.example.network.InviteCoordinator()
        assertTrue(coordinator.requirePinAfterAccept)
        coordinator.createOrGetInvite(
            requestId = "req_pin_001",
            requesterName = "motorola edge 60 pro",
            requesterAddress = "90:B6:22:02:FA:EE",
            protocol = com.example.model.TransportProtocol.BLUETOOTH
        )

        val accepted = coordinator.respondToInvite("req_pin_001", accept = true)!!
        assertEquals(com.example.model.InviteStatus.ACCEPTED, accepted.status)
        assertTrue(accepted.pinRequired)
        assertEquals(null, accepted.sessionToken)
        assertEquals(0, coordinator.pendingInvites.value.size)
        assertEquals(0, coordinator.authorizedSessions.value.size)
    }

    @Test
    fun inviteCoordinator_declineAndCancelDoNotIssueToken() {
        val coordinator = com.example.network.InviteCoordinator()
        coordinator.createOrGetInvite(
            requestId = "req_decline_001",
            requesterName = "Moto G84",
            requesterAddress = "AA:BB:CC:DD:EE:FF",
            protocol = com.example.model.TransportProtocol.BLUETOOTH
        )
        val declined = coordinator.respondToInvite("req_decline_001", accept = false)!!
        assertEquals(com.example.model.InviteStatus.DECLINED, declined.status)
        assertEquals(null, declined.sessionToken)
        assertEquals(0, coordinator.authorizedSessions.value.size)

        coordinator.createOrGetInvite(
            requestId = "req_cancel_001",
            requesterName = "Pixel 8",
            requesterAddress = "192.168.0.30",
            protocol = com.example.model.TransportProtocol.WIFI
        )
        coordinator.cancelInvite("req_cancel_001")
        assertEquals(com.example.model.InviteStatus.CANCELLED, coordinator.getInvite("req_cancel_001")?.status)
        assertEquals(0, coordinator.pendingInvites.value.size)
    }

    @Test
    fun archiveEntryNamer_deduplicatesCollisionsAndSanitizes() {
        val used = mutableSetOf<String>()
        assertEquals("foto_ferias.jpg", com.example.network.ArchiveEntryNamer.uniqueName("foto/ferias.jpg", used))
        assertEquals("foto_ferias_2.jpg", com.example.network.ArchiveEntryNamer.uniqueName("foto/ferias.jpg", used))
        assertEquals("foto_ferias_3.jpg", com.example.network.ArchiveEntryNamer.uniqueName("foto/ferias.jpg", used))
        assertEquals("arquivo", com.example.network.ArchiveEntryNamer.uniqueName("", used))
        assertEquals("arquivo_2", com.example.network.ArchiveEntryNamer.uniqueName("", used))
    }

    @Test
    fun networkDiagnostics_extractsSubnetPrefixesAndParsesPingJson() {
        val prefixes = com.example.network.NetworkDiagnostics.extractSubnetPrefixes(
            listOf("192.168.1.42", "192.168.1.50", "10.0.0.7", "invalid")
        )
        assertEquals(listOf("192.168.1.", "10.0.0."), prefixes)

        val nexoPeer = com.example.network.NetworkDiagnostics.parsePingPeerJson(
            """{"app":"NexoLocal","deviceId":"nl-4821","deviceName":"Samsung SM-M526B","fileCount":3}""",
            "192.168.1.15",
            8473
        )
        assertEquals("Samsung SM-M526B", nexoPeer?.serviceName)
        assertEquals("NL-4821", nexoPeer?.deviceId)
        assertEquals("192.168.1.15", nexoPeer?.host)

        val legacyPeer = com.example.network.NetworkDiagnostics.parsePingPeerJson(
            """{"app":"ResgateLink","deviceName":"Motorola moto g34 5G"}""",
            "192.168.1.16",
            8473
        )
        assertEquals("Motorola moto g34 5G", legacyPeer?.serviceName)

        val unrelated = com.example.network.NetworkDiagnostics.parsePingPeerJson(
            """{"app":"OtherApp","deviceName":"Router"}""",
            "192.168.1.1",
            8473
        )
        assertEquals(null, unrelated)
    }

    @Test
    fun networkDiagnostics_normalizesDeviceIdAndValidatesIpv4() {
        assertEquals("NL-4821", com.example.network.NetworkDiagnostics.normalizeDeviceId("4821"))
        assertEquals("NL-4821", com.example.network.NetworkDiagnostics.normalizeDeviceId("nl 4821"))
        assertEquals("NL-4821", com.example.network.NetworkDiagnostics.normalizeDeviceId("NL-4821"))
        assertEquals("M52", com.example.network.NetworkDiagnostics.normalizeDeviceId("m52"))

        assertTrue(com.example.network.NetworkDiagnostics.isIpv4Address("192.168.1.15"))
        assertTrue(com.example.network.NetworkDiagnostics.isIpv4Address("192.168.1.15:8473"))
        assertEquals(false, com.example.network.NetworkDiagnostics.isIpv4Address("NL-4821"))
        assertEquals(false, com.example.network.NetworkDiagnostics.isIpv4Address("M52"))
    }

    @Test
    fun bluetoothTransferManager_mapsRawSocketErrorsToFriendlyPortuguese() {
        val msg = com.example.network.BluetoothTransferManager.friendlyBluetoothError(
            "read failed, socket might closed or timeout, read ret: -1",
            "M52"
        )
        assertTrue(msg.contains("M52"))
        assertTrue(msg.contains("Iniciar BT"))
        assertTrue(!msg.contains("read ret: -1"))
    }

    @Test
    fun remoteBrowseResult_roundTripsFoldersAndFilesJson() {
        val original = com.example.model.RemoteBrowseResult(
            deviceName = "Samsung SM-M526B",
            androidVersion = "13",
            folderId = "fld_1234",
            documentId = "primary:DCIM",
            currentTitle = "DCIM",
            entries = listOf(
                com.example.model.RemoteBrowseEntry(
                    id = "dir:fld_1234:primary:DCIM/Camera",
                    name = "Camera",
                    isDirectory = true,
                    mimeType = "vnd.android.document/directory",
                    sizeBytes = 0L,
                    category = FileCategory.DOCUMENT,
                    folderId = "fld_1234",
                    documentId = "primary:DCIM/Camera"
                ),
                com.example.model.RemoteBrowseEntry(
                    id = "doc:fld_1234:YWJj",
                    name = "Férias_M52.jpg",
                    isDirectory = false,
                    mimeType = "image/jpeg",
                    sizeBytes = 3_145_728L,
                    category = FileCategory.PHOTO,
                    folderId = "fld_1234",
                    documentId = "primary:DCIM/Férias_M52.jpg"
                )
            )
        )
        val parsed = com.example.model.RemoteBrowseResult.fromJson(original.toJson().toString())
        assertEquals("Samsung SM-M526B", parsed.deviceName)
        assertEquals("DCIM", parsed.currentTitle)
        assertEquals(2, parsed.entries.size)
        assertTrue(parsed.entries[0].isDirectory)
        assertEquals("Camera", parsed.entries[0].name)
        assertEquals("Férias_M52.jpg", parsed.entries[1].name)
        assertEquals(FileCategory.PHOTO, parsed.entries[1].category)
    }

    @Test
    fun authorizedFolderStore_encodesDocIdsAndExtractsFriendlyNames() {
        assertTrue(com.example.data.AuthorizedFolderStore.isRootTreeDocId("primary:"))
        assertTrue(com.example.data.AuthorizedFolderStore.isRootTreeDocId("primary:/"))
        assertEquals(false, com.example.data.AuthorizedFolderStore.isRootTreeDocId("primary:DCIM"))

        assertEquals("DCIM", com.example.data.AuthorizedFolderStore.friendlyFolderName("primary:DCIM"))
        assertEquals("com.whatsapp", com.example.data.AuthorizedFolderStore.friendlyFolderName("primary:Android/media/com.whatsapp"))

        val encoded = com.example.data.AuthorizedFolderStore.encodeDocId("fld_abc123", "primary:DCIM/Camera/IMG_2026.jpg")
        val decoded = com.example.data.AuthorizedFolderStore.decodeDocId(encoded)
        assertEquals("fld_abc123" to "primary:DCIM/Camera/IMG_2026.jpg", decoded)
        assertEquals(null, com.example.data.AuthorizedFolderStore.decodeDocId("regular_id"))
    }

    @Test
    fun appUpdateChecker_comparesVersionsAndParsesGitHubRelease() {
        assertTrue(com.example.network.AppUpdateChecker.compareVersions("v1.2.0", "1.0") > 0)
        assertTrue(com.example.network.AppUpdateChecker.compareVersions("v1.0.0", "1.0") == 0)
        assertTrue(com.example.network.AppUpdateChecker.compareVersions("0.9.5", "1.0") < 0)

        assertEquals(
            "https://api.github.com/repos/giillssoonn32-ui/Link/releases/latest",
            com.example.network.AppUpdateChecker.resolveApiUrl("https://github.com/giillssoonn32-ui/Link")
        )

        val newerJson = """
            {
              "tag_name": "v1.2",
              "html_url": "https://github.com/giillssoonn32-ui/Link/releases/tag/v1.2",
              "body": "Melhorias para Android 16"
            }
        """.trimIndent()
        val parsed = com.example.network.AppUpdateChecker.parseGitHubReleaseJson(newerJson, "1.0", 1234L)
        assertEquals(com.example.network.UpdateCheckStatus.UPDATE_AVAILABLE, parsed.status)
        assertEquals("v1.2", parsed.latestVersion)
        assertEquals("Melhorias para Android 16", parsed.releaseNotes)
    }

    @Test
    fun transferProtocolServer_sanitizesUploadFileNameAndClassifiesCategory() {
        assertEquals(
            "DCIM_foto_2026.jpg",
            com.example.network.TransferProtocolServer.sanitizeUploadFileName("DCIM/foto:2026.jpg")
        )
        assertEquals(
            "segredo.txt",
            com.example.network.TransferProtocolServer.sanitizeUploadFileName("..segredo.txt")
        )
        assertEquals(
            "arquivo_ok.pdf",
            com.example.network.TransferProtocolServer.sanitizeUploadFileName("arquivo\\ok.pdf")
        )
        assertTrue(
            com.example.network.TransferProtocolServer.sanitizeUploadFileName("   ").startsWith("arquivo_")
        )

        assertEquals(
            FileCategory.PHOTO,
            com.example.network.TransferProtocolServer.classifyUploadCategory("image/jpeg", "foto.jpg")
        )
        assertEquals(
            FileCategory.VIDEO,
            com.example.network.TransferProtocolServer.classifyUploadCategory("video/mp4", "video.mp4")
        )
        assertEquals(
            FileCategory.APK,
            com.example.network.TransferProtocolServer.classifyUploadCategory("application/octet-stream", "app.apk")
        )
        assertEquals(
            FileCategory.DOCUMENT,
            com.example.network.TransferProtocolServer.classifyUploadCategory("application/pdf", "nota.pdf")
        )
    }
}

package com.cuelens.app.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectorMonitorLoopbackTest {

    @Test
    fun `ping succeeds without pin while protected routes reject wrong pin`() {
        val server = DirectorMonitorServer(
            pairingPin = "4321",
            deviceName = "TestPhone",
            statusProvider = { DirectorCameraStatus(deviceName = "TestPhone", sharpnessScore = 88) },
            previewJpegProvider = { byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0xFF.toByte(), 0xD9.toByte()) },
            onCommandReceived = { DirectorCommandAck(true, "ok") }
        )
        try {
            assertTrue(DirectorMonitorClient.ping("127.0.0.1", server.port))
            val badStatus = DirectorMonitorClient.fetchStatus("127.0.0.1", server.port, "0000")
            assertTrue(badStatus.isFailure)
            assertTrue(badStatus.exceptionOrNull()?.message?.contains("403") == true)

            val badCmd = DirectorMonitorClient.sendCommand(
                "127.0.0.1",
                server.port,
                "9999",
                DirectorCommand(DirectorCommandType.TOGGLE_RECORD)
            )
            assertTrue(badCmd.isFailure)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `status and preview jpeg transfer cleanly with valid pin`() {
        val expectedJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x10, 0x20, 0xFF.toByte(), 0xD9.toByte())
        val server = DirectorMonitorServer(
            pairingPin = "2468",
            deviceName = "UnitCam",
            statusProvider = {
                DirectorCameraStatus(
                    deviceName = "UnitCam",
                    projectTitle = "周末探店",
                    isRecording = true,
                    recordingElapsedSec = 12,
                    sharpnessScore = 86,
                    exposureScore = 79,
                    stabilityScore = 91,
                    contextPhaseLabel = "上菜高光",
                    highlightCount = 2
                )
            },
            previewJpegProvider = { expectedJpeg },
            onCommandReceived = { DirectorCommandAck(true, "ack") }
        )
        try {
            val status = DirectorMonitorClient.fetchStatus("127.0.0.1", server.port, "2468").getOrThrow()
            assertEquals("UnitCam", status.deviceName)
            assertEquals("周末探店", status.projectTitle)
            assertTrue(status.isRecording)
            assertEquals(12, status.recordingElapsedSec)
            assertEquals("上菜高光", status.contextPhaseLabel)
            assertEquals(2, status.highlightCount)

            val jpeg = DirectorMonitorClient.fetchPreviewJpeg("127.0.0.1", server.port, "2468")
            assertNotNull(jpeg)
            assertArrayEquals(expectedJpeg, jpeg)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `all four remote commands reach host and return ack`() {
        val received = mutableListOf<DirectorCommand>()
        val server = DirectorMonitorServer(
            pairingPin = "1357",
            statusProvider = { DirectorCameraStatus() },
            previewJpegProvider = { null },
            onCommandReceived = { cmd ->
                synchronized(received) { received.add(cmd) }
                DirectorCommandAck(true, "handled:${cmd.type.name}")
            }
        )
        try {
            val types = listOf(
                DirectorCommandType.TOGGLE_RECORD to "",
                DirectorCommandType.MARK_HIGHLIGHT to "",
                DirectorCommandType.NEXT_SLOT to "",
                DirectorCommandType.WHISPER_CUE to "拉近拍咖啡拉花"
            )
            types.forEach { (type, payload) ->
                val ack = DirectorMonitorClient.sendCommand(
                    "127.0.0.1",
                    server.port,
                    "1357",
                    DirectorCommand(type = type, payload = payload)
                ).getOrThrow()
                assertTrue(ack.accepted)
                assertEquals("handled:${type.name}", ack.message)
            }
            assertEquals(4, received.size)
            assertEquals("拉近拍咖啡拉花", received.last().payload)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `protocol json roundtrip preserves fields`() {
        val cmd = DirectorCommand(DirectorCommandType.WHISPER_CUE, "稳住水平线", 12345L, "平板端")
        val decoded = DirectorCommand.fromJsonString(cmd.toJsonString())
        assertEquals(cmd.type, decoded.type)
        assertEquals(cmd.payload, decoded.payload)
        assertEquals(cmd.issuedAtMs, decoded.issuedAtMs)
        assertEquals(cmd.senderName, decoded.senderName)
    }

    @Test
    fun `generatePin returns four numeric digits`() {
        val pin = DirectorMonitorServer.generatePin()
        assertEquals(4, pin.length)
        assertTrue(pin.all { it.isDigit() })
    }

    @Test
    fun onlyLocalNumericAddressesAreAccepted() {
        for (host in listOf("127.0.0.1", "192.168.1.21", "10.1.0.2", "172.16.0.5", "169.254.1.2")) {
            assertEquals(host, LanHttp.address(host).hostAddress)
        }
        for (host in listOf("example.com", "192.168.1.300", "192.168.0.5/path", "203.0.113.1", "0.0.0.0")) {
            assertTrue(runCatching { LanHttp.address(host) }.isFailure)
        }
    }
}

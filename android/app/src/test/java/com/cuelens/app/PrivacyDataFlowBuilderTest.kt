package com.cuelens.app

import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.privacy.CloudDataFlowCatalog
import com.cuelens.app.privacy.CloudFlowStatus
import com.cuelens.app.privacy.PrivacyDataFlowBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyDataFlowBuilderTest {

    private fun telemetry(taskType: String, bytes: Long, projectId: Long = 1L) = TelemetryRecordEntity(
        projectId = projectId,
        taskType = taskType,
        engineLabel = "test",
        rawVideoBytes = 100L,
        cloudPayloadBytes = bytes,
        edgeLatencyMs = 5L,
        cloudLatencyMs = if (bytes > 0L) 300L else 0L,
        toolStepsCount = 1
    )

    @Test
    fun noKeyNoEvidenceReportsFullyOffline() {
        val summary = PrivacyDataFlowBuilder.build(hasApiKey = false, telemetry = listOf(telemetry("MEDIA3_EXPORT", 0L)))
        assertFalse(summary.hasApiKey)
        assertTrue(summary.evidence.isEmpty())
        assertTrue(summary.headline.contains("未配置云端 Key"))
        assertTrue(summary.headline.contains("没有云端上传记录") || summary.headline.contains("没有任何云端上传记录"))
        assertTrue(summary.apiKeyStorageNote.contains("未配置"))
    }

    @Test
    fun uploadEvidenceGroupsByTaskAndSumsBytesIgnoringZeroPayload() {
        val evidence = PrivacyDataFlowBuilder.uploadEvidence(
            listOf(
                telemetry(CloudDataFlowCatalog.TASK_LIVE_DIRECTOR, 40_000L),
                telemetry(CloudDataFlowCatalog.TASK_LIVE_DIRECTOR, 2_048L),
                telemetry(CloudDataFlowCatalog.TASK_LIVE_DIRECTOR, 0L),
                telemetry(CloudDataFlowCatalog.TASK_AI_VISION_AGENT, 300L),
                telemetry("MEDIA3_EXPORT", 0L)
            )
        )
        assertEquals(2, evidence.size)
        val live = evidence.first { it.taskType == CloudDataFlowCatalog.TASK_LIVE_DIRECTOR }
        assertEquals(2, live.callCount)
        assertEquals(42_048L, live.payloadBytes)
        assertEquals("实时看图导演", live.label)
        val agent = evidence.first { it.taskType == CloudDataFlowCatalog.TASK_AI_VISION_AGENT }
        assertEquals(1, agent.callCount)
        assertEquals(300L, agent.payloadBytes)
    }

    @Test
    fun keyWithEvidenceReportsUploadCountsAndBytes() {
        val summary = PrivacyDataFlowBuilder.build(
            hasApiKey = true,
            telemetry = listOf(telemetry(CloudDataFlowCatalog.TASK_AI_VISION_AGENT, 120_000L))
        )
        assertTrue(summary.hasApiKey)
        assertEquals(1, summary.evidence.size)
        assertTrue(summary.headline.contains("已配置云端 Key"))
        assertTrue(summary.headline.contains("1 次"))
        assertTrue(summary.headline.contains("117.2 KB"))
        assertTrue(summary.headline.contains("原片合成、脱敏与导出始终在本机完成"))
        // 默认如实说明 Keystore AES-256-GCM 加密存储
        assertTrue(summary.apiKeyStorageNote.contains("Android Keystore"))
        assertTrue(summary.apiKeyStorageNote.contains("AES-256-GCM"))
        assertTrue(summary.apiKeyStorageNote.contains("SharedPreferences"))
        // 降级明文分支同样如实披露
        val fallback = PrivacyDataFlowBuilder.build(
            hasApiKey = true,
            telemetry = emptyList(),
            apiKeyEncrypted = false
        )
        assertTrue(fallback.apiKeyStorageNote.contains("降级以明文"))
    }

    @Test
    fun keyWithoutEvidenceIsHonestAboutNoRecords() {
        val summary = PrivacyDataFlowBuilder.build(hasApiKey = true, telemetry = emptyList())
        assertTrue(summary.evidence.isEmpty())
        assertTrue(summary.headline.contains("没有上传记录"))
        assertTrue(summary.apiKeyStorageNote.contains("API Key 已配置"))
    }

    @Test
    fun evidenceWithoutKeyIsReportedAsHistoryNotHidden() {
        val summary = PrivacyDataFlowBuilder.build(
            hasApiKey = false,
            telemetry = listOf(telemetry(CloudDataFlowCatalog.TASK_LIVE_DIRECTOR, 10L))
        )
        assertTrue(summary.headline.contains("历史记录"))
        assertEquals(1, summary.evidence.size)
    }

    @Test
    fun formatBytesUsesSensibleUnits() {
        assertEquals("512 B", PrivacyDataFlowBuilder.formatBytes(512L))
        assertEquals("1.5 KB", PrivacyDataFlowBuilder.formatBytes(1_536L))
        assertEquals("2.0 MB", PrivacyDataFlowBuilder.formatBytes(2L * 1024L * 1024L))
    }

    @Test
    fun catalogCoversEveryLeavingDevicePathAndLocalOnlyGuarantees() {
        val items = CloudDataFlowCatalog.items
        // 每条都有完整的「内容 / 时机 / 去向 / 离线替代」
        items.forEach { item ->
            assertTrue(item.operation.isNotBlank())
            assertTrue(item.trigger.isNotBlank())
            assertTrue(item.destination.isNotBlank())
            assertTrue(item.localFallback.isNotBlank())
        }
        // 原片 / 脱敏 / 反馈恒不离端
        val never = items.filter { it.status == CloudFlowStatus.NEVER }
        assertTrue(never.any { it.operation.contains("原片") && it.operation.contains("脱敏") })
        assertTrue(never.any { it.operation.contains("体验反馈") && it.operation.contains("审计") })
        // 需 Key 的路径都给出无 Key 回退
        items.filter { it.status == CloudFlowStatus.ON_USER_ACTION_WITH_KEY }.forEach { item ->
            assertTrue("缺少无 Key 回退说明: ${item.operation}", item.localFallback.contains("无 Key"))
        }
        // API Key 本身从不作为上传内容出现；仅下载路径不含上传
        assertTrue(items.none { it.payload.contains("API Key") })
        assertTrue(items.any { it.status == CloudFlowStatus.DOWNLOAD_ONLY })
        assertFalse(PrivacyDataFlowBuilder.API_KEY_EVER_EXPORTED)
        // 局域网接力不经互联网
        val lan = items.first { it.status == CloudFlowStatus.LAN_ONLY }
        assertTrue(lan.destination.contains("局域网"))
        assertTrue(lan.destination.contains("不经互联网"))
    }

    @Test
    fun monitorAndReferenceFramesHaveDistinctDisclosureAndTriggers() {
        val catalog = CloudDataFlowCatalog.items
        val monitor = catalog.single { it.operation == "无线导演监看" }
        assertEquals(CloudFlowStatus.LAN_ONLY, monitor.status)
        assertTrue(monitor.destination.contains("明文"))
        assertTrue(monitor.trigger.contains("PIN"))
        val style = catalog.single { it.operation == "参考片风格标签" }
        assertEquals(CloudFlowStatus.ON_USER_ACTION_WITH_KEY, style.status)
        assertTrue(style.payload.contains("3 张"))
        assertFalse(style.recordedByTelemetry)
    }
}

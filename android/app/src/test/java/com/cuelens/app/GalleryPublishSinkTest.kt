package com.cuelens.app

import com.cuelens.app.cloud.GalleryMediaPublisher
import com.cuelens.app.cloud.GalleryMediaPublisher.VideoGallerySink
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S01 相册写入失败（拒绝创建 / 拒绝打开输出流 / 写入异常 / 字节数不一致 / 转正失败）回归。
 * 通过 [VideoGallerySink] 假实现验证：失败时返回具体原因，且只删除本次创建的 pending 句柄，停止转正；
 * 成功时保留本次条目，不误删其它相册内容。
 */
class GalleryPublishSinkTest {

    private class FakeSink(
        var insertResult: String? = "content://media/video/100",
        var openOutput: ((String) -> OutputStream?)? = null,
        var markResult: Boolean = true,
        var insertThrows: Throwable? = null
    ) : VideoGallerySink {
        val inserted = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        val marked = mutableListOf<String>()
        var openCalls = 0
        var closedCount = 0
        var lastOutputBytes: ByteArray? = null

        override fun insertPending(displayName: String): String? {
            inserted += displayName
            insertThrows?.let { throw it }
            return insertResult
        }

        override fun openOutput(handle: String): OutputStream? {
            openCalls += 1
            val custom = openOutput
            if (custom != null) return custom.invoke(handle)
            return object : ByteArrayOutputStream() {
                override fun close() {
                    super.close()
                    closedCount += 1
                    lastOutputBytes = toByteArray()
                }
            }
        }

        override fun markPublished(handle: String): Boolean {
            marked += handle
            return markResult
        }

        override fun deletePending(handle: String) {
            deleted += handle
        }
    }

    private fun sourceFile(bytes: ByteArray): File {
        val dir = kotlin.io.path.createTempDirectory("s01-gallery-src").toFile()
        val f = File(dir, "source.mp4")
        f.writeBytes(bytes)
        return f
    }

    @Test
    fun `success copies whole file publishes once and keeps the created entry`() {
        val bytes = ByteArray(150_000) { (it % 251).toByte() }
        val src = sourceFile(bytes)
        val sink = FakeSink()
        val result = GalleryMediaPublisher.publishVideoWithSink(src, "标题_1.mp4", sink)

        assertTrue(result.success)
        assertEquals("content://media/video/100", result.uri)
        assertNull(result.error)
        assertEquals(listOf("标题_1.mp4"), sink.inserted)
        assertEquals(1, sink.openCalls)
        assertEquals(1, sink.closedCount)
        assertEquals(listOf("content://media/video/100"), sink.marked)
        assertTrue("成功后不得删除本次条目", sink.deleted.isEmpty())
        assertArrayEquals("写入相册字节必须与本地成片完全一致", bytes, sink.lastOutputBytes)
    }

    @Test
    fun `insert returning null is reported and nothing is deleted`() {
        val src = sourceFile(byteArrayOf(1, 2, 3))
        val sink = FakeSink(insertResult = null)
        val result = GalleryMediaPublisher.publishVideoWithSink(src, "x.mp4", sink)
        assertFalse(result.success)
        assertNull(result.uri)
        assertTrue(result.error!!.contains("系统相册拒绝创建条目"))
        assertTrue(sink.deleted.isEmpty())
        assertTrue(sink.marked.isEmpty())
    }

    @Test
    fun `insert throwing is reported as gallery failure`() {
        val src = sourceFile(byteArrayOf(1, 2, 3))
        val sink = FakeSink(insertThrows = SecurityException("写相册被拒绝"))
        val result = GalleryMediaPublisher.publishVideoWithSink(src, "x.mp4", sink)
        assertFalse(result.success)
        assertTrue(result.error!!.contains("写入系统相册失败"))
        assertTrue(result.error!!.contains("写相册被拒绝"))
        assertTrue(sink.deleted.isEmpty())
    }

    @Test
    fun `open output returning null deletes only the created pending entry`() {
        val src = sourceFile(byteArrayOf(1, 2, 3))
        val sink = FakeSink(openOutput = { null })
        val result = GalleryMediaPublisher.publishVideoWithSink(src, "x.mp4", sink)
        assertFalse(result.success)
        assertTrue(result.error!!.contains("系统相册拒绝打开输出流"))
        assertEquals(listOf("content://media/video/100"), sink.deleted)
        assertTrue("输出流未打开时不得转正", sink.marked.isEmpty())
    }

    @Test
    fun `copy exception deletes once and never publishes`() {
        val src = sourceFile(ByteArray(200_000) { 7 })
        var closed = false
        val sink = FakeSink(openOutput = {
            object : OutputStream() {
                var written = 0
                override fun write(b: Int) {
                    if (written >= 64 * 1024) throw IOException("存储写入中断")
                    written += 1
                }
                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (written + len > 64 * 1024) {
                        written += 32 * 1024
                        throw IOException("存储写入中断")
                    }
                    written += len
                }
                override fun close() { closed = true }
            }
        })
        val result = GalleryMediaPublisher.publishVideoWithSink(src, "x.mp4", sink)
        assertFalse(result.success)
        assertTrue(result.error!!.contains("写入系统相册失败"))
        assertTrue(result.error!!.contains("存储写入中断"))
        assertEquals(listOf("content://media/video/100"), sink.deleted)
        assertTrue(sink.marked.isEmpty())
        assertTrue("失败时输出流仍应关闭后再清理", closed)
    }

    @Test
    fun `mark published failure deletes pending entry`() {
        val src = sourceFile(byteArrayOf(1, 2, 3))
        val sink = FakeSink(markResult = false)
        val result = GalleryMediaPublisher.publishVideoWithSink(src, "x.mp4", sink)
        assertFalse(result.success)
        assertTrue(result.error!!.contains("相册条目转正失败"))
        assertEquals(listOf("content://media/video/100"), sink.deleted)
        assertEquals(listOf("content://media/video/100"), sink.marked)
    }

    @Test
    fun `missing or empty local output is rejected before touching gallery`() {
        val missingSink = FakeSink()
        val missing = GalleryMediaPublisher.publishVideoWithSink(File("no-such-s01-file.mp4"), "x.mp4", missingSink)
        assertFalse(missing.success)
        assertTrue(missing.error!!.contains("本地成片不存在"))
        assertTrue(missingSink.inserted.isEmpty())

        val empty = sourceFile(ByteArray(0))
        val emptySink = FakeSink()
        val emptyResult = GalleryMediaPublisher.publishVideoWithSink(empty, "x.mp4", emptySink)
        assertFalse(emptyResult.success)
        assertTrue(emptyResult.error!!.contains("本地成片为空"))
        assertTrue(emptySink.inserted.isEmpty())
    }

    @Test
    fun `legacy sink rejection reason is surfaced and partial file cleanup is delegated only on failure`() {
        val src = sourceFile(byteArrayOf(9, 8, 7))
        val sink = FakeSink(openOutput = { throw IOException("无法打开相册文件") })
        val result = GalleryMediaPublisher.publishVideoWithSink(src, "x.mp4", sink)
        assertFalse(result.success)
        assertTrue(result.error!!.contains("无法打开相册文件"))
        // 创建后打开失败：仍只清理本次句柄一次
        assertEquals(listOf("content://media/video/100"), sink.deleted)
        assertTrue(sink.marked.isEmpty())
    }
}

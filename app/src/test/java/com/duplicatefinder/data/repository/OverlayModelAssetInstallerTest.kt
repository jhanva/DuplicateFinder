package com.duplicatefinder.data.repository

import android.content.Context
import android.content.res.AssetManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files

class OverlayModelAssetInstallerTest {

    private val bundleDir = Files.createTempDirectory("overlay-install-test").toFile()
    private val manifest =
        """{"bundleVersion":"v1","textDetectorPath":"det.onnx"}""".toByteArray()
    private val model = ByteArray(40_000) { (it % 251).toByte() }
    private var modelStream: () -> InputStream = { model.inputStream() }

    @After
    fun tearDown() {
        bundleDir.deleteRecursively()
    }

    @Test
    fun `interrupted copy leaves no usable bundle and is completed on retry`() {
        modelStream = { failingStream() }
        val installer = installer()

        val failure = runCatching { runBlocking { installer.installIfNeeded() } }

        assertTrue(failure.exceptionOrNull() is IOException)
        assertFalse(File(bundleDir, "bundle.json").exists())
        assertFalse(File(bundleDir, "det.onnx").exists())

        modelStream = { model.inputStream() }
        runBlocking { installer.installIfNeeded() }

        assertArrayEquals(model, File(bundleDir, "det.onnx").readBytes())
        assertArrayEquals(manifest, File(bundleDir, "bundle.json").readBytes())
    }

    @Test
    fun `truncated model with a current manifest is reinstalled`() {
        File(bundleDir, "bundle.json").writeBytes(manifest)
        File(bundleDir, "det.onnx").writeBytes(model.copyOf(100))

        runBlocking { installer().installIfNeeded() }

        assertArrayEquals(model, File(bundleDir, "det.onnx").readBytes())
    }

    @Test
    fun `comparison reads blocks and tolerates short reads`() {
        val large = ByteArray(150_000) { (it % 251).toByte() }
        var singleByteReads = 0
        modelStream = {
            object : FilterInputStream(large.inputStream()) {
                override fun read(): Int = super.read().also { singleByteReads++ }
                override fun read(b: ByteArray, off: Int, len: Int): Int =
                    super.read(b, off, minOf(len, 1_000))
            }
        }
        File(bundleDir, "bundle.json").writeBytes(manifest)
        val installed = File(bundleDir, "det.onnx").apply { writeBytes(large) }
        installed.setLastModified(1_000L)

        runBlocking { installer().installIfNeeded() }

        assertEquals(1_000L, installed.lastModified())
        assertEquals(0, singleByteReads)
    }

    @Test
    fun `difference in the last block is reinstalled`() {
        File(bundleDir, "bundle.json").writeBytes(manifest)
        File(bundleDir, "det.onnx").writeBytes(model.copyOf().also { it[it.lastIndex]++ })

        runBlocking { installer().installIfNeeded() }

        assertArrayEquals(model, File(bundleDir, "det.onnx").readBytes())
    }

    private fun installer(): OverlayModelAssetInstallerImpl {
        val assets = Mockito.mock(AssetManager::class.java)
        Mockito.`when`(assets.open("overlay_models/bundle.json"))
            .thenAnswer { manifest.inputStream() }
        Mockito.`when`(assets.open("overlay_models/det.onnx"))
            .thenAnswer { modelStream() }
        val context = Mockito.mock(Context::class.java)
        Mockito.`when`(context.assets).thenReturn(assets)
        return OverlayModelAssetInstallerImpl(context, bundleDir)
    }

    private fun failingStream() = object : InputStream() {
        private var remaining = 10_000
        override fun read(): Int {
            if (remaining-- <= 0) throw IOException("interrupted")
            return 1
        }
    }
}

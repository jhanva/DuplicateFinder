package com.duplicatefinder.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Installs the overlay detection model that ships inside the APK
 * (`assets/overlay_models/`) into the app's private storage
 * ([bundleDir]) where the ONNX runtime loads it from.
 *
 * This keeps the app fully offline for the end user: the model travels in
 * the APK and is copied locally on first use — nothing is ever downloaded
 * and the user never places files by hand. If a future APK ships a new model
 * version, the bundled copy is reinstalled automatically.
 */
interface OverlayModelAssetInstaller {
    suspend fun installIfNeeded()
}

@Singleton
class OverlayModelAssetInstallerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    @Named("overlayModelBundleDir") private val bundleDir: File
) : OverlayModelAssetInstaller {

    private val mutex = Mutex()

    @Volatile
    private var verifiedVersion: String? = null

    override suspend fun installIfNeeded() = withContext(Dispatchers.IO) {
        mutex.withLock { install() }
    }

    private fun install() {
        val assetManifest = try {
            openAsset(MANIFEST_FILE_NAME).bufferedReader().use { it.readText() }
        } catch (_: FileNotFoundException) {
            return // no model bundled in this build
        }

        val assetVersion = runCatching { JSONObject(assetManifest).optString("bundleVersion") }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return

        if (assetVersion == verifiedVersion) return

        // The manifest goes last: its presence marks a finished installation.
        val files = modelFileNames(assetManifest) + MANIFEST_FILE_NAME
        if (!files.all(::matchesAsset)) {
            bundleDir.mkdirs()
            File(bundleDir, MANIFEST_FILE_NAME).delete()
            files.forEach(::copyAsset)
        }
        verifiedVersion = assetVersion
    }

    private fun openAsset(name: String): InputStream = context.assets.open("$ASSET_DIR/$name")

    /** Compares contents in fixed-size chunks to catch truncated copies. */
    private fun matchesAsset(name: String): Boolean {
        val installed = File(bundleDir, name)
        if (!installed.isFile) return false
        return openAsset(name).use { expected ->
            installed.inputStream().use { actual -> sameContent(expected, actual) }
        }
    }

    private fun sameContent(expected: InputStream, actual: InputStream): Boolean {
        val expectedBlock = ByteArray(COMPARE_BLOCK_SIZE)
        val actualBlock = ByteArray(COMPARE_BLOCK_SIZE)
        do {
            val length = expected.fill(expectedBlock)
            // Bytes past `length` are left from the previous block, already equal.
            if (actual.fill(actualBlock) != length || !expectedBlock.contentEquals(actualBlock)) {
                return false
            }
        } while (length == COMPARE_BLOCK_SIZE)
        return true
    }

    /** A single read may return fewer bytes than requested before the end. */
    private fun InputStream.fill(block: ByteArray): Int {
        var length = 0
        while (length < block.size) {
            val read = read(block, length, block.size - length)
            if (read < 0) break
            length += read
        }
        return length
    }

    private fun copyAsset(name: String) {
        val partial = File(bundleDir, "$name.part")
        try {
            openAsset(name).use { input ->
                partial.outputStream().use { output -> input.copyTo(output) }
            }
            val target = File(bundleDir, name)
            target.delete()
            if (!partial.renameTo(target)) {
                throw IOException("Unable to install overlay model file $name.")
            }
        } finally {
            partial.delete()
        }
    }

    private fun modelFileNames(manifest: String): List<String> {
        val json = JSONObject(manifest)
        return listOf(
            "textDetectorPath",
            "maskRefinerEncoderPath",
            "maskRefinerDecoderPath"
        ).mapNotNull { key ->
            json.optString(key).takeIf { it.isNotBlank() }?.substringAfterLast('/')
        }.distinct()
    }

    companion object {
        private const val ASSET_DIR = "overlay_models"
        private const val MANIFEST_FILE_NAME = "bundle.json"
        private const val COMPARE_BLOCK_SIZE = 64 * 1024
    }
}

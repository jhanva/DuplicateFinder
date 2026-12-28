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
        return openAsset(name).buffered().use { expected ->
            installed.inputStream().buffered().use { actual ->
                var expectedByte: Int
                var actualByte: Int
                do {
                    expectedByte = expected.read()
                    actualByte = actual.read()
                } while (expectedByte == actualByte && expectedByte != -1)
                expectedByte == actualByte
            }
        }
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
    }
}

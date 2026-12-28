package com.duplicatefinder.data.repository

import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import com.duplicatefinder.data.local.datastore.SettingsDataStore
import com.duplicatefinder.data.local.db.dao.TrashDao
import com.duplicatefinder.data.local.db.entities.TrashEntity
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.TrashItem
import com.duplicatefinder.domain.model.UserConfirmationRequiredException
import com.duplicatefinder.domain.repository.TrashRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TrashRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val trashDao: TrashDao,
    private val settingsDataStore: SettingsDataStore
) : TrashRepository {

    private val trashDir: File by lazy {
        File(context.filesDir, TRASH_FOLDER).also { it.mkdirs() }
    }

    /** Replaced by JVM tests, which have no StatFs implementation. */
    internal var freeBytesOf: (File) -> Long = { StatFs(it.path).availableBytes }

    // Serializes every operation that creates or destroys trash copies, so that
    // emptying never removes the copy of an image whose source is still being moved.
    private val trashMutex = Mutex()

    override fun getTrashItems(): Flow<List<TrashItem>> {
        return trashDao.getAll().map { entities ->
            entities.map { it.toDomainModel() }
        }
    }

    override suspend fun getTrashItemById(id: Long): TrashItem? {
        return trashDao.getById(id)?.toDomainModel()
    }

    override suspend fun moveToTrash(images: List<ImageItem>): Result<Int> =
        withContext(Dispatchers.IO) {
            try {
                if (images.isEmpty()) return@withContext Result.success(0)

                // Trash keeps a copy in internal storage until restore/expiry.
                // A large batch (e.g. "select all" over an 80k library) can be
                // many GB, so fail fast instead of filling the device mid-copy.
                val requiredBytes = images.sumOf { it.size } + FREE_SPACE_MARGIN_BYTES
                if (availableTrashBytes() < requiredBytes) {
                    return@withContext Result.failure(
                        IOException(
                            "Not enough free storage to move ${images.size} image(s) to trash. " +
                                "Free up space or move fewer images at once."
                        )
                    )
                }

                val autoDeleteDays = settingsDataStore.autoDeleteDays.first()
                val now = System.currentTimeMillis()
                val expiresAt = now + (autoDeleteDays * 24 * 60 * 60 * 1000L)

                var movedCount = 0
                var failedCount = 0
                var lastError: Exception? = null

                for ((index, image) in images.withIndex()) {
                    ensureActive()
                    try {
                        // A started image is finished even if the caller is cancelled.
                        trashMutex.withLock {
                            withContext(NonCancellable) { moveImage(image, now, expiresAt) }
                        }
                        movedCount++
                    } catch (securityException: SecurityException) {
                        failedCount++
                        lastError = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            val pendingUris = images
                                .drop(index)
                                .map { it.uri }
                                .distinct()
                            val intentSender = MediaStore.createWriteRequest(
                                context.contentResolver,
                                pendingUris
                            ).intentSender
                            UserConfirmationRequiredException(
                                intentSender = intentSender,
                                message = "Moving to trash requires user confirmation."
                            )
                        } else if (
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            securityException is RecoverableSecurityException
                        ) {
                            UserConfirmationRequiredException(
                                intentSender = securityException.userAction.actionIntent.intentSender,
                                message = "Moving to trash requires user confirmation."
                            )
                        } else {
                            securityException
                        }
                        if (lastError is UserConfirmationRequiredException) {
                            return@withContext Result.failure(lastError)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failedCount++
                        lastError = e
                    }
                }

                if (movedCount == 0 && failedCount > 0) {
                    Result.failure(
                        lastError ?: IOException("Failed to move ${images.size} image(s) to trash.")
                    )
                } else {
                    Result.success(movedCount)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    override suspend fun restoreFromTrash(items: List<TrashItem>): Result<Int> =
        forEachTrashItem({ items }) { item ->
            val trashFile = File(item.trashPath)
            // An empty or truncated copy may be all that is left: keep it and its entry.
            val length = trashFile.length()
            if (!trashFile.isFile || length == 0L || length < item.size) {
                return@forEachTrashItem false
            }

            val restored = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                restoreWithMediaStore(item, trashFile)
            } else {
                restoreWithLegacyPath(item, trashFile)
            }
            if (restored) {
                // The image is already back; a failed cleanup only leaves a stale entry.
                runCatching { removeFromTrash(item.id, trashFile) }
            }
            restored
        }

    override suspend fun deletePermanently(items: List<TrashItem>): Result<Int> =
        forEachTrashItem({ items }) { removeFromTrash(it.id, File(it.trashPath)) }

    override suspend fun emptyTrash(): Result<Int> =
        forEachTrashItem({ trashDao.getAll().first() }) {
            removeFromTrash(it.id, File(it.trashPath))
        }

    override suspend fun deleteExpiredItems(): Result<Int> =
        forEachTrashItem({ trashDao.getExpired(System.currentTimeMillis()) }) {
            removeFromTrash(it.id, File(it.trashPath))
        }

    override suspend fun getTrashSize(): Long {
        return trashDao.totalSize() ?: 0L
    }

    override suspend fun getTrashItemCount(): Int {
        return trashDao.count()
    }

    /**
     * The lower of what the system would allocate and what is free right now:
     * allocatable bytes can include caches that a plain write does not evict.
     */
    private fun availableTrashBytes(): Long {
        val freeBytes = freeBytesOf(trashDir)
        val allocatableBytes = try {
            context.getSystemService(StorageManager::class.java)
                ?.let { it.getAllocatableBytes(it.getUuidForPath(trashDir)) }
        } catch (e: IOException) {
            null
        }
        return minOf(freeBytes, allocatableBytes ?: freeBytes)
    }

    /**
     * The entry is recorded before the source is deleted: at any point of failure
     * the image survives either at its source or as a restorable trash entry.
     */
    private suspend fun moveImage(image: ImageItem, deletedAt: Long, expiresAt: Long) {
        // Unique name: a retry must never overwrite or remove an earlier copy.
        val extension = image.name.substringAfterLast('.', "")
        val trashFile = File(trashDir, "${image.id}_${UUID.randomUUID()}.$extension")
        var entryId: Long? = null
        try {
            val input = context.contentResolver.openInputStream(image.uri)
                ?: throw IOException("Failed to open source image: ${image.name}")
            val copied = input.use { source ->
                FileOutputStream(trashFile).use { output ->
                    source.copyTo(output).also { output.fd.sync() }
                }
            }
            // A stream can end early without throwing. A size <= 0 is unknown.
            if (copied <= 0 || trashFile.length() != copied ||
                (image.size > 0 && copied != image.size)
            ) {
                throw IOException("Incomplete copy of source image: ${image.name}")
            }

            entryId = trashDao.insert(
                TrashEntity(
                    originalUri = image.uri.toString(),
                    originalPath = image.path,
                    trashPath = trashFile.absolutePath,
                    name = image.name,
                    size = copied,
                    mimeType = image.mimeType,
                    deletedAt = deletedAt,
                    expiresAt = expiresAt
                )
            )

            if (context.contentResolver.delete(image.uri, null, null) <= 0) {
                throw IOException("Failed to delete source image: ${image.name}")
            }
        } catch (e: Exception) {
            discardCopy(image.uri, entryId, trashFile)
            throw e
        }
    }

    /** Undoes a failed move. Once recorded, a copy is only dropped if the source survives. */
    private suspend fun discardCopy(sourceUri: Uri, entryId: Long?, trashFile: File) {
        if (entryId == null) {
            trashFile.delete()
        } else {
            val sourceSurvives = runCatching {
                context.contentResolver.openInputStream(sourceUri)?.use { true }
            }.getOrNull() == true
            if (sourceSurvives) runCatching { removeFromTrash(entryId, trashFile) }
        }
    }

    /** Runs [action] on each item, counting successes; one failure does not stop the rest. */
    private suspend fun <T> forEachTrashItem(
        items: suspend () -> List<T>,
        action: suspend (T) -> Boolean
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            trashMutex.withLock {
                var count = 0
                for (item in items()) {
                    ensureActive()
                    try {
                        if (action(item)) count++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Continue with next item
                    }
                }
                Result.success(count)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Drops the entry only after its file is physically gone. */
    private suspend fun removeFromTrash(id: Long, trashFile: File): Boolean {
        if (!trashFile.delete() && trashFile.exists()) return false
        trashDao.deleteByIds(listOf(id))
        return true
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun restoreWithMediaStore(item: TrashItem, trashFile: File): Boolean {
        val relativePath = extractRelativePath(item.originalPath)
        val collection = MediaStore.Images.Media.getContentUri(resolveVolumeName(item.originalUri))
        val contentValues = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, item.name)
            put(MediaStore.Images.Media.MIME_TYPE, item.mimeType)
            if (!relativePath.isNullOrBlank()) {
                put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
            }
        }

        val targetUri = context.contentResolver.insert(collection, contentValues) ?: return false
        return try {
            val copied = context.contentResolver.openOutputStream(targetUri)?.use { output ->
                FileInputStream(trashFile).use { input ->
                    input.copyTo(output) == trashFile.length()
                }
            } ?: false
            if (!copied) {
                context.contentResolver.delete(targetUri, null, null)
            }
            copied
        } catch (e: Exception) {
            context.contentResolver.delete(targetUri, null, null)
            false
        }
    }

    private fun restoreWithLegacyPath(item: TrashItem, trashFile: File): Boolean {
        val target = createRestoreTarget(File(item.originalPath))
        var copied = false
        try {
            FileInputStream(trashFile).use { input ->
                FileOutputStream(target).use { output ->
                    if (input.copyTo(output) != trashFile.length()) {
                        throw IOException("Incomplete restore: ${item.name}")
                    }
                    output.fd.sync()
                }
            }
            copied = true
        } finally {
            if (!copied) target.delete()
        }
        return true
    }

    /** Atomically creates a new file at [original], or at "name (n).ext" if it is taken. */
    private fun createRestoreTarget(original: File): File {
        original.parentFile?.mkdirs()
        val extension = if (original.extension.isEmpty()) "" else ".${original.extension}"
        var target = original
        var suffix = 1
        while (!target.createNewFile()) {
            target = File(
                original.parentFile,
                "${original.nameWithoutExtension} (${suffix++})$extension"
            )
        }
        return target
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun resolveVolumeName(originalUri: Uri): String {
        return originalUri.pathSegments.firstOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
    }

    private fun TrashEntity.toDomainModel() = TrashItem(
        id = id,
        originalUri = originalUri.toUri(),
        originalPath = originalPath,
        trashPath = trashPath,
        name = name,
        size = size,
        deletedAt = deletedAt,
        expiresAt = expiresAt,
        mimeType = mimeType
    )

    companion object {
        private const val TRASH_FOLDER = ".trash"
        private const val FREE_SPACE_MARGIN_BYTES = 200L * 1024 * 1024
    }
}

/**
 * MediaStore RELATIVE_PATH of a recorded path. Rows written by any version may
 * hold any of the shared storage aliases; this only parses them, never opens them.
 */
internal fun extractRelativePath(originalPath: String): String? {
    if (originalPath.isBlank()) return null

    val normalized = originalPath.replace('\\', '/').trim()
    val unrooted = normalized.removePrefix("/")
    val root = unrooted.substringBefore('/')
    val belowRoot = unrooted.substringAfter('/', "")
    val relativePath = when {
        unrooted == root -> unrooted
        root == "sdcard" -> belowRoot
        root != "storage" -> normalized.trimStart('/')
        belowRoot.startsWith("emulated/0/") -> belowRoot.removePrefix("emulated/0/")
        belowRoot.startsWith("self/primary/") -> belowRoot.removePrefix("self/primary/")
        else -> belowRoot.substringAfter('/', "")
    }
    val parent = relativePath.substringBeforeLast('/', "")
    return if (parent.isBlank()) null else "$parent/"
}

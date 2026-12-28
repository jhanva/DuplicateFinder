package com.duplicatefinder.data.repository

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.storage.StorageManager
import com.duplicatefinder.data.local.datastore.SettingsDataStore
import com.duplicatefinder.data.local.db.dao.TrashDao
import com.duplicatefinder.data.local.db.entities.TrashEntity
import com.duplicatefinder.domain.model.ImageItem
import com.duplicatefinder.domain.model.TrashItem
import com.duplicatefinder.domain.testImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

class TrashRepositoryImplTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val dao = FakeTrashDao()
    private val resolver = Mockito.mock(ContentResolver::class.java)
    private val content = byteArrayOf(1, 2, 3, 4)
    private val storage = Mockito.mock(StorageManager::class.java)
    private val volume = UUID.randomUUID()

    private var freeBytes = Long.MAX_VALUE
    private var allocatableBytes = Long.MAX_VALUE

    private val repository by lazy {
        val context = Mockito.mock(Context::class.java)
        Mockito.`when`(context.filesDir).thenReturn(temp.root)
        Mockito.`when`(context.contentResolver).thenReturn(resolver)
        Mockito.`when`(context.getSystemService(StorageManager::class.java)).thenReturn(storage)
        Mockito.`when`(storage.getUuidForPath(File(temp.root, ".trash"))).thenReturn(volume)
        Mockito.`when`(storage.getAllocatableBytes(volume)).thenAnswer { allocatableBytes }
        val settings = Mockito.mock(SettingsDataStore::class.java)
        Mockito.`when`(settings.autoDeleteDays).thenReturn(flowOf(30))
        TrashRepositoryImpl(context, dao, settings).also { it.freeBytesOf = { freeBytes } }
    }

    /** A source image backed by a real file; deleting its Uri deletes the file. */
    private fun source(id: Long, deletes: Boolean = true): Pair<ImageItem, File> {
        val file = temp.newFile("source_$id.jpg").apply { writeBytes(content) }
        val image = testImage(id = id, size = content.size.toLong())
        Mockito.`when`(resolver.openInputStream(image.uri)).thenAnswer {
            if (!file.exists()) throw FileNotFoundException()
            file.inputStream()
        }
        Mockito.`when`(resolver.delete(image.uri, null, null)).thenAnswer {
            if (deletes && file.delete()) 1 else 0
        }
        return image to file
    }

    private fun trashFiles(): List<File> = File(temp.root, ".trash").listFiles().orEmpty().toList()

    private fun trashed(id: Long, originalPath: String = "", expiresAt: Long = 0L): TrashItem {
        val file = File(File(temp.root, ".trash").apply { mkdirs() }, "trashed_$id.jpg")
        file.writeBytes(content)
        dao.rows[id] = TrashEntity(
            id, "content://media/$id", originalPath, file.absolutePath,
            "photo.jpg", content.size.toLong(), "image/jpeg", 0L, expiresAt
        )
        return item(id, originalPath, file.absolutePath)
    }

    private fun item(id: Long, originalPath: String, trashPath: String) = TrashItem(
        id = id,
        originalUri = Mockito.mock(Uri::class.java),
        originalPath = originalPath,
        trashPath = trashPath,
        name = "photo.jpg",
        size = content.size.toLong(),
        deletedAt = 0L,
        expiresAt = 0L,
        mimeType = "image/jpeg"
    )

    /** A directory with content cannot be removed by File.delete(). */
    private fun undeletable(id: Long): TrashItem {
        val item = trashed(id)
        File(item.trashPath).apply {
            delete()
            mkdirs()
            File(this, "child").writeText("x")
        }
        return item
    }

    @Test
    fun `move deletes source and keeps a recoverable copy`() = runBlocking {
        val (image, file) = source(1)

        assertEquals(1, repository.moveToTrash(listOf(image)).getOrThrow())

        assertTrue(!file.exists())
        val row = dao.rows.values.single()
        assertArrayEquals(content, File(row.trashPath).readBytes())
    }

    @Test
    fun `move keeps source when Room insert fails`() = runBlocking {
        val (image, file) = source(1)
        dao.failInsert = true

        assertTrue(repository.moveToTrash(listOf(image)).isFailure)

        assertArrayEquals(content, file.readBytes())
        assertTrue(trashFiles().isEmpty())
    }

    @Test
    fun `move discards copy and row when source is not deleted`() = runBlocking {
        val (image, file) = source(1, deletes = false)

        assertTrue(repository.moveToTrash(listOf(image)).isFailure)

        assertTrue(file.exists())
        assertTrue(dao.rows.isEmpty())
        assertTrue(trashFiles().isEmpty())
    }

    @Test
    fun `move keeps the copy when delete throws after removing the source`() = runBlocking {
        val (image, file) = source(1)
        // doAnswer: `when` would run the previous answer while re-stubbing.
        Mockito.doAnswer {
            file.delete()
            throw IllegalStateException("provider died")
        }.`when`(resolver).delete(image.uri, null, null)

        assertTrue(repository.moveToTrash(listOf(image)).isFailure)

        assertArrayEquals(content, File(dao.rows.values.single().trashPath).readBytes())
    }

    @Test
    fun `retrying a moved image does not destroy its copy`() = runBlocking {
        val (image, _) = source(1)
        repository.moveToTrash(listOf(image))

        repository.moveToTrash(listOf(image))

        assertArrayEquals(content, File(dao.rows.values.single().trashPath).readBytes())
    }

    @Test
    fun `partial move counts only successful images`() = runBlocking {
        val images = listOf(source(1).first, source(2, deletes = false).first)

        assertEquals(1, repository.moveToTrash(images).getOrThrow())
        assertEquals(1, dao.rows.size)
    }

    @Test
    fun `restore never overwrites an existing file`() = runBlocking {
        val original = temp.newFile("photo.jpg").apply { writeText("newer") }
        val item = trashed(1, original.absolutePath)

        assertEquals(1, repository.restoreFromTrash(listOf(item)).getOrThrow())

        assertEquals("newer", original.readText())
        assertArrayEquals(content, File(temp.root, "photo (1).jpg").readBytes())
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun `restore uses the original path when it is free`() = runBlocking {
        val original = File(temp.root, "album/photo.jpg")
        val item = trashed(1, original.absolutePath)

        repository.restoreFromTrash(listOf(item))

        assertArrayEquals(content, original.readBytes())
        assertTrue(!File(item.trashPath).exists())
    }

    @Test
    fun `failed restore keeps the trash entry`() = runBlocking {
        val blocker = temp.newFile("blocker")
        val item = trashed(1, File(blocker, "photo.jpg").absolutePath)

        assertEquals(0, repository.restoreFromTrash(listOf(item)).getOrThrow())

        assertTrue(File(item.trashPath).exists())
        assertEquals(1, dao.rows.size)
    }

    @Test
    fun `permanent delete keeps entries whose file survives`() = runBlocking {
        val items = listOf(undeletable(1), trashed(2))

        assertEquals(1, repository.deletePermanently(items).getOrThrow())

        assertEquals(setOf(1L), dao.rows.keys)
    }

    @Test
    fun `empty trash and expiry keep entries whose file survives`() = runBlocking {
        undeletable(1)
        trashed(2)

        assertEquals(1, repository.deleteExpiredItems().getOrThrow())
        assertEquals(setOf(1L), dao.rows.keys)

        trashed(3)
        assertEquals(1, repository.emptyTrash().getOrThrow())
        assertEquals(setOf(1L), dao.rows.keys)
    }

    @Test
    fun `one Room failure does not stop emptying the rest`() = runBlocking {
        trashed(1)
        trashed(2)
        dao.failDeleteId = 1

        assertEquals(1, repository.emptyTrash().getOrThrow())

        assertEquals(setOf(1L), dao.rows.keys)
    }

    @Test
    fun `empty trash keeps entries added while it runs`() = runBlocking {
        trashed(1)
        dao.afterSnapshot = { trashed(2) }

        assertEquals(1, repository.emptyTrash().getOrThrow())

        assertEquals(setOf(2L), dao.rows.keys)
        assertTrue(File(dao.rows.getValue(2).trashPath).exists())
    }

    @Test
    fun `empty trash waits for a move in progress`() = runBlocking {
        val (image, file) = source(1)
        val inserted = CompletableDeferred<Unit>()
        dao.afterInsert = {
            inserted.complete(Unit)
            delay(200)
            // Emptying must not have touched the copy while the source still exists.
            assertTrue(file.exists())
            assertEquals(1, trashFiles().size)
        }

        val move = launch(Dispatchers.Default) {
            assertEquals(1, repository.moveToTrash(listOf(image)).getOrThrow())
        }
        inserted.await()
        assertEquals(1, repository.emptyTrash().getOrThrow())
        move.join()

        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun `move keeps source on early EOF without exception`() = runBlocking {
        val (image, file) = source(1)
        Mockito.doAnswer { content.copyOf(2).inputStream() }
            .`when`(resolver).openInputStream(image.uri)

        assertTrue(repository.moveToTrash(listOf(image)).isFailure)

        assertArrayEquals(content, file.readBytes())
        assertTrue(dao.rows.isEmpty())
        assertTrue(trashFiles().isEmpty())
    }

    @Test
    fun `move keeps source when the stream is empty, even with unknown size`() = runBlocking {
        for ((id, size) in listOf(1L to content.size.toLong(), 2L to 0L)) {
            val (image, file) = source(id)
            Mockito.doAnswer { ByteArray(0).inputStream() }
                .`when`(resolver).openInputStream(image.uri)

            assertTrue(repository.moveToTrash(listOf(image.copy(size = size))).isFailure)

            assertTrue(file.exists())
        }
        assertTrue(dao.rows.isEmpty())
        assertTrue(trashFiles().isEmpty())
    }

    @Test
    fun `move keeps source when the stream exceeds the known size`() = runBlocking {
        val (image, file) = source(1)

        assertTrue(repository.moveToTrash(listOf(image.copy(size = 3))).isFailure)

        assertTrue(file.exists())
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun `move with unknown size records the copied length`() = runBlocking {
        val (image, file) = source(1)

        assertEquals(1, repository.moveToTrash(listOf(image.copy(size = 0))).getOrThrow())

        assertTrue(!file.exists())
        assertEquals(content.size.toLong(), dao.rows.values.single().size)
    }

    @Test
    fun `failed move keeps the row when the copy cannot be deleted`() = runBlocking {
        val (image, file) = source(1, deletes = false)
        dao.afterInsert = {
            val copy = trashFiles().single()
            copy.delete()
            copy.mkdirs()
            File(copy, "child").writeText("x")
        }

        assertTrue(repository.moveToTrash(listOf(image)).isFailure)

        assertTrue(file.exists())
        assertEquals(1, dao.rows.size)
    }

    @Test
    fun `truncated or empty copy is neither restored nor removed`() = runBlocking {
        val original = File(temp.root, "album/photo.jpg")
        val truncated = trashed(1, original.absolutePath)
        File(truncated.trashPath).writeBytes(content.copyOf(2))
        val empty = trashed(2, original.absolutePath).copy(size = 0)
        File(empty.trashPath).writeBytes(ByteArray(0))

        assertEquals(0, repository.restoreFromTrash(listOf(truncated, empty)).getOrThrow())

        assertTrue(!original.exists())
        assertTrue(File(truncated.trashPath).exists())
        assertTrue(File(empty.trashPath).exists())
        assertEquals(setOf(1L, 2L), dao.rows.keys)
    }

    @Test
    fun `restore accepts unknown size`() = runBlocking {
        val original = File(temp.root, "album/photo.jpg")
        val item = trashed(1, original.absolutePath).copy(size = 0)

        assertEquals(1, repository.restoreFromTrash(listOf(item)).getOrThrow())

        assertArrayEquals(content, original.readBytes())
    }

    @Test
    fun `move needs both free and allocatable space beyond the margin`() = runBlocking {
        val (image, file) = source(1)
        val required = content.size + 200L * 1024 * 1024

        for ((free, allocatable) in listOf(
            required - 1 to Long.MAX_VALUE,
            Long.MAX_VALUE to required - 1,
            0L to Long.MAX_VALUE,
            Long.MAX_VALUE to 0L
        )) {
            freeBytes = free
            allocatableBytes = allocatable
            assertTrue(repository.moveToTrash(listOf(image)).isFailure)
        }
        assertTrue(file.exists())
        assertTrue(dao.rows.isEmpty())
        assertTrue(trashFiles().isEmpty())

        freeBytes = required
        allocatableBytes = required
        assertEquals(1, repository.moveToTrash(listOf(image)).getOrThrow())
    }

    @Test
    fun `move falls back to free space when allocatable bytes are unavailable`() = runBlocking {
        val (image, _) = source(1)
        repository // built first: its stubbing calls getUuidForPath
        Mockito.doThrow(IOException("no volume")).`when`(storage)
            .getUuidForPath(File(temp.root, ".trash"))

        freeBytes = 0L
        assertTrue(repository.moveToTrash(listOf(image)).isFailure)

        freeBytes = Long.MAX_VALUE
        assertEquals(1, repository.moveToTrash(listOf(image)).getOrThrow())
    }

    @Test
    fun `historical shared storage paths keep their relative folder`() {
        for (prefix in listOf(
            "/storage/emulated/0/",
            "storage/emulated/0/",
            "/storage/self/primary/",
            "storage/self/primary/",
            "/storage/1A2B-3C4D/",
            "storage/1A2B-3C4D/",
            "/sdcard/",
            "sdcard/",
            "/",
            ""
        )) {
            assertEquals(prefix, "DCIM/Camera/", extractRelativePath("${prefix}DCIM/Camera/a.jpg"))
        }
        assertEquals("DCIM/", extractRelativePath(" \\sdcard\\DCIM\\a.jpg "))
        assertEquals("sdcard/", extractRelativePath("//sdcard/a.jpg"))
        for (path in listOf("", "a.jpg", "/sdcard", "/sdcard/a.jpg", "/storage/emulated/0")) {
            assertNull(path, extractRelativePath(path))
        }
    }

    private class FakeTrashDao : TrashDao {
        val rows = linkedMapOf<Long, TrashEntity>()
        var failInsert = false
        var failDeleteId: Long? = null
        var afterSnapshot: (() -> Unit)? = null
        var afterInsert: (suspend () -> Unit)? = null
        private var nextId = 100L

        override fun getAll(): Flow<List<TrashEntity>> = flow {
            val snapshot = rows.values.toList()
            afterSnapshot?.invoke()
            emit(snapshot)
        }

        override suspend fun getById(id: Long) = rows[id]

        override suspend fun getExpired(timestamp: Long) =
            rows.values.filter { it.expiresAt <= timestamp }

        override suspend fun insert(entity: TrashEntity): Long {
            if (failInsert) throw IOException("insert failed")
            val id = nextId++
            rows[id] = entity.copy(id = id)
            afterInsert?.invoke()
            return id
        }

        override suspend fun deleteByIds(ids: List<Long>) {
            if (failDeleteId in ids) throw IOException("delete failed")
            ids.forEach(rows::remove)
        }

        override suspend fun count() = rows.size

        override suspend fun totalSize() = rows.values.sumOf { it.size }
    }
}

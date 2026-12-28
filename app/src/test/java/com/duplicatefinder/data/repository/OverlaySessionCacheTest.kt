package com.duplicatefinder.data.repository

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class OverlaySessionCacheTest {

    private val model = File.createTempFile("overlay-session", ".onnx").apply { writeText("v1") }
    private val options = mutableListOf<Resource>()
    private val sessions = mutableListOf<Resource>()

    @After
    fun tearDown() {
        model.delete()
    }

    @Test
    fun `concurrent requests create a single session and close its options`() {
        val start = CountDownLatch(1)
        val cache = cache { Thread.sleep(50) }
        val executor = Executors.newFixedThreadPool(4)
        try {
            val results = List(4) {
                executor.submit(Callable {
                    start.await()
                    cache.get(model)
                })
            }
            start.countDown()

            assertEquals(1, results.map { it.get(5, TimeUnit.SECONDS) }.distinct().size)
        } finally {
            executor.shutdownNow()
        }
        assertEquals(1, sessions.size)
        assertTrue(options.single().closed)
    }

    @Test
    fun `options are closed when session creation fails`() {
        val cache = cache { error("bad model") }

        runCatching { cache.get(model) }

        assertTrue(options.single().closed)
    }

    @Test
    fun `changed model file replaces and closes the previous session`() {
        val cache = cache {}
        val first = cache.get(model)

        model.writeText("version 2")
        val second = cache.get(model)

        assertNotSame(first, second)
        assertTrue(first.closed)
    }

    private fun cache(onCreate: () -> Unit) = OverlaySessionCache(
        newOptions = { Resource().also(options::add) },
        createSession = { _: String, _: Resource ->
            onCreate()
            Resource().also(sessions::add)
        }
    )

    private class Resource : AutoCloseable {
        var closed = false
        override fun close() {
            closed = true
        }
    }
}

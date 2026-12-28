package com.duplicatefinder.util.collection

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class SortedMergeTest {

    @Test
    fun `progressive merge equals a stable sort of everything seen`() {
        val random = Random(7)
        val order = compareBy<Pair<Int, Int>> { it.first }
        val seen = mutableListOf<Pair<Int, Int>>()
        var merged = emptyList<Pair<Int, Int>>()

        repeat(20) { batchIndex ->
            val batch = List(random.nextInt(0, 50)) { random.nextInt(10) to batchIndex * 100 + it }
            seen += batch
            merged = mergeSorted(merged, batch, order)

            assertEquals(seen.sortedWith(order), merged)
        }
    }
}

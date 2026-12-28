package com.duplicatefinder.presentation.screens.review

/**
 * Memoizes the filtered queue across UI state copies, so that decisions do not
 * filter the whole list again. It is not part of the state identity.
 */
class FilteredQueue<T>(private val wrap: (List<T>) -> List<T> = { it }) {
    private var source: List<T>? = null
    private var range: Any? = null
    private var result: List<T> = emptyList()

    fun get(source: List<T>, range: Any, filter: (List<T>) -> List<T>): List<T> {
        if (source !== this.source || range != this.range) {
            result = wrap(filter(source))
            this.source = source
            this.range = range
        }
        return result
    }

    override fun equals(other: Any?): Boolean = other is FilteredQueue<*>

    override fun hashCode(): Int = 0
}

/**
 * Memoizes a value derived from one list across UI state copies. A different list
 * instance computes it again. It is not part of the state identity.
 */
class ListMemo<T, R : Any> {
    private var source: List<T>? = null
    private var value: R? = null

    fun get(source: List<T>, compute: (List<T>) -> R): R {
        val cached = value
        if (cached != null && source === this.source) return cached
        return compute(source).also {
            value = it
            this.source = source
        }
    }

    override fun equals(other: Any?): Boolean = other is ListMemo<*, *>

    override fun hashCode(): Int = 0
}

/**
 * First pending position and reviewed count of one queue under one set of decisions.
 * Decisions only move forward, so each one resumes the search where the previous one
 * stopped. A different queue or decision set does not match and is scanned in full.
 * It is derived data, not part of the state identity.
 */
class ReviewProgress<T> private constructor(
    private val queue: List<T>?,
    private val decisions: List<Set<Long>>,
    val firstPendingIndex: Int,
    val reviewedCount: Int
) {
    fun isFor(queue: List<T>, decisions: List<Set<Long>>): Boolean =
        queue === this.queue &&
            decisions.size == this.decisions.size &&
            decisions.indices.all { decisions[it] === this.decisions[it] }

    /** [decisions] must differ from the current ones only by deciding one item of the queue. */
    fun afterDecision(decisions: List<Set<Long>>, isPending: (T) -> Boolean): ReviewProgress<T> {
        val items = requireNotNull(queue)
        var index = firstPendingIndex
        if (index >= 0) {
            while (index < items.size && !isPending(items[index])) index++
            if (index == items.size) index = -1
        }
        return ReviewProgress(items, decisions, index, reviewedCount + 1)
    }

    override fun equals(other: Any?): Boolean = other is ReviewProgress<*>

    override fun hashCode(): Int = 0

    companion object {
        fun <T> none(): ReviewProgress<T> = ReviewProgress(null, emptyList(), -1, 0)

        fun <T> of(
            queue: List<T>,
            decisions: List<Set<Long>>,
            isPending: (T) -> Boolean
        ): ReviewProgress<T> {
            var first = -1
            var reviewed = 0
            queue.forEachIndexed { index, item ->
                if (!isPending(item)) reviewed++ else if (first < 0) first = index
            }
            return ReviewProgress(queue, decisions, first, reviewed)
        }
    }
}

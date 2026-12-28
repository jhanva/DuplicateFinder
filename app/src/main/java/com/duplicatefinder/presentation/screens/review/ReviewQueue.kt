package com.duplicatefinder.presentation.screens.review

/**
 * Memoizes the filtered queue across UI state copies, so that decisions do not
 * filter the whole list again. It is not part of the state identity.
 */
class FilteredQueue<T> {
    private var source: List<T>? = null
    private var range: Any? = null
    private var result: List<T> = emptyList()

    fun get(source: List<T>, range: Any, filter: (List<T>) -> List<T>): List<T> {
        if (source !== this.source || range != this.range) {
            result = filter(source)
            this.source = source
            this.range = range
        }
        return result
    }

    override fun equals(other: Any?): Boolean = other is FilteredQueue<*>

    override fun hashCode(): Int = 0
}

/** Stays on the current item while it is pending, otherwise goes to the first pending one. */
internal inline fun <T> List<T>.indexOfCurrentOrFirstPending(
    isCurrent: (T) -> Boolean,
    isPending: (T) -> Boolean
): Int {
    val current = indexOfFirst(isCurrent)
    return if (current >= 0 && isPending(this[current])) current else indexOfFirst(isPending)
}

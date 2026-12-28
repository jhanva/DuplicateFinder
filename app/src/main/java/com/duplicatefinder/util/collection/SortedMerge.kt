package com.duplicatefinder.util.collection

/**
 * Stably merges [batch] into the already sorted [sorted], equivalent to sorting
 * their concatenation but linear in the accumulated size.
 */
fun <T> mergeSorted(sorted: List<T>, batch: List<T>, comparator: Comparator<in T>): List<T> {
    if (batch.isEmpty()) return sorted
    val incoming = batch.sortedWith(comparator)
    val result = ArrayList<T>(sorted.size + incoming.size)
    var left = 0
    var right = 0
    while (left < sorted.size && right < incoming.size) {
        if (comparator.compare(sorted[left], incoming[right]) <= 0) {
            result.add(sorted[left++])
        } else {
            result.add(incoming[right++])
        }
    }
    while (left < sorted.size) result.add(sorted[left++])
    while (right < incoming.size) result.add(incoming[right++])
    return result
}

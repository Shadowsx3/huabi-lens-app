package com.huabi.lens.ui.reader

/**
 * Small thread-safe LRU cache used for decoded page bitmaps. Access order
 * refreshes on every [get]/[put]; the least-recently-used entry is evicted
 * once [capacity] would be exceeded. Pure Kotlin so eviction is unit tested.
 */
class ReaderLruCache<K : Any, V : Any>(capacity: Int) {
    private val maxEntries = capacity.coerceAtLeast(1)
    private val lock = Any()
    private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean =
            size > maxEntries
    }

    val capacity: Int get() = maxEntries

    fun get(key: K): V? = synchronized(lock) { map[key] }

    fun put(key: K, value: V) {
        synchronized(lock) { map[key] = value }
    }

    fun remove(key: K) {
        synchronized(lock) { map.remove(key) }
    }

    fun clear() {
        synchronized(lock) { map.clear() }
    }

    fun contains(key: K): Boolean = synchronized(lock) { map.containsKey(key) }

    fun size(): Int = synchronized(lock) { map.size }

    /** Keys ordered from least to most recently used. */
    fun keysLruOrder(): List<K> = synchronized(lock) { map.keys.toList() }

    /** Evict least-recently-used entries until at most [limit] remain. */
    fun trimTo(limit: Int) {
        synchronized(lock) {
            val target = limit.coerceAtLeast(0)
            while (map.size > target) {
                val iterator = map.entries.iterator()
                if (!iterator.hasNext()) break
                iterator.next()
                iterator.remove()
            }
        }
    }

    /** Keep only the given [keys] (used on low-memory devices after page turns). */
    fun retainOnly(keys: Set<K>) {
        synchronized(lock) {
            val iterator = map.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().key !in keys) iterator.remove()
            }
        }
    }
}

/** Pure adjacent-page prefetch planning for the image reader. */
object ReaderPagePrefetch {
    /**
     * Page indices worth decoding ahead of [current], nearest next pages first
     * then previous pages. Spread mode prefetches the partner page and the
     * next spread first. Invalid indices and [current] itself are dropped.
     */
    fun targets(
        current: Int,
        total: Int,
        spreadActive: Boolean,
        limit: Int = 4,
    ): List<Int> {
        if (total <= 0 || limit <= 0) return emptyList()
        val cur = current.coerceIn(0, total - 1)
        val raw = ArrayList<Int>()
        if (spreadActive) {
            raw.add(cur + 1)
            raw.add(cur + 2)
            raw.add(cur + 3)
            raw.add(cur - 1)
            raw.add(cur - 2)
        } else {
            raw.add(cur + 1)
            raw.add(cur + 2)
            raw.add(cur - 1)
            raw.add(cur - 2)
        }
        return raw
            .filter { it in 0 until total && it != cur }
            .distinct()
            .take(limit)
    }
}

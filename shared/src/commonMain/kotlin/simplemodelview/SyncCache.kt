package simplemodelview

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A small cache the repositories share between coroutines, which run on several threads at once: every read and write is taken one at a time. (A plain `LinkedHashMap` in
 * access order changes itself on a read, so two readers at once can corrupt it; a `HashMap` written by two threads can lose entries or throw.) The lock is held only for the
 * map operation, never across a download. With [limit] the oldest entry (the least recently read, with [accessOrder]) goes when it is exceeded.
 */
internal class SyncCache<K, V : Any>(private val limit: Int = Int.MAX_VALUE, accessOrder: Boolean = false) {
    private val lock = Mutex()
    private val map = LinkedHashMap<K, V>(16, 0.75f, accessOrder)

    suspend fun get(key: K): V? = lock.withLock { map[key] }

    suspend fun put(key: K, value: V) = lock.withLock {
        map[key] = value
        while (map.size > limit) map.remove(map.keys.first())
    }

    suspend fun remove(key: K) { lock.withLock { map.remove(key) } }
}

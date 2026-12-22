package com.ivor.ivormusic.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout

/** Service-owned browse work. A deadline bounds the waiter even when the loader blocks. */
internal class MediaBrowseCache<K : Any, V : Any>(
    private val scope: CoroutineScope,
    private val timeoutMs: Long = 10_000L,
    private val ttlMs: Long = 5 * 60 * 1000L,
    private val maxEntries: Int = 64,
    private val now: () -> Long = System::currentTimeMillis,
    private val ttlForValue: (V) -> Long = { ttlMs },
    private val onUpdated: (Update<K, V>) -> Unit = { },
) {
    /**
     * A finished load. [previous] is what it replaced, null for a first load,
     * and [late] says it took longer than anyone waits, so whoever asked for
     * it was already told it failed.
     */
    data class Update<K, V>(val key: K, val value: V, val previous: V?, val late: Boolean)

    private data class Entry<V>(val value: V, val writtenAt: Long)
    private val lock = Any()
    private var generation = 0L
    private val permits = Semaphore(2)
    private val active = mutableMapOf<K, Deferred<V>>()
    private val entries = LinkedHashMap<K, Entry<V>>(16, 0.75f, true)

    fun peek(key: K): V? = synchronized(lock) { entries[key]?.value }

    fun values(): List<V> = synchronized(lock) { entries.values.map { it.value } }

    suspend fun get(key: K, loader: suspend () -> V): V {
        var stale: V? = null
        val work = synchronized(lock) {
            entries[key]?.let {
                if (now() - it.writtenAt < ttlForValue(it.value)) return it.value
                stale = it.value
            }
            active[key] ?: run {
                val startedIn = generation
                val startedAt = now()
                scope.async(start = CoroutineStart.LAZY) {
                    val value = permits.withPermit {
                        currentCoroutineContext().ensureActive()
                        loader()
                    }
                    currentCoroutineContext().ensureActive()
                    var previous: V? = null
                    val published = synchronized(lock) {
                        if (generation != startedIn) false else {
                            previous = entries[key]?.value
                            entries[key] = Entry(value, now())
                            while (entries.size > maxEntries) {
                                entries.remove(entries.keys.first())
                            }
                            true
                        }
                    }
                    if (published) onUpdated(Update(key, value, previous, now() - startedAt >= timeoutMs))
                    value
                }.also { created ->
                    active[key] = created
                    created.invokeOnCompletion {
                        synchronized(lock) {
                            if (active[key] === created) active.remove(key)
                        }
                    }
                }
            }
        }
        work.start()
        stale?.let { return it }
        // The loader belongs to the service scope, not this timeout's child job.
        // Repeated requests join it rather than starting more blocking HTTP calls.
        return withTimeout(timeoutMs) { work.await() }
    }

    /** Have the next request for [key] load it again, keeping what is there to answer with meanwhile. */
    fun expire(key: K) = synchronized(lock) {
        entries[key]?.let { entries[key] = it.copy(writtenAt = Long.MIN_VALUE / 2) }
        Unit
    }

    fun clear() {
        val jobs = synchronized(lock) {
            generation++
            entries.clear()
            active.values.toList().also { active.clear() }
        }
        jobs.forEach { it.cancel() }
    }
}

/** Auto commonly requests Int.MAX_VALUE rows; page arithmetic must not overflow. */
internal fun <T> mediaBrowsePage(items: List<T>, page: Int, pageSize: Int): List<T> {
    require(page >= 0 && pageSize > 0)
    val from = page.toLong() * pageSize.toLong()
    if (from >= items.size) return emptyList()
    val to = (from + pageSize).coerceAtMost(items.size.toLong())
    return items.subList(from.toInt(), to.toInt())
}

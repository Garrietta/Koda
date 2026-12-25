package com.ivor.ivormusic.data.crate

import android.media.MediaDataSource
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec

/**
 * A stream read in blocks that are kept while it is open.
 *
 * `MediaExtractor` asks for a couple of kilobytes at a time and goes back over
 * the header, so handing its reads to the network one by one is a request for
 * each. A few blocks of [BLOCK] cover a song's header and the stretch being
 * listened to, and every read after that is from memory.
 */
@OptIn(UnstableApi::class)
internal class BlockDataSource(
    private val factory: DataSource.Factory,
    private val uri: Uri,
    private val key: String,
    private val length: Long,
) : MediaDataSource() {

    private val blocks = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>): Boolean = size > KEPT
    }

    override fun getSize(): Long = length

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= length) return -1
        if (size <= 0) return 0
        val index = position / BLOCK
        val block = blocks[index] ?: load(index) ?: return -1
        val at = (position - index * BLOCK).toInt()
        if (at >= block.size) return -1
        // Up to the end of this block; the caller asks again for the rest.
        val count = minOf(size, block.size - at)
        block.copyInto(buffer, offset, at, at + count)
        return count
    }

    private fun load(index: Long): ByteArray? {
        val from = index * BLOCK
        val wanted = minOf(BLOCK.toLong(), length - from).toInt()
        val source = factory.createDataSource()
        return try {
            source.open(DataSpec.Builder().setUri(uri).setPosition(from).setLength(wanted.toLong()).setKey(key).build())
            val bytes = ByteArray(wanted)
            var read = 0
            while (read < wanted) {
                val count = source.read(bytes, read, wanted - read)
                if (count == C.RESULT_END_OF_INPUT) break
                read += count
            }
            (if (read == wanted) bytes else bytes.copyOf(read)).also { blocks[index] = it }
        } catch (e: java.io.IOException) {
            null
        } finally {
            runCatching { source.close() }
        }
    }

    override fun close() {
        blocks.clear()
    }

    companion object {
        /** About ten seconds of the smallest stream YouTube has. */
        internal const val BLOCK = 64 * 1024
        private const val KEPT = 24
    }
}

package com.ivor.ivormusic.data

import com.ivor.ivormusic.util.KLog
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

private val locks = ConcurrentHashMap<String, Any>()

/**
 * Puts [text] in this file whole, or leaves it as it was.
 *
 * [scar December 2026] The lists the app keeps - likes, playlists, downloads,
 * history, podcasts - were written straight over the last copy. Android ends a
 * process without asking, and one ended part way left half a file: it no longer
 * parsed, so the list opened empty, and the next save made that permanent. The
 * new text goes to a file beside this one, is on the disk before anything else
 * happens, and takes the old one's place in a single step.
 *
 * Two writers of one file take turns, since they would share that other file.
 * Throws [IOException] when it could not be done, as writing in place did.
 */
internal fun File.replaceText(text: String) {
    synchronized(locks.getOrPut(absolutePath) { Any() }) {
        parentFile?.mkdirs()
        val part = File("$path.part")
        FileOutputStream(part).use { out ->
            out.write(text.toByteArray())
            out.fd.sync()
        }
        if (!part.renameTo(this)) {
            part.delete()
            throw IOException("Could not replace $name")
        }
    }
}

/**
 * Moves a file that would not parse out of the way of the next save, so that
 * what is in it can still be got back. One is kept: the newest. Only for a file
 * that was read and made no sense; one that could not be read may be fine.
 */
internal fun File.setAside(tag: String) {
    val kept = File("$path.damaged")
    if (exists() && renameTo(kept)) KLog.w(tag, "$name could not be read; kept as ${kept.name}")
}

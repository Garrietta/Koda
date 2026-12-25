package com.ivor.ivormusic.data.crate

import android.content.Context
import com.ivor.ivormusic.util.KLog

/** What an artist usually sounds like: a kind of music, a tempo as a listener would tap it, and an energy from 0 to 1. */
data class ArtistSound(val genre: String, val bpm: Float, val energy: Float) {
    /** As a pace, and only as sure as something about an artist can be about one song. */
    val pace: Pace get() = Pace(bpm, energy, paceLevel(bpm, energy), SURE)

    private companion object {
        const val SURE = 0.2f
    }
}

/**
 * How several thousand artists usually sound, so that Slower and Faster have an
 * answer before a single song has been listened to: in the first minutes after
 * an install, and on a phone that is never on Wi-Fi and has no AI key.
 *
 * It comes with the app (`assets/artist_sounds.txt`, which explains itself) and
 * says something about an artist, not about a song. Anything heard or told
 * about a song outranks it, and so does a tempo heard in the artist's others.
 */
class ArtistSounds internal constructor(lines: Sequence<String>) {

    internal val table: Map<String, ArtistSound> = buildMap {
        // Most artists sound like their line, so most share its reading.
        val shared = HashMap<ArtistSound, ArtistSound>()
        for (line in lines) {
            if (line.startsWith("#")) continue
            val parts = line.split('|')
            if (parts.size != 4) continue
            val energy = parts[1].toFloat() / 10f
            val bpm = parts[2].toFloat()
            for (entry in parts[3].split(';')) {
                val own = entry.substringAfterLast('=', "").split('/')
                val sound = ArtistSound(
                    parts[0],
                    own.getOrNull(1)?.toFloatOrNull() ?: bpm,
                    own[0].toFloatOrNull()?.div(10f) ?: energy,
                )
                val name = plain(entry.substringBeforeLast('='))
                if (name.isNotEmpty() && name !in this) put(name, shared.getOrPut(sound) { sound })
            }
        }
    }

    fun of(artist: String): ArtistSound? = if (table.isEmpty()) null else table[plain(artist)]

    companion object {
        val NONE = ArtistSounds(emptySequence())

        private const val ASSET = "artist_sounds.txt"
        private val NOT_IN_A_NAME = Regex("""[^\p{L}\p{N}]+""")

        @Volatile private var held: ArtistSounds? = null

        /** The app's own list, read once. It reads a file, so not on the main thread. */
        fun of(context: Context): ArtistSounds = held ?: synchronized(this) {
            held ?: try {
                context.applicationContext.assets.open(ASSET).bufferedReader().useLines { ArtistSounds(it) }
            } catch (e: java.io.IOException) {
                KLog.w("ArtistSounds", "The list of artists did not open", e)
                NONE
            }.also { held = it }
        }

        /** [artist] with everything taken off that two spellings of one name differ in. */
        internal fun plain(artist: String): String {
            val name = withoutAccents(artistKey(artist))
            return name.replace(NOT_IN_A_NAME, "").let { bare ->
                if (name.startsWith("the ") && bare.length > 3) bare.substring(3) else bare
            }
        }
    }
}

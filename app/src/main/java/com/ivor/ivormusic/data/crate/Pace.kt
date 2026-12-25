package com.ivor.ivormusic.data.crate

import kotlin.math.abs
import kotlin.math.ln
import kotlinx.serialization.Serializable

/*
 * How fast a song is and how much is going on in it. Free of Android, so the
 * arithmetic can be tested on its own.
 *
 * Tempo alone is not pace. A detector hears a slow song at 65 beats a minute
 * as 130 as readily as not, and a hushed 120 is calmer than a crowded 95. So
 * tempo and energy are read together, tempo counting for more, and every
 * reading says how sure it is.
 */

/** A song's tempo and energy as measured from its audio. [energy] runs from 0, barely there, to 1, flat out. */
@Serializable
data class SongPace(
    val bpm: Float? = null,
    /** How distinct the beat was, 0 to 1. */
    val sure: Float = 0f,
    val energy: Float? = null,
)

/**
 * A song's pace as the picker uses it. [level] is the one number songs are
 * compared by, 0 to 1; [sure] is how far it can be trusted, 0 to 1.
 */
data class Pace(val bpm: Float?, val energy: Float?, val level: Float, val sure: Float)

/** The slowest and fastest tempo the scale runs between; outside it a song is simply slow or fast. */
private const val SLOWEST_BPM = 62f
private const val FASTEST_BPM = 178f

/** What tempo counts for in [Pace.level]; the rest is energy. */
private const val TEMPO_SHARE = 0.6f

/** Two tempi this close, in octaves, are the same answer. */
private const val SAME_TEMPO = 0.09f

/** A detector that hears a slow song at double speed is overruled only against this much, in octaves. */
private const val OCTAVE_COST = 0.25f

private fun octaves(from: Float, to: Float): Float = (ln(to / from) / ln(2f))

/** The one number out of a tempo and an energy. */
internal fun paceLevel(bpm: Float, energy: Float): Float = TEMPO_SHARE * tempoLevel(bpm) + (1 - TEMPO_SHARE) * energy

/** Where [bpm] falls between slow and fast, by ear: equal steps are equal ratios. */
internal fun tempoLevel(bpm: Float): Float =
    (ln(bpm / SLOWEST_BPM) / ln(FASTEST_BPM / SLOWEST_BPM)).coerceIn(0f, 1f)

/**
 * The tempo a listener would tap to. A quiet song heard at 140 is far likelier
 * to be a slow one at 70, and a driving one heard at 75 is likelier 150.
 */
internal fun feltBpm(bpm: Float, energy: Float?): Float {
    if (energy == null) return bpm
    val likely = 70f + 80f * energy
    return listOf(bpm to 0f, bpm / 2f to OCTAVE_COST, bpm * 2f to OCTAVE_COST)
        .filter { it.first in 48f..200f }
        .minByOrNull { (candidate, cost) -> abs(octaves(likely, candidate)) + cost }
        ?.first ?: bpm
}

/** A beat this faint may be another rhythm's, so its tempo is only one opinion among others. */
internal const val FAINT = 0.25f

/** A pace this sure has a tempo worth naming, and worth holding other songs to. */
internal const val SURE_TEMPO = 0.5f

/**
 * One pace out of what the phone measured and what it was told. The phone is
 * exact but can be an octave out; the other way round for a tempo recalled by
 * name. So the phone's number is used, at the octave it was told.
 *
 * Null when there is nothing to go on.
 */
internal fun paceOf(measured: SongPace?, toldBpm: Float?, toldEnergy: Float?): Pace? {
    val energy = measured?.energy ?: toldEnergy
    val heard = measured?.bpm
    val (bpm, sure) = when {
        heard != null && toldBpm != null -> {
            val nearest = listOf(heard, heard / 2f, heard * 2f).minBy { abs(octaves(toldBpm, it)) }
            if (abs(octaves(toldBpm, nearest)) <= SAME_TEMPO) nearest to 0.95f
            // They name different tempi: the phone's, unless its beat was faint.
            else if (measured.sure >= FAINT) feltBpm(heard, energy) to 0.65f
            else toldBpm to 0.5f
        }
        heard != null -> feltBpm(heard, energy) to if (measured.sure < FAINT) 0.4f else (0.45f + measured.sure).coerceAtMost(0.85f)
        toldBpm != null -> toldBpm to 0.6f
        else -> null to 0f
    }
    return when {
        bpm != null && energy != null -> Pace(bpm, energy, paceLevel(bpm, energy), sure)
        bpm != null -> Pace(bpm, null, tempoLevel(bpm), sure * 0.8f)
        energy != null -> Pace(null, energy, energy, 0.4f)
        else -> null
    }
}

private val STILL_WORDS = Regex("""\b(acoustic|unplugged|piano|stripped|slowed|lullaby|ballad|interlude|ambient|instrumental)\b""", RegexOption.IGNORE_CASE)
private val DRIVEN_WORDS = Regex("""\b(remix|club mix|extended mix|sped up|dance mix|vip mix|bootleg|hardstyle)\b""", RegexOption.IGNORE_CASE)

/** What a title alone gives away, which is little and only sometimes. */
internal fun paceFromTitle(title: String): Pace? = when {
    STILL_WORDS.containsMatchIn(title) -> Pace(null, 0.25f, 0.25f, 0.15f)
    DRIVEN_WORDS.containsMatchIn(title) -> Pace(null, 0.75f, 0.72f, 0.15f)
    else -> null
}

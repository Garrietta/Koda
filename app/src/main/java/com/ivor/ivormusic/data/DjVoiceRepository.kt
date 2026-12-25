package com.ivor.ivormusic.data

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.ivor.ivormusic.util.KLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

/**
 * The DJ's voice: synthesizes the DJ's spoken intro lines to audio files
 * with the device's text-to-speech engine, so they can be interleaved with
 * the songs in the playback queue (Spotify AI DJ style).
 *
 * Synthesis is serialized through a mutex because the utterance listener is
 * per-engine; callers can still run it from any dispatcher.
 */
class DjVoiceRepository(context: Context) {

    private val appContext = context.applicationContext
    private val initLock = Mutex()
    private val synthLock = Mutex()
    private var tts: TextToSpeech? = null
    private var ready = false

    private suspend fun ensureReady(): Boolean {
        if (ready) return true
        return initLock.withLock {
            if (ready) return true
            suspendCancellableCoroutine { cont ->
                try {
                    tts = TextToSpeech(appContext) { status ->
                        if (status == TextToSpeech.SUCCESS) {
                            val engine = tts
                            val langStatus = engine?.setLanguage(Locale.US)
                                ?: TextToSpeech.LANG_MISSING_DATA
                            if (langStatus == TextToSpeech.LANG_MISSING_DATA ||
                                langStatus == TextToSpeech.LANG_NOT_SUPPORTED
                            ) {
                                KLog.w(TAG, "TTS language not available")
                                cont.resume(false)
                                return@TextToSpeech
                            }
                            // A touch slower than conversational pace reads as
                            // a DJ leaning into the mic.
                            engine?.setSpeechRate(0.95f)
                            ready = true
                            cont.resume(true)
                        } else {
                            KLog.w(TAG, "TTS init failed: $status")
                            cont.resume(false)
                        }
                    }
                } catch (e: Exception) {
                    KLog.w(TAG, "TTS init threw", e)
                    cont.resume(false)
                }
            }
        }
    }

    /**
     * Synthesize [text] to [file]. Returns true when the file was written.
     */
    suspend fun synthesize(text: String, file: File): Boolean =
        withContext(Dispatchers.IO) {
            synthLock.withLock {
                if (!ensureReady()) return@withContext false
                val engine = tts ?: return@withContext false
                try {
                    file.parentFile?.mkdirs()
                    if (file.exists()) file.delete()
                } catch (_: Exception) { }
                suspendCancellableCoroutine { cont ->
                    val utteranceId = UUID.randomUUID().toString()
                    engine.setOnUtteranceProgressListener(
                        object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) = Unit
                            override fun onDone(id: String?) {
                                if (id == utteranceId) cont.resume(true)
                            }
                            @Deprecated("Deprecated in Java")
                            override fun onError(id: String?) {
                                if (id == utteranceId) cont.resume(false)
                            }
                            override fun onError(id: String?, errorCode: Int) {
                                if (id == utteranceId) cont.resume(false)
                            }
                        }
                    )
                    val result = engine.synthesizeToFile(text, Bundle(), file, utteranceId)
                    if (result != TextToSpeech.SUCCESS) cont.resume(false)
                }
            }
        }

    /**
     * Build the playback queue for [mix]: each track preceded by its spoken
     * intro where the mix carries one (mood-shift transitions). Tracks
     * without a line play straight through. Reports progress 0..1 via
     * [onProgress].
     */
    private val aiDjRepository by lazy { AiDjRepository(appContext) }
    private val geminiTts by lazy { GeminiTtsRepository(aiDjRepository) }

    /**
     * Synthesize with the natural Gemini voice, falling back to the on-device
     * TTS when Gemini is unavailable (no key, offline, API error).
     */
    private suspend fun synthesizeNatural(line: String, wavFile: java.io.File, mp3File: java.io.File): java.io.File? {
        if (geminiTts.synthesize(line, wavFile)) return wavFile
        return if (synthesize(line, mp3File)) mp3File else null
    }

    /**
     * Public: synthesize a single intro line, caching to the given files.
     * Used by DjCacheManager for background pre-caching.
     */
    suspend fun synthesizeIntro(line: String, wavFile: java.io.File, mp3File: java.io.File): java.io.File? =
        synthesizeNatural(line, wavFile, mp3File)

    /** Public: the voice key used in cached file names (must match buildQueueWithIntros). */
    fun currentVoiceKey(): String = geminiTts.voice.hashCode().toString(36)

    private val voiceDir: java.io.File get() = java.io.File(appContext.cacheDir, "dj_voice").apply { mkdirs() }

    /**
     * The audio of [line] in the voice chosen now, or null when nobody has
     * said it yet. Named by the words alone, so a line said for one set is
     * there for every other: what the DJ says at a turn is voiced once, ahead
     * of time, and used whenever the listener takes that turn.
     */
    fun voiced(line: String): java.io.File? {
        val words = stripSessionNumberFromLine(line) ?: return null
        val name = "line_${currentVoiceKey()}_${words.hashCode().toString(36)}"
        return listOf("wav", "mp3").map { java.io.File(voiceDir, "$name.$it") }.firstOrNull { it.exists() && it.length() > 0 }
    }

    /**
     * [voiced], saying it first if nobody has. Null when neither voice would.
     * With [again], a line only the phone's own voice has said is said by the
     * natural one if that is answering now: for work in the background, on
     * lines that are kept.
     */
    suspend fun voice(line: String, again: Boolean = false): java.io.File? = withContext(Dispatchers.IO) {
        val words = stripSessionNumberFromLine(line) ?: return@withContext null
        val name = "line_${currentVoiceKey()}_${words.hashCode().toString(36)}"
        val natural = java.io.File(voiceDir, "$name.wav")
        val held = voiced(words)
        when {
            held == null -> synthesizeNatural(words, natural, java.io.File(voiceDir, "$name.mp3"))
            again && held != natural && geminiTts.canSpeak() && geminiTts.synthesize(words, natural) -> natural
            else -> held
        }
    }

    /** [line], said in [file], as an item of the queue. [set] is the set it belongs to. */
    fun spokenItem(line: String, file: java.io.File, set: String): Song = Song(
        id = "${StatsRepository.DJ_INTRO_ID_PREFIX}line_${line.hashCode().toString(36)}",
        title = "AI DJ",
        artist = line,
        album = set,
        duration = 0L,
        uri = android.net.Uri.fromFile(file),
        source = SongSource.LOCAL,
        filePath = file.absolutePath,
    )

    /** Outcome of [warmupMix]: how many intros were already cached, freshly synthesized, or failed. */
    data class DjWarmupResult(
        val lines: Int,
        val alreadyCached: Int,
        val synthesized: Int,
        val failed: Int,
    )

    /**
     * Pre-run every intro line in [mix] through the same synthesis path
     * playback uses (Gemini voice, device TTS fallback), caching each file
     * under exactly the name [buildQueueWithIntros] looks for. Lines that
     * fail both engines are left absent — playback then skips them instead
     * of synthesizing inline, so a warmed-up mix always starts instantly.
     * Reports progress 0..1 across the mix's lines. This is what gates a
     * freshly generated mix: the mix must not read as complete until this
     * has run, or the first press of play pays the synthesis delay instead.
     */
    suspend fun warmupMix(
        mix: AiDjMix,
        onProgress: (Float) -> Unit = {},
    ): DjWarmupResult = withContext(Dispatchers.IO) {
        val voiceKey = currentVoiceKey()
        val mixKey = (mix.title.hashCode().toString(36) + mix.tracks.size + voiceKey)
        val lines = mix.tracks.mapIndexedNotNull { index, track ->
            track.djLine?.let(::stripSessionNumberFromLine)?.let { index to it }
        }
        var cached = 0
        var synthesized = 0
        var failed = 0
        lines.forEachIndexed { done, (index, line) ->
            val lineKey = line.hashCode().toString(36)
            val wavFile = java.io.File(voiceDir, "intro_${mixKey}_${index}_$lineKey.wav")
            val mp3File = java.io.File(voiceDir, "intro_${mixKey}_${index}_$lineKey.mp3")
            when {
                (wavFile.exists() && wavFile.length() > 0) ||
                    (mp3File.exists() && mp3File.length() > 0) || voiced(line) != null -> cached++
                voice(line) != null -> synthesized++
                else -> failed++
            }
            onProgress((done + 1).toFloat() / lines.size.coerceAtLeast(1))
        }
        if (lines.isEmpty()) onProgress(1f)
        KLog.i(
            TAG,
            "AI DJ voice warmup: ${lines.size} lines, $cached already cached, " +
                "$synthesized synthesized, $failed failed (failed lines play silent, never blocking)"
        )
        DjWarmupResult(
            lines = lines.size,
            alreadyCached = cached,
            synthesized = synthesized,
            failed = failed,
        )
    }

    suspend fun buildQueueWithIntros(
        mix: AiDjMix,
        /**
         * When false (a mix that already went through [warmupMix]), intros
         * with no cached file are skipped instead of synthesized inline —
         * that is what makes the first press of play instant. The default
         * keeps every other caller (auto-DJ, cache playback) on the old
         * synthesize-inline behavior.
         */
        synthesizeMissing: Boolean = true,
        onProgress: (Float) -> Unit = {},
    ): List<Song> = withContext(Dispatchers.IO) {
        // The voice is part of the key: changing voices in Settings must
        // regenerate the audio, not reuse the old voice's files.
        val voiceKey = geminiTts.voice.hashCode().toString(36)
        val mixKey = (mix.title.hashCode().toString(36) + mix.tracks.size + voiceKey)
        val queue = mutableListOf<Song>()
        mix.tracks.forEachIndexed { index, track ->
            // Safety net: a line that somehow still carries a session number
            // (e.g. from an old cache or a future prompt change) is stripped
            // here too, so it is never spoken or shown as an intro title.
            val line = track.djLine?.let(::stripSessionNumberFromLine)
            if (line != null) {
                // The line's hash is part of the file name: intro audio was
                // keyed by (title, size, voice, index) alone, so a regenerated
                // mix with the same title and size silently reused the old
                // mix's spoken lines at the same indices.
                val lineKey = line.hashCode().toString(36)
                val wavFile = java.io.File(voiceDir, "intro_${mixKey}_${index}_$lineKey.wav")
                val mp3File = java.io.File(voiceDir, "intro_${mixKey}_${index}_$lineKey.mp3")
                val file: java.io.File? = when {
                    wavFile.exists() && wavFile.length() > 0 -> wavFile
                    mp3File.exists() && mp3File.length() > 0 -> mp3File
                    else -> voiced(line) ?: if (synthesizeMissing) voice(line) else null
                }
                if (file != null) {
                    queue += Song(
                        id = "${StatsRepository.DJ_INTRO_ID_PREFIX}${mixKey}_$index",
                        title = "AI DJ",
                        artist = line,
                        album = mix.title,
                        duration = 0L,
                        uri = android.net.Uri.fromFile(file),
                        source = SongSource.LOCAL,
                        filePath = file.absolutePath,
                    )
                }
            }
            queue += track.song
            onProgress((index + 1).toFloat() / mix.tracks.size)
        }
        queue
    }

    fun shutdown() {
        try {
            tts?.shutdown()
        } catch (_: Exception) { }
        tts = null
        ready = false
    }

    companion object {
        private const val TAG = "DjVoice"
    }
}

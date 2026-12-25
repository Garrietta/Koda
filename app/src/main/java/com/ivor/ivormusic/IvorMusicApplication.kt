package com.ivor.ivormusic

import android.app.Activity
import android.app.Application
import android.os.Bundle
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.ivor.ivormusic.data.CrashReporter
import com.ivor.ivormusic.data.LocalVideoThumbnail
import com.ivor.ivormusic.data.LocalVideoThumbnailFetcher
import com.ivor.ivormusic.data.PodcastRepository
import com.ivor.ivormusic.work.PodcastRefreshWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class IvorMusicApplication : Application(), ImageLoaderFactory {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Started-activity count, main thread only (lifecycle callbacks run
    // there): the app is foregrounded exactly when it goes 0 -> 1. Config
    // changes keep the count above zero (the new activity starts before
    // the old one stops), so they never fake a foreground.
    private var startedActivities = 0

    override fun onCreate() {
        super.onCreate()
        // Installed before anything else can crash, so the bug reporter has a
        // file to offer on the next launch. It wraps - never replaces - the
        // platform handler.
        CrashReporter.install(this)
        // Browse responses kept on disk, so pages seen before open at once.
        com.ivor.ivormusic.data.youtube.BrowseCache.init(cacheDir)
        warmUp()
        // App-foreground podcast refresh: the first activity starting means
        // the app came to the foreground. Debounced in the repository to one
        // round per hour, shared with the tab-visible and worker triggers.
        registerActivityLifecycleCallbacks(podcastForegroundCallbacks)
        // Discord Rich Presence (no-ops until the user turns it on in Settings
        // AND the Discord app is installed and signed in).
        // Observes playback state only; it can never affect audio delivery,
        // and every failure stays contained so a missing Discord install
        // cannot reach startup.
        com.ivor.ivormusic.presence.DiscordPresenceManager.start(this)
    }

    /**
     * Reads what the first screen is about to ask for, off the main thread.
     *
     * [judgement December 2026] The view models build their stores while the
     * first frame waits, and each of these is a file to parse, a key to fetch
     * from the keystore or a question for the media index. All of them are
     * shared by the process and built behind a lock, so a screen that gets
     * there first waits for no longer than it used to.
     */
    private fun warmUp() {
        for (store in listOf<() -> Unit>(
            { com.ivor.ivormusic.data.ProfileManager.sharedPrefs(this); com.ivor.ivormusic.data.LikedSongsRepository(this) },
            { com.ivor.ivormusic.data.DownloadRepository.getInstance(this) },
            { com.ivor.ivormusic.data.PlaylistRepository(this) },
        )) appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                store()
            } catch (e: Exception) {
                // Whoever needs it builds it again and reports it there.
                com.ivor.ivormusic.util.KLog.w("Rondo", "Warming up a store failed", e)
            }
        }
        // The jobs only need to be on the books, not before the first frame.
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // Reconciled with the user's current opt-in. The setting's handler
            // does the same at once when the value changes.
            com.ivor.ivormusic.work.UploadCheckWorker.sync(this@IvorMusicApplication)
            com.ivor.ivormusic.work.ScheduledBackupWorker.sync(this@IvorMusicApplication)
            // Podcast feeds refresh silently whether or not the app is opened;
            // this only schedules the job, it never fetches.
            PodcastRefreshWorker.sync(this@IvorMusicApplication)
            // The DJ's crate is filled and its set made ahead: nightly, and now if they are due.
            com.ivor.ivormusic.work.DjPrebuildWorker.sync(this@IvorMusicApplication)
        }
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // In memory before the first tap needs it. One that has never
                // been filled is begun from the phone alone, so the DJ and its
                // buttons work before anything has been fetched.
                val crate = com.ivor.ivormusic.data.crate.CrateStore(this@IvorMusicApplication).current().crate
                if (crate.isEmpty || System.currentTimeMillis() - crate.knownAt > CRATE_KNOWN_MS) {
                    if (!crate.isEmpty) kotlinx.coroutines.delay(CRATE_WAIT_MS)
                    com.ivor.ivormusic.data.crate.CrateFiller(this@IvorMusicApplication).refreshKnown()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                com.ivor.ivormusic.util.KLog.w("Rondo", "Reading the DJ's crate failed", e)
            }
        }
    }

    /**
     * Fires the debounced all-feeds refresh on app foreground (see
     * [startedActivities]): the New episodes rail used to update only when
     * a podcast's detail page was opened.
     */
    private val podcastForegroundCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            if (++startedActivities == 1) {
                appScope.launch {
                    PodcastRepository(this@IvorMusicApplication).refreshAllFeeds()
                }
            }
        }

        override fun onActivityStopped(activity: Activity) {
            startedActivities--
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /**
     * The one Coil loader for the whole process. AsyncImage and every direct
     * ImageRequest (artwork color extraction, notification artwork, downloads)
     * resolve to this instance through Context.imageLoader, so they share one
     * memory cache, one disk cache and one connection pool instead of each
     * call site building its own loader.
     *
     * The only component added is the device-video frame fetcher, which is
     * keyed on its own [LocalVideoThumbnail] model and so cannot affect any
     * other image: every existing request still resolves exactly as it did.
     */
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components {
                add(LocalVideoThumbnailFetcher.Factory(this@IvorMusicApplication))
                add(LocalVideoThumbnailFetcher.ThumbnailKeyer())
            }
            // A music app is mostly pictures, and a picture seen once should
            // never be waited for again: a third of the app's memory for
            // decoded images, a gigabyte on disk, and covers kept whatever
            // the server says about how long they last (cover URLs do not
            // change under the same address).
            .memoryCache {
                coil.memory.MemoryCache.Builder(this)
                    .maxSizePercent(IMAGE_MEMORY_SHARE)
                    .build()
            }
            .diskCache {
                coil.disk.DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(IMAGE_DISK_BYTES)
                    .build()
            }
            .respectCacheHeaders(false)
            .build()

    private companion object {
        const val IMAGE_MEMORY_SHARE = 0.33
        const val IMAGE_DISK_BYTES = 1024L * 1024 * 1024

        /** How often the listener's own songs are read into the crate again, and how long a launch is given first. */
        const val CRATE_KNOWN_MS = 6L * 60 * 60 * 1000
        const val CRATE_WAIT_MS = 5_000L
    }
}

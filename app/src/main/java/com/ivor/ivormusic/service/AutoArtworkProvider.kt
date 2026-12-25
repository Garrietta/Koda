package com.ivor.ivormusic.service

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.ivor.ivormusic.R
import com.ivor.ivormusic.data.PlaylistCoverArt
import java.io.File
import java.io.FileNotFoundException

/**
 * Category artwork for the Android Auto browse tree, served as plain PNGs.
 *
 * The Library tiles (Downloaded, Liked Songs, Recently Played, ...) carry no
 * song art of their own, and head units render artless grid tiles as a broken
 * image glyph - the warning triangles in the field photo. Every browsable
 * category therefore gets a deterministic tile here.
 *
 * Served through an exported provider with no read permission on purpose,
 * rather than as `android.resource://` vector URIs: the car-side image loader
 * cannot decode a vector XML stream, so vectors fail exactly where this art
 * has to work, while a PNG behind a content URI loads everywhere the phone's
 * own ContentResolver can read - which needs no grant for an exported
 * provider serving static art with no user data behind it. Offline by
 * construction, unlike an https fallback.
 *
 * The tiles reuse [PlaylistCoverArt]'s color system (single-hue tonal ramp
 * plus one accent disc) with a glyph for what the menu holds, so they read
 * as the app's own generated covers. The tabs across the top of a car are the
 * other kind of art here: a car tints those itself, so each is the bare glyph
 * in white, where a filled tile came out as a solid square. Fixed per-category hues are identity colors - the
 * documented exception to the color rule, the way SponsorCategory swatches
 * are - because a tile minted on the head unit cannot see the phone's
 * palette, and seven random hues would be seven random tiles.
 */
class AutoArtworkProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? =
        if (AutoArtwork.artFor(uri) != null) "image/png" else null

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("read-only: $uri")
        val art = AutoArtwork.artFor(uri) ?: throw FileNotFoundException(uri.toString())
        val context = context ?: throw FileNotFoundException(uri.toString())
        val file = AutoArtwork.fileFor(context, art)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    // The car only ever opens art files. Query/insert/update/delete exist
    // because ContentProvider declares them, not because anyone calls them.
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("read-only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}

/** Rendering and addressing for [AutoArtworkProvider]. Pure except [fileFor]. */
object AutoArtwork {

    /** Browse mediaId -> tile key. Null means "no category tile for this id". */
    fun categoryKey(mediaId: String?): String? = when (mediaId) {
        CarBrowseIds.RECOMMENDED -> "recommended"
        CarBrowseIds.PLAYLISTS -> "playlists"
        CarBrowseIds.PODCASTS -> "podcasts"
        CarBrowseIds.DJ, CarBrowseIds.DJ_TODAY -> "dj"
        CarBrowseIds.DOWNLOADS -> "downloads"
        CarBrowseIds.LIKED -> "liked"
        CarBrowseIds.RECENT -> "recent"
        CarBrowseIds.ON_REPEAT -> "repeat"
        CarBrowseIds.LOCAL_SONGS -> "device"
        else -> null
    }

    /**
     * Authority for these URIs. Built from the runtime package name, never a
     * literal: the debug build carries an applicationIdSuffix and a literal
     * would address a provider that is not installed there.
     */
    fun authority(context: android.content.Context): String =
        "${context.packageName}.autoartwork"

    /** A full-color tile, for a menu drawn among covers. */
    fun uriFor(context: android.content.Context, key: String): Uri = uri(context, TILE, key)

    /** A white glyph on nothing, for a tab the car tints itself. */
    fun iconUri(context: android.content.Context, key: String): Uri = uri(context, ICON, key)

    private fun uri(context: android.content.Context, kind: String, key: String): Uri =
        Uri.Builder()
            .scheme("content")
            .authority(authority(context))
            .appendPath(kind)
            .appendPath("$key.png")
            .build()

    /** One picture this provider can draw. */
    data class Art(val kind: String, val key: String)

    fun artFor(uri: Uri): Art? = if (uri.scheme == "content") artFor(uri.pathSegments) else null

    /** Null for anything not drawn here, so no path reaches the disk. */
    internal fun artFor(path: List<String>): Art? {
        if (path.size != 2 || path[0] !in setOf(TILE, ICON)) return null
        val key = path[1].removeSuffix(".png")
        return if (key in GLYPHS && (path[0] == ICON || key in TILE_HUES)) Art(path[0], key) else null
    }

    /**
     * The rendered picture, cached under cacheDir. Re-rendered when missing
     * (first browse, cache eviction) - a few Canvas ops, no network, no
     * theme read, so it is also safe to call from a binder thread. The folder
     * is named for how they look now: files drawn by an older version would
     * otherwise go on being served.
     */
    @Synchronized
    fun fileFor(context: android.content.Context, art: Art): File {
        val dir = File(context.cacheDir, "auto-artwork-2").also { it.mkdirs() }
        val file = File(dir, "${art.kind}-${art.key}.png")
        if (!file.isFile) {
            val bitmap = if (art.kind == ICON) renderIcon(context, art.key) else renderTile(context, art.key)
            // Written aside first: a car reading a half-written file keeps the broken picture.
            val part = File(dir, file.name + ".part")
            part.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            part.renameTo(file)
        }
        return file
    }

    private const val TILE = "category"
    private const val ICON = "icon"

    private val GLYPHS: Map<String, Int> = mapOf(
        "home" to R.drawable.ic_car_home,
        "library" to R.drawable.ic_car_library,
        "dj" to R.drawable.ic_car_dj,
        "podcasts" to R.drawable.ic_car_podcasts,
        "recommended" to R.drawable.ic_car_recommended,
        "playlists" to R.drawable.ic_car_playlists,
        "downloads" to R.drawable.ic_car_downloads,
        "liked" to R.drawable.ic_car_liked,
        "recent" to R.drawable.ic_car_recent,
        "repeat" to R.drawable.ic_car_repeat,
        "device" to R.drawable.ic_car_device,
        "shuffle" to R.drawable.ic_car_shuffle,
        "slower" to R.drawable.ic_car_slower,
        "faster" to R.drawable.ic_car_faster,
    )

    /** Fixed hues per category: identity, not theme. See the file KDoc. */
    private val TILE_HUES: Map<String, Pair<Float, Float>> = mapOf(
        "recommended" to (20f to 45f),
        "playlists" to (210f to 240f),
        "podcasts" to (280f to 320f),
        "dj" to (170f to 200f),
        "downloads" to (175f to 210f),
        "liked" to (350f to 320f),
        "recent" to (35f to 15f),
        "repeat" to (255f to 285f),
        "device" to (120f to 90f),
        "shuffle" to (330f to 300f),
        "slower" to (220f to 250f),
        "faster" to (12f to 40f),
    )

    private const val TILE_PX = 512
    private const val ICON_PX = 128

    private fun glyph(context: android.content.Context, key: String) =
        checkNotNull(androidx.core.content.ContextCompat.getDrawable(context, GLYPHS.getValue(key))).mutate()

    private fun renderIcon(context: android.content.Context, key: String): Bitmap {
        val bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        glyph(context, key).apply {
            setBounds(0, 0, ICON_PX, ICON_PX)
            draw(Canvas(bitmap))
        }
        return bitmap
    }

    private fun renderTile(context: android.content.Context, key: String): Bitmap {
        val size = TILE_PX
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val (hueA, hueB) = TILE_HUES.getValue(key)
        val scheme = PlaylistCoverArt.scheme(
            seedA = Color.HSVToColor(floatArrayOf(hueA, 0.6f, 0.8f)),
            seedB = Color.HSVToColor(floatArrayOf(hueB, 0.6f, 0.8f)),
            key = key.hashCode()
        )

        // Near-vertical tonal ramp, the same lean as generated covers.
        Paint().apply {
            isAntiAlias = true
            shader = LinearGradient(
                0f, 0f, size * 0.22f, size.toFloat(),
                scheme.top, scheme.bottom,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), this)
        }

        // The scheme's one accent pop, top-right.
        Paint().apply {
            isAntiAlias = true
            color = scheme.accent
            canvas.drawCircle(size * 0.76f, size * 0.24f, size * 0.10f, this)
        }

        // The glyph, centered, in the scheme's overlay color.
        glyph(context, key).apply {
            val side = (size * 0.46f).toInt()
            val inset = (size - side) / 2
            setBounds(inset, inset, inset + side, inset + side)
            setTint(scheme.overlay or (0xFF shl 24))
            draw(canvas)
        }
        return bitmap
    }
}

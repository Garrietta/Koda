package com.ivor.ivormusic.ui.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toArgb
import com.ivor.ivormusic.MainActivity
import com.ivor.ivormusic.R
import com.ivor.ivormusic.data.SavedIconStyle

/**
 * Curated launcher icon variants. Each entry corresponds to an
 * <activity-alias> in AndroidManifest.xml.
 */
enum class AppIcon(
    val id: String,
    val aliasName: String,
    @StringRes val titleRes: Int,
    @StringRes val descRes: Int,
    val blobColor: Color,
    val noteColor: Color,
    val flagColor: Color,
    val dotColor: Color,
    val dark1: Color,
    val dark2: Color,
    val dark3: Color,
    val bgColor: Color,
    @DrawableRes val previewForegroundRes: Int,
    @DrawableRes val previewBackgroundRes: Int,
) {
    DEFAULT(
        id = "default",
        aliasName = "MainActivityDefault",
        titleRes = R.string.app_icon_classic,
        descRes = R.string.app_icon_classic_desc,
        blobColor = Color(0xFFF58BD0),
        noteColor = Color(0xFFFFD9F0),
        flagColor = Color(0xFFFFD9F0),
        dotColor = Color(0xFFB0489B),
        dark1 = Color(0xFF202265),
        dark2 = Color(0xFF191346),
        dark3 = Color(0xFF1F3263),
        bgColor = Color(0xFF231A2E),
        previewForegroundRes = R.drawable.ic_launcher_foreground,
        previewBackgroundRes = R.drawable.ic_launcher_background
    ),
    CRIMSON(
        id = "crimson",
        aliasName = "MainActivityCrimson",
        titleRes = R.string.app_icon_crimson,
        descRes = R.string.app_icon_crimson_desc,
        blobColor = Color(0xFFEF5350),
        noteColor = Color(0xFFFFEBEE),
        flagColor = Color(0xFFFFEBEE),
        dotColor = Color(0xFFA31F1F),
        dark1 = Color(0xFF8E0000),
        dark2 = Color(0xFF5F0909),
        dark3 = Color(0xFF7F0000),
        bgColor = Color(0xFF1F0606),
        previewForegroundRes = R.drawable.ic_launcher_foreground_crimson,
        previewBackgroundRes = R.drawable.ic_launcher_background_crimson
    ),
    MIDNIGHT(
        id = "midnight",
        aliasName = "MainActivityMidnight",
        titleRes = R.string.app_icon_midnight,
        descRes = R.string.app_icon_midnight_desc,
        blobColor = Color(0xFF00E5FF),
        noteColor = Color(0xFFC9F9FF),
        flagColor = Color(0xFFC9F9FF),
        dotColor = Color(0xFF0B7A8C),
        dark1 = Color(0xFF12131C),
        dark2 = Color(0xFF0A0B10),
        dark3 = Color(0xFF171822),
        bgColor = Color(0xFF0B0C10),
        previewForegroundRes = R.drawable.ic_launcher_foreground_midnight,
        previewBackgroundRes = R.drawable.ic_launcher_background_midnight
    ),
    EMERALD(
        id = "emerald",
        aliasName = "MainActivityEmerald",
        titleRes = R.string.app_icon_emerald,
        descRes = R.string.app_icon_emerald_desc,
        blobColor = Color(0xFF66BB6A),
        noteColor = Color(0xFFE8F5E9),
        flagColor = Color(0xFFE8F5E9),
        dotColor = Color(0xFF2E7D32),
        dark1 = Color(0xFF0E3811),
        dark2 = Color(0xFF072109),
        dark3 = Color(0xFF0D3310),
        bgColor = Color(0xFF051A08),
        previewForegroundRes = R.drawable.ic_launcher_foreground_emerald,
        previewBackgroundRes = R.drawable.ic_launcher_background_emerald
    ),
    SUNSET(
        id = "sunset",
        aliasName = "MainActivitySunset",
        titleRes = R.string.app_icon_sunset,
        descRes = R.string.app_icon_sunset_desc,
        blobColor = Color(0xFFFF8A3D),
        noteColor = Color(0xFFFFF3E0),
        flagColor = Color(0xFFFFF3E0),
        dotColor = Color(0xFFB84A0A),
        dark1 = Color(0xFF9C3700),
        dark2 = Color(0xFF662400),
        dark3 = Color(0xFF852E00),
        bgColor = Color(0xFF260D00),
        previewForegroundRes = R.drawable.ic_launcher_foreground_sunset,
        previewBackgroundRes = R.drawable.ic_launcher_background_sunset
    ),
    OCEAN(
        id = "ocean",
        aliasName = "MainActivityOcean",
        titleRes = R.string.app_icon_ocean,
        descRes = R.string.app_icon_ocean_desc,
        blobColor = Color(0xFF4FA3F7),
        noteColor = Color(0xFFE1F5FE),
        flagColor = Color(0xFFE1F5FE),
        dotColor = Color(0xFF1D5DB5),
        dark1 = Color(0xFF072B64),
        dark2 = Color(0xFF03193D),
        dark3 = Color(0xFF062659),
        bgColor = Color(0xFF041630),
        previewForegroundRes = R.drawable.ic_launcher_foreground_ocean,
        previewBackgroundRes = R.drawable.ic_launcher_background_ocean
    ),
    BLOSSOM(
        id = "blossom",
        aliasName = "MainActivityBlossom",
        titleRes = R.string.app_icon_blossom,
        descRes = R.string.app_icon_blossom_desc,
        blobColor = Color(0xFFB39DDB),
        noteColor = Color(0xFFF3E5F5),
        flagColor = Color(0xFFF3E5F5),
        dotColor = Color(0xFF6D4FB8),
        dark1 = Color(0xFF512DA8),
        dark2 = Color(0xFF311B92),
        dark3 = Color(0xFF4527A0),
        bgColor = Color(0xFF190E2E),
        previewForegroundRes = R.drawable.ic_launcher_foreground_blossom,
        previewBackgroundRes = R.drawable.ic_launcher_background_blossom
    ),
    MONOCHROME(
        id = "monochrome",
        aliasName = "MainActivityMonochrome",
        titleRes = R.string.app_icon_monochrome,
        descRes = R.string.app_icon_monochrome_desc,
        blobColor = Color(0xFF9E9E9E),
        noteColor = Color(0xFFFFFFFF),
        flagColor = Color(0xFFFFFFFF),
        dotColor = Color(0xFF555555),
        dark1 = Color(0xFF141414),
        dark2 = Color(0xFF0A0A0A),
        dark3 = Color(0xFF101010),
        bgColor = Color(0xFF0D0D0D),
        previewForegroundRes = R.drawable.ic_launcher_foreground_monochrome,
        previewBackgroundRes = R.drawable.ic_launcher_background_monochrome
    ),
    SOLAR(
        id = "solar",
        aliasName = "MainActivitySolar",
        titleRes = R.string.app_icon_solar,
        descRes = R.string.app_icon_solar_desc,
        blobColor = Color(0xFFFFC107),
        noteColor = Color(0xFFFFFDE7),
        flagColor = Color(0xFFFFFDE7),
        dotColor = Color(0xFFB8730B),
        dark1 = Color(0xFFA0520D),
        dark2 = Color(0xFF693305),
        dark3 = Color(0xFF8A460A),
        bgColor = Color(0xFF241200),
        previewForegroundRes = R.drawable.ic_launcher_foreground_solar,
        previewBackgroundRes = R.drawable.ic_launcher_background_solar
    );

    companion object {
        fun fromId(id: String?): AppIcon = entries.firstOrNull { it.id == id } ?: DEFAULT
    }

    /** This preset's colours as an editable style, drawn in [shape]. */
    fun style(shape: IconShape = IconShape.SQUIRCLE): IconStyle = IconStyle(
        blob = blobColor,
        note = noteColor,
        flag = flagColor,
        dot = dotColor,
        dark1 = dark1,
        dark2 = dark2,
        dark3 = dark3,
        background = bgColor,
        shape = shape,
    )
}

/**
 * The container the mark is cut into, in the preview and in a saved style.
 *
 * The `id` is what gets persisted, so these strings are frozen the same way
 * `PlayerStyle`'s constant names are: renaming one silently resets the shape of
 * every style a user has already saved. The launcher never sees this - an
 * adaptive icon is masked by the launcher's own shape - so for a preset it is
 * purely how the preview is drawn; it only becomes real data on a saved style.
 */
enum class IconShape(val id: String, @StringRes val labelRes: Int) {
    SQUIRCLE("squircle", R.string.app_icon_shape_squircle),
    CIRCLE("circle", R.string.app_icon_shape_circle),
    SQUARE("square", R.string.app_icon_shape_square),
    BURST("burst", R.string.app_icon_shape_burst),
    COOKIE("cookie", R.string.app_icon_shape_cookie),
    CLOVER("clover", R.string.app_icon_shape_clover);

    companion object {
        fun fromId(id: String?): IconShape = entries.firstOrNull { it.id == id } ?: SQUIRCLE
    }
}

/**
 * Every colour the mark is drawn from, plus its container shape.
 *
 * A preset is one of these with a name and a launcher alias behind it; anything
 * the user mixes in the studio is one of these with neither, until they save
 * it. Keeping both halves in one type is what lets the preview, the preset
 * cards and the saved-style cards all be the same composable.
 */
data class IconStyle(
    val blob: Color,
    val note: Color,
    val flag: Color,
    val dot: Color,
    val dark1: Color,
    val dark2: Color,
    val dark3: Color,
    val background: Color,
    val shape: IconShape,
)

/**
 * The preset a custom style would be mistaken for.
 *
 * A launcher icon is a static resource behind an `<activity-alias>`, so an
 * arbitrary set of colours can never become one - the honest thing a saved
 * style can do to the home screen is pick the alias that looks most like it,
 * and say which one it picked. Distance is measured over the three colours that
 * carry the identity at a glance: the blob, the ground it sits on, and the
 * accent dot. Weighting the blob highest matches what the eye does with an icon
 * a few millimetres across.
 */
/**
 * A stored style back into something drawable, and the way out again.
 *
 * The store keeps ARGB longs so it carries no UI types; these two are the only
 * place that conversion happens, so a colour cannot be packed one way in one
 * caller and another way in the next.
 */
internal fun SavedIconStyle.toIconStyle(): IconStyle = IconStyle(
    blob = Color(blob.toInt()),
    note = Color(note.toInt()),
    flag = Color(flag.toInt()),
    dot = Color(dot.toInt()),
    dark1 = Color(dark1.toInt()),
    dark2 = Color(dark2.toInt()),
    dark3 = Color(dark3.toInt()),
    background = Color(background.toInt()),
    shape = IconShape.fromId(shape),
)

internal fun IconStyle.toSaved(name: String, id: String = ""): SavedIconStyle {
    fun Color.packed(): Long = toArgb().toLong() and 0xFFFFFFFFL
    return SavedIconStyle(
        id = id,
        name = name,
        blob = blob.packed(),
        note = note.packed(),
        flag = flag.packed(),
        dot = dot.packed(),
        dark1 = dark1.packed(),
        dark2 = dark2.packed(),
        dark3 = dark3.packed(),
        background = background.packed(),
        shape = shape.id,
    )
}

fun IconStyle.nearestPreset(): AppIcon = AppIcon.entries.minByOrNull { preset ->
    fun gap(a: Color, b: Color): Float {
        val r = a.red - b.red
        val g = a.green - b.green
        val bl = a.blue - b.blue
        return r * r + g * g + bl * bl
    }
    gap(preset.blobColor, blob) * 3f +
        gap(preset.bgColor, background) * 2f +
        gap(preset.dotColor, dot)
} ?: AppIcon.DEFAULT

object AppIconManager {
    private const val TAG = "AppIconManager"

    /**
     * The package the alias *classes* live in.
     *
     * [scar] This is the module namespace, and it is not `context.packageName`.
     * The manifest writes each alias as `.MainActivityCrimson`, which the build
     * expands against the namespace (`com.ivor.ivormusic`), while the installed
     * package is the applicationId - and the debug build appends `.debug` to
     * that. So the real component is
     * `com.ivor.ivormusic.debug/com.ivor.ivormusic.MainActivityCrimson`, and
     * building the class half out of `packageName` produced
     * `com.ivor.ivormusic.debug.MainActivityCrimson`, which is not a component
     * of anything. `getComponentEnabledSetting` throws `IllegalArgumentException`
     * on an unknown component, the catch below swallowed it, and every Apply was
     * a silent no-op on debug builds while working fine on release - where the
     * two strings happen to be equal. Derived from a class in that package
     * rather than written out, so it cannot drift from the namespace.
     */
    private val aliasPackage: String =
        MainActivity::class.java.name.substringBeforeLast('.')

    private fun component(context: Context, icon: AppIcon): ComponentName =
        ComponentName(context.packageName, "$aliasPackage.${icon.aliasName}")

    /**
     * Point the launcher at [appIcon]'s alias. Returns whether it took.
     *
     * **The target is enabled before the others are disabled.** Disabling first
     * leaves a window in which the package has no enabled launcher component at
     * all, and a launcher that reads the package during it drops the app from
     * the home screen and does not reliably put it back.
     *
     * The result is returned rather than swallowed because the failure this
     * whole function once had was invisible: the caller wrote the preference and
     * showed a success toast for something that had not happened.
     */
    fun applyIcon(context: Context, appIcon: AppIcon): Boolean {
        val pm = context.packageManager
        val target = component(context, appIcon)

        val enabled = try {
            if (pm.getComponentEnabledSetting(target) !=
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            ) {
                pm.setComponentEnabledSetting(
                    target,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Could not enable $target", e)
            false
        }

        // Nothing is disabled if the target could not be enabled: an icon that
        // did not change is a much smaller problem than no icon at all.
        if (!enabled) return false

        for (icon in AppIcon.entries) {
            if (icon == appIcon) continue
            val other = component(context, icon)
            try {
                if (pm.getComponentEnabledSetting(other) !=
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                ) {
                    pm.setComponentEnabledSetting(
                        other,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Could not disable $other", e)
            }
        }
        return true
    }

    /**
     * Which alias the system currently has enabled.
     *
     * `COMPONENT_ENABLED_STATE_DEFAULT` means "whatever the manifest says", and
     * the manifest enables exactly one alias - the default one. A fresh install
     * has no overrides at all, so without that branch this walks every alias,
     * matches none, and lands on the fallback by luck rather than by reading.
     */
    fun getSystemActiveIcon(context: Context): AppIcon {
        val pm = context.packageManager
        for (icon in AppIcon.entries) {
            val state = try {
                pm.getComponentEnabledSetting(component(context, icon))
            } catch (e: Exception) {
                Log.e(TAG, "Could not read state for ${icon.aliasName}", e)
                continue
            }
            when {
                state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> return icon
                state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT &&
                    icon == AppIcon.DEFAULT -> return icon
            }
        }
        return AppIcon.DEFAULT
    }
}

/** A cover of the mark: where it stands and how wide and round it is, on the launcher icon's 108-unit canvas. */
private class MarkCover(val left: Float, val width: Float, val corner: Float)

/** The mark, as tools/rondo_brand.py draws it: the wide cover, the slim one and the slimmer. */
private val MARK_COVERS = listOf(
    MarkCover(28.5f, 26f, 9f),
    MarkCover(58.5f, 11f, 5.5f),
    MarkCover(73.5f, 6f, 3f),
)
private const val MARK_TOP = 34f
private const val MARK_HEIGHT = 40f

/** The part of the canvas a launcher shows, and so the part drawn here. */
private const val MARK_VIEW = 72f

/**
 * The app icon drawn in any colours, for the previews and the styles mixed in
 * the studio: [IconStyle.note] is the wide cover, [IconStyle.blob] the slim
 * one and [IconStyle.dot] the slimmer.
 */
@Composable
fun KodaAppIcon(
    style: IconStyle,
    modifier: Modifier = Modifier,
    shape: Shape,
    animateColors: Boolean = true,
) {
    val inks = listOf(style.note, style.blob, style.dot).map { color ->
        val animated by animateColorAsState(
            targetValue = color,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "iconCover"
        )
        if (animateColors) animated else color
    }
    Canvas(modifier.clip(shape).background(style.background)) {
        val unit = size.minDimension / MARK_VIEW
        val origin = Offset(
            size.width / 2f - 54f * unit,
            size.height / 2f - 54f * unit,
        )
        MARK_COVERS.forEachIndexed { index, cover ->
            drawRoundRect(
                color = inks[index],
                topLeft = origin + Offset(cover.left * unit, MARK_TOP * unit),
                size = Size(cover.width * unit, MARK_HEIGHT * unit),
                cornerRadius = CornerRadius(cover.corner * unit),
            )
        }
    }
}

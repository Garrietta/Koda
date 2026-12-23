package com.ivor.ivormusic.data

/** The tab Koda opens on. The [id]s are stored and frozen. */
enum class StartTab(val id: String) {
    /** Wherever the user was last, which is how Koda has always opened. */
    LAST("last"),
    HOME("home"),
    SEARCH("search"),
    LIBRARY("library");

    companion object {
        fun fromId(id: String?): StartTab = entries.firstOrNull { it.id == id } ?: LAST
    }
}

/**
 * How music mode's Home and its bar are laid out. The [id]s are stored and
 * frozen.
 */
enum class HomeLayout(val id: String) {
    /**
     * Home opens on what plays after the song, and the song is in the bar on
     * every page: as a circle in the middle of it or as a bar of its own, by
     * [NowPlayingShape]. See `ui/theme/RefrainTokens.kt`.
     */
    REFRAIN("refrain"),

    /**
     * The playing song leads Home, with the queue as a carousel; tabs for
     * Home, Search, the DJ and the Library sit in a pill that also holds the
     * player once the top of Home has scrolled away.
     */
    LISTEN("listen"),

    /** The large color tiles, each opening a page of its own. */
    TILES("tiles");

    companion object {
        fun fromId(id: String?): HomeLayout = entries.firstOrNull { it.id == id } ?: REFRAIN
    }
}

/**
 * How the Refrain layout shows the song that is playing. The [id]s are stored
 * and frozen.
 */
enum class NowPlayingShape(val id: String) {
    /** Its cover, as a circle in the middle of the tabs. */
    CIRCLE("circle"),

    /** Its cover, name and buttons in a row above the tabs, in one pill with them. */
    BAR("bar");

    companion object {
        fun fromId(id: String?): NowPlayingShape = entries.firstOrNull { it.id == id } ?: CIRCLE
    }
}

/** The mode Koda opens in. The [id]s are stored and frozen. */
enum class StartMode(val id: String) {
    LAST("last"),
    MUSIC("music"),
    VIDEO("video");

    companion object {
        fun fromId(id: String?): StartMode = entries.firstOrNull { it.id == id } ?: LAST
    }
}

/**
 * When the navigation bar names its tabs. [AUTO] is each bar's own habit: the
 * floating bar names only the open tab and the standard bar names them all.
 * The [id]s are stored and frozen.
 */
enum class NavTabLabels(val id: String) {
    AUTO("auto"),
    ALWAYS("always"),
    SELECTED("selected"),
    NEVER("never");

    companion object {
        fun fromId(id: String?): NavTabLabels = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

/**
 * How Koda opens and how its navigation bar behaves, as one snapshot. The
 * defaults are the app as it shipped before any of this was a setting.
 */
data class HomeNavigationCustomization(
    val startTab: StartTab = StartTab.LAST,
    val startMode: StartMode = StartMode.LAST,
    val tabLabels: NavTabLabels = NavTabLabels.AUTO,
    /** Whether the floating navigation bar slides away as a page scrolls. */
    val barHidesOnScroll: Boolean = true,
    /** The greeting beside the profile picture on the Home top bar. */
    val showGreeting: Boolean = true,
    /**
     * Keep the downloads button on the Home top bar. Off, it appears only
     * while something is downloading.
     */
    val alwaysShowDownloads: Boolean = false,
    /**
     * Whether music mode shows the navigation bar. Off, Home's tiles are
     * the way around and Back returns to Home. Only honoured on the
     * tiled Home in music mode: videos, and the classic Home, have no
     * tiles to stand in for the bar.
     */
    val showBar: Boolean = true,
    /** Which music Home is drawn while the classic one is off. */
    val layout: HomeLayout = HomeLayout.REFRAIN,
    /**
     * The song's shape in the Refrain layout. Material's own bar has no middle
     * for a circle to stand in, so with that one chosen it is always a bar.
     */
    val nowPlaying: NowPlayingShape = NowPlayingShape.CIRCLE,
) {
    /** The layouts whose Home opens on the song's block, with Search and the DJ as tabs of their own. */
    val leadsWithSong: Boolean get() = layout == HomeLayout.REFRAIN || layout == HomeLayout.LISTEN
}

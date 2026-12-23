package com.ivor.ivormusic.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewModelScope
import com.ivor.ivormusic.ui.theme.ThemeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Settings as a destination: reads every setting it shows from [themeViewModel]
 * itself and writes back through it.
 *
 * [judgement December 2026] These used to be read at the root of the app and
 * handed down through MusicApp, 120 parameters that only this screen used, so
 * moving any one of them recomposed the root of the whole app. A setting that
 * another screen needs is still passed there; one that only Settings shows is
 * added here and to [SettingsScreen], and nowhere else.
 */
@Composable
internal fun SettingsRoute(
    themeViewModel: ThemeViewModel,
    initialPage: SettingsPage,
    onNavigateToColorPalette: () -> Unit,
    onNavigateToSubscriptions: () -> Unit,
    onNavigateToNotInterested: () -> Unit,
    onNavigateToTaste: () -> Unit,
    onNavigateToBackup: () -> Unit,
    onNavigateToReportBug: () -> Unit,
    onNavigateToTimeLimit: () -> Unit,
    onVideoModeToggle: (Boolean) -> Unit,
    homeViewModel: com.ivor.ivormusic.ui.home.HomeViewModel,
    onLogoutClick: () -> Unit,
    onBackClick: () -> Unit,
    onNavigateToUpdate: () -> Unit,
    onNavigateToLicenses: () -> Unit,
) {
    val themeMode by themeViewModel.themeMode.collectAsState()
    val amoledTheme by themeViewModel.amoledTheme.collectAsState()
    val colorPalette by themeViewModel.colorPalette.collectAsState()
    val paletteStyle by themeViewModel.paletteStyle.collectAsState()
    val loadLocalSongs by themeViewModel.loadLocalSongs.collectAsState()
    val ambientBackground by themeViewModel.ambientBackground.collectAsState()
    val motionArtwork by themeViewModel.motionArtwork.collectAsState()
    val motionArtworkWifiOnly by themeViewModel.motionArtworkWifiOnly.collectAsState()
    val motionArtworkQuality by themeViewModel.motionArtworkQuality.collectAsState()
    val waveformSeekBar by themeViewModel.waveformSeekBar.collectAsState()
    val playerArtworkColors by themeViewModel.playerArtworkColors.collectAsState()
    val videoMode by themeViewModel.videoMode.collectAsState()
    val homeModeToggleEnabled by themeViewModel.homeModeToggleEnabled.collectAsState()
    val videoHomeConfiguration by themeViewModel.videoHomeConfiguration.collectAsState()
    val playerStyle by themeViewModel.playerStyle.collectAsState()
    val saveVideoHistory by themeViewModel.saveVideoHistory.collectAsState()
    val saveMusicHistory by themeViewModel.saveMusicHistory.collectAsState()
    val liveDownloadUpdates by themeViewModel.liveDownloadUpdates.collectAsState()
    val livePlaybackUpdates by themeViewModel.livePlaybackUpdates.collectAsState()
    val timedCommentsEnabled by themeViewModel.timedCommentsEnabled.collectAsState()
    val showRecentSearches by themeViewModel.showRecentSearches.collectAsState()
    val showRelatedVideos by themeViewModel.showRelatedVideos.collectAsState()
    val inlinePreviews by themeViewModel.inlinePreviews.collectAsState()
    val compactVideoHome by themeViewModel.compactVideoHome.collectAsState()
    val playlistSwipeEnabled by themeViewModel.playlistSwipeEnabled.collectAsState()
    val playlistSwipeStartAction by themeViewModel.playlistSwipeStartAction.collectAsState()
    val playlistSwipeEndAction by themeViewModel.playlistSwipeEndAction.collectAsState()
    val shortsEnabled by themeViewModel.shortsEnabled.collectAsState()
    val shortsHardBlock by themeViewModel.shortsHardBlock.collectAsState()
    val returnDislike by themeViewModel.returnDislike.collectAsState()
    val contentRegion by themeViewModel.contentRegion.collectAsState()
    val shortsHiddenActions by themeViewModel.shortsHiddenActions.collectAsState()
    val videoQualityWifi by themeViewModel.videoQualityWifi.collectAsState()
    val videoQualityMobile by themeViewModel.videoQualityMobile.collectAsState()
    val preferHdr by themeViewModel.preferHdr.collectAsState()
    val frameInterpolation by themeViewModel.frameInterpolation.collectAsState()
    val frameInterpolationMaxFps by themeViewModel.frameInterpolationMaxFps.collectAsState()
    val musicQualityWifi by themeViewModel.musicQualityWifi.collectAsState()
    val musicQualityMobile by themeViewModel.musicQualityMobile.collectAsState()
    val spotlightHome by themeViewModel.spotlightHome.collectAsState()
    val uiScale by themeViewModel.uiScale.collectAsState()
    val lyricsConfiguration by themeViewModel.lyricsConfiguration.collectAsState()
    val sponsorBlockEnabled by themeViewModel.sponsorBlockEnabled.collectAsState()
    val sponsorBlockActions by themeViewModel.sponsorBlockActions.collectAsState()
    val sponsorBlockShowOnSeekBar by themeViewModel.sponsorBlockShowOnSeekBar.collectAsState()
    val sponsorBlockNotice by themeViewModel.sponsorBlockNotice.collectAsState()
    val sponsorBlockMinDurationMs by themeViewModel.sponsorBlockMinDurationMs.collectAsState()
    val nonExpressiveNavigationBar by themeViewModel.nonExpressiveNavigationBar.collectAsState()
    val rotateWithDevice by themeViewModel.rotateWithDevice.collectAsState()
    val subscriptionSource by themeViewModel.subscriptionSource.collectAsState()
    val subscribeTarget by themeViewModel.subscribeTarget.collectAsState()
    val fastSubscriptionFeed by themeViewModel.fastSubscriptionFeed.collectAsState()
    val subscriptionRefresh by themeViewModel.subscriptionRefresh.collectAsState()
    val excludedFolders by themeViewModel.excludedFolders.collectAsState()
    val oemFixEnabled by themeViewModel.oemFixEnabled.collectAsState()
    val manualScanEnabled by themeViewModel.manualScanEnabled.collectAsState()
    val privateDownloadsEnabled by themeViewModel.privateDownloadsEnabled.collectAsState()
    val localOnlyMode by themeViewModel.localOnlyMode.collectAsState()
    val cacheEnabled by themeViewModel.cacheEnabled.collectAsState()
    val videoCacheEnabled by themeViewModel.videoCacheEnabled.collectAsState()
    val shortsCacheEnabled by themeViewModel.shortsCacheEnabled.collectAsState()
    val playbackPreloadEnabled by themeViewModel.playbackPreloadEnabled.collectAsState()
    val maxCacheSizeMb by themeViewModel.maxCacheSizeMb.collectAsState()
    val currentCacheSize by themeViewModel.currentCacheSizeBytes.collectAsState()
    val autoLoadQueue by themeViewModel.autoLoadQueue.collectAsState()
    val crossfadeEnabled by themeViewModel.crossfadeEnabled.collectAsState()
    val crossfadeAuto by themeViewModel.crossfadeAuto.collectAsState()
    val crossfadeDurationMs by themeViewModel.crossfadeDurationMs.collectAsState()
    val normalizeVolume by themeViewModel.normalizeVolume.collectAsState()
    val discordPresence by themeViewModel.discordPresence.collectAsState()
    val rememberVideoBrightness by themeViewModel.rememberVideoBrightness.collectAsState()
    val pipButtons by themeViewModel.pipButtons.collectAsState()
    val hapticsLevel by themeViewModel.hapticsLevel.collectAsState()
    val uploadNotificationsEnabled by themeViewModel.uploadNotificationsEnabled.collectAsState()

    SettingsScreen(
        initialPage = initialPage,
        currentThemeMode = themeMode,
        onThemeModeChange = { themeViewModel.setThemeMode(it) },
        amoledTheme = amoledTheme,
        onAmoledThemeToggle = { themeViewModel.setAmoledTheme(it) },
        colorPalette = colorPalette,
        onNavigateToColorPalette = onNavigateToColorPalette,
        paletteStyle = paletteStyle,
        onNavigateToSubscriptions = onNavigateToSubscriptions,
        onNavigateToNotInterested = onNavigateToNotInterested,
        onNavigateToTaste = onNavigateToTaste,
        onNavigateToBackup = onNavigateToBackup,
        onNavigateToReportBug = onNavigateToReportBug,
        onNavigateToTimeLimit = onNavigateToTimeLimit,
        loadLocalSongs = loadLocalSongs,
        onLoadLocalSongsToggle = { themeViewModel.setLoadLocalSongs(it) },
        ambientBackground = ambientBackground,
        onAmbientBackgroundToggle = { themeViewModel.setAmbientBackground(it) },
        playerArtworkColors = playerArtworkColors,
        onPlayerArtworkColorsToggle = { themeViewModel.setPlayerArtworkColors(it) },
        motionArtwork = motionArtwork,
        onMotionArtworkToggle = themeViewModel::setMotionArtwork,
        motionArtworkWifiOnly = motionArtworkWifiOnly,
        onMotionArtworkWifiOnlyToggle = themeViewModel::setMotionArtworkWifiOnly,
        motionArtworkQuality = motionArtworkQuality,
        onMotionArtworkQualityChange = themeViewModel::setMotionArtworkQuality,
        waveformSeekBar = waveformSeekBar,
        onWaveformSeekBarToggle = themeViewModel::setWaveformSeekBar,
        videoMode = videoMode,
        onVideoModeToggle = onVideoModeToggle,
        homeModeToggleEnabled = homeModeToggleEnabled,
        onHomeModeToggleChange = { themeViewModel.setHomeModeToggleEnabled(it) },
        videoHomeConfiguration = videoHomeConfiguration,
        onVideoRecommendationsEnabledChange = {
            themeViewModel.setVideoRecommendationsEnabled(it)
        },
        onVideoHomeDestinationVisibleChange = { destination, visible ->
            themeViewModel.setVideoHomeDestinationVisible(destination, visible)
        },
        onMoveVideoHomeDestination = { destination, delta ->
            themeViewModel.moveVideoHomeDestination(destination, delta)
        },
        spotlightHome = spotlightHome,
        onSpotlightHomeToggle = { themeViewModel.setSpotlightHome(it) },
        nonExpressiveNavigationBar = nonExpressiveNavigationBar,
        onNonExpressiveNavigationBarToggle = {
            themeViewModel.setNonExpressiveNavigationBar(it)
        },
        rotateWithDevice = rotateWithDevice,
        onRotateWithDeviceToggle = themeViewModel::setRotateWithDevice,
        playerStyle = playerStyle,
        onPlayerStyleChange = { themeViewModel.setPlayerStyle(it) },
        saveVideoHistory = saveVideoHistory,
        onSaveVideoHistoryToggle = { themeViewModel.setSaveVideoHistory(it) },
        saveMusicHistory = saveMusicHistory,
        onSaveMusicHistoryToggle = { themeViewModel.setSaveMusicHistory(it) },
        liveDownloadUpdates = liveDownloadUpdates,
        onLiveDownloadUpdatesToggle = { themeViewModel.setLiveDownloadUpdates(it) },
        livePlaybackUpdates = livePlaybackUpdates,
        onLivePlaybackUpdatesToggle = { themeViewModel.setLivePlaybackUpdates(it) },
        timedCommentsEnabled = timedCommentsEnabled,
        onTimedCommentsToggle = { themeViewModel.setTimedCommentsEnabled(it) },
        showRecentSearches = showRecentSearches,
        onShowRecentSearchesToggle = { themeViewModel.setShowRecentSearches(it) },
        showRelatedVideos = showRelatedVideos,
        onShowRelatedVideosToggle = { themeViewModel.setShowRelatedVideos(it) },
        inlinePreviews = inlinePreviews,
        onInlinePreviewsToggle = { themeViewModel.setInlinePreviews(it) },
        compactVideoHome = compactVideoHome,
        onCompactVideoHomeToggle = { themeViewModel.setCompactVideoHome(it) },
        playlistSwipeEnabled = playlistSwipeEnabled,
        onPlaylistSwipeEnabledToggle = { themeViewModel.setPlaylistSwipeEnabled(it) },
        playlistSwipeStartAction = playlistSwipeStartAction,
        onPlaylistSwipeStartActionChange = { themeViewModel.setPlaylistSwipeStartAction(it) },
        playlistSwipeEndAction = playlistSwipeEndAction,
        onPlaylistSwipeEndActionChange = { themeViewModel.setPlaylistSwipeEndAction(it) },
        shortsEnabled = shortsEnabled,
        onShortsEnabledToggle = { themeViewModel.setShortsEnabled(it) },
        shortsHardBlock = shortsHardBlock,
        onShortsHardBlockToggle = { themeViewModel.setShortsHardBlock(it) },
        returnDislike = returnDislike,
        onReturnDislikeToggle = { themeViewModel.setReturnDislike(it) },
        contentRegion = contentRegion,
        onContentRegionChange = { themeViewModel.setContentRegion(it) },
        shortsHiddenActions = shortsHiddenActions,
        onShortsHiddenActionsChange = { themeViewModel.setShortsHiddenActions(it) },
        videoQualityWifi = videoQualityWifi,
        onVideoQualityWifiChange = { themeViewModel.setVideoQualityWifi(it) },
        videoQualityMobile = videoQualityMobile,
        onVideoQualityMobileChange = { themeViewModel.setVideoQualityMobile(it) },
        preferHdr = preferHdr,
        onPreferHdrToggle = { themeViewModel.setPreferHdr(it) },
        frameInterpolation = frameInterpolation,
        onFrameInterpolationToggle = { themeViewModel.setFrameInterpolation(it) },
        frameInterpolationMaxFps = frameInterpolationMaxFps,
        onFrameInterpolationMaxFpsChange = { themeViewModel.setFrameInterpolationMaxFps(it) },
        musicQualityWifi = musicQualityWifi,
        onMusicQualityWifiChange = { themeViewModel.setMusicQualityWifi(it) },
        musicQualityMobile = musicQualityMobile,
        onMusicQualityMobileChange = { themeViewModel.setMusicQualityMobile(it) },
        subscriptionSource = subscriptionSource,
        onSubscriptionSourceChange = { themeViewModel.setSubscriptionSource(it) },
        subscribeTarget = subscribeTarget,
        onSubscribeTargetChange = { themeViewModel.setSubscribeTarget(it) },
        fastSubscriptionFeed = fastSubscriptionFeed,
        onFastSubscriptionFeedToggle = { themeViewModel.setFastSubscriptionFeed(it) },
        subscriptionRefresh = subscriptionRefresh,
        onSubscriptionRefreshChange = { themeViewModel.setSubscriptionRefresh(it) },
        excludedFolders = excludedFolders,
        onAddExcludedFolder = { themeViewModel.addExcludedFolder(it) },
        onRemoveExcludedFolder = { themeViewModel.removeExcludedFolder(it) },
        homeViewModel = homeViewModel,
        onLogoutClick = onLogoutClick,
        onBackClick = onBackClick,
        cacheEnabled = cacheEnabled,
        onCacheEnabledToggle = { themeViewModel.setCacheEnabled(it) },
        videoCacheEnabled = videoCacheEnabled,
        onVideoCacheEnabledToggle = { themeViewModel.setVideoCacheEnabled(it) },
        shortsCacheEnabled = shortsCacheEnabled,
        onShortsCacheEnabledToggle = { themeViewModel.setShortsCacheEnabled(it) },
        playbackPreloadEnabled = playbackPreloadEnabled,
        onPlaybackPreloadEnabledToggle = { themeViewModel.setPlaybackPreloadEnabled(it) },
        maxCacheSizeMb = maxCacheSizeMb,
        onMaxCacheSizeMbChange = { themeViewModel.setMaxCacheSizeMb(it) },
        currentCacheSize = currentCacheSize,
        onClearCacheClick = { themeViewModel.clearCacheAction() },
        onClearVideoCacheClick = {
            themeViewModel.viewModelScope.launch(Dispatchers.IO) {
                com.ivor.ivormusic.data.CacheManager.clearVideoCache(shorts = false)
            }
        },
        onClearShortsCacheClick = {
            themeViewModel.viewModelScope.launch(Dispatchers.IO) {
                com.ivor.ivormusic.data.CacheManager.clearVideoCache(shorts = true)
            }
        },
        autoLoadQueue = autoLoadQueue,
        onAutoLoadQueueToggle = { themeViewModel.setAutoLoadQueue(it) },
        crossfadeEnabled = crossfadeEnabled,
        onCrossfadeEnabledToggle = { themeViewModel.setCrossfadeEnabled(it) },
        crossfadeAuto = crossfadeAuto,
        onCrossfadeAutoChange = { themeViewModel.setCrossfadeAuto(it) },
        crossfadeDurationMs = crossfadeDurationMs,
        onCrossfadeDurationChange = { themeViewModel.setCrossfadeDuration(it) },
        normalizeVolume = normalizeVolume,
        onNormalizeVolumeToggle = { themeViewModel.setNormalizeVolume(it) },
        discordPresence = discordPresence,
        onDiscordPresenceToggle = { themeViewModel.setDiscordPresence(it) },
        rememberVideoBrightness = rememberVideoBrightness,
        onRememberVideoBrightnessToggle = { themeViewModel.setRememberVideoBrightness(it) },
        pipButtons = pipButtons,
        onPipButtonsChange = { themeViewModel.setPipButtons(it) },
        hapticsLevel = hapticsLevel,
        onHapticsLevelChange = { themeViewModel.setHapticsLevel(it) },
        uploadNotificationsEnabled = uploadNotificationsEnabled,
        onUploadNotificationsToggle = { themeViewModel.setUploadNotificationsEnabled(it) },
        oemFixEnabled = oemFixEnabled,
        onOemFixEnabledToggle = { themeViewModel.setOemFixEnabled(it) },
        manualScanEnabled = manualScanEnabled,
        onManualScanEnabledToggle = { themeViewModel.setManualScanEnabled(it) },
        privateDownloadsEnabled = privateDownloadsEnabled,
        onPrivateDownloadsEnabledToggle = {
            themeViewModel.setPrivateDownloadsEnabled(it)
        },
        onNavigateToUpdate = onNavigateToUpdate,
        onNavigateToLicenses = onNavigateToLicenses,
        localOnlyMode = localOnlyMode,
        onLocalOnlyModeToggle = { themeViewModel.setLocalOnlyMode(it) },
        uiScale = uiScale,
        onUiScaleChange = { themeViewModel.setUiScale(it) },
        lyricsConfiguration = lyricsConfiguration,
        onLyricsConfigurationChange = themeViewModel::setLyricsConfiguration,
        sponsorBlockEnabled = sponsorBlockEnabled,
        onSponsorBlockEnabledToggle = { themeViewModel.setSponsorBlockEnabled(it) },
        sponsorBlockActions = sponsorBlockActions,
        onSponsorBlockActionChange = { category, action ->
            themeViewModel.setSponsorBlockAction(category, action)
        },
        onResetSponsorBlockActions = { themeViewModel.resetSponsorBlockActions() },
        sponsorBlockShowOnSeekBar = sponsorBlockShowOnSeekBar,
        onSponsorBlockShowOnSeekBarToggle = {
            themeViewModel.setSponsorBlockShowOnSeekBar(it)
        },
        sponsorBlockNotice = sponsorBlockNotice,
        onSponsorBlockNoticeToggle = { themeViewModel.setSponsorBlockNotice(it) },
        sponsorBlockMinDurationMs = sponsorBlockMinDurationMs,
        onSponsorBlockMinDurationChange = {
            themeViewModel.setSponsorBlockMinDurationMs(it)
        },
    )
}

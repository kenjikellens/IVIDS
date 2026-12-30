package com.kenjigames.ivids.home.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Explicit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.home.CatalogSettingsTarget
import com.kenjigames.ivids.home.HomeLayout

/** Active modal dialog route within [SettingsScreen]. */
internal enum class SettingsModalRoute {
    Language,
    AccentColor,
    DelayAction,
    AdultContent,
    DataSaver,
    SourceOrder,
    PlayerProviders,
    DebridConfig,
    M3uPlaylists,
    UpdateMode,
    CheckUpdates,
    AppInfo
}

/** Active Phone drill-down category sub-screen within [SettingsScreen]. */
internal enum class PhoneCategorySubscreen {
    Appearance,
    PlaybackSources,
    Updates
}

/** Remember-safe UI navigation state holding the active modal and Phone sub-screen for [SettingsScreen]. */
class SettingsUiState {
    /** Currently visible modal dialog or bottom sheet route, or `null` when closed. */
    internal var activeModal by mutableStateOf<SettingsModalRoute?>(null)
        private set

    /** Currently visible Phone category drill-down page, or `null` at the root directory. */
    internal var phoneSubscreen by mutableStateOf<PhoneCategorySubscreen?>(null)
        private set

    /** Whether a settings modal dialog or bottom sheet is currently open. */
    val hasActiveModal: Boolean get() = activeModal != null

    /** Whether a Phone category drill-down sub-screen is currently open. */
    val hasPhoneSubscreen: Boolean get() = phoneSubscreen != null

    /** Opens [route] as the active modal dialog or bottom sheet. */
    internal fun openModal(route: SettingsModalRoute) {
        activeModal = route
    }

    /** Dismisses any open modal dialog or bottom sheet. */
    internal fun dismissModal() {
        activeModal = null
    }

    /** Navigates into [subscreen] inside the Phone settings layout. */
    internal fun openSubscreen(subscreen: PhoneCategorySubscreen) {
        phoneSubscreen = subscreen
    }

    /** Applies an external [CatalogSettingsTarget] deep-link route into modal or sub-screen state. */
    internal fun applyTarget(target: CatalogSettingsTarget?) {
        when (target) {
            CatalogSettingsTarget.Language -> activeModal = SettingsModalRoute.Language
            CatalogSettingsTarget.Appearance -> phoneSubscreen = PhoneCategorySubscreen.Appearance
            CatalogSettingsTarget.ResponseDelay -> activeModal = SettingsModalRoute.DelayAction
            CatalogSettingsTarget.AdultContent -> activeModal = SettingsModalRoute.AdultContent
            CatalogSettingsTarget.DataSaver -> activeModal = SettingsModalRoute.DataSaver
            CatalogSettingsTarget.PlaybackSources -> phoneSubscreen = PhoneCategorySubscreen.PlaybackSources
            CatalogSettingsTarget.LiveTvPlaylists -> activeModal = SettingsModalRoute.M3uPlaylists
            CatalogSettingsTarget.Updates -> phoneSubscreen = PhoneCategorySubscreen.Updates
            CatalogSettingsTarget.AppInfo -> activeModal = SettingsModalRoute.AppInfo
            null -> Unit
        }
    }

    /** Pops an active modal first, then an active Phone sub-screen, returning `true` when handled. */
    fun handleBack(): Boolean = when {
        activeModal != null -> {
            activeModal = null
            true
        }
        phoneSubscreen != null -> {
            phoneSubscreen = null
            true
        }
        else -> false
    }
}

/** Multi-platform Settings screen rendering the YouTube-style Phone layout and 5-card Desktop/TV layout. */
class SettingsScreen(
    private val controller: SettingsController,
    private val layout: HomeLayout,
    private val updateClient: AppUpdateClient? = null,
    private val ownsUpdateClient: Boolean = updateClient == null,
    private val initialTarget: CatalogSettingsTarget? = null,
    private val onOpenDownloadUrl: ((AppRelease, ReleaseAsset?) -> Unit)? = null,
    private val onBack: () -> Unit = {},
    private val showHeader: Boolean = true,
    private val uiState: SettingsUiState? = null
) {
    private val ownState: SettingsUiState =
        uiState ?: SettingsUiState().apply { applyTarget(initialTarget) }

    /** Pops any open modal first, then any Phone sub-screen, returning `true` if handled and `false` otherwise. */
    fun handleBack(): Boolean = (uiState ?: ownState).handleBack()

    /** Renders the responsive Settings view, Phone category sub-screens, and active modal dialogs/sheets. */
    @Composable
    fun Content() {
        val accentColor = SettingsPalette.parseAccent(controller.accentColorHex)
        val palette = remember(layout, accentColor) { SettingsPalette(layout, accentColor) }
        val activeState = uiState ?: remember { ownState }
        val managedUpdateClient = if (updateClient == null) remember { AppUpdateClient() } else null
        val activeUpdateClient = updateClient ?: managedUpdateClient!!

        LaunchedEffect(activeState, initialTarget) {
            activeState.applyTarget(initialTarget)
        }

        DisposableEffect(activeUpdateClient, ownsUpdateClient) {
            onDispose {
                if (ownsUpdateClient) activeUpdateClient.close()
            }
        }

        /** Dismisses any open modal or Phone sub-screen before delegating root back navigation to [onBack]. */
        fun navigateBack() {
            if (!activeState.handleBack()) onBack()
        }

        Box(
            Modifier
                .fillMaxSize()
                .background(palette.background)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        (event.key == Key.Escape || event.key == Key.Back)
                    ) {
                        navigateBack()
                        true
                    } else false
                }
        ) {
            if (palette.isPhone) {
                PhoneLayout(
                    palette = palette,
                    subscreen = activeState.phoneSubscreen,
                    onOpenSubscreen = { activeState.openSubscreen(it) },
                    onOpenModal = { activeState.openModal(it) },
                    onBack = ::navigateBack
                )
            } else {
                DesktopTvLayout(
                    palette = palette,
                    onOpenModal = { activeState.openModal(it) },
                    onBack = ::navigateBack
                )
            }

            ActiveModal(
                route = activeState.activeModal,
                updateClient = activeUpdateClient,
                palette = palette,
                onSwitchRoute = { activeState.openModal(it) },
                onDismiss = { activeState.dismissModal() }
            )
        }
    }

    /** Renders the Phone settings layout with a top app bar and animated transitions into category sub-screens. */
    @Composable
    private fun PhoneLayout(
        palette: SettingsPalette,
        subscreen: PhoneCategorySubscreen?,
        onOpenSubscreen: (PhoneCategorySubscreen) -> Unit,
        onOpenModal: (SettingsModalRoute) -> Unit,
        onBack: () -> Unit
    ) {
        val headerTitle = when (subscreen) {
            PhoneCategorySubscreen.Appearance -> controller.text("settings.appearance", "Appearance")
            PhoneCategorySubscreen.PlaybackSources -> controller.text("settings.playbackSourcesMobile", "Playback Sources")
            PhoneCategorySubscreen.Updates -> controller.text("settings.updates", "App Updates")
            null -> controller.text("settings.title", "Settings")
        }
        Column(Modifier.fillMaxSize()) {
            if (showHeader || subscreen != null) {
                ScreenHeader(title = headerTitle, palette = palette, onBack = onBack)
                HorizontalDivider(color = palette.divider)
            }
            AnimatedContent(
                targetState = subscreen,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                transitionSpec = {
                    val entering = initialState == null && targetState != null
                    val leaving = initialState != null && targetState == null
                    when {
                        entering ->
                            (slideInHorizontally(tween(220)) { it / 3 } + fadeIn(tween(200))) togetherWith
                                (slideOutHorizontally(tween(180)) { -it / 4 } + fadeOut(tween(160)))
                        leaving ->
                            (slideInHorizontally(tween(220)) { -it / 4 } + fadeIn(tween(200))) togetherWith
                                (slideOutHorizontally(tween(180)) { it / 3 } + fadeOut(tween(160)))
                        else -> fadeIn(tween(180)) togetherWith fadeOut(tween(150))
                    }
                },
                label = "PhoneSettingsSubscreen"
            ) { currentSubscreen ->
                when (currentSubscreen) {
                    null -> PhoneDirectoryList(palette, onOpenSubscreen, onOpenModal)
                    PhoneCategorySubscreen.Appearance -> PhoneAppearanceSubscreen(palette, onOpenModal)
                    PhoneCategorySubscreen.PlaybackSources -> PhonePlaybackSubscreen(palette, onOpenModal)
                    PhoneCategorySubscreen.Updates -> PhoneUpdatesSubscreen(palette, onOpenModal)
                }
            }
        }
    }

    /** Renders the flat 9-category YouTube-style directory with leading icons, value summaries, and group dividers. */
    @Composable
    private fun PhoneDirectoryList(
        palette: SettingsPalette,
        onOpenSubscreen: (PhoneCategorySubscreen) -> Unit,
        onOpenModal: (SettingsModalRoute) -> Unit
    ) {
        val entries = CatalogSettingsTarget.entries
        val groupBreaks = setOf(
            CatalogSettingsTarget.ResponseDelay,
            CatalogSettingsTarget.DataSaver,
            CatalogSettingsTarget.LiveTvPlaylists
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            itemsIndexed(entries, key = { _, item -> item.id }) { index, target ->
                val isGroupEnd = target in groupBreaks && index < entries.lastIndex
                SettingsTouchRow(
                    title = controller.text(target.labelKey, target.fallback),
                    leadingIcon = iconForTarget(target),
                    subtitle = summaryForTarget(target),
                    palette = palette,
                    showDivider = !isGroupEnd && index < entries.lastIndex,
                    onClick = {
                        when (target) {
                            CatalogSettingsTarget.Language -> onOpenModal(SettingsModalRoute.Language)
                            CatalogSettingsTarget.Appearance -> onOpenSubscreen(PhoneCategorySubscreen.Appearance)
                            CatalogSettingsTarget.ResponseDelay -> onOpenModal(SettingsModalRoute.DelayAction)
                            CatalogSettingsTarget.AdultContent -> onOpenModal(SettingsModalRoute.AdultContent)
                            CatalogSettingsTarget.DataSaver -> onOpenModal(SettingsModalRoute.DataSaver)
                            CatalogSettingsTarget.PlaybackSources -> onOpenSubscreen(PhoneCategorySubscreen.PlaybackSources)
                            CatalogSettingsTarget.LiveTvPlaylists -> onOpenModal(SettingsModalRoute.M3uPlaylists)
                            CatalogSettingsTarget.Updates -> onOpenSubscreen(PhoneCategorySubscreen.Updates)
                            CatalogSettingsTarget.AppInfo -> onOpenModal(SettingsModalRoute.AppInfo)
                        }
                    }
                )
                if (isGroupEnd) {
                    HorizontalDivider(color = palette.divider)
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(color = palette.divider)
                }
            }
        }
    }

    /** Renders the Phone Appearance drill-down page with circular UI scale steppers and accent color row. */
    @Composable
    private fun PhoneAppearanceSubscreen(
        palette: SettingsPalette,
        onOpenModal: (SettingsModalRoute) -> Unit
    ) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Icon(Icons.Outlined.ZoomIn, null, tint = Color.White.copy(alpha = 0.78f), modifier = Modifier.size(22.dp))
                    Text(
                        controller.text("settings.uiScale", "UI Scale"),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    UiScaleControls(palette)
                }
                HorizontalDivider(color = palette.divider)
            }
            item {
                SettingsTouchRow(
                    title = controller.text("settings.accentColor", "Accent Color"),
                    leadingIcon = Icons.Outlined.Palette,
                    subtitle = controller.accentColorHex,
                    palette = palette,
                    onClick = { onOpenModal(SettingsModalRoute.AccentColor) }
                )
            }
        }
    }

    /** Renders the Phone Playback Sources drill-down page for priority order, embed servers, and Debrid settings. */
    @Composable
    private fun PhonePlaybackSubscreen(
        palette: SettingsPalette,
        onOpenModal: (SettingsModalRoute) -> Unit
    ) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                SettingsTouchRow(
                    title = controller.text("settings.sourceOrder", "Playback Order"),
                    leadingIcon = Icons.Outlined.SwapVert,
                    subtitle = activeSourceOrderLabel(),
                    palette = palette,
                    onClick = { onOpenModal(SettingsModalRoute.SourceOrder) }
                )
            }
            item {
                SettingsTouchRow(
                    title = controller.text("settings.playerProvider", "Player Provider"),
                    leadingIcon = Icons.Outlined.PlayCircle,
                    subtitle = serversCountLabel(),
                    palette = palette,
                    onClick = { onOpenModal(SettingsModalRoute.PlayerProviders) }
                )
            }
            item {
                SettingsTouchRow(
                    title = controller.text("settings.debridConfig", "Debrid & Stremio"),
                    leadingIcon = Icons.Outlined.Key,
                    subtitle = debridStatusLabel(),
                    palette = palette,
                    onClick = { onOpenModal(SettingsModalRoute.DebridConfig) }
                )
            }
        }
    }

    /** Renders the Phone App Updates drill-down page with update mode selection and manual update check. */
    @Composable
    private fun PhoneUpdatesSubscreen(
        palette: SettingsPalette,
        onOpenModal: (SettingsModalRoute) -> Unit
    ) {
        val mode = controller.globalSettings.updateMode
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                SettingsTouchRow(
                    title = controller.text("settings.updateMode", "Update Mode"),
                    leadingIcon = Icons.Outlined.SystemUpdate,
                    subtitle = updateModeLabel(mode),
                    palette = palette,
                    onClick = { onOpenModal(SettingsModalRoute.UpdateMode) }
                )
            }
            if (mode == "manual" || mode == "advanced") {
                item {
                    SettingsTouchRow(
                        title = controller.text("settings.checkNow", "Check for Updates"),
                        leadingIcon = Icons.Outlined.Info,
                        subtitle = if (mode == "advanced") {
                            controller.text("settings.devConsoleDesc", "Explore bleeding-edge branch builds and release deployments")
                        } else {
                            controller.text("settings.checkNowDesc", "Manually search for new app versions")
                        },
                        palette = palette,
                        onClick = { onOpenModal(SettingsModalRoute.CheckUpdates) }
                    )
                }
            }
        }
    }

    /** Renders the 5-card rounded settings layout with D-pad focus borders for Desktop and Television. */
    @Composable
    private fun DesktopTvLayout(
        palette: SettingsPalette,
        onOpenModal: (SettingsModalRoute) -> Unit,
        onBack: () -> Unit
    ) {
        val updateMode = controller.globalSettings.updateMode
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 1060.dp).fillMaxSize(),
                contentPadding = PaddingValues(
                    horizontal = if (palette.isTv) 36.dp else 28.dp,
                    vertical = if (palette.isTv) 28.dp else 20.dp
                ),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                if (showHeader) {
                    item {
                        ScreenHeader(
                            title = controller.text("settings.title", "Settings"),
                            palette = palette,
                            onBack = onBack
                        )
                        HorizontalDivider(color = Color.White.copy(alpha = 0.08f), modifier = Modifier.padding(top = 14.dp))
                    }
                }
                item {
                    SettingsSectionCard(
                        title = controller.text("settings.appearanceInput", "General & Appearance"),
                        icon = Icons.Outlined.Settings,
                        palette = palette
                    ) {
                        SettingsControlRow(
                            title = controller.text("settings.language", "Language"),
                            palette = palette
                        ) {
                            Text(activeLanguageLabel(), color = palette.mutedText, fontSize = 14.sp)
                            EditTriggerButton(
                                contentDescription = controller.text("settings.language", "Language"),
                                palette = palette,
                                onClick = { onOpenModal(SettingsModalRoute.Language) }
                            )
                        }
                        SettingsControlRow(
                            title = controller.text("settings.uiScale", "UI Scale"),
                            palette = palette
                        ) {
                            UiScaleControls(palette)
                        }
                        SettingsControlRow(
                            title = controller.text("settings.accentColor", "Accent Color"),
                            palette = palette
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = palette.accent,
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                                modifier = Modifier.size(24.dp)
                            ) {}
                            EditTriggerButton(
                                contentDescription = controller.text("settings.accentColor", "Accent Color"),
                                palette = palette,
                                onClick = { onOpenModal(SettingsModalRoute.AccentColor) }
                            )
                        }
                        SettingsControlRow(
                            title = controller.text("settings.delayAction", "Response Delay"),
                            description = controller.text("settings.delayActionDesc", "Add a delay to button and navigation press actions"),
                            palette = palette
                        ) {
                            Text("${controller.globalSettings.delayAction}ms", color = palette.mutedText, fontSize = 14.sp)
                            EditTriggerButton(
                                contentDescription = controller.text("settings.delayAction", "Response Delay"),
                                palette = palette,
                                onClick = { onOpenModal(SettingsModalRoute.DelayAction) }
                            )
                        }
                    }
                }
                item {
                    SettingsSectionCard(
                        title = controller.text("settings.contentData", "Content & Data"),
                        icon = Icons.Outlined.Movie,
                        palette = palette
                    ) {
                        SettingsControlRow(
                            title = controller.text("settings.adultContent", "Adult Content"),
                            description = controller.text("settings.adultContentDesc", "Show adult content in browsing and search results"),
                            palette = palette
                        ) {
                            FocusableSwitch(
                                checked = controller.profileSnapshot.settings.includeAdult,
                                palette = palette,
                                onCheckedChange = { controller.updateAdultContent(it) }
                            )
                        }
                        SettingsControlRow(
                            title = controller.text("settings.dataSaver", "Data Saver / Slow Internet"),
                            description = controller.text("settings.dataSaverDesc", "Load lower quality photos and reduce network activity"),
                            palette = palette
                        ) {
                            FocusableSwitch(
                                checked = controller.profileSnapshot.settings.dataSaver,
                                palette = palette,
                                onCheckedChange = { controller.updateDataSaver(it) }
                            )
                        }
                    }
                }
                item {
                    SettingsSectionCard(
                        title = controller.text("settings.playbackSources", "Playback & Sources"),
                        icon = Icons.Outlined.PlayArrow,
                        palette = palette
                    ) {
                        SettingsControlRow(
                            title = controller.text("settings.sourceOrder", "Playback Order"),
                            description = controller.text("settings.sourceOrderDesc", "Choose priority order between servers and Debrid"),
                            palette = palette
                        ) {
                            Text(activeSourceOrderLabel(), color = palette.mutedText, fontSize = 14.sp)
                            EditTriggerButton(
                                contentDescription = controller.text("settings.sourceOrder", "Playback Order"),
                                palette = palette,
                                onClick = { onOpenModal(SettingsModalRoute.SourceOrder) }
                            )
                        }
                        SettingsControlRow(
                            title = controller.text("settings.playerProvider", "Player Provider"),
                            description = controller.text("settings.playerProviderDesc", "Configure the embed endpoint used by the movie and series player"),
                            palette = palette
                        ) {
                            Text(serversCountLabel(), color = palette.mutedText, fontSize = 14.sp)
                            EditTriggerButton(
                                contentDescription = controller.text("settings.playerProvider", "Player Provider"),
                                palette = palette,
                                onClick = { onOpenModal(SettingsModalRoute.PlayerProviders) }
                            )
                        }
                        SettingsControlRow(
                            title = controller.text("settings.debridConfig", "Debrid & Stremio"),
                            description = controller.text("settings.debridConfigDesc", "Configure Real-Debrid API key and free HTTP addon URL"),
                            palette = palette
                        ) {
                            Text(debridStatusLabel(), color = palette.mutedText, fontSize = 14.sp)
                            EditTriggerButton(
                                contentDescription = controller.text("settings.debridConfig", "Debrid & Stremio"),
                                palette = palette,
                                onClick = { onOpenModal(SettingsModalRoute.DebridConfig) }
                            )
                        }
                    }
                }
                item {
                    SettingsSectionCard(
                        title = controller.text("nav.livetv", "Live TV"),
                        icon = Icons.Outlined.LiveTv,
                        palette = palette
                    ) {
                        SettingsControlRow(
                            title = controller.text("settings_livetv.playlistSettings", "Live TV Playlists"),
                            description = controller.text("settings_livetv.m3uUrlDesc", "Enter the URL of your IPTV playlist (.m3u)"),
                            palette = palette
                        ) {
                            Text(playlistsCountLabel(), color = palette.mutedText, fontSize = 14.sp)
                            EditTriggerButton(
                                contentDescription = controller.text("settings_livetv.playlistSettings", "Live TV Playlists"),
                                palette = palette,
                                onClick = { onOpenModal(SettingsModalRoute.M3uPlaylists) }
                            )
                        }
                    }
                }
                item {
                    SettingsSectionCard(
                        title = controller.text("settings.updatesAbout", "Updates & About"),
                        icon = Icons.Outlined.Info,
                        palette = palette
                    ) {
                        SettingsControlRow(
                            title = controller.text("settings.updateMode", "Update Mode"),
                            palette = palette
                        ) {
                            Text(updateModeLabel(updateMode), color = palette.mutedText, fontSize = 14.sp)
                            EditTriggerButton(
                                contentDescription = controller.text("settings.updateMode", "Update Mode"),
                                palette = palette,
                                onClick = { onOpenModal(SettingsModalRoute.UpdateMode) }
                            )
                        }
                        if (updateMode == "manual" || updateMode == "advanced") {
                            SettingsControlRow(
                                title = controller.text("settings.checkNow", "Check for Updates"),
                                description = if (updateMode == "advanced") {
                                    controller.text("settings.devConsoleDesc", "Explore bleeding-edge branch builds and release deployments")
                                } else {
                                    controller.text("settings.checkNowDesc", "Manually search for new app versions")
                                },
                                palette = palette
                            ) {
                                ForwardTriggerButton(
                                    contentDescription = controller.text("settings.checkNow", "Check for Updates"),
                                    palette = palette,
                                    onClick = { onOpenModal(SettingsModalRoute.CheckUpdates) }
                                )
                            }
                        }
                        SettingsControlRow(
                            title = controller.text("settings.appInfo", "App Info"),
                            description = controller.text("settings.appInfoDesc", "View app version, system info, and changelog"),
                            palette = palette
                        ) {
                            ForwardTriggerButton(
                                contentDescription = controller.text("settings.appInfo", "App Info"),
                                palette = palette,
                                onClick = { onOpenModal(SettingsModalRoute.AppInfo) }
                            )
                        }
                    }
                }
            }
        }
    }

    /** Renders the top settings header bar containing the back button and screen title. */
    @Composable
    private fun ScreenHeader(
        title: String,
        palette: SettingsPalette,
        onBack: () -> Unit
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = if (palette.isPhone) 56.dp else 48.dp)
                .padding(
                    horizontal = if (palette.isPhone) 8.dp else 0.dp,
                    vertical = if (palette.isPhone) 6.dp else 4.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingsIconButton(
                onClick = onBack,
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = controller.text("details.back", "Back"),
                palette = palette,
                containerColor = if (palette.isPhone) Color.Transparent else palette.controlSurface,
                size = if (palette.isPhone) 44.dp else 40.dp
            )
            Text(
                title,
                color = Color.White,
                fontSize = if (palette.isTv) 32.sp else if (palette.isPhone) 19.sp else 26.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }

    /** Renders `-`, percentage label, and `+` stepper buttons sized for Phone circles or Desktop/TV squares. */
    @Composable
    private fun UiScaleControls(palette: SettingsPalette) {
        val buttonShape = if (palette.isPhone) CircleShape else RoundedCornerShape(8.dp)
        val buttonSize = if (palette.isPhone) 44.dp else 38.dp
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingsButton(
                onClick = { controller.adjustUiScale(-0.1) },
                palette = palette,
                shape = buttonShape,
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.size(buttonSize)
            ) {
                Text("-", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
            Text(
                controller.uiScalePercentLabel(),
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                modifier = Modifier.widthIn(min = 44.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            SettingsButton(
                onClick = { controller.adjustUiScale(0.1) },
                palette = palette,
                shape = buttonShape,
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.size(buttonSize)
            ) {
                Text("+", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
        }
    }

    /** Renders the `38.dp` square edit trigger button matching `.btn--square` in `global.css`. */
    @Composable
    private fun EditTriggerButton(
        contentDescription: String,
        palette: SettingsPalette,
        onClick: () -> Unit
    ) {
        SettingsIconButton(
            onClick = onClick,
            icon = Icons.Outlined.Edit,
            contentDescription = contentDescription,
            palette = palette,
            shape = RoundedCornerShape(8.dp),
            size = 38.dp
        )
    }

    /** Renders the `38.dp` square forward arrow trigger button for update checks and app info. */
    @Composable
    private fun ForwardTriggerButton(
        contentDescription: String,
        palette: SettingsPalette,
        onClick: () -> Unit
    ) {
        SettingsIconButton(
            onClick = onClick,
            icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = contentDescription,
            palette = palette,
            shape = RoundedCornerShape(8.dp),
            size = 38.dp
        )
    }

    /** Renders a switch wrapped in a hoverable and D-pad focusable surface with animated border on Desktop/TV. */
    @Composable
    private fun FocusableSwitch(
        checked: Boolean,
        palette: SettingsPalette,
        onCheckedChange: (Boolean) -> Unit
    ) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        val highlighted = (focused || hovered) && !palette.isPhone
        val borderColor by animateColorAsState(
            targetValue = when {
                focused && !palette.isPhone -> Color.White
                hovered && !palette.isPhone -> Color.White.copy(alpha = 0.72f)
                else -> Color.Transparent
            },
            animationSpec = tween(150),
            label = "FocusableSwitchBorder"
        )
        val containerColor by animateColorAsState(
            targetValue = if (highlighted) Color.White.copy(alpha = 0.08f) else Color.Transparent,
            animationSpec = tween(150),
            label = "FocusableSwitchContainer"
        )
        Surface(
            onClick = { onCheckedChange(!checked) },
            shape = RoundedCornerShape(24.dp),
            color = containerColor,
            border = if (borderColor.alpha > 0.01f) BorderStroke(2.dp, borderColor) else null,
            interactionSource = hoverInteraction,
            modifier = Modifier
                .hoverable(hoverInteraction)
                .onFocusChanged { focused = it.isFocused }
        ) {
            Switch(
                checked = checked,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = palette.accent,
                    uncheckedThumbColor = Color(0xffcccccc),
                    uncheckedTrackColor = palette.controlSurface
                ),
                modifier = Modifier.padding(4.dp)
            )
        }
    }

    /** Animates modal visibility and dispatches the active [SettingsModalRoute] to its dedicated dialog class. */
    @Composable
    private fun ActiveModal(
        route: SettingsModalRoute?,
        updateClient: AppUpdateClient,
        palette: SettingsPalette,
        onSwitchRoute: (SettingsModalRoute) -> Unit,
        onDismiss: () -> Unit
    ) {
        var lastRoute by remember { mutableStateOf<SettingsModalRoute?>(null) }
        if (route != null) lastRoute = route
        AnimatedVisibility(
            visible = route != null,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(120))
        ) {
            val activeRoute = route ?: lastRoute ?: return@AnimatedVisibility
            when (activeRoute) {
                SettingsModalRoute.Language -> LanguagePickerDialog(controller, palette, onDismiss).Content()
                SettingsModalRoute.AccentColor -> AccentColorDialog(controller, palette, onDismiss).Content()
                SettingsModalRoute.DelayAction -> DelayActionDialog(controller, palette, onDismiss).Content()
                SettingsModalRoute.AdultContent -> AdultContentDialog(controller, palette, onDismiss).Content()
                SettingsModalRoute.DataSaver -> DataSaverDialog(controller, palette, onDismiss).Content()
                SettingsModalRoute.SourceOrder -> SourceOrderDialog(controller, palette, onDismiss).Content()
                SettingsModalRoute.PlayerProviders -> SourceListEditorDialog(SourceListMode.PlayerProviders, controller, palette, onDismiss).Content()
                SettingsModalRoute.DebridConfig -> DebridConfigDialog(controller, palette, onDismiss).Content()
                SettingsModalRoute.M3uPlaylists -> SourceListEditorDialog(SourceListMode.M3uPlaylists, controller, palette, onDismiss).Content()
                SettingsModalRoute.UpdateMode -> UpdateSettingsDialog(UpdateDialogSection.ModeSelector, controller, updateClient, palette, onOpenDownloadUrl, onDismiss).Content()
                SettingsModalRoute.CheckUpdates -> UpdateSettingsDialog(UpdateDialogSection.CheckAndReleases, controller, updateClient, palette, onOpenDownloadUrl, onDismiss).Content()
                SettingsModalRoute.AppInfo -> AppInfoDialog(
                    controller = controller,
                    palette = palette,
                    onOpenChangelog = { onSwitchRoute(SettingsModalRoute.CheckUpdates) },
                    onDismiss = onDismiss
                ).Content()
            }
        }
    }

    /** Maps each Phone settings category to a subtle Material outlined icon. */
    private fun iconForTarget(target: CatalogSettingsTarget): ImageVector = when (target) {
        CatalogSettingsTarget.Language -> Icons.Outlined.Language
        CatalogSettingsTarget.Appearance -> Icons.Outlined.Palette
        CatalogSettingsTarget.ResponseDelay -> Icons.Outlined.Speed
        CatalogSettingsTarget.AdultContent -> Icons.Outlined.Explicit
        CatalogSettingsTarget.DataSaver -> Icons.Outlined.DataUsage
        CatalogSettingsTarget.PlaybackSources -> Icons.Outlined.PlayCircle
        CatalogSettingsTarget.LiveTvPlaylists -> Icons.Outlined.LiveTv
        CatalogSettingsTarget.Updates -> Icons.Outlined.SystemUpdate
        CatalogSettingsTarget.AppInfo -> Icons.Outlined.Info
    }

    /** Resolves the native display name for the active language code. */
    private fun activeLanguageLabel(): String {
        val code = controller.globalSettings.language
        return I18nCatalog.AVAILABLE_LANGUAGES.firstOrNull {
            it.code.equals(code, ignoreCase = true)
        }?.nativeName ?: code
    }

    /** Resolves the display label for the highest-priority playback source tier. */
    private fun activeSourceOrderLabel(): String {
        val first = controller.profileSnapshot.settings.playbackSourceOrder.firstOrNull() ?: "direct_http"
        return controller.tierLabel(first)
    }

    /** Formats the configured player provider server count using `settings.serversCount`. */
    private fun serversCountLabel(): String =
        controller.format(
            "settings.serversCount",
            "{count} Servers",
            "count" to controller.profileSnapshot.settings.playerProviders.size.toString()
        )

    /** Formats the configured M3U playlist count using `settings.playlistsCount`. */
    private fun playlistsCountLabel(): String =
        controller.format(
            "settings.playlistsCount",
            "{count} Playlists",
            "count" to controller.profileSnapshot.settings.m3uPlaylists.size.toString()
        )

    /** Resolves the localized readiness summary for Real-Debrid and `.env` backup configuration. */
    private fun debridStatusLabel(): String {
        val snap = controller.profileSnapshot
        return when {
            snap.apiKeyConfigured -> controller.text("settings.debridConfigured", "Configured")
            snap.envBackupAvailable -> controller.text("settings.debridEnvReady", ".env Backup")
            else -> controller.text("settings.debridNotConfigured", "Not set")
        }
    }

    /** Resolves the localized label for an update mode identifier (`auto`, `manual`, `advanced`, `none`). */
    private fun updateModeLabel(mode: String): String =
        controller.text("settings.mode.$mode", mode)

    /** Produces the compact summary subtitle shown under each Phone category row. */
    private fun summaryForTarget(target: CatalogSettingsTarget): String? = when (target) {
        CatalogSettingsTarget.Language -> activeLanguageLabel()
        CatalogSettingsTarget.Appearance -> "${controller.uiScalePercentLabel()} · ${controller.accentColorHex}"
        CatalogSettingsTarget.ResponseDelay -> "${controller.globalSettings.delayAction}ms"
        CatalogSettingsTarget.AdultContent -> if (controller.profileSnapshot.settings.includeAdult) {
            controller.text("settings.adultContentOn", "On")
        } else {
            controller.text("settings.adultContentOff", "Off")
        }
        CatalogSettingsTarget.DataSaver -> if (controller.profileSnapshot.settings.dataSaver) {
            controller.text("settings.adultContentOn", "On")
        } else {
            controller.text("settings.adultContentOff", "Off")
        }
        CatalogSettingsTarget.PlaybackSources -> activeSourceOrderLabel()
        CatalogSettingsTarget.LiveTvPlaylists -> playlistsCountLabel()
        CatalogSettingsTarget.Updates -> updateModeLabel(controller.globalSettings.updateMode)
        CatalogSettingsTarget.AppInfo -> controller.installedVersion
    }
}

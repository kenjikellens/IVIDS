package com.kenjigames.ivids.home.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kenjigames.ivids.home.HomeLayout

/** Palette and responsive spacing tokens derived from the active [HomeLayout] and accent color. */
internal data class SettingsPalette(
    val layout: HomeLayout,
    val accent: Color
) {
    val isPhone: Boolean get() = layout == HomeLayout.Phone
    val isTv: Boolean get() = layout == HomeLayout.Television
    val background: Color get() = if (isPhone) Color(0xff090909) else Color(0xff101010)
    val sectionSurface: Color get() = Color(0xff171717)
    val controlSurface: Color get() = Color(0xff222222)
    val dialogSurface: Color get() = Color(0xff151515)
    val divider: Color get() = Color.White.copy(alpha = 0.09f)
    val mutedText: Color get() = Color(0xffa3a3a3)
    val warningBg: Color get() = Color(0x33ff9800)
    val warningText: Color get() = Color(0xffffcc80)
    val dangerBg: Color get() = Color(0xffb92b23)
    val focusBorder: BorderStroke get() = BorderStroke(2.dp, Color.White)

    companion object {
        /** Parses a `#RRGGBB` hex string into a Compose [Color], defaulting to IVIDS green. */
        fun parseAccent(hex: String): Color =
            hex.trim().removePrefix("#").takeIf { it.length == 6 }
                ?.toIntOrNull(16)?.let { Color(it or 0xff000000.toInt()) } ?: Color(0xff46d369)
    }
}

/** Shared button component that renders white `2.dp` D-pad focus outlines on Desktop and TV. */
@Composable
internal fun SettingsButton(
    onClick: () -> Unit,
    palette: SettingsPalette,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(8.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val container = when {
        primary && palette.isPhone -> Color.White
        primary -> palette.accent.copy(alpha = if (focused) 0.42f else 0.28f)
        focused && !palette.isPhone -> Color.White.copy(alpha = 0.16f)
        else -> palette.controlSurface
    }
    val contentColor = if (primary && palette.isPhone) Color(0xff090909) else Color.White
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        border = if (focused && !palette.isPhone) palette.focusBorder else null,
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = contentColor,
            disabledContainerColor = palette.controlSurface.copy(alpha = 0.5f),
            disabledContentColor = palette.mutedText
        ),
        contentPadding = contentPadding,
        modifier = modifier.onFocusChanged { focused = it.isFocused },
        content = content
    )
}

/** Circular icon button with a `2.dp` white D-pad focus outline on Desktop and Television. */
@Composable
internal fun SettingsIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    palette: SettingsPalette,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    containerColor: Color = palette.controlSurface,
    size: Dp = 40.dp
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (focused && !palette.isPhone) Color.White.copy(alpha = 0.18f) else containerColor,
        border = if (focused && !palette.isPhone) palette.focusBorder else null,
        modifier = modifier.size(size).onFocusChanged { focused = it.isFocused }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(20.dp))
        }
    }
}

/** Rounded category card container used on Desktop and Television settings screens. */
@Composable
internal fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    palette: SettingsPalette,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.sectionSurface,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(icon, null, tint = palette.accent, modifier = Modifier.size(20.dp))
                Text(
                    title,
                    color = Color.White,
                    fontSize = if (palette.isTv) 20.sp else 17.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            HorizontalDivider(color = palette.divider)
            content()
        }
    }
}

/** One setting row displaying a title, optional description, and trailing control slot. */
@Composable
internal fun SettingsControlRow(
    title: String,
    palette: SettingsPalette,
    description: String? = null,
    onRowClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit
) {
    val rowModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 52.dp)
        .then(if (onRowClick != null) Modifier.clickable(onClick = onRowClick) else Modifier)
        .padding(vertical = 6.dp)
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                color = Color.White,
                fontSize = if (palette.isTv) 17.sp else 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!description.isNullOrBlank()) {
                Text(
                    description,
                    color = palette.mutedText,
                    fontSize = if (palette.isTv) 14.sp else 13.sp,
                    lineHeight = 18.sp
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = trailing
        )
    }
}

/** Flat touch navigation row with trailing chevron and bottom divider for Phone settings menus. */
@Composable
internal fun SettingsTouchRow(
    title: String,
    palette: SettingsPalette,
    subtitle: String? = null,
    onClick: () -> Unit
) {
    Surface(onClick = onClick, color = Color.Transparent, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = Color.White, style = MaterialTheme.typography.bodyLarge)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, color = palette.mutedText, style = MaterialTheme.typography.bodySmall)
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = palette.mutedText)
        }
    }
    HorizontalDivider(color = palette.divider)
}

/** Selectable option row or card supporting checkmark indicator and Desktop/TV focus outline. */
@Composable
internal fun SettingsOptionItem(
    label: String,
    selected: Boolean,
    palette: SettingsPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null
) {
    var focused by remember { mutableStateOf(false) }
    val shape = if (palette.isPhone) RoundedCornerShape(0.dp) else RoundedCornerShape(10.dp)
    val bgColor = when {
        selected && !palette.isPhone -> palette.accent.copy(alpha = 0.2f)
        selected && palette.isPhone -> Color.White.copy(alpha = 0.08f)
        focused && !palette.isPhone -> Color.White.copy(alpha = 0.12f)
        palette.isPhone -> Color.Transparent
        else -> palette.controlSurface
    }
    val border = when {
        focused && !palette.isPhone -> palette.focusBorder
        selected && !palette.isPhone -> BorderStroke(1.dp, palette.accent)
        else -> null
    }
    Column(modifier.fillMaxWidth()) {
        Surface(
            onClick = onClick,
            shape = shape,
            color = bgColor,
            border = border,
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (leading != null) leading()
                Text(
                    label,
                    color = Color.White,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = if (palette.isTv) 16.sp else 15.sp,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (selected) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = if (palette.isPhone) Color.White else palette.accent,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        if (palette.isPhone) {
            HorizontalDivider(color = palette.divider)
        }
    }
}

/** Shared modal dialog shell with back button, optional scroll body, error banner, and footer actions. */
@Composable
internal fun SettingsDialogShell(
    title: String,
    palette: SettingsPalette,
    onDismiss: () -> Unit,
    backContentDescription: String,
    cancelLabel: String? = null,
    applyLabel: String? = null,
    onApply: (() -> Unit)? = null,
    errorText: String? = null,
    maxWidth: Dp = 560.dp,
    scrollableBody: Boolean = true,
    body: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.dialogSurface,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
            modifier = Modifier
                .padding(horizontal = if (palette.isPhone) 12.dp else 24.dp, vertical = 20.dp)
                .widthIn(max = maxWidth)
                .fillMaxWidth()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        (event.key == Key.Escape || event.key == Key.Back)
                    ) {
                        onDismiss()
                        true
                    } else false
                }
        ) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SettingsIconButton(
                        onClick = onDismiss,
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = backContentDescription,
                        palette = palette,
                        containerColor = Color.Transparent,
                        size = 38.dp
                    )
                    Text(
                        title,
                        color = Color.White,
                        fontSize = if (palette.isTv) 22.sp else 19.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                val bodyModifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = if (palette.isTv) 480.dp else 440.dp)
                    .then(if (scrollableBody) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                Column(bodyModifier, verticalArrangement = Arrangement.spacedBy(10.dp), content = body)

                if (!errorText.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = palette.dangerBg.copy(alpha = 0.25f),
                        border = BorderStroke(1.dp, palette.dangerBg),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            errorText,
                            color = Color(0xffffb4ab),
                            fontSize = 13.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                if (cancelLabel != null || (applyLabel != null && onApply != null)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (cancelLabel != null) {
                            SettingsButton(onClick = onDismiss, palette = palette) {
                                Text(cancelLabel, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (cancelLabel != null && applyLabel != null && onApply != null) {
                            Spacer(Modifier.width(10.dp))
                        }
                        if (applyLabel != null && onApply != null) {
                            SettingsButton(onClick = onApply, palette = palette, primary = true) {
                                Text(applyLabel, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Dark-styled text input field consistent with the IVIDS settings modals. */
@Composable
internal fun SettingsTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    palette: SettingsPalette,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    focusRequester: FocusRequester? = null,
    trailingIcon: (@Composable () -> Unit)? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = singleLine,
        label = { Text(label) },
        placeholder = if (placeholder.isNotBlank()) ({ Text(placeholder, color = palette.mutedText) }) else null,
        visualTransformation = visualTransformation,
        trailingIcon = trailingIcon,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = palette.accent,
            unfocusedBorderColor = Color.White.copy(alpha = 0.24f),
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            focusedLabelColor = palette.accent,
            unfocusedLabelColor = palette.mutedText,
            cursorColor = palette.accent,
            focusedContainerColor = Color(0xff101010),
            unfocusedContainerColor = Color(0xff101010)
        ),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
    )
}

/** Reusable modal picker for discrete options, auto-applying on Phone and confirming on Desktop/TV. */
internal class SettingsChoiceDialog<T>(
    private val title: String,
    private val options: List<Pair<T, String>>,
    private val current: T,
    private val controller: SettingsController,
    private val palette: SettingsPalette,
    private val warningMessage: ((T) -> String?)? = null,
    private val onConfirm: (T) -> Unit,
    private val onDismiss: () -> Unit
) {
    /** Renders the option list inside [SettingsDialogShell]. */
    @Composable
    fun Content() {
        var selected by remember(current) { mutableStateOf(current) }
        SettingsDialogShell(
            title = title,
            palette = palette,
            onDismiss = onDismiss,
            backContentDescription = controller.text("details.back", "Back"),
            cancelLabel = if (palette.isPhone) null else controller.text("common.cancel", "Cancel"),
            applyLabel = if (palette.isPhone) null else controller.text("common.apply", "Apply"),
            onApply = if (palette.isPhone) null else ({ onConfirm(selected) })
        ) {
            options.forEach { (value, label) ->
                SettingsOptionItem(
                    label = label,
                    selected = selected == value,
                    palette = palette,
                    onClick = {
                        selected = value
                        if (palette.isPhone) onConfirm(value)
                    }
                )
            }
            val warning = warningMessage?.invoke(selected)
            if (!warning.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = palette.warningBg,
                    border = BorderStroke(1.dp, Color(0xffff9800).copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        warning,
                        color = palette.warningText,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }
    }
}

package com.kenjigames.ivids.home.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

/** OOP factory rendering consistent Settings controls, cards, touch rows, inputs, and dialogs for [palette]. */
internal class SettingsComponents(private val palette: SettingsPalette) {
    /** Renders a shared button with animated hover fill and white `2.dp` D-pad focus outline on Desktop/TV. */
    @Composable
    fun Button(
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        primary: Boolean = false,
        enabled: Boolean = true,
        shape: Shape = RoundedCornerShape(8.dp),
        contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        content: @Composable RowScope.() -> Unit
    ) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        val highlighted = (focused || hovered) && !palette.isPhone
        val targetContainer = when {
            primary && palette.isPhone -> Color.White
            primary -> palette.accent.copy(alpha = if (highlighted) 0.42f else 0.28f)
            highlighted -> Color.White.copy(alpha = 0.16f)
            else -> palette.controlSurface
        }
        val container by animateColorAsState(
            targetValue = targetContainer,
            animationSpec = tween(150),
            label = "SettingsButtonContainer"
        )
        val borderColor by animateColorAsState(
            targetValue = if (highlighted) Color.White else Color.Transparent,
            animationSpec = tween(150),
            label = "SettingsButtonBorder"
        )
        val contentColor = if (primary && palette.isPhone) Color(0xff090909) else Color.White
        androidx.compose.material3.Button(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            border = if (borderColor.alpha > 0.01f) BorderStroke(2.dp, borderColor) else null,
            colors = ButtonDefaults.buttonColors(
                containerColor = container,
                contentColor = contentColor,
                disabledContainerColor = palette.controlSurface.copy(alpha = 0.5f),
                disabledContentColor = palette.mutedText
            ),
            contentPadding = contentPadding,
            interactionSource = hoverInteraction,
            modifier = modifier
                .hoverable(hoverInteraction)
                .onFocusChanged { focused = it.isFocused },
            content = content
        )
    }

    /** Renders a circular or square icon button with animated hover fill and white `2.dp` focus border. */
    @Composable
    fun IconButton(
        onClick: () -> Unit,
        icon: ImageVector,
        contentDescription: String,
        modifier: Modifier = Modifier,
        tint: Color = Color.White,
        containerColor: Color = palette.controlSurface,
        shape: Shape = CircleShape,
        size: Dp = 40.dp
    ) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        val highlighted = (focused || hovered) && !palette.isPhone
        val animatedContainer by animateColorAsState(
            targetValue = if (highlighted) Color.White.copy(alpha = 0.18f) else containerColor,
            animationSpec = tween(150),
            label = "SettingsIconButtonContainer"
        )
        val animatedBorder by animateColorAsState(
            targetValue = if (highlighted) Color.White else Color.Transparent,
            animationSpec = tween(150),
            label = "SettingsIconButtonBorder"
        )
        Surface(
            onClick = onClick,
            shape = shape,
            color = animatedContainer,
            border = if (animatedBorder.alpha > 0.01f) BorderStroke(2.dp, animatedBorder) else null,
            interactionSource = hoverInteraction,
            modifier = modifier
                .size(size)
                .hoverable(hoverInteraction)
                .onFocusChanged { focused = it.isFocused }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(18.dp))
            }
        }
    }

    /** Renders a rounded Desktop/TV category card container matching `global.css` settings sections. */
    @Composable
    fun SectionCard(
        title: String,
        icon: ImageVector,
        modifier: Modifier = Modifier,
        content: @Composable ColumnScope.() -> Unit
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = palette.sectionSurface,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
            modifier = modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = 2.dp)
                ) {
                    Icon(icon, null, tint = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(16.dp))
                    Text(
                        title.uppercase(),
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = if (palette.isTv) 15.sp else 13.sp,
                        letterSpacing = 0.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.07f))
                content()
            }
        }
    }

    /** Renders a Desktop/TV setting row with hover/focus states and trailing control slot. */
    @Composable
    fun ControlRow(
        title: String,
        description: String? = null,
        onRowClick: (() -> Unit)? = null,
        trailing: @Composable RowScope.() -> Unit
    ) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        val highlighted = (hovered || focused) && !palette.isPhone
        val bgColor by animateColorAsState(
            targetValue = if (highlighted) Color.White.copy(alpha = 0.05f) else Color.Transparent,
            animationSpec = tween(150),
            label = "SettingsControlRowBg"
        )
        val borderColor by animateColorAsState(
            targetValue = when {
                focused && !palette.isPhone -> Color.White
                hovered && !palette.isPhone -> Color.White.copy(alpha = 0.22f)
                else -> Color.Transparent
            },
            animationSpec = tween(150),
            label = "SettingsControlRowBorder"
        )
        val rowShape = RoundedCornerShape(8.dp)
        val rowModifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(rowShape)
            .background(bgColor)
            .then(
                if (borderColor.alpha > 0.01f) {
                    Modifier.border(if (focused) 2.dp else 1.dp, borderColor, rowShape)
                } else Modifier
            )
            .hoverable(hoverInteraction)
            .onFocusChanged { focused = it.isFocused }
            .then(if (onRowClick != null) Modifier.clickable(onClick = onRowClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 6.dp)
        Row(
            modifier = rowModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    color = Color.White,
                    fontSize = if (palette.isTv) 17.sp else 16.sp,
                    fontWeight = FontWeight.SemiBold,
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
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                content = trailing
            )
        }
    }

    /** Renders a YouTube-style flat Phone touch row with leading icon, summary, chevron, and hairline divider. */
    @Composable
    fun TouchRow(
        title: String,
        leadingIcon: ImageVector? = null,
        subtitle: String? = null,
        showDivider: Boolean = true,
        onClick: () -> Unit
    ) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        val pressed by hoverInteraction.collectIsPressedAsState()
        val bgColor by animateColorAsState(
            targetValue = when {
                pressed -> Color.White.copy(alpha = 0.10f)
                hovered -> Color.White.copy(alpha = 0.05f)
                else -> Color.Transparent
            },
            animationSpec = tween(140),
            label = "SettingsTouchRowBg"
        )
        Surface(
            onClick = onClick,
            color = bgColor,
            interactionSource = hoverInteraction,
            modifier = Modifier.fillMaxWidth().hoverable(hoverInteraction)
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (leadingIcon != null) {
                    Icon(
                        leadingIcon,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        title,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            subtitle,
                            color = palette.mutedText,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = palette.mutedText, modifier = Modifier.size(20.dp))
            }
        }
        if (showDivider) {
            HorizontalDivider(color = palette.divider)
        }
    }

    /** Renders a selectable option row or card with animated hover/focus borders and checkmark state. */
    @Composable
    fun OptionItem(
        label: String,
        selected: Boolean,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        leading: (@Composable () -> Unit)? = null
    ) {
        val hoverInteraction = remember { MutableInteractionSource() }
        val hovered by hoverInteraction.collectIsHoveredAsState()
        var focused by remember { mutableStateOf(false) }
        val highlighted = (focused || hovered) && !palette.isPhone
        val shape = if (palette.isPhone) RoundedCornerShape(0.dp) else RoundedCornerShape(10.dp)
        val targetBg = when {
            selected && palette.isPhone -> palette.accent.copy(alpha = 0.09f)
            selected && !palette.isPhone -> palette.accent.copy(alpha = if (highlighted) 0.22f else 0.14f)
            highlighted -> Color.White.copy(alpha = 0.12f)
            palette.isPhone -> Color.Transparent
            else -> palette.controlSurface
        }
        val targetBorder = when {
            focused && !palette.isPhone -> Color.White
            hovered && !palette.isPhone -> Color.White.copy(alpha = 0.72f)
            selected && !palette.isPhone -> palette.accent
            else -> Color.Transparent
        }
        val bgColor by animateColorAsState(
            targetValue = targetBg,
            animationSpec = tween(150),
            label = "SettingsOptionBg"
        )
        val borderColor by animateColorAsState(
            targetValue = targetBorder,
            animationSpec = tween(150),
            label = "SettingsOptionBorder"
        )
        val labelColor = if (selected) palette.accent else Color.White
        Column(modifier.fillMaxWidth()) {
            Surface(
                onClick = onClick,
                shape = shape,
                color = bgColor,
                border = if (borderColor.alpha > 0.01f) BorderStroke(2.dp, borderColor) else null,
                interactionSource = hoverInteraction,
                modifier = Modifier
                    .fillMaxWidth()
                    .hoverable(hoverInteraction)
                    .onFocusChanged { focused = it.isFocused }
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = if (palette.isPhone) 54.dp else 52.dp)
                        .padding(horizontal = if (palette.isPhone) 18.dp else 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (leading != null) leading()
                    Text(
                        label,
                        color = labelColor,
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
                            tint = palette.accent,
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

    /** Renders a YouTube-style bottom sheet on Phone or centered modal dialog on Desktop/TV. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun DialogShell(
        title: String,
        onDismiss: () -> Unit,
        backContentDescription: String,
        cancelLabel: String? = null,
        applyLabel: String? = null,
        onApply: (() -> Unit)? = null,
        errorText: String? = null,
        maxWidth: Dp = 560.dp,
        edgeToEdgeMobile: Boolean = false,
        scrollableBody: Boolean = true,
        body: @Composable ColumnScope.() -> Unit
    ) {
        if (palette.isPhone) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = onDismiss,
                sheetState = sheetState,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                containerColor = palette.dialogSurface,
                contentColor = Color.White,
                scrimColor = Color.Black.copy(alpha = 0.7f),
                dragHandle = {
                    BottomSheetDefaults.DragHandle(color = Color.White.copy(alpha = 0.28f))
                }
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        IconButton(
                            onClick = onDismiss,
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = backContentDescription,
                            containerColor = Color.Transparent,
                            size = 38.dp
                        )
                        Text(
                            title,
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    HorizontalDivider(color = palette.divider)
                    val bodyModifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .then(if (!edgeToEdgeMobile) Modifier.padding(horizontal = 16.dp) else Modifier)
                        .then(if (scrollableBody) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    Column(bodyModifier, verticalArrangement = Arrangement.spacedBy(if (edgeToEdgeMobile) 0.dp else 10.dp), content = body)

                    if (!errorText.isNullOrBlank()) {
                        ErrorBanner(errorText, Modifier.padding(horizontal = 16.dp))
                    }
                    if (cancelLabel != null || (applyLabel != null && onApply != null)) {
                        DialogFooter(cancelLabel, applyLabel, onApply, onDismiss, Modifier.padding(horizontal = 16.dp))
                    }
                }
            }
        } else {
            Dialog(
                onDismissRequest = onDismiss,
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
                AnimatedVisibility(
                    visibleState = visibleState,
                    enter = fadeIn(tween(170)) + scaleIn(initialScale = 0.96f, animationSpec = tween(170)),
                    exit = fadeOut(tween(130))
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.dialogSurface,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                        modifier = Modifier
                            .padding(horizontal = 24.dp, vertical = 20.dp)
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
                        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                IconButton(
                                    onClick = onDismiss,
                                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = backContentDescription,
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
                                ErrorBanner(errorText)
                            }

                            if (cancelLabel != null || (applyLabel != null && onApply != null)) {
                                DialogFooter(cancelLabel, applyLabel, onApply, onDismiss)
                            }
                        }
                    }
                }
            }
        }
    }

    /** Renders a dark-styled text input field consistent with the IVIDS settings modals. */
    @Composable
    fun TextField(
        value: String,
        onValueChange: (String) -> Unit,
        label: String,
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
                focusedBorderColor = if (palette.isPhone) palette.accent else Color.White,
                unfocusedBorderColor = Color.White.copy(alpha = 0.24f),
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedLabelColor = if (palette.isPhone) palette.accent else Color.White,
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

    /** Renders the validation error banner inside modal dialogs and bottom sheets. */
    @Composable
    private fun ErrorBanner(errorText: String, modifier: Modifier = Modifier) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.dangerBg.copy(alpha = 0.25f),
            border = BorderStroke(1.dp, palette.dangerBg),
            modifier = modifier.fillMaxWidth()
        ) {
            Text(
                errorText,
                color = Color(0xffffb4ab),
                fontSize = 13.sp,
                modifier = Modifier.padding(10.dp)
            )
        }
    }

    /** Renders Cancel and Apply footer buttons aligned to the end of dialogs and bottom sheets. */
    @Composable
    private fun DialogFooter(
        cancelLabel: String?,
        applyLabel: String?,
        onApply: (() -> Unit)?,
        onDismiss: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        Row(
            modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (cancelLabel != null) {
                Button(onClick = onDismiss) {
                    Text(cancelLabel, fontWeight = FontWeight.SemiBold)
                }
            }
            if (cancelLabel != null && applyLabel != null && onApply != null) {
                Spacer(Modifier.width(10.dp))
            }
            if (applyLabel != null && onApply != null) {
                Button(onClick = onApply, primary = true) {
                    Text(applyLabel, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

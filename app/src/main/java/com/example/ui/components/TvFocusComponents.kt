package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CharcoalElevated
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.NeutralGray
import com.example.ui.theme.PureBlack
import com.example.ui.theme.PureWhite

val TvCornerSmall = RoundedCornerShape(0.dp)
val TvCornerMedium = RoundedCornerShape(0.dp)
val TvCornerLarge = RoundedCornerShape(0.dp)

/**
 * TV-optimized focusable surface:
 * - Sharp 0.dp rectangular geometry across all buttons, cards, and chips.
 * - Unfocused + unselected: charcoal background, subtle gray border.
 * - Focused + unselected: crisp 2dp PURE WHITE border.
 * - Selected + unfocused: inverted white background with black text.
 * - Focused + selected: inverted white background with crisp INVERSE BLACK border inside a white edge.
 */
@Composable
fun TvFocusContainer(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    cornerRadius: Dp = 0.dp,
    unfocusedBackground: Color = CharcoalSurface,
    selectedBackground: Color = PureWhite,
    onFocused: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    content: @Composable BoxScope.(isFocused: Boolean, contentColor: Color) -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val shape = RectangleShape
    val innerShape = RectangleShape

    val bgColor = when {
        selected -> selectedBackground
        isFocused -> CharcoalElevated
        else -> unfocusedBackground
    }
    val contentColor = if (selected) PureBlack else PureWhite

    val outerBorderModifier = when {
        isFocused && selected -> Modifier
            .border(2.dp, PureWhite, shape)
            .padding(2.dp)
            .border(2.dp, PureBlack, innerShape)
        isFocused -> Modifier
            .border(2.dp, PureWhite, shape)
        selected -> Modifier
            .border(1.dp, PureWhite, shape)
        else -> Modifier
            .border(1.dp, BorderSubtle, shape)
    }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(shape)
            .background(bgColor)
            .then(outerBorderModifier)
            .onFocusChanged { state ->
                val gained = state.isFocused && !isFocused
                isFocused = state.isFocused
                if (gained) onFocused?.invoke()
            }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(contentPadding),
        contentAlignment = Alignment.CenterStart
    ) {
        content(isFocused, contentColor)
    }
}

@Composable
fun TvFocusButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    onFocused: (() -> Unit)? = null
) {
    TvFocusContainer(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = 48.dp),
        selected = selected,
        enabled = enabled,
        cornerRadius = 0.dp,
        onFocused = onFocused,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
    ) { _, contentColor ->
        Row(
            modifier = Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = contentColor,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun TvFocusIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 48.dp,
    iconSize: Dp = 22.dp,
    onFocused: (() -> Unit)? = null
) {
    TvFocusContainer(
        onClick = onClick,
        modifier = modifier.size(size),
        selected = selected,
        enabled = enabled,
        cornerRadius = 0.dp,
        unfocusedBackground = CharcoalSurface.copy(alpha = 0.85f),
        onFocused = onFocused,
        contentPadding = PaddingValues(0.dp)
    ) { _, contentColor ->
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier
                .align(Alignment.Center)
                .size(iconSize)
        )
    }
}

@Composable
fun TvMonochromeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null
) {
    TvFocusContainer(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = 44.dp),
        selected = selected,
        cornerRadius = 0.dp,
        unfocusedBackground = CharcoalSurface,
        selectedBackground = PureWhite,
        onFocused = onFocused,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
    ) { isFocused, contentColor ->
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (!selected && !isFocused) NeutralGray else contentColor,
            fontWeight = if (selected || isFocused) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center)
        )
    }
}

private val TvMenuSelectedParentText = Color(0xFFCCCCCC)
private val TvMenuFocusedBg = Color(0x33FFFFFF)
private val TvMenuSelectedParentBg = Color(0x12FFFFFF)
private val TvMenuDividerColor = Color(0x14FFFFFF)
private val TvMenuDimmedContent = Color(0x739A9A9A)
private val TvMenuDefaultPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)

/**
 * High-contrast monochrome TV toggle button with unmistakable D-pad focus and ON/OFF states:
 * - Sharp 0.dp rectangular geometry.
 * - Unfocused OFF: dark track, subtle border, gray thumb on left, "OFF" label.
 * - Unfocused ON: elevated track, crisp white border, white thumb on right, "ON" label.
 * - Focused OFF: bold 2.dp PureWhite focus ring + bright white label & thumb.
 * - Focused ON: inverted PureWhite fill with double-contrast white/black focus frame + bold black "ON".
 */
@Composable
fun TvFocusToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onFocused: (() -> Unit)? = null
) {
    var isFocused by remember { mutableStateOf(false) }

    val trackBg = when {
        checked && isFocused -> PureWhite
        isFocused -> CharcoalElevated
        checked -> CharcoalElevated
        else -> Color(0xFF0A0A0A)
    }
    val labelColor = when {
        checked && isFocused -> Color(0xFF000000)
        isFocused -> PureWhite
        checked -> PureWhite
        else -> NeutralGray
    }
    val thumbColor = when {
        checked && isFocused -> Color(0xFF000000)
        checked -> PureWhite
        isFocused -> PureWhite
        else -> NeutralGray
    }

    val borderModifier = when {
        isFocused && checked -> Modifier
            .border(2.dp, PureWhite, RectangleShape)
            .padding(2.dp)
            .border(2.dp, PureBlack, RectangleShape)
        isFocused -> Modifier
            .border(2.dp, PureWhite, RectangleShape)
        checked -> Modifier
            .border(1.dp, PureWhite, RectangleShape)
        else -> Modifier
            .border(1.dp, BorderSubtle, RectangleShape)
    }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 76.dp, minHeight = 36.dp)
            .clip(RectangleShape)
            .background(trackBg)
            .then(borderModifier)
            .onFocusChanged { state ->
                val gained = state.isFocused && !isFocused
                isFocused = state.isFocused
                if (gained) onFocused?.invoke()
            }
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!checked) {
                Box(
                    modifier = Modifier
                        .size(width = 12.dp, height = 16.dp)
                        .background(thumbColor, RectangleShape)
                )
            }
            Text(
                text = if (checked) "ON" else "OFF",
                style = MaterialTheme.typography.labelMedium,
                color = labelColor,
                fontWeight = if (checked || isFocused) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
            if (checked) {
                Box(
                    modifier = Modifier
                        .size(width = 12.dp, height = 16.dp)
                        .background(thumbColor, RectangleShape)
                )
            }
        }
    }
}

/**
 * Seamless connected list row for Google TV layered menus (rail, categories, channels):
 * - 0.dp corner radius, full width, 1.dp subtle bottom hairline divider.
 * - Active D-pad focus: 4.dp solid white left accent bar + 20% white translucent fill + PureWhite content.
 * - Selected parent in an inactive column: 7% white fill + light gray (#CCCCCC) content, NO left bar.
 * - Unfocused/unselected: transparent fill, NeutralGray content (dimmed to 45% alpha in inactive columns).
 */
@Composable
fun TvMenuRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
    isSelectedParent: Boolean = false,
    isDimmed: Boolean = false,
    enabled: Boolean = true,
    showBottomDivider: Boolean = true,
    contentPadding: PaddingValues = TvMenuDefaultPadding,
    content: @Composable RowScope.(isFocused: Boolean, contentColor: Color) -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }

    val backgroundColor = when {
        isFocused -> TvMenuFocusedBg
        isSelectedParent -> TvMenuSelectedParentBg
        else -> Color.Transparent
    }

    val contentColor = when {
        isFocused -> PureWhite
        isSelectedParent -> TvMenuSelectedParentText
        isDimmed -> TvMenuDimmedContent
        else -> NeutralGray
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .background(backgroundColor)
            .drawBehind {
                if (showBottomDivider) {
                    val dividerPx = 1.dp.toPx()
                    drawRect(
                        color = TvMenuDividerColor,
                        topLeft = Offset(0f, size.height - dividerPx),
                        size = Size(size.width, dividerPx)
                    )
                }
                if (isFocused) {
                    val accentWidthPx = 4.dp.toPx()
                    drawRect(
                        color = PureWhite,
                        topLeft = Offset.Zero,
                        size = Size(accentWidthPx, size.height)
                    )
                }
            }
            .onFocusChanged { state ->
                val gained = state.isFocused && !isFocused
                isFocused = state.isFocused
                if (gained) onFocused()
            }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(contentPadding),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            content = { content(isFocused, contentColor) }
        )
    }
}

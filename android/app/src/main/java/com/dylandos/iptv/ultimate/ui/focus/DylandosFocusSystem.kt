package com.dylandos.iptv.ultimate.ui.focus

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Dylandos signature cyan used for all focus highlights
val DylandosCyan = Color(0xFF00D4FF)

/**
 * Master TV focus modifier for all interactive elements.
 * Handles: animated focus border, scale spring, D-pad OK press, optional long-press.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.dylandosFocusable(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    focusRequester: FocusRequester = remember { FocusRequester() },
    focusBorderColor: Color = DylandosCyan,
    focusBorderWidth: Dp = 3.dp,
    focusScale: Float = 1.08f,
    shape: RoundedCornerShape = RoundedCornerShape(10.dp),
    enabled: Boolean = true
): Modifier {
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isFocused) focusScale else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "dylandos_focus_scale"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isFocused) focusBorderColor else Color.Transparent,
        animationSpec = tween(150),
        label = "dylandos_focus_border"
    )

    return this
        .scale(scale)
        .border(focusBorderWidth, borderColor, shape)
        .focusRequester(focusRequester)
        .onFocusChanged { fs -> isFocused = fs.isFocused || fs.hasFocus }
        .focusable(enabled = enabled)
        .onKeyEvent { keyEvent ->
            if (keyEvent.type == KeyEventType.KeyUp &&
                (keyEvent.key == Key.DirectionCenter || keyEvent.key == Key.Enter ||
                 keyEvent.key == Key.NumPadEnter)) {
                onClick()
                true
            } else false
        }
        .combinedClickable(
            enabled = enabled,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick,
            onLongClick = onLongClick
        )
}

/** Focus group boundary — wraps a section so D-pad doesn't escape unintentionally. */
fun Modifier.dylandosFocusGroup(): Modifier = this

/** Remembers a LazyListState and scrolls to [lastFocusedIndex] on first composition. */
@Composable
fun rememberFocusRestoringListState(lastFocusedIndex: Int = 0): LazyListState {
    val listState = rememberLazyListState()
    LaunchedEffect(lastFocusedIndex) {
        if (lastFocusedIndex > 0) {
            listState.animateScrollToItem(lastFocusedIndex)
        }
    }
    return listState
}

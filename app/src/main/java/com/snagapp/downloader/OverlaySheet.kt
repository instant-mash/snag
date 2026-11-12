package com.snagapp.downloader

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.snagapp.downloader.ui.SnagTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * A bottom sheet drawn as an overlay over whatever app is on screen (needs "Display over other
 * apps"). No activity or app window opens, so Android has nothing to animate around it; the sheet
 * just slides up over a dimmed background. Close it by tapping outside, pressing back, swiping it
 * down, or calling [close].
 *
 * @param onShown called with where the sheet's top edge (screen pixels) will be once it has slid
 *   up; called as soon as that's known, at the start of the slide.
 * @param onClosing called when the sheet starts closing.
 * @param content the sheet body; receives a function that closes the sheet.
 */
class OverlaySheet(
    private val onShown: (topPx: Int) -> Unit = {},
    private val onClosing: () -> Unit = {},
    private val content: @Composable (close: () -> Unit) -> Unit,
) {
    private var root: FrameLayout? = null
    private var owner: OverlayOwner? = null
    private var visibility: MutableTransitionState<Boolean>? = null

    private val context: Context
        get() = SnagApp.context

    private val windowManager: WindowManager
        get() = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    val isShowing: Boolean
        get() = root != null

    /** Shows the sheet; returns false if the overlay couldn't be added. */
    fun show(): Boolean {
        if (root != null) return true
        val state = MutableTransitionState(false).apply { targetState = true }
        visibility = state
        val lifecycle = OverlayOwner().also { it.start() }
        owner = lifecycle

        val compose =
            ComposeView(context).apply {
                setContent {
                    SnagTheme { Sheet(state, onClose = { close() }, onGone = { remove() }) }
                }
            }
        // Back closes the sheet. The window is focusable so it receives the back key.
        val container =
            object : FrameLayout(context) {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                        if (event.action == KeyEvent.ACTION_UP) close()
                        return true
                    }
                    return super.dispatchKeyEvent(event)
                }
            }
        container.addView(compose)
        // Compose looks these up from the window's root view (and the ComposeView itself).
        for (view in listOf(container, compose)) {
            view.setViewTreeLifecycleOwner(lifecycle)
            view.setViewTreeViewModelStoreOwner(lifecycle)
            view.setViewTreeSavedStateRegistryOwner(lifecycle)
        }

        val params =
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            )
        return runCatching { windowManager.addView(container, params) }
            .onSuccess { root = container }
            .onFailure {
                SnagApp.log("could not show overlay sheet", it)
                lifecycle.stop()
                owner = null
                visibility = null
            }
            .isSuccess
    }

    /** Starts the slide-down; the window is removed once it finishes. */
    fun close() {
        val state = visibility ?: return
        if (!state.targetState) return
        state.targetState = false
        onClosing()
    }

    private fun remove() {
        root?.let { runCatching { windowManager.removeView(it) } }
        root = null
        owner?.stop()
        owner = null
        visibility = null
    }

    @Suppress("DEPRECATION")
    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE

    @Composable
    private fun Sheet(state: MutableTransitionState<Boolean>, onClose: () -> Unit, onGone: () -> Unit) {
        val scope = rememberCoroutineScope()
        val dragOffset = remember { Animatable(0f) }
        val dismissPx = with(LocalDensity.current) { 120.dp.toPx() }
        var rootHeight by remember { mutableIntStateOf(-1) }
        var sheetHeight by remember { mutableIntStateOf(-1) }
        val top = if (rootHeight >= 0 && sheetHeight >= 0) rootHeight - sheetHeight else -1

        // Report the sheet's final top edge as soon as it's measured (the slide has just started),
        // so the floating icon can move alongside it. Remove the window once the close finishes.
        LaunchedEffect(state.targetState, top) {
            if (state.targetState && top >= 0) onShown(top)
        }
        LaunchedEffect(state.currentState, state.isIdle) {
            if (state.isIdle && !state.currentState) onGone()
        }

        Box(modifier = Modifier.fillMaxSize().onGloballyPositioned { rootHeight = it.size.height }) {
            // Dimmed background; tap to close.
            AnimatedVisibility(
                visibleState = state,
                enter = fadeIn(tween(ANIM_MS)),
                exit = fadeOut(tween(ANIM_MS)),
            ) {
                Box(
                    modifier =
                        Modifier.fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.32f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onClose,
                            )
                )
            }
            AnimatedVisibility(
                visibleState = state,
                enter = slideInVertically(tween(ANIM_MS, easing = FastOutSlowInEasing)) { it },
                exit = slideOutVertically(tween(ANIM_MS, easing = FastOutSlowInEasing)) { it },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    tonalElevation = 2.dp,
                    modifier =
                        Modifier.fillMaxWidth()
                            .onGloballyPositioned { coords -> sheetHeight = coords.size.height }
                            .offset { IntOffset(0, dragOffset.value.roundToInt().coerceAtLeast(0)) }
                            // Swipe down to close.
                            .draggable(
                                orientation = Orientation.Vertical,
                                state =
                                    rememberDraggableState { delta ->
                                        scope.launch {
                                            dragOffset.snapTo((dragOffset.value + delta).coerceAtLeast(0f))
                                        }
                                    },
                                onDragStopped = {
                                    if (dragOffset.value > dismissPx) onClose()
                                    else scope.launch { dragOffset.animateTo(0f) }
                                },
                            ),
                ) {
                    Column(modifier = Modifier.navigationBarsPadding()) {
                        // Drag handle.
                        Box(
                            modifier =
                                Modifier.padding(top = 12.dp, bottom = 4.dp)
                                    .size(width = 32.dp, height = 4.dp)
                                    .background(
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                        RoundedCornerShape(2.dp),
                                    )
                                    .align(Alignment.CenterHorizontally)
                        )
                        content(onClose)
                    }
                }
            }
        }
    }

    companion object {
        /** Slide duration; the floating icon uses the same timing and curve to move alongside. */
        const val ANIM_MS = 300
    }

    /** Minimal lifecycle so Compose can run in a window that isn't an activity. */
    private class OverlayOwner : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val savedState = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle
            get() = registry

        override val viewModelStore = ViewModelStore()
        override val savedStateRegistry: SavedStateRegistry
            get() = savedState.savedStateRegistry

        fun start() {
            savedState.performRestore(null)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun stop() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            viewModelStore.clear()
        }
    }
}

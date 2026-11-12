package com.snagapp.downloader

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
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
import com.snagapp.downloader.ui.DownloadsList
import com.snagapp.downloader.ui.SnagTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * The downloads panel opened from the floating icon. It's drawn as an overlay (like the icon)
 * rather than an activity, so no app window opens or animates around it; it just slides up over
 * the current app. Close it by tapping outside, pressing back, or swiping it down.
 */
object DownloadsPanel {
    private var root: FrameLayout? = null
    private var owner: OverlayOwner? = null
    private var visibility: MutableTransitionState<Boolean>? = null

    private val context: Context
        get() = SnagApp.context

    private val windowManager: WindowManager
        get() = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    val isShowing: Boolean
        get() = root != null

    fun show() {
        if (root != null) return
        val state = MutableTransitionState(false).apply { targetState = true }
        visibility = state
        val lifecycle = OverlayOwner().also { it.start() }
        owner = lifecycle

        val compose =
            ComposeView(context).apply {
                setViewTreeLifecycleOwner(lifecycle)
                setViewTreeViewModelStoreOwner(lifecycle)
                setViewTreeSavedStateRegistryOwner(lifecycle)
                setContent { SnagTheme { Panel(state, onClose = { close() }, onGone = { remove() }) } }
            }
        // Back closes the panel. The window is focusable so it receives the back key.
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

        val params =
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            )
        runCatching { windowManager.addView(container, params) }
            .onSuccess { root = container }
            .onFailure {
                SnagApp.log("could not show downloads panel", it)
                lifecycle.stop()
                owner = null
            }
    }

    @Suppress("DEPRECATION")
    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE

    /** Starts the slide-down; the window is removed once it finishes. */
    fun close() {
        visibility?.targetState = false
        DownloadOverlay.restoreFromPanel()
    }

    private fun remove() {
        root?.let { runCatching { windowManager.removeView(it) } }
        root = null
        owner?.stop()
        owner = null
        visibility = null
    }

    private fun startFrom(intent: Intent?, failure: String) {
        if (intent == null || runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) {
            Toast.makeText(context, failure, Toast.LENGTH_SHORT).show()
            return
        }
        close()
    }

    @Composable
    private fun Panel(state: MutableTransitionState<Boolean>, onClose: () -> Unit, onGone: () -> Unit) {
        val items by DownloadManager.items.collectAsState()
        val scope = rememberCoroutineScope()
        val dragOffset = remember { Animatable(0f) }
        val dismissPx = with(LocalDensity.current) { 120.dp.toPx() }

        // Top edge of the panel in screen pixels, once laid out.
        var panelTop by remember { mutableIntStateOf(-1) }

        // Once the panel has slid up, move the floating icon out of its way. Remove the window
        // once the closing animation has finished.
        LaunchedEffect(state.currentState, state.isIdle, panelTop) {
            if (state.isIdle && state.currentState && panelTop >= 0) {
                DownloadOverlay.moveAbovePanel(panelTop)
            }
            if (state.isIdle && !state.currentState) onGone()
        }

        Box(modifier = Modifier.fillMaxSize()) {
            // Dimmed background; tap to close.
            AnimatedVisibility(visibleState = state, enter = fadeIn(), exit = fadeOut()) {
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
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    tonalElevation = 2.dp,
                    modifier =
                        Modifier.fillMaxWidth()
                            .onGloballyPositioned { coords ->
                                if (dragOffset.value == 0f) {
                                    panelTop = coords.positionInWindow().y.roundToInt()
                                }
                            }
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
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Downloads",
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    startFrom(
                                        Intent(context, MainActivity::class.java),
                                        "Couldn't open Snag",
                                    )
                                }
                            ) {
                                Text("Open app")
                            }
                        }
                        DownloadsList(
                            items = items,
                            onCancel = { DownloadManager.cancel(it.id) },
                            onShare = { item ->
                                val path = (item.status as? DownloadStatus.Completed)?.path
                                startFrom(DownloadManager.shareIntent(path), "Couldn't share this file")
                            },
                            onPlay = { item ->
                                val path = (item.status as? DownloadStatus.Completed)?.path
                                startFrom(DownloadManager.playIntent(path), "No app found to play this file")
                            },
                            modifier = Modifier.heightIn(max = 480.dp),
                            contentPadding = PaddingValues(start = 20.dp, end = 8.dp, bottom = 24.dp),
                        )
                    }
                }
            }
        }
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

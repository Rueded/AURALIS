package com.auralis.app

import android.service.dreams.DreamService
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.auralis.app.ui.theme.AuralisTheme
import kotlinx.coroutines.delay

/**
 * Android DreamService (System Screen Saver / Dock AOD) hosting [AuralisAodOverlay]
 * so docked/charging phones display a minimal pure-black OLED playback clock & synced lyrics.
 */
class AuralisAodDreamService :
    DreamService(),
    LifecycleOwner,
    SavedStateRegistryOwner,
    OnBackPressedDispatcherOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private val backPressedDispatcher = OnBackPressedDispatcher { finish() }

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateRegistryController.savedStateRegistry
    override val onBackPressedDispatcher: OnBackPressedDispatcher get() = backPressedDispatcher

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = true
        isFullscreen = true
        isScreenBright = false

        val composeView = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@AuralisAodDreamService)
            setViewTreeSavedStateRegistryOwner(this@AuralisAodDreamService)
            setViewTreeOnBackPressedDispatcherOwner(this@AuralisAodDreamService)
            setContent {
                AuralisTheme {
                    var title by remember { mutableStateOf("") }
                    var artist by remember { mutableStateOf("") }
                    var isPlaying by remember { mutableStateOf(false) }
                    var posMs by remember { mutableLongStateOf(0L) }

                    LaunchedEffect(Unit) {
                        while (true) {
                            val svc = PlaybackService.instance
                            val p = svc?.currentActivePlayerForDream()
                            if (p != null) {
                                val meta = p.mediaMetadata
                                title = meta.title?.toString().orEmpty()
                                artist = meta.artist?.toString().orEmpty()
                                isPlaying = p.isPlaying
                                posMs = p.currentPosition.coerceAtLeast(0L)
                            }
                            delay(250L)
                        }
                    }

                    AuralisAodOverlay(
                        title = title,
                        artist = artist,
                        isPlaying = isPlaying,
                        currentPosMs = posMs,
                        onPlayPause = {
                            val p = PlaybackService.instance?.currentActivePlayerForDream() ?: return@AuralisAodOverlay
                            if (p.isPlaying) p.pause() else p.play()
                        },
                        onPrevious = {
                            PlaybackService.instance?.currentActivePlayerForDream()?.seekToPreviousMediaItem()
                        },
                        onNext = {
                            PlaybackService.instance?.currentActivePlayerForDream()?.seekToNextMediaItem()
                        },
                        onExit = { finish() }
                    )
                }
            }
        }
        setContentView(composeView)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onDreamingStopped() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDetachedFromWindow()
    }
}

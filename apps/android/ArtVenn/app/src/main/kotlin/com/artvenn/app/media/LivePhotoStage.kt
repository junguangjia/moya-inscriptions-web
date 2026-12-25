package com.artvenn.app.media

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennLiveBadge
import com.artvenn.model.PublishedLivePhoto
import com.artvenn.reading.LivePhotoPhase
import com.artvenn.reading.LivePhotoPlayback
import java.io.FileDescriptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The caller draws the existing still in the full slot. The player draws behind it and becomes
 * visible only after the decoder has presented a frame; a stopped or failed player uncovers the still.
 */
@Composable
internal fun LivePhotoStage(
    photo: PublishedLivePhoto?,
    active: Boolean,
    stillReady: Boolean,
    videoFrame: (IntSize) -> Rect,
    modifier: Modifier = Modifier,
    still: @Composable () -> Unit,
) {
    if (photo == null) {
        Box(modifier.fillMaxSize()) { still() }
        return
    }
    val pipeline = LocalImagePipeline.current?.takeIf { active || it.isInitialized() }?.value
    val session = remember(pipeline, photo) { LivePhotoSession() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var foreground by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var viewport by remember { mutableStateOf(Rect.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val frame = videoFrame(size)
    val enoughIsVisible = isLivePhotoFrameVisible(frame, size, viewport)
    val eligible = active && stillReady && foreground && enoughIsVisible && pipeline != null
    val latestEligible by rememberUpdatedState(eligible)

    DisposableEffect(lifecycle, session) {
        val observer = LifecycleEventObserver { _, event ->
            foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (!foreground || event == Lifecycle.Event.ON_PAUSE) session.hide()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.hide()
        }
    }
    SideEffect { if (!eligible) session.hide() }

    val playback = session.playback
    val attempt = playback.attempt.takeIf { eligible && playback.phase.ownsPlayer }
    var surface by remember(session) { mutableStateOf<Surface?>(null) }
    val target = surface
    LaunchedEffect(attempt, target, pipeline, photo) {
        if (attempt == null || target == null || pipeline == null) return@LaunchedEffect
        try {
            pipeline.prepareLivePhoto(photo) { fd ->
                withContext(Dispatchers.Main.immediate) {
                    if (latestEligible && target.isValid) session.prepare(attempt, fd, target)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            session.finish(attempt, failed = true)
        }
    }

    Box(
        modifier.fillMaxSize().clipToBounds().onSizeChanged { size = it }.onGloballyPositioned { coordinates ->
            val bounds = coordinates.boundsInWindow()
            val origin = coordinates.localToWindow(Offset.Zero)
            viewport = bounds.translate(-origin)
        },
    ) {
        if (attempt != null) {
            AndroidView(
                modifier = Modifier.matchParentSize(),
                factory = { context ->
                    TextureView(context).apply {
                        isOpaque = false
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            private var owned: Surface? = null

                            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                                owned = Surface(texture).also { surface = it }
                            }

                            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

                            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

                            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                                session.surfaceLost(attempt)
                                if (surface === owned) surface = null
                                owned?.release()
                                owned = null
                                return true
                            }
                        }
                    }
                },
                update = { texture ->
                    if (size.width > 0 && size.height > 0) {
                        texture.setTransform(Matrix().apply {
                            setScale(frame.width / size.width, frame.height / size.height)
                            postTranslate(frame.left, frame.top)
                        })
                    }
                },
                onRelease = { view ->
                    view.surfaceTexture?.let { texture -> view.surfaceTextureListener?.onSurfaceTextureDestroyed(texture) }
                    view.surfaceTextureListener = null
                },
            )
        }
        val moving = attempt != null && playback.phase == LivePhotoPhase.PLAYING
        Box(Modifier.matchParentSize().alpha(if (moving) 0f else 1f)) { still() }
        if (active && stillReady) {
            ArtVennLiveBadge(stringResource(R.string.card_live_badge), stringResource(R.string.card_live_label))
        }
        if (eligible) {
            LivePhotoControls(photo, playback, session, Modifier.align(Alignment.BottomEnd).padding(8.dp))
        }
    }
}

@Composable
private fun LivePhotoControls(
    photo: PublishedLivePhoto,
    playback: LivePhotoPlayback,
    session: LivePhotoSession,
    modifier: Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (playback.phase == LivePhotoPhase.FAILED) {
            LivePhotoLabel(R.string.live_motion_failed)
        }
        when (playback.phase) {
            LivePhotoPhase.IDLE, LivePhotoPhase.FAILED -> {
                LivePhotoLabel(R.string.live_motion_play) { session.start() }
            }
            LivePhotoPhase.LOADING -> {
                LivePhotoLabel(R.string.live_motion_loading) { session.hide() }
            }
            LivePhotoPhase.PLAYING -> {
                LivePhotoLabel(R.string.live_motion_stop) { session.hide() }
                if (photo.hasAudio) {
                    LivePhotoLabel(if (playback.muted) R.string.live_motion_unmute else R.string.live_motion_mute) {
                        session.toggleSound()
                    }
                }
            }
        }
    }
}

@Composable
private fun LivePhotoLabel(label: Int, onClick: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(24.dp)
    val semantics = if (onClick == null) {
        Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    } else {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    }
    Text(
        text = stringResource(label),
        color = Color.White,
        style = ArtVennDesign.type("metadata"),
        modifier = Modifier.clip(shape).background(Color.Black.copy(alpha = 0.72f))
            .then(semantics).padding(horizontal = 14.dp, vertical = 12.dp),
    )
}

private class LivePhotoSession {
    var playback by mutableStateOf(LivePhotoPlayback())
        private set

    private var player: MediaPlayer? = null

    fun start() {
        playback = playback.start(visible = true)
    }

    fun prepare(attempt: Long, file: FileDescriptor, surface: Surface) {
        if (playback.attempt != attempt || playback.phase != LivePhotoPhase.LOADING) return
        val next = MediaPlayer()
        player = next
        try {
            next.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            next.setSurface(surface)
            next.setVolume(0f, 0f)
            next.setOnPreparedListener { if (player === it) it.start() }
            next.setOnInfoListener { current, what, _ ->
                if (player === current && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    playback = playback.firstFrame(attempt)
                }
                false
            }
            next.setOnCompletionListener { finish(attempt, failed = false) }
            next.setOnErrorListener { _, _, _ ->
                finish(attempt, failed = true)
                true
            }
            next.setDataSource(file)
            next.prepareAsync()
        } catch (_: Exception) {
            finish(attempt, failed = true)
        }
    }

    fun finish(attempt: Long, failed: Boolean) {
        val next = playback.finish(attempt, failed)
        if (next != playback) {
            playback = next
            release()
        }
    }

    fun surfaceLost(attempt: Long) {
        if (playback.attempt == attempt && playback.phase.ownsPlayer) hide()
    }

    fun hide() {
        playback = playback.hide()
        release()
    }

    fun toggleSound() {
        playback = playback.toggleSound(hasAudio = true)
        val volume = if (playback.muted) 0f else 1f
        try {
            player?.setVolume(volume, volume)
        } catch (_: IllegalStateException) {
            finish(playback.attempt, failed = true)
        }
    }

    private fun release() {
        val old = player
        player = null
        old?.release()
    }
}

internal fun isLivePhotoFrameVisible(frame: Rect, size: IntSize, viewport: Rect): Boolean {
    // Only the part of the transformed frame intended for this slot counts. A pinch-in does not
    // accidentally mute a frame by enlarging it beyond the viewport.
    val intended = frame.intersect(Rect(0f, 0f, size.width.toFloat(), size.height.toFloat()))
    if (intended.width <= 0 || intended.height <= 0) return false
    val visible = intended.intersect(viewport)
    return visible.width > 0 && visible.height > 0 &&
        visible.width * visible.height * 2f >= intended.width * intended.height
}

internal fun livePhotoImageFrame(size: IntSize, width: Long, height: Long, framing: ImageFraming): Rect {
    if (size.width <= 0 || size.height <= 0 || width <= 0 || height <= 0) return Rect.Zero
    val scaleX = size.width.toFloat() / width
    val scaleY = size.height.toFloat() / height
    val scale = when (framing) {
        ImageFraming.Contain -> minOf(scaleX, scaleY)
        is ImageFraming.Cover -> maxOf(scaleX, scaleY)
    }
    val imageWidth = width * scale
    val imageHeight = height * scale
    val x = (size.width - imageWidth) / 2f
    val alignY = (framing as? ImageFraming.Cover)?.y ?: 0.5f
    val y = if (alignY == 0f) 0f else (size.height - imageHeight) * alignY
    return Rect(x, y, x + imageWidth, y + imageHeight)
}

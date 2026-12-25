package com.artvenn.reading

/** One intentional playback of a still's motion. The attempt invalidates callbacks from old surfaces. */
public data class LivePhotoPlayback(
    public val attempt: Long = 0,
    public val phase: LivePhotoPhase = LivePhotoPhase.IDLE,
    public val muted: Boolean = true,
) {
    public fun start(visible: Boolean): LivePhotoPlayback =
        if (visible && (phase == LivePhotoPhase.IDLE || phase == LivePhotoPhase.FAILED)) {
            LivePhotoPlayback(attempt + 1, LivePhotoPhase.LOADING)
        } else {
            this
        }

    public fun firstFrame(callback: Long): LivePhotoPlayback =
        if (attempt == callback && phase == LivePhotoPhase.LOADING) copy(phase = LivePhotoPhase.PLAYING) else this

    public fun finish(callback: Long, failed: Boolean = false): LivePhotoPlayback =
        if (attempt == callback && phase.ownsPlayer) {
            LivePhotoPlayback(attempt + 1, if (failed) LivePhotoPhase.FAILED else LivePhotoPhase.IDLE)
        } else {
            this
        }

    public fun hide(): LivePhotoPlayback =
        if (phase == LivePhotoPhase.IDLE) this else LivePhotoPlayback(attempt + 1)

    public fun toggleSound(hasAudio: Boolean): LivePhotoPlayback =
        if (hasAudio && phase == LivePhotoPhase.PLAYING) copy(muted = !muted) else this
}

public enum class LivePhotoPhase {
    IDLE,
    LOADING,
    PLAYING,
    FAILED;

    public val ownsPlayer: Boolean get() = this == LOADING || this == PLAYING
}

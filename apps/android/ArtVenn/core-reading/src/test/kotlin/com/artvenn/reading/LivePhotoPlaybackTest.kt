package com.artvenn.reading

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LivePhotoPlaybackTest {
    @Test
    fun loadsOnlyForExplicitStartOnVisibleFrame() {
        val idle = LivePhotoPlayback()
        assertEquals(idle, idle.start(false))
        val loading = idle.start(true)
        assertEquals(LivePhotoPhase.LOADING, loading.phase)
        assertTrue(loading.muted)
        assertEquals(loading, loading.toggleSound(true))
        assertEquals(loading, loading.start(true))
    }

    @Test
    fun allowsSoundOnlyDuringPlayingWithAudioAndResetsOnReplay() {
        val loading = LivePhotoPlayback().start(true)
        val playing = loading.firstFrame(loading.attempt)
        assertEquals(LivePhotoPhase.PLAYING, playing.phase)
        assertTrue(playing.muted)
        assertEquals(playing, playing.toggleSound(false))
        val audible = playing.toggleSound(true)
        assertFalse(audible.muted)
        val ended = audible.finish(audible.attempt)
        assertEquals(LivePhotoPhase.IDLE, ended.phase)
        assertTrue(ended.start(true).muted)
    }

    @Test
    fun ignoresPreviousCallbacksAfterPageChangeOrSurfaceLoss() {
        val loading = LivePhotoPlayback().start(true)
        val hidden = loading.hide()
        val retried = hidden.start(true)
        assertEquals(hidden, hidden.firstFrame(loading.attempt))
        assertEquals(retried, retried.finish(loading.attempt, failed = true))
        assertEquals(retried, retried.firstFrame(loading.attempt))
        assertTrue(retried.muted)
    }

    @Test
    fun fallsBackToTheStillWhenPreparationOrPlaybackFails() {
        val loading = LivePhotoPlayback().start(true)
        val error = loading.finish(loading.attempt, failed = true)
        assertEquals(LivePhotoPhase.FAILED, error.phase)
        assertFalse(error.phase.ownsPlayer)
        assertEquals(error, error.firstFrame(loading.attempt))
        assertEquals(LivePhotoPhase.IDLE, error.hide().phase)
        assertEquals(LivePhotoPhase.LOADING, error.start(true).phase)
    }
}

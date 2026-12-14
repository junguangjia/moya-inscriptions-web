package com.artvenn.app.shell

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadingWarmupTest {
    @Test
    fun aBusyFirstSampleDoesNotAbandonTheSessionOrCompeteWithTheLead() = runTest {
        val seen = mutableListOf<ReadingPage>()
        val warmup = ReadingWarmup()
        var headerBusy = true
        var galleryBusy = true
        val job = launch {
            warmup.run(ReadingPage.NEWS, true, { null }, { large -> !headerBusy && (!large || !galleryBusy) }) {
                seen.add(it)
            }
        }
        advanceTimeBy(1_600)
        assertTrue(seen.isEmpty())
        headerBusy = false
        advanceTimeBy(350)
        assertEquals(listOf(ReadingPage.NEWS, ReadingPage.INBOX, ReadingPage.THREADS, ReadingPage.ARTICLES), seen)
        galleryBusy = false
        job.join()
        assertEquals(ReadingPage.TIMELINE, seen.last())
        assertEquals(5, seen.size)
    }

    @Test
    fun repeatedVisitsAreBoundedAndNeverWarmTheCurrentPanelOrGuestInbox() = runTest {
        val seen = mutableListOf<ReadingPage>()
        val warmup = ReadingWarmup()
        suspend fun visit() {
            warmup.run(ReadingPage.ARTICLES, false, { ReadingPage.NEWS }, { true }) {
                seen.add(it)
                if (it == ReadingPage.ARTICLES) error("offline")
            }
        }
        visit()
        visit()
        assertEquals(ReadingPage.ARTICLES, seen.first())
        assertEquals(setOf(ReadingPage.ARTICLES, ReadingPage.TIMELINE, ReadingPage.THREADS), seen.toSet())
        assertEquals(3, seen.size)
        // Many scroll settles over several minutes, including failed pages, never read a page again.
        repeat(40) {
            advanceTimeBy(9_000)
            visit()
        }
        assertEquals(3, seen.size)
    }

    @Test
    fun theWarmupIsDoneOnlyOnceEveryPageThisReaderCouldWarmWasAttempted() = runTest {
        val guest = ReadingWarmup()
        assertFalse(guest.done(signedIn = false))
        // The visible page is skipped, so it is still left for a later settle.
        guest.run(ReadingPage.NEWS, false, { ReadingPage.NEWS }, { true }) {}
        assertFalse(guest.done(signedIn = false))
        guest.run(ReadingPage.NEWS, false, { null }, { true }) {}
        // A guest never warms the inbox; a signed-in reader still has it to do.
        assertTrue(guest.done(signedIn = false))
        assertFalse(guest.done(signedIn = true))

        val reader = ReadingWarmup()
        // A run refused before its reads uses nothing up.
        reader.run(ReadingPage.NEWS, true, { null }, { true }, { false }) {}
        assertFalse(reader.done(signedIn = true))
        reader.run(ReadingPage.NEWS, true, { null }, { true }) { if (it == ReadingPage.THREADS) error("offline") }
        assertTrue(reader.done(signedIn = true))
    }

    @Test
    fun theWarmupIsKeptPerAccountForTheProcessAndResetsOnAccountChange() {
        val first = processWarmup("synthetic-reader-a")
        assertSame(first, processWarmup("synthetic-reader-a"))
        val other = processWarmup("synthetic-reader-b")
        assertNotSame(first, other)
        assertNotSame(first, processWarmup("synthetic-reader-a"))
        assertNotSame(processWarmup("synthetic-reader-a"), processWarmup(null))
    }

    @Test
    fun changingToMeteredDuringAReadStopsTheRemainingRequests() = runTest {
        val seen = mutableListOf<ReadingPage>()
        var allowed = true
        val warmup = ReadingWarmup()
        warmup.run(ReadingPage.NEWS, true, { null }, { large -> !large || !allowed }, { allowed }) {
            seen.add(it)
            allowed = false
        }
        assertEquals(listOf(ReadingPage.NEWS), seen)
    }

    @Test
    fun aRunRefusedBeforeItsReadLeavesThePagesForTheNextSettle() = runTest {
        val seen = mutableListOf<ReadingPage>()
        val warmup = ReadingWarmup()
        // A follow moved the content revision while waiting: nothing reads and nothing is used up.
        warmup.run(ReadingPage.NEWS, true, { null }, { true }, { false }) { seen.add(it) }
        assertTrue(seen.isEmpty())
        warmup.run(ReadingPage.NEWS, true, { null }, { true }, { true }) { seen.add(it) }
        assertEquals(5, seen.size)
    }

    @Test
    fun pageSelectionHasPriorityAndCancellationStopsRemainingReads() = runTest {
        val seen = mutableListOf<ReadingPage>()
        val warmup = ReadingWarmup()
        var selected: ReadingPage? = null
        val started = CompletableDeferred<Unit>()
        val task = launch {
            warmup.run(ReadingPage.NEWS, true, { selected }, { !it }) {
                seen.add(it)
                if (it == ReadingPage.NEWS) {
                    selected = ReadingPage.INBOX
                    delay(10)
                } else {
                    started.complete(Unit)
                    delay(5_000)
                }
            }
        }
        runCurrent()
        started.await()
        task.cancelAndJoin()
        assertEquals(listOf(ReadingPage.NEWS, ReadingPage.THREADS), seen)
        assertFalse(ReadingPage.INBOX in seen)
    }
}

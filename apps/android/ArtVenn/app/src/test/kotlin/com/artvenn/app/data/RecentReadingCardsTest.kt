package com.artvenn.app.data

import com.artvenn.app.profile.FRIEND
import com.artvenn.app.profile.OWNER
import com.artvenn.app.profile.profileWork
import com.artvenn.app.profile.workCardOf
import com.artvenn.model.PublishingVisibility
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecentReadingCardsTest {
    private var now = 1L
    private var current = IdentityState(FRIEND, null, IdentityStatus.CONFIRMED, 1L, 2L)
    private val known = KnownWorks(reader = { current }, elapsed = { now })
    private val card = workCardOf(1)

    @Test
    fun onlyAnAvailablePublicRevisionCanSeedTheDeviceList() {
        val work = profileWork(1)
        known.record(work)
        assertEquals(work.title, known.card(card.target)?.title)
        known.forgetAuthor(OWNER)
        assertNull(known.card(card.target))
        for (privateWork in listOf(
            work.copy(canEdit = true), work.copy(available = false),
            work.copy(visibility = PublishingVisibility.SELF), work.copy(publiclyVisible = false),
        )) {
            known.record(privateWork)
            assertNull(known.card(card.target))
        }
    }

    @Test
    fun entriesExpireAndARefusalOrReaderChangeRejectsLateResults() {
        val first = known.begin()
        known.remember(first, card)
        assertEquals(card, known.card(card.target))
        now += 24L * 60 * 60 * 1000
        assertNull(known.card(card.target))
        known.remember(known.begin(), card)
        known.forget(card.target.id)
        known.remember(first, card)
        assertNull(known.card(card.target))
        val second = known.begin()
        current = current.copy(sequence = 3L, status = IdentityStatus.CHECKING)
        known.remember(second, card)
        assertNull(known.card(card.target))
        current = current.copy(status = IdentityStatus.CONFIRMED)
        assertNull(known.card(card.target))
        known.remember(known.begin(), card)
        current = current.copy(revision = 2L)
        assertNull(known.card(card.target))
        known.clear()
        assertNull(known.card(card.target))
    }
}

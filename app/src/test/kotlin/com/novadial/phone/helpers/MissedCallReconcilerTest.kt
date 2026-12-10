package com.novadial.phone.helpers

import com.novadial.phone.helpers.MissedCallReconciler.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MissedCallReconcilerTest {

    private val mom = "+1 555-010-0199"

    @Test
    fun `missed call followed by a call back is handled`() {
        val missed = listOf(Entry(1, mom, 1000))
        val connected = listOf(Entry(2, "5550100199", 2000))
        assertEquals(setOf(1L), MissedCallReconciler.handledIds(missed, connected))
    }

    @Test
    fun `missed call with no later call stays unseen`() {
        val missed = listOf(Entry(1, mom, 1000))
        val connected = listOf(Entry(2, mom, 500))
        assertTrue(MissedCallReconciler.handledIds(missed, connected).isEmpty())
    }

    @Test
    fun `a call with someone else does not handle the missed call`() {
        val missed = listOf(Entry(1, mom, 1000))
        val connected = listOf(Entry(2, "+1 555-010-0142", 2000))
        assertTrue(MissedCallReconciler.handledIds(missed, connected).isEmpty())
    }

    @Test
    fun `only missed calls before the call back are handled`() {
        val missed = listOf(Entry(1, mom, 1000), Entry(3, mom, 3000))
        val connected = listOf(Entry(2, mom, 2000))
        assertEquals(setOf(1L), MissedCallReconciler.handledIds(missed, connected))
    }

    @Test
    fun `numbers match on their last digits`() {
        assertTrue(MissedCallReconciler.numbersMatch("+44 20 7946 0958", "020 7946 0958"))
        assertFalse(MissedCallReconciler.numbersMatch("", ""))
        assertFalse(MissedCallReconciler.numbersMatch("Private", "Private"))
    }
}

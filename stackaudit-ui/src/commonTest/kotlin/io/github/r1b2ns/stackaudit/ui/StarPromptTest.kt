package io.github.r1b2ns.stackaudit.ui

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StarPromptTest {
    private class MemorySettings : ViewerSettings {
        val values = mutableMapOf<String, String>()

        override fun get(key: String): String? = values[key]

        override fun set(
            key: String,
            value: String,
        ) {
            values[key] = value
        }
    }

    private val original = StarPromptCenter.prompt

    @AfterTest
    fun restore() {
        StarPromptCenter.prompt = original
    }

    private fun fires(
        prompt: StarPrompt,
        trigger: StarTrigger,
        times: Int,
    ): List<Int> = (1..times).filter { prompt.record(trigger) }

    @Test
    fun viewerOpensAskEveryFifthTime() {
        assertEquals(listOf(5, 10), fires(StarPrompt(MemorySettings()), StarTrigger.ViewerOpen, 12))
    }

    @Test
    fun flagChangesAndSharesAskEverySecondTime() {
        val prompt = StarPrompt(MemorySettings())
        assertEquals(listOf(2, 4), fires(prompt, StarTrigger.FlagChange, 5))
        assertEquals(listOf(2, 4), fires(prompt, StarTrigger.LogShare, 4))
    }

    @Test
    fun countersArePersistedAndIndependent() {
        val settings = MemorySettings()
        StarPrompt(settings).record(StarTrigger.FlagChange)
        assertTrue(StarPrompt(settings).record(StarTrigger.FlagChange))
        assertFalse(StarPrompt(settings).record(StarTrigger.LogShare))
    }

    @Test
    fun starredNeverAsksAgain() {
        val starred = StarPrompt(MemorySettings())
        starred.markStarred()
        assertTrue(starred.starred)
        assertTrue(fires(starred, StarTrigger.LogShare, 6).isEmpty())
    }

    @Test
    fun alreadyStarredIsOfferedFromTheSecondShowing() {
        val prompt = StarPrompt(MemorySettings())
        assertFalse(prompt.markShown().offerStarred)
        assertTrue(prompt.markShown().offerStarred)
        assertEquals(2, prompt.timesShown)
    }

    @Test
    fun pendingPromptIsClaimedOnceByTheRightTab() {
        StarPromptCenter.prompt = StarPrompt(MemorySettings())
        StarPromptCenter.record(StarTrigger.FlagChange, Tab.Flags)
        StarPromptCenter.record(StarTrigger.FlagChange, Tab.Flags)
        val pending = assertNotNull(StarPromptCenter.pending)
        assertNull(StarPromptCenter.claim(pending, Tab.Requests))
        val sheet = assertNotNull(StarPromptCenter.claim(pending, Tab.Flags))
        assertFalse(sheet.offerStarred)
        assertNull(StarPromptCenter.pending)
        assertNull(StarPromptCenter.claim(pending, Tab.Flags))
    }

    @Test
    fun singleRootClaimsAPromptFromAnyTab() {
        StarPromptCenter.prompt = StarPrompt(MemorySettings())
        repeat(2) { StarPromptCenter.record(StarTrigger.LogShare, Tab.Monitor) }
        assertNotNull(StarPromptCenter.claim(assertNotNull(StarPromptCenter.pending), null))
    }

    @Test
    fun starAnimationFillsPopsAndBursts() {
        val start = starFrame(0f)
        assertEquals(0f, start.fill)
        assertEquals(1f, start.scale)
        assertEquals(0f, start.rays)
        val pop = starFrame(0.42f)
        assertEquals(1f, pop.fill)
        assertEquals(1.28f, pop.scale, 0.001f)
        assertEquals(1f, starFrame(0.46f).rays, 0.001f)
        assertEquals(1f, starFrame(0.7f).fill)
        assertEquals(0f, starFrame(0.7f).rays)
        assertTrue(starFrame(0.95f).fill in 0f..1f)
        assertEquals(0f, starFrame(1f).fill, 0.001f)
    }
}

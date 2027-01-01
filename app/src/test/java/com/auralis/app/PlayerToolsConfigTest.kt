package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerToolsConfigTest {

    @Test
    fun parseOrderAppendsMissingToolsAndDeduplicates() {
        val parsed = PlayerToolsPrefs.parseOrder("CONNECT,FAVORITE,UNKNOWN,CONNECT")
        assertEquals(PlayerToolId.CONNECT, parsed[0])
        assertEquals(PlayerToolId.FAVORITE, parsed[1])
        assertEquals(PlayerToolId.entries.size, parsed.size)
        assertEquals(PlayerToolId.entries.toSet(), parsed.toSet())
    }

    @Test
    fun pinnedAndExtraRespectCustomOrderHiddenAndClampedPinnedCount() {
        val cfg = PlayerToolsConfig(
            order = listOf(
                PlayerToolId.CONNECT,
                PlayerToolId.SLEEP_TIMER,
                PlayerToolId.EQ,
                PlayerToolId.FAVORITE,
                PlayerToolId.SPEED,
                PlayerToolId.AB_LOOP,
                PlayerToolId.REVIEWS_SIMILAR
            ),
            hidden = setOf(PlayerToolId.SLEEP_TIMER, PlayerToolId.AB_LOOP),
            pinnedCount = 2
        )
        assertEquals(listOf(PlayerToolId.CONNECT, PlayerToolId.EQ), cfg.pinned)
        assertEquals(listOf(PlayerToolId.FAVORITE, PlayerToolId.SPEED, PlayerToolId.REVIEWS_SIMILAR), cfg.extra)

        val clampedHigh = cfg.copy(pinnedCount = 99)
        assertEquals(4, clampedHigh.safePinnedCount)
        assertEquals(4, clampedHigh.pinned.size)
        assertEquals(1, clampedHigh.extra.size)
    }

    @Test
    fun visibleNeverEmptyEvenWhenAllHidden() {
        val cfg = PlayerToolsConfig(
            order = PlayerToolId.entries.toList(),
            hidden = PlayerToolId.entries.toSet(),
            pinnedCount = 3
        )
        assertEquals(listOf(PlayerToolId.FAVORITE), cfg.visible)
        assertTrue(cfg.extra.isEmpty())
    }
}

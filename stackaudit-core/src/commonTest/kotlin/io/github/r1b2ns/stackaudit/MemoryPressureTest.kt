package io.github.r1b2ns.stackaudit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MemoryPressureTest {
    @Test
    fun trimLevelsMapToPressure() {
        assertEquals(PressureLevel.Moderate, TrimLevels.signal(TrimLevels.RUNNING_MODERATE)?.level)
        assertEquals(PressureLevel.Low, TrimLevels.signal(TrimLevels.RUNNING_LOW)?.level)
        assertEquals(PressureLevel.Critical, TrimLevels.signal(TrimLevels.RUNNING_CRITICAL)?.level)
        assertEquals(PressureLevel.Moderate, TrimLevels.signal(TrimLevels.BACKGROUND)?.level)
        assertEquals(PressureLevel.Low, TrimLevels.signal(TrimLevels.MODERATE)?.level)
        assertEquals(PressureLevel.Critical, TrimLevels.signal(TrimLevels.COMPLETE)?.level)
        assertEquals("onTrimMemory(RUNNING_LOW)", TrimLevels.signal(TrimLevels.RUNNING_LOW)?.signal)
    }

    @Test
    fun uiHiddenAndUnknownLevelsAreIgnored() {
        assertNull(TrimLevels.signal(TrimLevels.UI_HIDDEN))
        assertNull(TrimLevels.signal(7))
    }

    @Test
    fun titlesShowLevelAndMemory() {
        assertEquals(
            "Memory pressure (critical) at 241.3 MB",
            ResourceTitles.title(ResourcePayload(ResourceEventKind.MemoryPressure, PressureLevel.Critical, "x", 241_312_000)),
        )
        assertEquals("Memory pressure (low)", ResourceTitles.title(ResourcePayload(ResourceEventKind.MemoryPressure, PressureLevel.Low, "x")))
        assertEquals("72 MB", ResourceTitles.megabytes(71_960_000))
    }

    @Test
    fun resourceCategoryRoundTripsThroughTheWireName() {
        assertEquals(Category.Resource, Category.fromWire("resource"))
    }
}

package io.github.r1b2ns.stackaudit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PowerTest {
    @Test
    fun androidValuesMap() {
        assertEquals(ChargeState.Charging, PowerLevels.androidCharge(2))
        assertEquals(ChargeState.Unplugged, PowerLevels.androidCharge(3))
        assertEquals(ChargeState.Unplugged, PowerLevels.androidCharge(4))
        assertEquals(ChargeState.Full, PowerLevels.androidCharge(5))
        assertEquals(ChargeState.Unknown, PowerLevels.androidCharge(1))
        assertEquals(ThermalState.Unknown, PowerLevels.androidThermal(null))
        assertEquals(ThermalState.Nominal, PowerLevels.androidThermal(0))
        assertEquals(ThermalState.Fair, PowerLevels.androidThermal(1))
        assertEquals(ThermalState.Serious, PowerLevels.androidThermal(2))
        assertEquals(ThermalState.Critical, PowerLevels.androidThermal(6))
        assertEquals(57, PowerLevels.percent(57, 100))
        assertEquals(50, PowerLevels.percent(1, 2))
        assertNull(PowerLevels.percent(-1, 100))
    }

    @Test
    fun appleValuesMap() {
        assertEquals(ChargeState.Unplugged, PowerLevels.appleCharge(1))
        assertEquals(ChargeState.Charging, PowerLevels.appleCharge(2))
        assertEquals(ChargeState.Full, PowerLevels.appleCharge(3))
        assertEquals(ChargeState.Unknown, PowerLevels.appleCharge(0))
        assertEquals(ThermalState.Critical, PowerLevels.appleThermal(3))
        assertEquals(ThermalState.Unknown, PowerLevels.appleThermal(9))
        assertEquals(42, PowerLevels.appleLevel(0.42f))
        assertNull(PowerLevels.appleLevel(-1f))
    }

    private class PowerProbe(
        val states: ArrayDeque<ThermalState>,
    ) : ResourceProbe {
        override val cores: Int = 1
        var powerReads = 0

        override fun read(): ProbeReading = ProbeReading(null, null)

        override fun power(): PowerState {
            powerReads++
            return PowerState(80, ChargeState.Unplugged, false, states.removeFirstOrNull() ?: ThermalState.Nominal)
        }
    }

    @Test
    fun powerIsReadEveryTenSecondsAndThermalChangesAreReported() {
        var clock = 0L
        val changes = mutableListOf<Pair<ThermalState, ThermalState>>()
        val probe = PowerProbe(ArrayDeque(listOf(ThermalState.Nominal, ThermalState.Serious)))
        val monitor = ResourceMonitor(probe, ResourceMonitoring(), { from, to -> changes += from to to }) { clock }
        assertEquals(ThermalState.Nominal, monitor.sample().power?.thermal)
        clock += 2_000
        assertEquals(ThermalState.Nominal, monitor.sample().power?.thermal)
        assertEquals(1, probe.powerReads)
        clock += 10_000
        assertEquals(ThermalState.Serious, monitor.sample().power?.thermal)
        assertEquals(2, probe.powerReads)
        assertEquals(listOf(ThermalState.Nominal to ThermalState.Serious), changes)
    }

    @Test
    fun thermalTitleShowsTheChange() {
        val payload = ResourcePayload(ResourceEventKind.ThermalChanged, signal = "thermal", thermal = ThermalState.Serious, previousThermal = ThermalState.Fair)
        assertEquals("Thermal state serious from fair", ResourceTitles.title(payload))
    }
}

package tj.zehn.rmbt.control

import tj.zehn.rmbt.RmbtCell
import tj.zehn.rmbt.RmbtCellSignal
import tj.zehn.rmbt.RmbtCellTechnology
import tj.zehn.rmbt.RmbtRadio
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RadioMapperTest {
    private val lte = RmbtCell(
        RmbtCellTechnology.LTE, registered = true, mcc = 436, mnc = 5, areaCode = 101, cellId = 26_000_001, pci = 7,
        channel = 1_300, signal = RmbtCellSignal(rsrp = -95, rsrq = -11, snr = 12, timingAdvance = 3),
    )
    private val neighbour = RmbtCell(RmbtCellTechnology.LTE, registered = false, pci = 210, channel = 1_300,
        signal = RmbtCellSignal(rsrp = -110))

    private var next = 0
    private fun map(samples: List<RadioSample>, networkType: Int = 13) =
        RadioMapper.radioInfo(samples, networkType, requestedMillis = 10_000) { "u${next++}" }

    @Test
    fun sendsEachCellOnceAndASignalOfTheServingOnePerSample() {
        val info = map(
            listOf(
                RadioSample(10_000, RmbtRadio(listOf(lte, neighbour))),
                RadioSample(11_500, RmbtRadio(listOf(lte.copy(signal = RmbtCellSignal(rsrp = -97)), neighbour))),
            )
        )!!

        assertEquals(
            listOf(
                RadioCellBody("u0", "4G", registered = true, active = true, mcc = 436, mnc = 5, areaCode = 101,
                    locationId = 26_000_001, primaryScramblingCode = 7, channelNumber = 1_300),
                RadioCellBody("u1", "4G", registered = false, active = false, primaryScramblingCode = 210,
                    channelNumber = 1_300),
            ),
            info.cells,
        )
        assertEquals(
            listOf(
                RadioSignalBody("u0", networkTypeId = 13, timeNs = 0, lteRsrp = -95, lteRsrq = -11, lteRssnr = 12,
                    timingAdvance = 3),
                RadioSignalBody("u0", networkTypeId = 13, timeNs = 1_500_000_000, lteRsrp = -97),
            ),
            info.signals,
        )
    }

    @Test
    fun aHandoverSendsBothServingCells() {
        val next = lte.copy(cellId = 26_000_002, pci = 8)

        val info = map(listOf(RadioSample(10_000, RmbtRadio(listOf(lte))), RadioSample(12_000, RmbtRadio(listOf(next)))))!!

        assertEquals(listOf(26_000_001L, 26_000_002L), info.cells.map { it.locationId })
        assertEquals(listOf("u0", "u1"), info.signals.map { it.cellUuid })
    }

    @Test
    fun sendsNrSignalsAsSsValues() {
        val nr = RmbtCell(RmbtCellTechnology.NR, registered = true, cellId = 68_719_476_000,
            signal = RmbtCellSignal(rsrp = -88, rsrq = -10, snr = 20))

        val signal = map(listOf(RadioSample(10_000, RmbtRadio(listOf(nr)))), networkType = 20)!!.signals.single()

        assertEquals(RadioSignalBody("u0", 20, 0, nrSsRsrp = -88, nrSsRsrq = -10, nrSsSinr = 20), signal)
    }

    @Test
    fun keepsTheTestsTypeOfTheCellsGeneration() {
        assertEquals(15, RadioMapper.signalNetworkType(RmbtCellTechnology.WCDMA, testType = 15)) // HSPA+
        assertEquals(41, RadioMapper.signalNetworkType(RmbtCellTechnology.LTE, testType = 41))
        assertEquals(41, RadioMapper.signalNetworkType(RmbtCellTechnology.NR, testType = 41))
        // An NR cell next to an LTE test is NSA, not 5G SA.
        assertEquals(41, RadioMapper.signalNetworkType(RmbtCellTechnology.NR, testType = 13))
        assertEquals(16, RadioMapper.signalNetworkType(RmbtCellTechnology.GSM, testType = 13))
        assertEquals(13, RadioMapper.signalNetworkType(RmbtCellTechnology.LTE, testType = 105))
    }

    @Test
    fun sendsNoCellsWithANonMobileTest() {
        val samples = listOf(RadioSample(10_000, RmbtRadio(listOf(lte), networkOperator = "43605")))

        assertNull(map(samples, networkType = 99))
        assertNull(RadioMapper.operators(samples, networkType = 99))
    }

    @Test
    fun sendsNoRadioInfoWithoutCells() {
        assertNull(map(emptyList()))
    }

    @Test
    fun dropsAndroidsUnavailableValues() {
        val cell = lte.copy(mcc = Int.MAX_VALUE, cellId = Int.MAX_VALUE.toLong(), signal = RmbtCellSignal(rsrp = Int.MAX_VALUE))

        val info = map(listOf(RadioSample(10_000, RmbtRadio(listOf(cell)))))!!

        assertNull(info.cells.single().mcc)
        assertNull(info.cells.single().locationId)
        assertNull(info.signals.single().lteRsrp)
    }

    @Test
    fun sendsTheLatestOperatorsInTheServersFormat() {
        val operators = RadioMapper.operators(
            listOf(
                RadioSample(10_000, RmbtRadio(listOf(lte), networkOperator = "43601", networkOperatorName = "Babilon")),
                RadioSample(11_000, RmbtRadio(listOf(lte), networkOperator = "43605", simOperator = "436005",
                    simOperatorName = " ")),
            ),
            networkType = 13,
        )!!

        assertEquals("436-05", operators.networkOperator)
        assertEquals("Babilon", operators.networkOperatorName)
        assertEquals("436-005", operators.simOperator)
        assertNull(operators.simOperatorName)
        assertNull(RadioMapper.mccMnc("436"))
    }
}

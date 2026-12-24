package tj.zehn.rmbt.control

import tj.zehn.rmbt.RmbtCell
import tj.zehn.rmbt.RmbtCellTechnology
import tj.zehn.rmbt.RmbtRadio
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** The cells the source gave at one moment of the test, epoch ms. */
internal data class RadioSample(val timeMillis: Long, val radio: RmbtRadio)

/**
 * The test's [RadioSample]s as open-rmbt-control reads them: `radioInfo`, and the operators. Only for a mobile test:
 * the server sets the test's network type from the signals' types, so cells sent with a Wi-Fi test would make it a
 * mobile one.
 */
internal object RadioMapper {
    private const val NANOS_PER_MILLI = 1_000_000L

    /** open-rmbt's code for LTE anchoring 5G NR (non-standalone). */
    private const val NR_NSA = 41

    /** "Mobile, technology unknown", as the SDK sends it. */
    private const val MOBILE_UNKNOWN = 105

    private val TYPES_2G = setOf(1, 2, 4, 7, 11, 16)
    private val TYPES_3G = setOf(3, 5, 6, 8, 9, 10, 12, 14, 15, 17)
    private val TYPES_4G = setOf(13, 19)

    fun isMobile(networkType: Int): Boolean = networkType in 1..NR_NSA || networkType == MOBILE_UNKNOWN

    /**
     * The cells once each (the same cell in every sample has one uuid), and a signal of each serving cell per sample;
     * null for a test that isn't mobile or without cells.
     */
    @OptIn(ExperimentalUuidApi::class)
    fun radioInfo(
        samples: List<RadioSample>,
        networkType: Int,
        requestedMillis: Long,
        newUuid: () -> String = { Uuid.random().toString() },
    ): RadioInfoBody? {
        if (!isMobile(networkType)) return null
        val ids = LinkedHashMap<RmbtCell, String>()
        val registered = mutableSetOf<RmbtCell>()
        val signals = mutableListOf<RadioSignalBody>()
        for (sample in samples.sortedBy { it.timeMillis }) {
            for (cell in sample.radio.cells) {
                val key = cell.copy(registered = false, signal = null)
                val uuid = ids.getOrPut(key, newUuid)
                if (!cell.registered) continue
                registered += key
                val signal = cell.signal ?: continue
                val nr = cell.technology == RmbtCellTechnology.NR
                signals += RadioSignalBody(
                    cellUuid = uuid,
                    networkTypeId = signalNetworkType(cell.technology, networkType),
                    timeNs = (sample.timeMillis - requestedMillis).coerceAtLeast(0) * NANOS_PER_MILLI,
                    signal = signal.dbm.known(),
                    bitErrorRate = signal.bitErrorRate.known(),
                    lteRsrp = signal.rsrp.known().takeUnless { nr },
                    lteRsrq = signal.rsrq.known().takeUnless { nr },
                    lteRssnr = signal.snr.known().takeUnless { nr },
                    lteCqi = signal.cqi.known(),
                    nrSsRsrp = signal.rsrp.known().takeIf { nr },
                    nrSsRsrq = signal.rsrq.known().takeIf { nr },
                    nrSsSinr = signal.snr.known().takeIf { nr },
                    timingAdvance = signal.timingAdvance.known(),
                )
            }
        }
        if (ids.isEmpty()) return null
        val cells = ids.map { (cell, uuid) ->
            val serving = cell in registered
            RadioCellBody(
                uuid = uuid,
                technology = cell.technology.generation,
                registered = serving,
                active = serving,
                mcc = cell.mcc.known(),
                mnc = cell.mnc.known(),
                areaCode = cell.areaCode.known(),
                locationId = cell.cellId.known(),
                primaryScramblingCode = cell.pci.known(),
                channelNumber = cell.channel.known(),
            )
        }
        return RadioInfoBody(cells, signals)
    }

    /** The latest sample's operators, for a mobile test; null otherwise. */
    fun operators(samples: List<RadioSample>, networkType: Int): RmbtRadio? {
        if (!isMobile(networkType)) return null
        val radios = samples.sortedBy { it.timeMillis }.map { it.radio }
        return RmbtRadio(
            cells = emptyList(),
            networkOperator = radios.lastNotNullOf { mccMnc(it.networkOperator) },
            networkOperatorName = radios.lastNotNullOf { it.networkOperatorName?.takeIf(String::isNotBlank) },
            simOperator = radios.lastNotNullOf { mccMnc(it.simOperator) },
            simOperatorName = radios.lastNotNullOf { it.simOperatorName?.takeIf(String::isNotBlank) },
        )
    }

    /**
     * A serving cell's signal type: the test's own type when it is of the cell's generation (HSPA+ for a 3G cell),
     * 5G NSA for the LTE anchor and the NR cell of a 5G NSA or LTE test (the server would count a lone NR type as 5G
     * SA), the cell's base type otherwise.
     */
    fun signalNetworkType(technology: RmbtCellTechnology, testType: Int): Int = when {
        testType == NR_NSA && (technology == RmbtCellTechnology.LTE || technology == RmbtCellTechnology.NR) -> NR_NSA
        testType in TYPES_4G && technology == RmbtCellTechnology.NR -> NR_NSA
        generation(testType) == technology.generation -> testType
        else -> technology.networkType
    }

    private fun generation(type: Int): String? = when (type) {
        in TYPES_2G -> "2G"
        in TYPES_3G -> "3G"
        in TYPES_4G -> "4G"
        20, NR_NSA -> "5G"
        else -> null
    }

    /** "43605" as the server's "436-05"; null for anything else. */
    fun mccMnc(code: String?): String? =
        code?.takeIf { it.length in 5..6 && it.all(Char::isDigit) }?.let { "${it.take(3)}-${it.drop(3)}" }

    // Android's CellInfo.UNAVAILABLE, should a source pass it on.
    private fun Int?.known(): Int? = takeUnless { it == Int.MAX_VALUE }
    private fun Long?.known(): Long? = takeUnless { it == Long.MAX_VALUE || it == Int.MAX_VALUE.toLong() }

    private inline fun <T, R : Any> List<T>.lastNotNullOf(value: (T) -> R?): R? = asReversed().firstNotNullOfOrNull(value)
}

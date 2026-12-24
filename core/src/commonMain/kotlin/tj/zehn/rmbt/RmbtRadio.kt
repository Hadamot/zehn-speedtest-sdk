package tj.zehn.rmbt

/**
 * The mobile cells the device sees at one moment, sent with a test as the NetCheck apps do (`radioInfo` of
 * `/result`): the server stores them in `radio_cell` and `radio_signal` and keeps the serving cell's identity, band
 * and weakest signal with the test. Read from the data SIM. Android only: iOS doesn't tell apps the cells. Since 0.4.0.
 *
 * @param cells the serving (registered) cells and the neighbours.
 * @param networkOperator the network's MCC and MNC, "43605" (Android `TelephonyManager.getNetworkOperator()`).
 * @param networkOperatorName the network's name, "Tcell".
 * @param simOperator the SIM's MCC and MNC.
 * @param simOperatorName the SIM's operator name.
 */
data class RmbtRadio(
    val cells: List<RmbtCell>,
    val networkOperator: String? = null,
    val networkOperatorName: String? = null,
    val simOperator: String? = null,
    val simOperatorName: String? = null,
)

/**
 * One mobile cell (a sector of a tower). A value the modem doesn't report is null (Android's `CellInfo.UNAVAILABLE`).
 *
 * @param technology the cell's radio access technology.
 * @param registered the device is registered on it (a serving cell); a neighbour otherwise.
 * @param areaCode LAC (2G, 3G) or TAC (4G, 5G).
 * @param cellId CID (2G), the 28-bit UTRAN/E-UTRAN cell id (3G, 4G) or the 36-bit NCI (5G).
 * @param pci BSIC (2G), PSC (3G), CPID (TD-SCDMA) or PCI (4G, 5G).
 * @param channel ARFCN, UARFCN, EARFCN or NR-ARFCN: the server derives the band from it.
 * @param signal the cell's signal; null for none.
 */
data class RmbtCell(
    val technology: RmbtCellTechnology,
    val registered: Boolean,
    val mcc: Int? = null,
    val mnc: Int? = null,
    val areaCode: Long? = null,
    val cellId: Long? = null,
    val pci: Int? = null,
    val channel: Int? = null,
    val signal: RmbtCellSignal? = null,
)

/**
 * A cell's radio access technology. Sent as its generation ("2G".."5G"), as the server groups cells, and its signals
 * with [networkType], the Android `NETWORK_TYPE_*` code, unless the test's own type is more precise.
 */
enum class RmbtCellTechnology(internal val generation: String, internal val networkType: Int) {
    GSM("2G", 16),
    WCDMA("3G", 3),
    TDSCDMA("3G", 17),
    LTE("4G", 13),
    NR("5G", 20),
}

/**
 * A cell's signal, as Android's `CellSignalStrength*` gives it; null when the modem doesn't report a value.
 *
 * @param dbm RSSI (2G) or RSCP (3G), dBm.
 * @param rsrp RSRP (4G) or SS-RSRP (5G), dBm.
 * @param rsrq RSRQ (4G) or SS-RSRQ (5G), dB.
 * @param snr RSSNR (4G) or SS-SINR (5G), dB.
 * @param cqi the channel quality indicator (4G).
 * @param timingAdvance the timing advance (2G, 4G).
 * @param bitErrorRate the bit error rate (2G).
 */
data class RmbtCellSignal(
    val dbm: Int? = null,
    val rsrp: Int? = null,
    val rsrq: Int? = null,
    val snr: Int? = null,
    val cqi: Int? = null,
    val timingAdvance: Int? = null,
    val bitErrorRate: Int? = null,
)

/**
 * The mobile cells for a test ([RmbtConfig.radio]). Asked when the test is requested, every second while it runs and
 * before the result is sent, on a background thread: answer at once, or null without cells. Since 0.4.0.
 */
fun interface RmbtRadioSource {
    fun current(): RmbtRadio?
}

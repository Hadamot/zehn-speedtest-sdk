package tj.zehn.rmbt.ui.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoTdscdma
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthNr
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import tj.zehn.rmbt.RmbtCell
import tj.zehn.rmbt.RmbtCellSignal
import tj.zehn.rmbt.RmbtCellTechnology
import tj.zehn.rmbt.RmbtRadio
import tj.zehn.rmbt.RmbtRadioSource
import java.util.concurrent.Executor

/**
 * The mobile cells of the data SIM for a test ([tj.zehn.rmbt.RmbtConfig.radio]): `TelephonyManager.getAllCellInfo()`,
 * refreshed with `requestCellInfoUpdate()` on Android 10+ (the plain list is the modem's last, maybe old one).
 * Needs `ACCESS_FINE_LOCATION`, the location turned on, and in the background (Android 10+)
 * `ACCESS_BACKGROUND_LOCATION`: without them Android gives no cells and the test is sent without them. The SDK never
 * asks for these permissions; the host app may hold them. CDMA cells are left out.
 */
internal class CellInfoSource(context: Context) : RmbtRadioSource {

    private val app = context.applicationContext

    private val telephony: TelephonyManager? = app.getSystemService(TelephonyManager::class.java)?.let { base ->
        val id = SubscriptionManager.getDefaultDataSubscriptionId()
        if (id == SubscriptionManager.INVALID_SUBSCRIPTION_ID) base
        else runCatching { base.createForSubscriptionId(id) }.getOrDefault(base)
    }

    /** The cells the last refresh brought (Android 10+), newer than the plain list. */
    @Volatile
    private var refreshed: List<CellInfo>? = null

    @SuppressLint("MissingPermission") // Checked right before; a revoked one throws and sends no cells.
    override fun current(): RmbtRadio? {
        if (!app.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) return null
        val telephony = telephony ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) refresh(telephony)
        val infos = refreshed ?: runCatching { telephony.allCellInfo }.getOrNull() ?: return null
        val cells = infos.mapNotNull { runCatching { it.toRmbtCell() }.getOrNull() }
        if (cells.isEmpty()) return null
        return RmbtRadio(
            cells = cells,
            networkOperator = runCatching { telephony.networkOperator }.getOrNull(),
            networkOperatorName = runCatching { telephony.networkOperatorName }.getOrNull(),
            simOperator = runCatching { telephony.simOperator }.getOrNull(),
            simOperatorName = runCatching { telephony.simOperatorName }.getOrNull(),
        )
    }

    /** Asks the modem for the cells now; the answer comes on a binder thread, for the next [current]. */
    @RequiresApi(Build.VERSION_CODES.Q)
    @SuppressLint("MissingPermission")
    private fun refresh(telephony: TelephonyManager) {
        runCatching {
            telephony.requestCellInfoUpdate(DIRECT, object : TelephonyManager.CellInfoCallback() {
                override fun onCellInfo(cellInfo: MutableList<CellInfo>) {
                    if (cellInfo.isNotEmpty()) refreshed = cellInfo.toList()
                }
            })
        }
    }

    private companion object {
        val DIRECT = Executor { it.run() }
    }
}

/** The cell as the core sends it; null for CDMA and unknown kinds. */
internal fun CellInfo.toRmbtCell(): RmbtCell? = when {
    this is CellInfoLte -> lte()
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && this is CellInfoNr -> nr()
    this is CellInfoWcdma -> wcdma()
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && this is CellInfoTdscdma -> tdscdma()
    this is CellInfoGsm -> gsm()
    else -> null
}

@Suppress("DEPRECATION") // mcc/mnc as Int before Android 9.
private fun CellInfoLte.lte(): RmbtCell {
    val id = cellIdentity
    val s = cellSignalStrength
    val api26 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    return RmbtCell(
        technology = RmbtCellTechnology.LTE,
        registered = isRegistered,
        mcc = code(id.mcc, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mccString else null),
        mnc = code(id.mnc, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mncString else null),
        areaCode = id.tac.known()?.toLong(),
        cellId = id.ci.known()?.toLong(),
        pci = id.pci.known(),
        channel = id.earfcn.known(),
        signal = RmbtCellSignal(
            rsrp = if (api26) s.rsrp.known() else null,
            rsrq = if (api26) s.rsrq.known() else null,
            snr = if (api26) s.rssnr.known() else null,
            cqi = if (api26) s.cqi.known() else null,
            timingAdvance = s.timingAdvance.known(),
        ),
    )
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun CellInfoNr.nr(): RmbtCell {
    val id = cellIdentity as CellIdentityNr
    val s = cellSignalStrength as CellSignalStrengthNr
    return RmbtCell(
        technology = RmbtCellTechnology.NR,
        registered = isRegistered,
        mcc = id.mccString?.toIntOrNull(),
        mnc = id.mncString?.toIntOrNull(),
        areaCode = id.tac.known()?.toLong(),
        cellId = id.nci.takeUnless { it == CellInfo.UNAVAILABLE_LONG },
        pci = id.pci.known(),
        channel = id.nrarfcn.known(),
        signal = RmbtCellSignal(rsrp = s.ssRsrp.known(), rsrq = s.ssRsrq.known(), snr = s.ssSinr.known()),
    )
}

@Suppress("DEPRECATION")
private fun CellInfoWcdma.wcdma(): RmbtCell {
    val id = cellIdentity
    return RmbtCell(
        technology = RmbtCellTechnology.WCDMA,
        registered = isRegistered,
        mcc = code(id.mcc, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mccString else null),
        mnc = code(id.mnc, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mncString else null),
        areaCode = id.lac.known()?.toLong(),
        cellId = id.cid.known()?.toLong(),
        pci = id.psc.known(),
        channel = id.uarfcn.known(),
        signal = RmbtCellSignal(dbm = cellSignalStrength.dbm.known()),
    )
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun CellInfoTdscdma.tdscdma(): RmbtCell {
    val id = cellIdentity
    return RmbtCell(
        technology = RmbtCellTechnology.TDSCDMA,
        registered = isRegistered,
        mcc = id.mccString?.toIntOrNull(),
        mnc = id.mncString?.toIntOrNull(),
        areaCode = id.lac.known()?.toLong(),
        cellId = id.cid.known()?.toLong(),
        pci = id.cpid.known(),
        channel = id.uarfcn.known(),
        signal = RmbtCellSignal(dbm = cellSignalStrength.dbm.known()),
    )
}

@Suppress("DEPRECATION")
private fun CellInfoGsm.gsm(): RmbtCell {
    val id = cellIdentity
    val s = cellSignalStrength
    return RmbtCell(
        technology = RmbtCellTechnology.GSM,
        registered = isRegistered,
        mcc = code(id.mcc, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mccString else null),
        mnc = code(id.mnc, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) id.mncString else null),
        areaCode = id.lac.known()?.toLong(),
        cellId = id.cid.known()?.toLong(),
        pci = id.bsic.known(),
        channel = id.arfcn.known(),
        signal = RmbtCellSignal(
            dbm = s.dbm.known(),
            bitErrorRate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) s.bitErrorRate.known() else null,
            timingAdvance = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) s.timingAdvance.known() else null,
        ),
    )
}

/** MCC or MNC: the string from Android 9 (the Int ones are deprecated there), else the Int one. */
private fun code(legacy: Int, string: String?): Int? = string?.toIntOrNull() ?: legacy.known()

/** Android's "not reported" (`CellInfo.UNAVAILABLE`, a constant of API 29 that older ones return too) as null. */
private fun Int.known(): Int? = takeUnless { it == Int.MAX_VALUE }

package tj.zehn.rmbt.ui.data

/**
 * The technology of a mobile connection: [generation] as shown ("4G", the same text the iOS SDK stores) and
 * [rmbtType], the RMBT network type sent with the test (the Android `NETWORK_TYPE_*` code, 41 for 5G NSA, as
 * open-rmbt-android sends them).
 */
internal data class CellTechnology(val generation: String, val rmbtType: Int) {

    companion object {
        /**
         * From `TelephonyManager.getDataNetworkType()` and `TelephonyDisplayInfo.getOverrideNetworkType()`
         * (0 when none), or null for an unknown type and Wi-Fi calling (IWLAN).
         */
        fun of(networkType: Int, overrideType: Int = OVERRIDE_NONE): CellTechnology? {
            val lte = networkType == LTE || networkType == LTE_CA
            if (lte && overrideType in NR_OVERRIDES) return CellTechnology(G5, NR_NSA)
            val generation = when (networkType) {
                in TYPES_2G -> G2
                in TYPES_3G -> G3
                LTE, LTE_CA -> G4
                NR -> G5
                else -> return null
            }
            return CellTechnology(generation, networkType)
        }

        private const val G2 = "2G"
        private const val G3 = "3G"
        private const val G4 = "4G"
        private const val G5 = "5G"

        // TelephonyManager.NETWORK_TYPE_*; LTE_CA (19) is hidden in the SDK.
        private const val LTE = 13
        private const val LTE_CA = 19
        private const val NR = 20

        /** open-rmbt's code for LTE anchoring 5G NR (non-standalone): Android has none. */
        const val NR_NSA = 41

        private const val OVERRIDE_NONE = 0
        // TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA, _NR_NSA_MMWAVE, _NR_ADVANCED.
        private val NR_OVERRIDES = setOf(3, 4, 5)

        // GPRS, EDGE, CDMA, 1xRTT, IDEN, GSM.
        private val TYPES_2G = setOf(1, 2, 4, 7, 11, 16)

        // UMTS, EVDO_0, EVDO_A, HSDPA, HSUPA, HSPA, EVDO_B, EHRPD, HSPAP, TD_SCDMA.
        private val TYPES_3G = setOf(3, 5, 6, 8, 9, 10, 12, 14, 15, 17)
    }
}

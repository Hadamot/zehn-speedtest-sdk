package tj.zehn.rmbt.ui.util

import org.junit.Assert.assertEquals
import org.junit.Test
import tj.zehn.rmbt.ui.R
import tj.zehn.rmbt.ui.model.NetworkKind

class NetworkIconsTest {

    @Test
    fun `a mobile test of a known generation shows that generation's bars`() {
        assertEquals(R.drawable.rmbt_ic_history_4g_3, historySignalIcon(NetworkKind.CELLULAR, 3, "4G"))
        assertEquals(R.drawable.rmbt_ic_history_5g_4, historySignalIcon(NetworkKind.CELLULAR, 4, "5G"))
        assertEquals(R.drawable.rmbt_ic_history_2g_1, historySignalIcon(NetworkKind.CELLULAR, 0, "2G"))
        assertEquals(R.drawable.rmbt_ic_history_3g_2, historySignalIcon(NetworkKind.CELLULAR, 2, "3G"))
    }

    @Test
    fun `a mobile test without the generation or the level is unknown`() {
        assertEquals(R.drawable.rmbt_ic_signal_unknown_small, historySignalIcon(NetworkKind.CELLULAR, 3, null))
        assertEquals(R.drawable.rmbt_ic_signal_unknown_small, historySignalIcon(NetworkKind.CELLULAR, null, "4G"))
    }

    @Test
    fun `Wi-Fi and Ethernet keep their icons`() {
        assertEquals(R.drawable.rmbt_ic_history_wifi_4, historySignalIcon(NetworkKind.WIFI, 4, null))
        assertEquals(R.drawable.rmbt_ic_history_wifi_1, historySignalIcon(NetworkKind.WIFI, 1, null))
        assertEquals(R.drawable.rmbt_ic_signal_unknown_small, historySignalIcon(NetworkKind.WIFI, null, null))
        assertEquals(R.drawable.rmbt_ic_ethernet, historySignalIcon(NetworkKind.ETHERNET, null, null))
    }

    @Test
    fun `the start screen labels each generation`() {
        assertEquals(R.drawable.rmbt_ic_4g, technologyLabelIcon("4G"))
        assertEquals(R.drawable.rmbt_ic_5g, technologyLabelIcon("5G"))
        assertEquals(0, technologyLabelIcon(null))
    }
}

package tj.zehn.rmbt.ui.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tj.zehn.rmbt.ui.model.NetworkKind

class CellTechnologyTest {

    @Test
    fun `each network type has its generation and is sent as its own code`() {
        assertEquals(CellTechnology("2G", 2), CellTechnology.of(2)) // EDGE
        assertEquals(CellTechnology("2G", 16), CellTechnology.of(16)) // GSM
        assertEquals(CellTechnology("3G", 15), CellTechnology.of(15)) // HSPA+
        assertEquals(CellTechnology("3G", 3), CellTechnology.of(3)) // UMTS
        assertEquals(CellTechnology("4G", 13), CellTechnology.of(13)) // LTE
        assertEquals(CellTechnology("4G", 19), CellTechnology.of(19)) // LTE CA
        assertEquals(CellTechnology("5G", 20), CellTechnology.of(20)) // NR
    }

    @Test
    fun `LTE with a 5G display override is 5G NSA`() {
        assertEquals(CellTechnology("5G", 41), CellTechnology.of(13, overrideType = 3)) // NR_NSA
        assertEquals(CellTechnology("5G", 41), CellTechnology.of(19, overrideType = 5)) // NR_ADVANCED
        // LTE CA / LTE Advanced Pro overrides stay 4G.
        assertEquals(CellTechnology("4G", 13), CellTechnology.of(13, overrideType = 1))
        assertEquals(CellTechnology("4G", 13), CellTechnology.of(13, overrideType = 2))
    }

    @Test
    fun `without the network type the serving cells tell the technology`() {
        assertEquals(CellTechnology("5G", 41), CellTechnology.ofServingCells(setOf(ServingCell.LTE, ServingCell.NR)))
        assertEquals(CellTechnology("5G", 20), CellTechnology.ofServingCells(setOf(ServingCell.NR)))
        assertEquals(CellTechnology("4G", 13), CellTechnology.ofServingCells(setOf(ServingCell.LTE)))
        // A 3G cell next to a GSM one: the newer one.
        assertEquals(CellTechnology("3G", 3), CellTechnology.ofServingCells(setOf(ServingCell.GSM, ServingCell.WCDMA)))
        assertEquals(CellTechnology("3G", 17), CellTechnology.ofServingCells(setOf(ServingCell.TDSCDMA)))
        assertEquals(CellTechnology("2G", 16), CellTechnology.ofServingCells(setOf(ServingCell.GSM)))
        assertEquals(CellTechnology("2G", 4), CellTechnology.ofServingCells(setOf(ServingCell.CDMA)))
        assertNull(CellTechnology.ofServingCells(emptySet()))
    }

    @Test
    fun `unknown types and Wi-Fi calling have no technology`() {
        assertNull(CellTechnology.of(0))
        assertNull(CellTechnology.of(18)) // IWLAN
        assertNull(CellTechnology.of(99))
    }

    @Test
    fun `a mobile test is sent with its network type when known`() {
        val lte = NetworkState(true, NetworkKind.CELLULAR, "Tcell", 3, CellTechnology.of(13))
        val nsa = NetworkState(true, NetworkKind.CELLULAR, "Tcell", 3, CellTechnology.of(13, overrideType = 3))
        val unknown = NetworkState(true, NetworkKind.CELLULAR, "Tcell", 3, null)

        assertEquals(13, lte.rmbtNetworkType)
        assertEquals("4G", lte.technology)
        assertEquals(41, nsa.rmbtNetworkType)
        assertEquals("5G", nsa.technology)
        assertEquals(105, unknown.rmbtNetworkType)
        assertNull(unknown.technology)
    }
}

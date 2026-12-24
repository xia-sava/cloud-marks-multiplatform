package to.sava.cloudmarksmultiplatform

import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopDeviceNameTest {
    // コンピューターの名前の前後の空白を除いたもの。無いか空なら Windows
    @Test
    fun usesComputerNameOrFallback() {
        assertEquals("STUDY-PC", desktopDeviceName(" STUDY-PC "))
        listOf(null, "", "  ").forEach { assertEquals("Windows", desktopDeviceName(it), "「$it」") }
    }
}

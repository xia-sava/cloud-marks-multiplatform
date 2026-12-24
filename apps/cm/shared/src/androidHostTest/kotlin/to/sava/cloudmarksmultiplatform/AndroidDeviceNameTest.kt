package to.sava.cloudmarksmultiplatform

import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidDeviceNameTest {
    // 機種の名前の前後の空白を除いたもの。無いか空なら Android
    @Test
    fun usesModelOrFallback() {
        assertEquals("Pixel 9", androidDeviceName(" Pixel 9 "))
        listOf(null, "", "  ").forEach { assertEquals("Android", androidDeviceName(it), "「$it」") }
    }
}

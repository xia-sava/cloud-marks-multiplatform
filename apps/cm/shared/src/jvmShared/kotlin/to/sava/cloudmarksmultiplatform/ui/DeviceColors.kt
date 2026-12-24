package to.sava.cloudmarksmultiplatform.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import to.sava.cloudmarksmultiplatform.storage.DeviceColor

/** 端末の色 1 つの、背景 [container] と、その上に載せる文字 [content] の色。 */
internal data class DeviceColorPair(val container: Color, val content: Color)

/**
 * 1 つのテーマの、端末の色の組。
 *
 * @property unknown 端末の色が知らない値のときの灰色
 */
internal class DeviceColorScheme(private val pairs: Map<DeviceColor, DeviceColorPair>, val unknown: DeviceColorPair) {
    /** 端末の色 [color] の組。知らない値（null）なら [unknown]。 */
    fun of(color: DeviceColor?): DeviceColorPair = color?.let { pairs.getValue(it) } ?: unknown
}

/** 明るいテーマの、端末の色の組。 */
internal val LIGHT_DEVICE_COLORS = DeviceColorScheme(
    pairs = mapOf(
        DeviceColor.RED to DeviceColorPair(Color(0xFFC62828), Color.White),
        DeviceColor.ORANGE to DeviceColorPair(Color(0xFFFF9800), Color(0xFF2B1700)),
        DeviceColor.YELLOW to DeviceColorPair(Color(0xFFFFDE21), Color(0xFF2A2200)),
        DeviceColor.GREEN to DeviceColorPair(Color(0xFF2E7D32), Color.White),
        DeviceColor.TEAL to DeviceColorPair(Color(0xFF4DD0C8), Color(0xFF00201D)),
        DeviceColor.BLUE to DeviceColorPair(Color(0xFF1565C0), Color.White),
        DeviceColor.PURPLE to DeviceColorPair(Color(0xFF7B1FA2), Color.White),
        DeviceColor.PINK to DeviceColorPair(Color(0xFFF06292), Color(0xFF2B0010)),
    ),
    unknown = DeviceColorPair(Color(0xFF616161), Color.White),
)

/** 暗いテーマの、端末の色の組。 */
internal val DARK_DEVICE_COLORS = DeviceColorScheme(
    pairs = mapOf(
        DeviceColor.RED to DeviceColorPair(Color(0xFFFF7B72), Color(0xFF2D0000)),
        DeviceColor.ORANGE to DeviceColorPair(Color(0xFFFFA94D), Color(0xFF2B1700)),
        DeviceColor.YELLOW to DeviceColorPair(Color(0xFFFFE15A), Color(0xFF2A2200)),
        DeviceColor.GREEN to DeviceColorPair(Color(0xFF7FD17F), Color(0xFF002204)),
        DeviceColor.TEAL to DeviceColorPair(Color(0xFF5CE0D8), Color(0xFF00201D)),
        DeviceColor.BLUE to DeviceColorPair(Color(0xFF8AB8FF), Color(0xFF001B3D)),
        DeviceColor.PURPLE to DeviceColorPair(Color(0xFFC9A0FF), Color(0xFF25005A)),
        DeviceColor.PINK to DeviceColorPair(Color(0xFFFF9EC6), Color(0xFF3A0020)),
    ),
    unknown = DeviceColorPair(Color(0xFFBDBDBD), Color(0xFF1F1F1F)),
)

/** いまのテーマの、端末の色の組。[CloudMarksApp] が、明るいテーマと暗いテーマに合わせて入れる。 */
internal val LocalDeviceColors = staticCompositionLocalOf { LIGHT_DEVICE_COLORS }

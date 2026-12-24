package to.sava.cloudmarksmultiplatform.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import to.sava.cloudmarksmultiplatform.storage.DeviceColor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 文字と背景のコントラスト比の下限（WCAG 2.2 の AA の、ふつうの大きさの文字）。 */
private const val TEXT_CONTRAST = 4.5f

/** 文字でない目印と、隣り合う色のコントラスト比の下限（WCAG 2.2 の AA）。 */
private const val GRAPHIC_CONTRAST = 3f

/** 相対輝度に足して、コントラスト比を求めるときの値（WCAG 2.2）。 */
private const val LUMINANCE_OFFSET = 0.05f

private fun contrast(first: Color, second: Color): Float =
    listOf(first.luminance(), second.luminance()).sorted().let { (dark, light) -> (light + LUMINANCE_OFFSET) / (dark + LUMINANCE_OFFSET) }

/** テーマの名前と、画面の色と、端末の色の組。 */
private val THEMES: List<Triple<String, ColorScheme, DeviceColorScheme>> = listOf(
    Triple("明るいテーマ", lightColorScheme(), LIGHT_DEVICE_COLORS),
    Triple("暗いテーマ", darkColorScheme(), DARK_DEVICE_COLORS),
)

/** 8 つの色と、知らない値（null）。 */
private val COLORS: List<DeviceColor?> = DeviceColor.entries + null

class DeviceColorsTest {
    // どのテーマのどの色でも、ラベルの文字と背景のコントラスト比が 4.5 以上
    @Test
    fun labelTextIsReadable() {
        THEMES.forEach { (theme, _, colors) ->
            COLORS.forEach { color ->
                val ratio = colors.of(color).let { contrast(it.container, it.content) }
                assertTrue(ratio >= TEXT_CONTRAST, "$theme の $color: $ratio")
            }
        }
    }

    // 色の丸は、どの行の背景（ふつうの行と、強調した行）の上でも、丸の色か縁取りのどちらかが、コントラスト比 3 以上で見える
    @Test
    fun dotIsVisibleOnRowBackgrounds() {
        THEMES.forEach { (theme, scheme, colors) ->
            val backgrounds = listOf(scheme.surface, scheme.primaryContainer, scheme.secondaryContainer, scheme.tertiaryContainer)
            backgrounds.forEach { background ->
                COLORS.forEach { color ->
                    val ratio = colors.of(color).let { maxOf(contrast(it.container, background), contrast(it.content, background)) }
                    assertTrue(ratio >= GRAPHIC_CONTRAST, "$theme の $color と $background: $ratio")
                }
            }
        }
    }

    // 8 つの色と灰色は、どのテーマでも互いに違う
    @Test
    fun colorsAreDistinct() {
        THEMES.forEach { (theme, _, colors) -> assertEquals(COLORS.size, COLORS.map { colors.of(it).container }.toSet().size, theme) }
    }
}

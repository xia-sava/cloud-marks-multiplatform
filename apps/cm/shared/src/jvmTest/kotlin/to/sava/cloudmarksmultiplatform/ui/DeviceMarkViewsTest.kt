package to.sava.cloudmarksmultiplatform.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import to.sava.cloudmarksmultiplatform.browse.DeviceMark
import to.sava.cloudmarksmultiplatform.storage.DeviceColor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SHORT_NAME = "PC"
private const val LONG_NAME = "とても長い名前を付けた居間のタブレット"

/** 目印を並べる枠の幅（dp。テストの画面の密度は 1 なので画素と同じ）と、目印に使ってよい幅。 */
private const val FRAME_WIDTH = 300
private const val AVAILABLE_WIDTH = FRAME_WIDTH * 0.4f

/** ラベル 1 つの幅の上限と、文の左右の余白（画素）。 */
private const val LABEL_MAX_WIDTH = 120f
private const val LABEL_PADDING = 6f

/** 丸 1 つの大きさと、並べた丸のあいだ（画素）。 */
private const val DOT_SIZE = 12f
private const val DOT_GAP = 4f

private fun marksOf(names: List<String>): List<DeviceMark> = names.map { DeviceMark(it, it, DeviceColor.BLUE) }

/** ラベルの文の要素 [this] の、ラベル全体の範囲。文の要素の範囲には、左右の余白が入らない。 */
private fun SemanticsNodeInteraction.labelBounds(): Rect =
    unclippedBounds().let { it.copy(left = it.left - LABEL_PADDING, right = it.right + LABEL_PADDING) }

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.labelBounds(name: String): Rect = onNodeWithContentDescription(deviceLabelDescription(name)).labelBounds()

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.dotBounds(name: String): Rect = onNodeWithContentDescription(deviceDotDescription(name)).unclippedBounds()

class FittedWidthsTest {
    // 収まるなら、どれもそのまま。収まらなければ、等分した幅より短いものはそのままにし、余りを長いものへ回す。並びは替えない
    @Test
    fun shortOnesKeepWidthAndLongOnesShareRest() {
        val cases = listOf(
            Triple(listOf(30, 50), 100, listOf(30, 50)),
            Triple(listOf(90, 20), 100, listOf(80, 20)),
            Triple(listOf(90, 20, 90), 100, listOf(40, 20, 40)),
            Triple(listOf(90, 90), 100, listOf(50, 50)),
            Triple(listOf(10, 60, 200), 100, listOf(10, 45, 45)),
            Triple(listOf(90, 20), 0, listOf(0, 0)),
            Triple(listOf(90, 20), -10, listOf(0, 0)),
            Triple(emptyList(), 100, emptyList()),
        )
        cases.forEach { (desired, available, expected) -> assertEquals(expected, fittedWidths(desired, available), "$desired / $available") }
    }
}

@OptIn(ExperimentalTestApi::class)
class DeviceMarkViewsTest {
    // 長い名前と並んだ短い名前は、省略せずに 1 つだけのときと同じ幅で出し、残りを長い名前に使う。合わせて、使ってよい幅に収める
    @Test
    fun shortLabelIsNotCutBesideLongOne() = runComposeUiTest {
        setContent {
            Row(Modifier.width(FRAME_WIDTH.dp)) { DeviceLabels(marksOf(listOf(LONG_NAME, SHORT_NAME))) }
            Row(Modifier.width(FRAME_WIDTH.dp)) { DeviceLabels(marksOf(listOf(SHORT_NAME))) }
        }

        val long = labelBounds(LONG_NAME)
        val (short, shortAlone) = onAllNodesWithContentDescription(deviceLabelDescription(SHORT_NAME))
            .let { nodes -> listOf(nodes[0], nodes[1]) }
            .map { it.labelBounds() }
        assertEquals(shortAlone.width, short.width)
        assertTrue(long.width > AVAILABLE_WIDTH / 2, "$long")
        assertTrue(long.right < short.left && short.right <= AVAILABLE_WIDTH, "$long $short")
    }

    // 収まる丸は、間を空けて並べる。収まらなければ、大きさを変えずに重ねて、使ってよい幅に収める
    @Test
    fun dotsOverlapInsteadOfShrinking() = runComposeUiTest {
        val few = (1..3).map { "few-$it" }
        val many = (1..12).map { "many-$it" }
        setContent {
            Row(Modifier.width(FRAME_WIDTH.dp)) { DeviceDots(marksOf(few)) }
            Row(Modifier.width(FRAME_WIDTH.dp)) { DeviceDots(marksOf(many)) }
        }

        assertEquals(listOf(0f, DOT_SIZE + DOT_GAP, (DOT_SIZE + DOT_GAP) * 2), few.map { dotBounds(it).left })
        val dots = many.map { dotBounds(it) }
        dots.forEach { assertEquals(DOT_SIZE, it.width, "$it") }
        assertEquals(many.size, dots.map { it.left }.toSet().size)
        assertTrue(dots.last().right <= AVAILABLE_WIDTH, "${dots.last()}")
    }

    // 使える幅に限りが無い（横にスクロールする枠の中など）ときは、詰めずに並べる。長い名前は 1 つの幅の上限で省略する
    @Test
    fun marksAreNotSqueezedInUnboundedWidth() = runComposeUiTest {
        val many = (1..12).map { "many-$it" }
        setContent {
            Row(Modifier.width(FRAME_WIDTH.dp).horizontalScroll(rememberScrollState())) {
                DeviceLabels(marksOf(listOf(LONG_NAME, SHORT_NAME)))
                DeviceDots(marksOf(many))
            }
        }

        assertEquals(LABEL_MAX_WIDTH, labelBounds(LONG_NAME).width)
        val dots = many.map { dotBounds(it) }
        dots.zipWithNext { left, right -> assertEquals(DOT_SIZE + DOT_GAP, right.left - left.left) }
    }
}

package to.sava.cloudmarksmultiplatform.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import to.sava.cloudmarksmultiplatform.browse.DeviceMark
import to.sava.cloudmarksmultiplatform.storage.DeviceColor

/** 端末の名前のラベル 1 つの幅の上限。長い名前は省略する。 */
private val DEVICE_LABEL_MAX_WIDTH = 120.dp

private val DEVICE_LABEL_SHAPE = RoundedCornerShape(4.dp)
private val DEVICE_LABEL_HORIZONTAL_PADDING = 6.dp
private val DEVICE_LABEL_VERTICAL_PADDING = 1.dp

/** 並べたラベルどうしと、並べた丸どうしのあいだ。 */
private val DEVICE_MARK_GAP = 4.dp

/** 端末の色の丸の大きさ。 */
private val DEVICE_DOT_SIZE = 12.dp

/** 端末の色の丸の縁取りの太さ。明るい色の丸が、明るい背景でも見えるようにする。 */
private val DEVICE_DOT_BORDER = 1.dp

/** 行の中で、ほかの端末の目印に使う幅の上限の、残りの幅に対する割合。狭い画面でも、タイトルと名前が読める幅を残す。 */
private const val DEVICE_MARKS_MAX_FRACTION = 0.4f

/**
 * 項目の行の右端に出す、その項目を最後に開いたほかの端末 [marks] のラベル。端末ごとに、端末の色の地に端末の名前を小さく書き、横に並べる。
 * 1 つの幅は [DEVICE_LABEL_MAX_WIDTH] まで、並べた幅は使える幅の [DEVICE_MARKS_MAX_FRACTION] までにする。並べて収まらなければ、
 * 短い名前の幅はそのままにして、長い名前の幅を詰める（[fittedWidths]）。入りきらない名前は省略する。
 */
@Composable
internal fun DeviceLabels(marks: List<DeviceMark>, modifier: Modifier = Modifier) {
    Layout(content = { marks.forEach { DeviceLabel(it) } }, modifier = modifier) { measurables, constraints ->
        val gap = DEVICE_MARK_GAP.roundToPx()
        val gaps = gap * (measurables.size - 1).coerceAtLeast(0)
        val desired = measurables.map { it.maxIntrinsicWidth(constraints.maxHeight) }
        val available = constraints.maxMarksWidth()?.let { it - gaps }
        val widths = available?.let { fittedWidths(desired, it) } ?: desired
        val placeables = measurables.zip(widths) { measurable, width ->
            measurable.measure(Constraints(maxWidth = width, maxHeight = constraints.maxHeight))
        }
        val height = placeables.maxOfOrNull { it.height } ?: 0
        layout(placeables.sumOf { it.width } + gaps, height) {
            placeables.fold(0) { x, placeable ->
                placeable.placeRelative(x, 0)
                x + placeable.width + gap
            }
        }
    }
}

/** 端末の名前のラベル 1 つ。読み上げでは、名前の代わりに説明（[deviceLabelDescription]）を読む。 */
@Composable
private fun DeviceLabel(mark: DeviceMark) {
    val colors = LocalDeviceColors.current.of(mark.color)
    Text(
        text = mark.name,
        color = colors.content,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .widthIn(max = DEVICE_LABEL_MAX_WIDTH)
            .background(colors.container, DEVICE_LABEL_SHAPE)
            .padding(horizontal = DEVICE_LABEL_HORIZONTAL_PADDING, vertical = DEVICE_LABEL_VERTICAL_PADDING)
            .clearAndSetSemantics { contentDescription = deviceLabelDescription(mark.name) },
    )
}

/**
 * フォルダの行に出す、最後に開いた項目がそのフォルダの中にあるほかの端末 [marks] の丸。端末ごとに、端末の色の丸を横に並べ、
 * 読み上げの説明（[deviceDotDescription]）を付ける。並べた幅は、使える幅の [DEVICE_MARKS_MAX_FRACTION] までにする。並べて収まらなければ、
 * 丸の大きさは変えずに、重ねて並べる。
 */
@Composable
internal fun DeviceDots(marks: List<DeviceMark>, modifier: Modifier = Modifier) {
    Layout(
        content = {
            marks.forEach { mark ->
                DeviceColorDot(mark.color, Modifier.semantics { contentDescription = deviceDotDescription(mark.name) })
            }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(Constraints()) }
        val dotSize = DEVICE_DOT_SIZE.roundToPx()
        val spaced = dotSize + DEVICE_MARK_GAP.roundToPx()
        val steps = (placeables.size - 1).coerceAtLeast(0)
        // 隣の丸までの距離。収まらなければ詰める
        val step = constraints.maxMarksWidth()
            ?.takeIf { steps > 0 }
            ?.let { available -> ((available - dotSize) / steps).coerceIn(0, spaced) }
            ?: spaced
        layout(step * steps + dotSize, dotSize) {
            placeables.forEachIndexed { index, placeable -> placeable.placeRelative(step * index, 0) }
        }
    }
}

/** 端末の色 [color] の丸。知らない値（null）なら灰色。色の組の文字の色で縁取る。 */
@Composable
internal fun DeviceColorDot(color: DeviceColor?, modifier: Modifier = Modifier) {
    val colors = LocalDeviceColors.current.of(color)
    Box(
        modifier
            .size(DEVICE_DOT_SIZE)
            .background(colors.container, CircleShape)
            .border(DEVICE_DOT_BORDER, colors.content, CircleShape),
    )
}

/** ほかの端末の目印を並べてよい幅。使える幅の [DEVICE_MARKS_MAX_FRACTION] まで。使える幅に限りが無ければ null。 */
private fun Constraints.maxMarksWidth(): Int? = if (hasBoundedWidth) (maxWidth * DEVICE_MARKS_MAX_FRACTION).toInt() else null

/**
 * 幅が [desired] のものを並べて、合計が [available] に収まるように詰めた、それぞれの幅。残りの幅を等分した幅より短いものは
 * そのままにして、余りを長いものへ回す。
 */
internal fun fittedWidths(desired: List<Int>, available: Int): List<Int> {
    val fitted = desired.toMutableList()
    desired.indices.sortedBy { desired[it] }.foldIndexed(available.coerceAtLeast(0)) { order, remaining, index ->
        fitted[index] = minOf(desired[index], remaining / (desired.size - order))
        remaining - fitted[index]
    }
    return fitted
}

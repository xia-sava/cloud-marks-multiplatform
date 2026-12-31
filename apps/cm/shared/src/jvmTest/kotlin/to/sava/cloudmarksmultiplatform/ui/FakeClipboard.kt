package to.sava.cloudmarksmultiplatform.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.platform.asAwtTransferable
import java.awt.datatransfer.DataFlavor

/** 入れたものを覚えるだけの、画面のテスト用のクリップボード。OS のクリップボードには触らない。 */
internal class FakeClipboard : Clipboard {
    private var entry: ClipEntry? = null

    /** null でなければ、入れようとしたときに投げる。 */
    var failure: IllegalStateException? = null

    /** 入っている文字列。何も入れていなければ null。 */
    @OptIn(ExperimentalComposeUiApi::class)
    val text: String? get() = entry?.asAwtTransferable?.getTransferData(DataFlavor.stringFlavor) as String?

    override val nativeClipboard: NativeClipboard get() = error("OS のクリップボードは使わない")

    override suspend fun getClipEntry(): ClipEntry? = entry

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        failure?.let { throw it }
        entry = clipEntry
    }
}

package to.sava.cloudmarksmultiplatform.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 2 つ以上の URL をコピーするときの、URL のあいだの区切り。 */
private const val URL_SEPARATOR = "\n"

/** 文字列 [text] を、クリップボードに入れる形にする。 */
internal expect fun textClipEntryOf(text: String): ClipEntry

/**
 * 渡した URL を、1 行に 1 つずつ、渡した順にクリップボードへ入れる関数。URL が無ければ何もしない。
 * コピーはこの関数を呼んだ部品が出ているあいだ続くので、コピーを始めたメニューや AppBar より長く出ている部品で呼ぶ。
 *
 * @param onStart コピーを始めるときに呼ぶ
 * @param onFailure ほかのアプリがクリップボードを使っているなどして、入れられなかったときに呼ぶ
 */
@Composable
internal fun rememberUrlCopy(onStart: () -> Unit, onFailure: (IllegalStateException) -> Unit): (List<String>) -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnFailure by rememberUpdatedState(onFailure)
    return remember(clipboard, scope) {
        { urls ->
            if (urls.isNotEmpty()) {
                currentOnStart()
                scope.launch {
                    val entry = textClipEntryOf(urls.joinToString(URL_SEPARATOR))
                    try {
                        clipboard.setClipEntry(entry)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (e: IllegalStateException) {
                        currentOnFailure(e)
                    }
                }
            }
        }
    }
}

package to.sava.cloudmarksmultiplatform.ui

import android.content.ClipData
import androidx.compose.ui.platform.ClipEntry

/** クリップボードの中身に付ける、利用者向けの短い説明。 */
private const val CLIP_LABEL = "URL"

internal actual fun textClipEntryOf(text: String): ClipEntry = ClipEntry(ClipData.newPlainText(CLIP_LABEL, text))

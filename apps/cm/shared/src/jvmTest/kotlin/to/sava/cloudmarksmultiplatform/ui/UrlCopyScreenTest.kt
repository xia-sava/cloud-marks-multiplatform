package to.sava.cloudmarksmultiplatform.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import to.sava.cloudmarksmultiplatform.app.ControllerFixture
import to.sava.cloudmarksmultiplatform.sync.initialManifest
import to.sava.cloudmarksmultiplatform.sync.item
import to.sava.cloudmarksmultiplatform.sync.seed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 読むだけのツリーにするための、マニフェストの形式のバージョン（対応しているバージョンより新しい）。 */
private const val NEWER_VERSION = 2

/** リストか検索の結果の、項目 [n]（[item]）の行を右クリックする。 */
@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.rightClickItemRow(n: Int) {
    itemRow(n).performMouseInput { rightClick() }
    waitForIdle()
}

/** リストか検索の結果の、項目 [n]（[item]）の行を長押しする。 */
@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.longPressItemRow(n: Int) {
    itemRow(n).performTouchInput { longClick() }
    waitForIdle()
}

/** メニューの「URL をコピー」を押す。 */
@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.clickCopyUrl() {
    onNodeWithText(COPY_URL_LABEL).performClick()
    waitForIdle()
}

@OptIn(ExperimentalTestApi::class)
class UrlCopyScreenTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val clipboard = FakeClipboard()

    /** コピーしても、項目を開かず、最後に開いた項目も替えていないか。 */
    private fun assertNothingOpened(fixture: ControllerFixture) {
        assertEquals(emptyList(), fixture.browserOpener.openedUrls)
        assertNull(fixture.state.lastOpenedItem)
    }

    // 右クリックのメニューの「URL をコピー」は、その項目の URL をコピーして、メニューを閉じる。最後に開いた項目は替えない
    @Test
    fun contextMenuCopiesUrl() = runCloudMarksScreenTest(temporaryFolder, clipboard = clipboard) { fixture ->
        rightClickItemRow(2)

        assertMenuRowsInOrder(listOf(COPY_URL_LABEL, RENAME_ITEM_LABEL, MOVE_LABEL, DELETE_LABEL))
        clickCopyUrl()

        assertEquals(item(2).url, clipboard.text)
        onNodeWithText(COPY_URL_LABEL).assertDoesNotExist()
        assertNothingOpened(fixture)
    }

    // 2 つ以上の項目を選んでいれば、選んだ順によらず、表示の並び順に 1 行に 1 つずつコピーする
    @Test
    fun contextMenuCopiesSelectedUrlsInDisplayOrder() = runCloudMarksScreenTest(temporaryFolder, clipboard = clipboard) { fixture ->
        clickItemRowWithKey(2, Key.CtrlLeft)
        clickItemRowWithKey(1, Key.CtrlLeft)
        rightClickItemRow(2)

        clickCopyUrl()

        assertEquals("${item(1).url}\n${item(2).url}", clipboard.text)
        assertEquals(setOf(item(1).id, item(2).id), fixture.state.browse.selectedItemIds)
    }

    // 書けないあいだ（読むだけのツリー）も、URL をコピーできる
    @Test
    fun copiesUrlWhenNotWritable() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { it.store.seed(initialManifest(version = NEWER_VERSION)) },
        clipboard = clipboard,
    ) { fixture ->
        assertFalse(fixture.state.canWrite)
        rightClickItemRow(1)

        onNodeWithText(COPY_URL_LABEL).assertIsEnabled()
        clickCopyUrl()

        assertEquals(item(1).url, clipboard.text)
    }

    // 検索の結果の右クリックのメニューは、開いているフォルダでないフォルダの項目の URL もコピーする
    @Test
    fun searchResultContextMenuCopiesUrl() = runCloudMarksScreenTest(temporaryFolder, clipboard = clipboard) { fixture ->
        // 項目のタイトルに共通する語で検索し、入力欄の文と項目の行の文を違えておく
        search("title")
        rightClickItemRow(3)

        clickCopyUrl()

        assertEquals(item(3).url, clipboard.text)
        assertNothingOpened(fixture)
    }

    // 長押しのメニューの「URL をコピー」は、長押しした項目の URL をコピーする。選ぶ状態には入らない
    @Test
    fun longPressMenuCopiesUrl() = runCloudMarksScreenTest(temporaryFolder, touchScreen = true, clipboard = clipboard) { fixture ->
        longPressItemRow(2)

        clickCopyUrl()

        assertEquals(item(2).url, clipboard.text)
        assertEquals(emptySet(), fixture.state.browse.selectedItemIds)
        assertNothingOpened(fixture)
    }

    // その他のオプションのメニューの「URL をコピー」は、選んでいる項目の URL をコピーし、選ぶのをやめる
    @Test
    fun moreOptionsCopiesUrlAndClearsSelection() =
        runCloudMarksScreenTest(temporaryFolder, touchScreen = true, clipboard = clipboard) { fixture ->
            longPressItemRow(1)
            tapText(SELECT_LABEL)
            onNodeWithContentDescription(MORE_OPTIONS_DESCRIPTION).performClick()

            clickCopyUrl()

            assertEquals(item(1).url, clipboard.text)
            assertEquals(emptySet(), fixture.state.browse.selectedItemIds)
            assertNothingOpened(fixture)
        }

    // クリップボードへ入れられなければ、そのことの帯を出し、理由をログに書く。次のコピーができたら、帯を消す
    @Test
    fun copyFailureShowsBannerUntilNextCopy() = runCloudMarksScreenTest(temporaryFolder, clipboard = clipboard) { fixture ->
        clipboard.failure = IllegalStateException("cannot open system clipboard")
        rightClickItemRow(1)

        clickCopyUrl()

        assertNull(clipboard.text)
        onNodeWithText(URL_COPY_FAILED_NOTICE).assertIsDisplayed()
        assertTrue(fixture.logs.any { "cannot open system clipboard" in it }, "${fixture.logs}")

        clipboard.failure = null
        rightClickItemRow(1)
        clickCopyUrl()

        assertEquals(item(1).url, clipboard.text)
        onNodeWithText(URL_COPY_FAILED_NOTICE).assertDoesNotExist()
    }
}

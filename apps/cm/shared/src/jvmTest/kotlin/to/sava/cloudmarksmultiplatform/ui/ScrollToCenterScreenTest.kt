package to.sava.cloudmarksmultiplatform.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.rightClick
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import to.sava.cloudmarksmultiplatform.app.BrowseViewFile
import to.sava.cloudmarksmultiplatform.app.ControllerFixture
import to.sava.cloudmarksmultiplatform.app.LastOpenedItem
import to.sava.cloudmarksmultiplatform.app.LastOpenedItemFile
import to.sava.cloudmarksmultiplatform.app.browseViewFile
import to.sava.cloudmarksmultiplatform.browse.BrowseView
import to.sava.cloudmarksmultiplatform.operations.ItemRef
import to.sava.cloudmarksmultiplatform.settings.SETTINGS
import to.sava.cloudmarksmultiplatform.storage.FolderEntry
import to.sava.cloudmarksmultiplatform.sync.FOLDER_A
import to.sava.cloudmarksmultiplatform.sync.ROOT_ID
import to.sava.cloudmarksmultiplatform.sync.fileId
import to.sava.cloudmarksmultiplatform.sync.folderId
import to.sava.cloudmarksmultiplatform.sync.initialManifest
import to.sava.cloudmarksmultiplatform.sync.item
import to.sava.cloudmarksmultiplatform.sync.replaceItemsAsOtherWriter
import to.sava.cloudmarksmultiplatform.sync.seed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** ツリーの、ルートフォルダの子のフォルダの数。テストの画面のツリーの枠（高さは 700 画素ほど）に収まらない。 */
private const val TREE_FOLDER_COUNT = 40

/** ツリーに足すフォルダの ID（[folderId] の番号）の、フォルダの番号に足す値。マニフェストの初めのフォルダの番号と重ならない。 */
private const val EXTRA_FOLDER_ID_OFFSET = 100

/** ツリーの枠の外にある、真ん中あたりのフォルダの番号。 */
private const val FAR_FOLDER_NUMBER = 20

/** ツリーの枠の中ほどより下だが、枠に全部収まっている、フォルダの番号。 */
private const val VISIBLE_FOLDER_NUMBER = 16

/** リストの枠の外にある、真ん中あたりの項目の番号（[LONG_ROOT_ITEMS] の項目）。 */
private const val FAR_ITEM_NUMBER = 25

/** リストの枠の中ほどより下だが、枠に全部収まっている、項目の番号。 */
private const val VISIBLE_ITEM_NUMBER = 10

/** フォルダ A に置く長い項目の並びの番号。ルートフォルダの項目の番号と重ならない。 */
private val LONG_A_ITEM_NUMBERS = 101..140

/** フォルダ A の長い項目の並びの、中ほどの項目の番号。 */
private const val MIDDLE_A_ITEM_NUMBER = 120

/** 行の中心と表示の範囲の中心の差の許容値（画素。丸めで揺れる分）。 */
private const val CENTER_TOLERANCE_PX = 2f

/** ルートフォルダの子に、[TREE_FOLDER_COUNT] 個のフォルダ（名前は [folderName]）を足したマニフェストを置く、起動の前の用意。 */
private val manyFolders: (ControllerFixture) -> Unit = { fixture ->
    val base = initialManifest()
    val extra = (1..TREE_FOLDER_COUNT).map { FolderEntry(extraFolderId(it), ROOT_ID, folderName(it), null, 0) }
    fixture.store.seed(base.copy(folders = base.folders + extra))
}

/** フォルダ A の項目を、テストの画面に収まらない [LONG_A_ITEM_NUMBERS] の項目にする、起動の前の用意。 */
private val longAItems: (ControllerFixture) -> Unit = { fixture ->
    fixture.store.replaceItemsAsOtherWriter(FOLDER_A, fileId(31), LONG_A_ITEM_NUMBERS.map { item(it) })
}

private fun extraFolderId(number: Int): String = folderId(EXTRA_FOLDER_ID_OFFSET + number)

private fun folderName(number: Int): String = "F$number"

/** 開いているフォルダを [folderId]、ツリーで開いているノードをルートフォルダだけにして、起動したときに復元する記録を置く。 */
private fun ControllerFixture.recordCurrentFolder(folderId: String) {
    BrowseViewFile(browseViewFile(appFiles.stateDirectory, SETTINGS.bucket, SETTINGS.prefix)) {}
        .write(BrowseView(folderId, setOf(ROOT_ID)))
}

/** 項目 [n]（[item]）をフォルダ [folderId] で開いたことを、最後に開いた項目の記録のファイルに書く。 */
private fun ControllerFixture.recordLastOpened(n: Int, folderId: String = ROOT_ID) {
    LastOpenedItemFile(appFiles.lastOpenedItemFile) {}.write(LastOpenedItem(item(n).id, folderId))
}

/** ツリーの枠のスクロールの範囲（表示の範囲）。根の座標。 */
@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.treeViewport(): Rect = onAllNodes(hasScrollToIndexAction())[0].unclippedBounds()

/** リストの枠のスクロールの範囲（表示の範囲）。根の座標。ツリーの枠の次に並ぶ。 */
@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.listViewport(): Rect = onAllNodes(hasScrollToIndexAction())[1].unclippedBounds()

/** 開いているフォルダ（名前が [name]）の、ツリーの行の範囲。AppBar の題にも同じ名前が先に出るので、その次のものを見る。 */
@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.currentFolderTreeRowBounds(name: String): Rect = onAllNodesWithText(name)[1].unclippedBounds()

/** 項目 [n] の行の範囲。 */
@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.itemRowBounds(n: Int): Rect = itemRow(n).unclippedBounds()

/** 検索の結果の、項目 [n]（[item]）の行。入力欄にタイトルと同じ語を入れていても、入力欄は除く。 */
@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.resultRow(n: Int): SemanticsNodeInteraction = onNode(hasText(item(n).title) and !hasSetTextAction())

/** 行 [row] が、表示の範囲 [viewport] に全部収まっていることを確かめる。 */
private fun assertFullyVisible(row: Rect, viewport: Rect) {
    assertTrue(row.top >= viewport.top && row.bottom <= viewport.bottom, "row=$row viewport=$viewport")
}

/** 行 [row] の中心が、表示の範囲 [viewport] の中心にあることを確かめる。 */
private fun assertCentered(row: Rect, viewport: Rect) {
    assertFullyVisible(row, viewport)
    assertTrue(abs(row.center.y - viewport.center.y) <= CENTER_TOLERANCE_PX, "row=$row viewport=$viewport")
}

@OptIn(ExperimentalTestApi::class)
class ScrollToCenterScreenTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    // 表示の範囲に収まらない数のフォルダがあるツリーで、見えない行のフォルダを記録して起動すると、その行の中心が表示の範囲の中心に来る
    @Test
    fun treeCentersRestoredFolderRow() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture ->
            manyFolders(fixture)
            fixture.recordCurrentFolder(extraFolderId(FAR_FOLDER_NUMBER))
        },
    ) {
        assertCentered(currentFolderTreeRowBounds(folderName(FAR_FOLDER_NUMBER)), treeViewport())
    }

    // ツリーで、開いているフォルダの行が最初から全部見えていれば、ツリーはスクロールしない（先頭の行が表示の範囲の上端にある）
    @Test
    fun treeDoesNotScrollWhenRowIsFullyVisible() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture ->
            manyFolders(fixture)
            fixture.recordCurrentFolder(extraFolderId(VISIBLE_FOLDER_NUMBER))
        },
    ) {
        val viewport = treeViewport()

        assertFullyVisible(currentFolderTreeRowBounds(folderName(VISIBLE_FOLDER_NUMBER)), viewport)
        assertEquals(viewport.top, treeRow(ROOT_FOLDER_LABEL).unclippedBounds().top)
    }

    // ツリーで、最後の行のフォルダのように、中心まで動かせない行は、動かせるところまでスクロールする（行の下端が表示の範囲の下端にある）
    @Test
    fun treeScrollsOnlyAsFarAsItCanForLastRow() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture ->
            manyFolders(fixture)
            fixture.recordCurrentFolder(extraFolderId(TREE_FOLDER_COUNT))
        },
    ) {
        val viewport = treeViewport()
        val row = currentFolderTreeRowBounds(folderName(TREE_FOLDER_COUNT))

        assertFullyVisible(row, viewport)
        assertTrue(abs(row.bottom - viewport.bottom) <= CENTER_TOLERANCE_PX, "row=$row viewport=$viewport")
    }

    // 長いリストの、見えない行の項目を最後に開いた項目として記録して起動すると、その行の中心が表示の範囲の中心に来る
    @Test
    fun listCentersLastOpenedItemRow() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture ->
            longRootItems(fixture)
            fixture.recordLastOpened(FAR_ITEM_NUMBER)
        },
    ) {
        assertCentered(itemRowBounds(FAR_ITEM_NUMBER), listViewport())
    }

    // 最後に開いた項目の行が最初から全部見えていれば、リストはスクロールしない（先頭の子のフォルダの行が表示の範囲の上端にある）
    @Test
    fun listDoesNotScrollWhenLastOpenedItemRowIsFullyVisible() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture ->
            longRootItems(fixture)
            fixture.recordLastOpened(VISIBLE_ITEM_NUMBER)
        },
    ) {
        val viewport = listViewport()

        assertFullyVisible(itemRowBounds(VISIBLE_ITEM_NUMBER), viewport)
        assertEquals(viewport.top, listFolderRow("A").unclippedBounds().top)
    }

    // フォルダを開いたあとに別の項目を開いて、最後に開いた項目が替わっても、リストはスクロールし直さない
    @Test
    fun listDoesNotScrollAgainWhenLastOpenedItemChanges() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture ->
            longRootItems(fixture)
            fixture.recordLastOpened(FAR_ITEM_NUMBER)
        },
    ) { fixture ->
        val before = itemRowBounds(FAR_ITEM_NUMBER)

        // 項目 1 の行は、スクロールして表示の範囲の外にある
        itemRow(1).assertDoesNotExist()
        runOnUiThread { fixture.controller.openItem(ItemRef(ROOT_ID, item(1).id)) }
        waitForIdle()

        assertEquals(item(1).id, fixture.state.lastOpenedItem?.itemId)
        assertEquals(before, itemRowBounds(FAR_ITEM_NUMBER))
    }

    // フォルダを開くたびに、最後に開いた項目の行までスクロールする。別のフォルダを開いて戻ると、戻ったフォルダのリストでもう一度スクロールする
    @Test
    fun listCentersLastOpenedItemRowEachTimeFolderIsOpened() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture ->
            longRootItems(fixture)
            fixture.recordLastOpened(FAR_ITEM_NUMBER)
        },
    ) { fixture ->
        assertCentered(itemRowBounds(FAR_ITEM_NUMBER), listViewport())

        runOnUiThread { fixture.controller.openFolder(FOLDER_A) }
        waitForIdle()
        itemRow(FAR_ITEM_NUMBER).assertDoesNotExist()
        runOnUiThread { fixture.controller.back() }
        waitForIdle()

        assertEquals(ROOT_ID, fixture.state.browse.currentFolderId)
        assertCentered(itemRowBounds(FAR_ITEM_NUMBER), listViewport())
    }

    // 検索を開いて閉じ、リストを出し直しても、最後に開いた項目の行までスクロールし直さない（先頭に戻したスクロールの位置のまま）
    @Test
    fun listDoesNotScrollAgainAfterSearchIsClosed() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture ->
            longRootItems(fixture)
            fixture.recordLastOpened(FAR_ITEM_NUMBER)
        },
    ) {
        assertCentered(itemRowBounds(FAR_ITEM_NUMBER), listViewport())
        onAllNodes(hasScrollToIndexAction())[1].performScrollToIndex(0)
        waitForIdle()
        assertEquals(listViewport().top, listFolderRow("A").unclippedBounds().top)

        search("")
        onNodeWithContentDescription(CLOSE_SEARCH_DESCRIPTION).performClick()
        waitForIdle()

        assertEquals(listViewport().top, listFolderRow("A").unclippedBounds().top)
        itemRow(FAR_ITEM_NUMBER).assertDoesNotExist()
    }

    // 検索の結果から項目が入っているフォルダを開いたときは、その項目の行が全部見える位置までスクロールし、最後に開いた項目の行までは
    // スクロールしない（最後に開いた項目が、同じフォルダの中ほどにあっても）
    @Test
    fun revealedItemWinsOverLastOpenedItem() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture ->
            longAItems(fixture)
            fixture.recordLastOpened(MIDDLE_A_ITEM_NUMBER, FOLDER_A)
        },
    ) { fixture ->
        val last = LONG_A_ITEM_NUMBERS.last()
        search(item(last).title)
        resultRow(last).performMouseInput { rightClick() }
        waitForIdle()
        onNodeWithText(OPEN_CONTAINING_FOLDER_LABEL).performClick()
        waitForIdle()

        assertEquals(FOLDER_A, fixture.state.browse.currentFolderId)
        assertFullyVisible(itemRowBounds(last), listViewport())
    }
}

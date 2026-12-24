package to.sava.cloudmarksmultiplatform.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performMouseInput
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import to.sava.cloudmarksmultiplatform.app.ControllerFixture
import to.sava.cloudmarksmultiplatform.app.LastOpenedItem
import to.sava.cloudmarksmultiplatform.app.LastOpenedItemFile
import to.sava.cloudmarksmultiplatform.sync.FOLDER_A
import to.sava.cloudmarksmultiplatform.sync.ROOT_ID
import to.sava.cloudmarksmultiplatform.sync.fileId
import to.sava.cloudmarksmultiplatform.sync.item
import to.sava.cloudmarksmultiplatform.sync.replaceItemsAsOtherWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** ルートフォルダの項目を 3 つにする、起動の前の用意。 */
private val threeRootItems: (ControllerFixture) -> Unit = {
    it.store.replaceItemsAsOtherWriter(ROOT_ID, fileId(30), (1..3).map { n -> item(n) })
}

/** [item] [n] をフォルダ [folderId] で開いたことを、最後に開いた項目の記録のファイルに書く。 */
private fun ControllerFixture.recordLastOpened(n: Int, folderId: String) {
    LastOpenedItemFile(appFiles.lastOpenedItemFile) {}.write(LastOpenedItem(item(n).id, folderId))
}

@OptIn(ExperimentalTestApi::class)
class LastOpenedItemScreenTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    // 項目をクリックして開くと、その行を、選んでいない行とも選んでいる行とも違う色で強調する。
    // 最後に開いた項目を選ぶと、選んでいる行と同じ色にする
    @Test
    fun openedItemRowIsHighlightedApartFromSelection() = runCloudMarksScreenTest(temporaryFolder, arrange = threeRootItems) { fixture ->
        val plain = itemRowBackground(1)

        itemRow(2).performMouseInput { click() }
        clickItemRowWithKey(3, Key.CtrlLeft)
        moveMouseToBlank()

        val lastOpened = itemRowBackground(2)
        val selected = itemRowBackground(3)
        assertEquals(item(2).id, fixture.state.lastOpenedItem?.itemId)
        assertEquals(plain, itemRowBackground(1))
        assertNotEquals(plain, lastOpened)
        assertNotEquals(plain, selected)
        assertNotEquals(selected, lastOpened)

        clickItemRowWithKey(2, Key.CtrlLeft)
        moveMouseToBlank()

        assertEquals(selected, itemRowBackground(2))
    }

    // 記録にある最後に開いた項目は、起動したときから強調する。別の項目を開くと、強調はその行へ移る
    @Test
    fun recordedItemIsHighlightedAndMovesOnOpen() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture ->
            threeRootItems(fixture)
            fixture.recordLastOpened(2, ROOT_ID)
        },
    ) {
        val plain = itemRowBackground(1)
        val lastOpened = itemRowBackground(2)
        assertNotEquals(plain, lastOpened)

        itemRow(3).performMouseInput { click() }
        moveMouseToBlank()

        assertEquals(plain, itemRowBackground(2))
        assertEquals(lastOpened, itemRowBackground(3))
    }

    // 記録にある最後に開いた項目が入っているフォルダの行を、ツリーでもリストの子のフォルダでも、最後に開いた項目の行と同じ色で
    // 強調する。そのフォルダの項目を読んでいなくても、記録したフォルダで決める。ルートフォルダの行は強調しない
    @Test
    fun foldersOfRecordedItemAreHighlighted() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture -> fixture.recordLastOpened(3, FOLDER_A) },
    ) {
        val plainTree = treeRowBackground("B")
        val plainList = listFolderRowBackground("B")
        val highlighted = treeRowBackground("A")
        assertNotEquals(plainTree, highlighted)
        assertNotEquals(plainList, listFolderRowBackground("A"))
        assertEquals(highlighted, listFolderRowBackground("A"))

        // 開いているフォルダを A にして、ルートフォルダの行を開いているフォルダの色でなくする
        treeRow("A").performMouseInput { click() }
        waitForIdle()

        assertEquals(plainTree, treeRowBackground(ROOT_FOLDER_LABEL))
        assertEquals(highlighted, itemRowBackground(3))
    }

    // 最後に開いた項目が入っているフォルダを開いていれば、ツリーのその行は、開いているフォルダの色で強調する
    @Test
    fun currentFolderColorWinsInTree() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture -> fixture.recordLastOpened(3, FOLDER_A) },
    ) {
        // 起動したときは、ルートフォルダを開いている
        val plainTree = treeRowBackground("B")
        val containing = treeRowBackground("A")
        val current = currentFolderTreeRowBackground(ROOT_FOLDER_LABEL)

        treeRow("A").performMouseInput { click() }
        waitForIdle()
        moveMouseToBlank(3)

        assertNotEquals(plainTree, current)
        assertNotEquals(containing, current)
        assertEquals(current, currentFolderTreeRowBackground("A"))
    }

    // 項目を開くと、その項目が入っているフォルダの行を、ツリーでもリストの子のフォルダでも強調する。
    // ルートフォルダの直下の項目を開くと、どのフォルダの行も強調しない
    @Test
    fun highlightedFoldersFollowOpenedItem() = runCloudMarksScreenTest(temporaryFolder) { fixture ->
        val plainTree = treeRowBackground("B")
        val plainList = listFolderRowBackground("B")
        assertEquals(plainTree, treeRowBackground("A"))
        assertEquals(plainList, listFolderRowBackground("A"))

        treeRow("A").performMouseInput { click() }
        waitForIdle()
        itemRow(3).performMouseInput { click() }
        waitForIdle()
        treeRow(ROOT_FOLDER_LABEL).performMouseInput { click() }
        moveMouseToBlank()

        assertEquals(LastOpenedItem(item(3).id, FOLDER_A), fixture.state.lastOpenedItem?.copy(openedAt = null))
        assertNotEquals(plainTree, treeRowBackground("A"))
        assertNotEquals(plainList, listFolderRowBackground("A"))

        itemRow(1).performMouseInput { click() }
        moveMouseToBlank()

        assertEquals(LastOpenedItem(item(1).id, ROOT_ID), fixture.state.lastOpenedItem?.copy(openedAt = null))
        assertEquals(plainTree, treeRowBackground("A"))
        assertEquals(plainList, listFolderRowBackground("A"))
    }
}

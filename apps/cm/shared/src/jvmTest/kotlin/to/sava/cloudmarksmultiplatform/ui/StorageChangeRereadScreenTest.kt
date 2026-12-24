package to.sava.cloudmarksmultiplatform.ui

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import to.sava.cloudmarksmultiplatform.app.ControllerFixture
import to.sava.cloudmarksmultiplatform.browse.SelectionMode
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.GetFault
import to.sava.cloudmarksmultiplatform.remote.UNREACHABLE_DETAIL
import to.sava.cloudmarksmultiplatform.sync.FOLDER_A
import to.sava.cloudmarksmultiplatform.sync.ROOT_ID
import to.sava.cloudmarksmultiplatform.sync.ROOT_ITEMS
import to.sava.cloudmarksmultiplatform.sync.SyncFailure
import to.sava.cloudmarksmultiplatform.sync.addFolderAsOtherWriter
import to.sava.cloudmarksmultiplatform.sync.folderId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** ほかの書き手が足すフォルダと、その名前。 */
private val OTHER_FOLDER = folderId(7)
private const val OTHER_FOLDER_NAME = "other"

private val indeterminateProgress = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)

/** S3 から読み直すきっかけの知らせを出し、描き終えるまで待つ。 */
@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.notifyStorageChange(fixture: ControllerFixture) {
    assertTrue(fixture.storageChanges.tryEmit(Unit))
    waitForIdle()
}

/** 前に読めたツリーがあるときの、知らせによる読み直しのあいだの画面。 */
@OptIn(ExperimentalTestApi::class)
class StorageChangeRereadScreenTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    // 読み直しているあいだは、進み具合の線を出さず、行の位置を動かさない。読み直すボタンと選んでいる項目を消すボタンは押せるままにする
    @Test
    fun rereadChangesNothingOnScreen() = runCloudMarksScreenTest(temporaryFolder) { fixture ->
        runOnUiThread { fixture.controller.selectItem(ROOT_ITEMS[0].id, SelectionMode.SINGLE) }
        waitForIdle()
        val top = assertNotNull(itemRowTop(1))
        val gate = fixture.stopNextGet(fixture.isManifest)

        notifyStorageChange(fixture)

        onAllNodes(indeterminateProgress).assertCountEquals(0)
        assertEquals(top, itemRowTop(1))
        onNodeWithContentDescription(RELOAD_DESCRIPTION).assertIsEnabled()
        onNodeWithContentDescription(DELETE_LABEL).assertIsEnabled()

        gate.complete(Unit)
        waitForIdle()

        onAllNodes(indeterminateProgress).assertCountEquals(0)
        assertEquals(top, itemRowTop(1))
    }

    // S3 につながらずに失敗しても、帯を出さず、行の位置を動かさない。ほかの失敗は帯に出す
    @Test
    fun onlyFailureOtherThanUnreachableShowsBanner() = runCloudMarksScreenTest(temporaryFolder) { fixture ->
        val top = assertNotNull(itemRowTop(1))
        fixture.store.unreachable = true

        notifyStorageChange(fixture)

        onNodeWithText(describeSyncFailure(SyncFailure.Unreachable(UNREACHABLE_DETAIL)).text).assertDoesNotExist()
        assertEquals(top, itemRowTop(1))

        fixture.store.unreachable = false
        fixture.store.onNextGet(GetFault.Forbidden, fixture.isManifest)
        notifyStorageChange(fixture)

        onNodeWithText(describeSyncFailure(SyncFailure.Forbidden).text).assertIsDisplayed()
    }

    // 読み直しているあいだに読み直すボタンを押すと、進み具合の線を出して読み直す
    @Test
    fun reloadButtonWorksDuringReread() = runCloudMarksScreenTest(temporaryFolder) { fixture ->
        fixture.stopNextGet(fixture.isManifest)
        notifyStorageChange(fixture)
        val gate = fixture.stopNextGet(fixture.isManifest)

        onNodeWithContentDescription(RELOAD_DESCRIPTION).performClick()
        waitForIdle()

        onAllNodes(indeterminateProgress).assertCountEquals(1)
        fixture.store.addFolderAsOtherWriter(OTHER_FOLDER)
        gate.complete(Unit)
        waitForIdle()
        onAllNodes(indeterminateProgress).assertCountEquals(0)
        assertTrue(onAllNodesWithText(OTHER_FOLDER_NAME).fetchSemanticsNodes().isNotEmpty())
    }

    // 項目をドラッグしているあいだに読み直しが始まって終わっても、ドラッグは続き、落としたフォルダへ移る
    @Test
    fun dragContinuesThroughReread() = runCloudMarksScreenTest(temporaryFolder) { fixture ->
        val from = itemRow(1).spot(RowSpot.MIDDLE)
        onRoot().performMouseInput {
            moveTo(from)
            press()
            moveBy(BEYOND_THRESHOLD)
        }
        waitForIdle()
        fixture.store.addFolderAsOtherWriter(OTHER_FOLDER)
        val gate = fixture.stopNextGet(fixture.isManifest)
        notifyStorageChange(fixture)
        gate.complete(Unit)
        waitForIdle()
        assertTrue(onAllNodesWithText(OTHER_FOLDER_NAME).fetchSemanticsNodes().isNotEmpty())

        val to = treeRow("A").spot(RowSpot.MIDDLE)
        onRoot().performMouseInput {
            moveTo(to)
            release()
        }
        waitForIdle()

        assertEquals(listOf(ROOT_ITEMS[1]), fixture.storedItems(ROOT_ID))
        assertTrue(ROOT_ITEMS[0] in fixture.storedItems(FOLDER_A))
    }
}

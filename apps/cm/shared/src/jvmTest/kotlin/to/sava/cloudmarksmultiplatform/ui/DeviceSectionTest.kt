package to.sava.cloudmarksmultiplatform.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import to.sava.cloudmarksmultiplatform.app.ControllerFixture
import to.sava.cloudmarksmultiplatform.app.DEFAULT_DEVICE_NAME
import to.sava.cloudmarksmultiplatform.app.OPENED_AT
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.DeleteFault
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.ListFault
import to.sava.cloudmarksmultiplatform.storage.DeviceColor
import to.sava.cloudmarksmultiplatform.storage.DeviceFile
import to.sava.cloudmarksmultiplatform.storage.OpenedItem
import to.sava.cloudmarksmultiplatform.storage.devicesKeyPrefix
import to.sava.cloudmarksmultiplatform.sync.ROOT_ID
import to.sava.cloudmarksmultiplatform.sync.SyncFailure
import to.sava.cloudmarksmultiplatform.sync.deviceId
import to.sava.cloudmarksmultiplatform.sync.item
import to.sava.cloudmarksmultiplatform.sync.placeDeviceFile
import to.sava.cloudmarksmultiplatform.sync.storedDeviceFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private val PHONE = deviceId(2)
private val TABLET = deviceId(3)

/** 項目を開いたことのある端末と、まだ何も開いていない端末の、端末ファイルを置く。 */
private val twoOtherDevices: (ControllerFixture) -> Unit = { fixture ->
    fixture.store.placeDeviceFile(PHONE, DeviceFile("Pixel 9", "red", OpenedItem(item(1).id, ROOT_ID, OPENED_AT)))
    fixture.store.placeDeviceFile(TABLET, DeviceFile("タブレット", "blue", opened = null))
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.openSettings() {
    onNodeWithContentDescription(SETTINGS_DESCRIPTION).performClick()
    waitForIdle()
}

/** この端末の色を選ぶ欄。 */
@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.colorField(): SemanticsNodeInteraction = onNodeWithText(DEVICE_COLOR_LABEL)

/** 確認のダイアログのボタン [label]。 */
private fun dialogButton(label: String): SemanticsMatcher = hasText(label) and hasClickAction() and hasAnyAncestor(isDialog())

/** 設定の画面の「端末」の節。 */
@OptIn(ExperimentalTestApi::class)
class DeviceSectionTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    // 名前の欄は、初めは既定の名前を出す。入れるたびに前後の空白を除いて反映し、空なら誤りを出して、前の名前のままにする
    @Test
    fun nameIsAppliedWithoutSaving() = runCloudMarksScreenTest(temporaryFolder) { fixture ->
        openSettings()
        onNodeWithText(DEVICE_SECTION_TITLE).performScrollTo().assertIsDisplayed()
        settingsField(DEVICE_NAME_LABEL).performScrollTo().assert(hasText(DEFAULT_DEVICE_NAME))
        onNodeWithText(DEVICE_NAME_HINT).assertExists()

        settingsField(DEVICE_NAME_LABEL).performTextReplacement(" 書斎の PC ")
        waitForIdle()
        assertEquals("書斎の PC", fixture.state.devices.ownName)
        settingsField(DEVICE_NAME_LABEL).assert(hasText(" 書斎の PC "))

        settingsField(DEVICE_NAME_LABEL).performTextReplacement("  ")
        waitForIdle()
        onNodeWithText(EMPTY_NAME_NOTICE).assertExists()
        onNodeWithText(DEVICE_NAME_HINT).assertDoesNotExist()
        assertEquals("書斎の PC", fixture.state.devices.ownName)
    }

    // 色の欄は、いまの色の名前を出し、一覧から選ぶと、保存の操作をせずに反映して端末ファイルにも書く
    @Test
    fun colorIsChosenFromList() = runCloudMarksScreenTest(temporaryFolder) { fixture ->
        openSettings()
        colorField().performScrollTo().assert(hasText(deviceColorName(DeviceColor.RED)))

        colorField().performClick()
        waitForIdle()
        DeviceColor.entries.drop(1).forEach { onNodeWithText(deviceColorName(it)).assertExists() }
        onNodeWithText(deviceColorName(DeviceColor.TEAL)).performScrollTo().performClick()
        waitForIdle()

        assertEquals(DeviceColor.TEAL, fixture.state.devices.ownDevice.color)
        colorField().assert(hasText(deviceColorName(DeviceColor.TEAL)))
        assertEquals("teal", fixture.store.storedDeviceFile(assertNotNull(fixture.state.devices.ownDevice.id))?.color)
    }

    // 色をまだ決めていなければ（ほかの端末の端末ファイルを読めていない）、色の欄は空のまま出し、選べる
    @Test
    fun undecidedColorIsEmptyField() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture ->
            fixture.store.onNextList(ListFault.ServerError) { keyPrefix -> keyPrefix == devicesKeyPrefix(fixture.store.prefix) }
        },
    ) { fixture ->
        assertNull(fixture.state.devices.ownDevice.color)
        openSettings()
        val field = colorField().performScrollTo()
        DeviceColor.entries.forEach { field.assert(!hasText(deviceColorName(it))) }

        field.performClick()
        waitForIdle()
        onNodeWithText(deviceColorName(DeviceColor.RED)).performClick()
        waitForIdle()

        assertEquals(DeviceColor.RED, fixture.state.devices.ownDevice.color)
    }

    // ほかの端末が無ければ、そのことを伝える文を出す
    @Test
    fun emptyListShowsNotice() = runCloudMarksScreenTest(temporaryFolder) {
        openSettings()

        onNodeWithText(OTHER_DEVICES_TITLE).performScrollTo().assertIsDisplayed()
        onNodeWithText(NO_OTHER_DEVICES_NOTICE).assertExists()
        onNodeWithText(DELETE_LABEL).assertDoesNotExist()
    }

    // ほかの端末の行に、名前と、最後に開いた日時と、削除のボタンを出す。日時が無ければ、日時の行を出さない
    @Test
    fun otherDevicesAreListed() = runCloudMarksScreenTest(temporaryFolder, arrange = twoOtherDevices) {
        openSettings()

        onNodeWithText("Pixel 9").performScrollTo().assertIsDisplayed()
        onNodeWithText("タブレット").assertExists()
        onNodeWithText(lastOpenedAtLine(OPENED_AT)).assertExists()
        onAllNodesWithText("最後に開いた日時", substring = true).assertCountEquals(1)
        onAllNodesWithText(DELETE_LABEL).assertCountEquals(2)
        onNodeWithText(NO_OTHER_DEVICES_NOTICE).assertDoesNotExist()
    }

    // 行の削除のボタンを押すと、名前を入れた確認を出す。キャンセルすれば消さず、確定すると消して一覧から除く
    @Test
    fun deviceIsDeletedAfterConfirmation() =
        runCloudMarksScreenTest(temporaryFolder, arrange = twoOtherDevices) { fixture ->
            openSettings()
            onAllNodesWithText(DELETE_LABEL).assertCountEquals(2)[0].performScrollTo().performClick()
            waitForIdle()
            onNodeWithText(DELETE_DEVICE_TITLE).assertIsDisplayed()
            onNodeWithText(deleteDeviceConfirmation("Pixel 9")).assertIsDisplayed()
            onNode(dialogButton(CANCEL_LABEL)).performClick()
            waitForIdle()
            onNodeWithText(DELETE_DEVICE_TITLE).assertDoesNotExist()
            assertNotNull(fixture.store.storedDeviceFile(PHONE))

            onAllNodesWithText(DELETE_LABEL)[0].performClick()
            waitForIdle()
            onNode(dialogButton(DELETE_LABEL)).performClick()
            waitForIdle()

            assertNull(fixture.store.storedDeviceFile(PHONE))
            onNodeWithText("Pixel 9").assertDoesNotExist()
            onNodeWithText("タブレット").assertExists()
        }

    // 消せなければ、一覧の下にそのことと理由を出し、端末を一覧に残す
    @Test
    fun deletionFailureIsShownInSection() =
        runCloudMarksScreenTest(temporaryFolder, arrange = twoOtherDevices) { fixture ->
            fixture.store.onNextDelete(DeleteFault.Forbidden)
            openSettings()
            onAllNodesWithText(DELETE_LABEL)[0].performScrollTo().performClick()
            waitForIdle()
            onNode(dialogButton(DELETE_LABEL)).performClick()
            waitForIdle()

            onNodeWithText(describeDeviceDeleteFailure(SyncFailure.Forbidden).text).assertExists()
            onNodeWithText("Pixel 9").assertExists()
        }
}

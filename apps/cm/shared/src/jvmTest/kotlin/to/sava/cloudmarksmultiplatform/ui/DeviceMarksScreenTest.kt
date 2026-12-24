package to.sava.cloudmarksmultiplatform.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.IntSize
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import to.sava.cloudmarksmultiplatform.app.ControllerFixture
import to.sava.cloudmarksmultiplatform.app.DEFAULT_DEVICE_NAME
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.ListFault
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.PutFault
import to.sava.cloudmarksmultiplatform.settings.DeviceSettings
import to.sava.cloudmarksmultiplatform.settings.DeviceSettingsFile
import to.sava.cloudmarksmultiplatform.settings.OwnDevice
import to.sava.cloudmarksmultiplatform.storage.DeviceColor
import to.sava.cloudmarksmultiplatform.storage.DeviceFile
import to.sava.cloudmarksmultiplatform.storage.OpenedItem
import to.sava.cloudmarksmultiplatform.storage.devicesKeyPrefix
import to.sava.cloudmarksmultiplatform.sync.FOLDER_A
import to.sava.cloudmarksmultiplatform.sync.ROOT_ID
import to.sava.cloudmarksmultiplatform.sync.SyncFailure
import to.sava.cloudmarksmultiplatform.sync.deviceId
import to.sava.cloudmarksmultiplatform.sync.item
import to.sava.cloudmarksmultiplatform.sync.placeDeviceFile
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 幅の狭い端末の画面の大きさ。 */
private val PHONE_WINDOW = IntSize(360, 700)

/** ラベル 1 つの幅の上限（画素。テストの画面の密度は 1）。 */
private const val LABEL_MAX_WIDTH = 120f

/** 端末 [id]（名前が [name]）が、項目 [n]（[item]）をフォルダ [folder] で最後に開いたとする端末ファイルを置く。 */
private fun ControllerFixture.placeOpened(id: Int, name: String, n: Int, folder: String, color: String = "blue") {
    store.placeDeviceFile(deviceId(id), DeviceFile(name, color, OpenedItem(item(n).id, folder)))
}

/** 端末 [name] のラベルか、ラベルのある行か。 */
private fun hasLabel(name: String): SemanticsMatcher = hasContentDescription(deviceLabelDescription(name))

/** 端末 [name] の丸のある行か。 */
private fun hasDot(name: String): SemanticsMatcher = hasContentDescription(deviceDotDescription(name))

/** 端末 [name] のラベルの要素。行にまとめる前の要素で探す。 */
@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.label(name: String): SemanticsNodeInteraction = onNode(hasLabel(name), useUnmergedTree = true)

/** 項目とフォルダの行に出す、ほかの端末の目印。 */
@OptIn(ExperimentalTestApi::class)
class DeviceMarksScreenTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    // ほかの端末が最後に開いた項目の行の右端に、端末の名前のラベルを、名前の順に並べる。ほかの項目の行には出さず、この端末のものも出さない。
    // ラベルの地は、端末の色
    @Test
    fun itemRowShowsDeviceLabels() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture ->
            fixture.placeOpened(3, "書斎の PC", n = 1, ROOT_ID, color = "red")
            fixture.placeOpened(2, "Pixel 9", n = 1, ROOT_ID, color = "blue")
        },
    ) {
        itemRow(2).performMouseInput { click() }
        moveMouseToBlank()

        itemRow(1).assert(hasLabel("Pixel 9")).assert(hasLabel("書斎の PC"))
        itemRow(2).assert(!hasLabel("Pixel 9") and !hasLabel("書斎の PC"))
        label(DEFAULT_DEVICE_NAME).assertDoesNotExist()
        val row = itemRow(1).unclippedBounds()
        val first = label("Pixel 9").unclippedBounds()
        val second = label("書斎の PC").unclippedBounds()
        assertTrue(row.center.x < first.left && first.right < second.left && second.right < row.right, "$row $first $second")
        // 画面のテーマは、テストを走らせる端末の設定に従う。色は、文字にかからない左上の隅で見る
        val pixels = label("Pixel 9").captureToImage().toPixelMap()
        val blues = listOf(LIGHT_DEVICE_COLORS, DARK_DEVICE_COLORS).map { it.of(DeviceColor.BLUE).container }
        assertContains(blues, pixels[0, 0])
    }

    // 狭い画面で長い名前の端末が並んでも、ラベルは幅の上限に収め、行の幅の半分より多くをタイトルに残す
    @Test
    fun longNamesLeaveRoomForTitle() {
        val names = listOf("とても長い名前を付けた居間のタブレット", "同じくらい長い名前を付けた書斎のコンピューター")
        runCloudMarksScreenTest(
            temporaryFolder,
            arrange = { fixture ->
                fixture.placeOpened(2, names[0], n = 1, ROOT_ID)
                fixture.placeOpened(3, names[1], n = 1, ROOT_ID)
                fixture.placeOpened(4, names[0], n = 2, ROOT_ID)
            },
            containerSize = mutableStateOf(PHONE_WINDOW),
        ) {
            itemRow(1).assertIsDisplayed()
            val row = itemRow(1).unclippedBounds()
            val labels = onAllNodes(hasLabel(names[0]) or hasLabel(names[1]), useUnmergedTree = true).fetchSemanticsNodes()

            assertEquals(3, labels.size)
            labels.forEach { assertTrue(it.size.width <= LABEL_MAX_WIDTH && it.positionInRoot.x > row.center.x, "${it.boundsInRoot} $row") }
        }
    }

    // ルートフォルダからその項目が入っているフォルダまで（ルートフォルダは除く）の、ツリーの行とリストの子のフォルダの行に、
    // 読み上げの説明を付けた丸を出す。フォルダを開くと、項目の行にラベルを出す
    @Test
    fun foldersContainingItemShowDots() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture ->
            fixture.placeOpened(2, "Pixel 9", n = 3, FOLDER_A)
            fixture.placeOpened(3, "タブレット", n = 3, FOLDER_A, color = "magenta")
        },
    ) {
        val hasDots = hasDot("Pixel 9") and hasDot("タブレット")
        treeRow("A").assert(hasDots)
        listFolderRow("A").assert(hasDots)
        val noDots = !hasDot("Pixel 9") and !hasDot("タブレット")
        treeRow("B").assert(noDots)
        listFolderRow("B").assert(noDots)
        label("Pixel 9").assertDoesNotExist()

        treeRow("A").performMouseInput { click() }
        waitForIdle()

        treeRow(ROOT_FOLDER_LABEL).assert(noDots)
        itemRow(3).assert(hasLabel("Pixel 9")).assert(hasLabel("タブレット"))
    }

    // 項目を消すと、その項目のラベルもフォルダの丸も消える
    @Test
    fun deletedItemHasNoMarks() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture -> fixture.placeOpened(2, "Pixel 9", n = 3, FOLDER_A) },
    ) { fixture ->
        treeRow("A").assert(hasDot("Pixel 9"))

        fixture.controller.openFolder(FOLDER_A)
        waitForIdle()
        fixture.controller.deleteItems(setOf(item(3).id))
        waitForIdle()
        treeRow(ROOT_FOLDER_LABEL).performMouseInput { click() }
        waitForIdle()

        treeRow("A").assert(!hasDot("Pixel 9"))
        listFolderRow("A").assert(!hasDot("Pixel 9"))
    }

    // 検索の結果の項目の行にも、同じラベルを出す
    @Test
    fun searchResultShowsDeviceLabels() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture -> fixture.placeOpened(2, "Pixel 9", n = 3, FOLDER_A) },
    ) {
        search("title")

        itemRow(3).assert(hasLabel("Pixel 9"))
        itemRow(1).assert(!hasLabel("Pixel 9"))
    }

    // 端末ファイルを書けなかったことと読めなかったことは、メインの画面の帯で伝え、それぞれ閉じられる
    @Test
    fun failuresAreShownInDismissibleBanners() = runCloudMarksScreenTest(
        temporaryFolder,
        arrange = { fixture ->
            // この端末の ID と色を決めておき、起動したときの端末ファイルの書き込みを、マニフェストを読めたときの 1 回だけにする
            val settings = DeviceSettings(ownDevice = OwnDevice(deviceId(1), color = DeviceColor.GREEN))
            DeviceSettingsFile(fixture.appFiles.deviceSettingsFile) {}.write(settings)
            fixture.store.onNextPut(PutFault.Forbidden) { it.startsWith(devicesKeyPrefix(fixture.store.prefix)) }
        },
    ) { fixture ->
        val writeFailure = describeDeviceWriteFailure(SyncFailure.Forbidden).text
        val readFailure = describeDeviceReadFailure(SyncFailure.Forbidden).text
        onNodeWithText(writeFailure).assertIsDisplayed()
        onNodeWithText(CLOSE_LABEL).performClick()
        waitForIdle()
        onNodeWithText(writeFailure).assertDoesNotExist()

        fixture.store.onNextList(ListFault.Forbidden)
        fixture.controller.reload()
        waitForIdle()
        onNodeWithText(readFailure).assertIsDisplayed()
        onNodeWithText(CLOSE_LABEL).performClick()
        waitForIdle()
        onNodeWithText(readFailure).assertDoesNotExist()
    }
}

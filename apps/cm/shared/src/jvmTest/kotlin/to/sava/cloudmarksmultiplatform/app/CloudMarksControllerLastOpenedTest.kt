package to.sava.cloudmarksmultiplatform.app

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import to.sava.cloudmarksmultiplatform.browse.SelectionMode
import to.sava.cloudmarksmultiplatform.browser.BrowserOpenResult
import to.sava.cloudmarksmultiplatform.browser.CHROME
import to.sava.cloudmarksmultiplatform.browser.FIREFOX
import to.sava.cloudmarksmultiplatform.browser.FakeBrowserOpener
import to.sava.cloudmarksmultiplatform.browser.FakeItemSharer
import to.sava.cloudmarksmultiplatform.browser.ItemShareResult
import to.sava.cloudmarksmultiplatform.operations.ItemRef
import to.sava.cloudmarksmultiplatform.sync.A_ITEMS
import to.sava.cloudmarksmultiplatform.sync.FOLDER_A
import to.sava.cloudmarksmultiplatform.sync.FixedClock
import to.sava.cloudmarksmultiplatform.sync.FolderReadResult
import to.sava.cloudmarksmultiplatform.sync.ROOT_ID
import to.sava.cloudmarksmultiplatform.sync.ROOT_ITEMS
import to.sava.cloudmarksmultiplatform.sync.fileId
import to.sava.cloudmarksmultiplatform.sync.replaceItemsAsOtherWriter
import to.sava.cloudmarksmultiplatform.sync.seed
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/** 記録のファイルにある、最後に開いた項目。無ければ null。 */
private fun ControllerFixture.recordedLastOpened(): LastOpenedItem? = LastOpenedItemFile(appFiles.lastOpenedItemFile) {}.read()

/** 項目 [itemId] を、フォルダ [folderId] で [OPENED_AT] に開いたときの、最後に開いた項目。 */
private fun openedIn(folderId: String, itemId: String): LastOpenedItem = LastOpenedItem(itemId, folderId, OPENED_AT)

/** ルートフォルダの項目 [index]（[ROOT_ITEMS]）を、ルートフォルダで開いたときの、最後に開いた項目。 */
private fun openedInRoot(index: Int): LastOpenedItem = openedIn(ROOT_ID, ROOT_ITEMS[index].id)

/**
 * 項目を開く 1 つの場合。
 *
 * @property browserOpener フィクスチャに渡す、項目をブラウザで開く仕組み
 * @property fail 起動したフィクスチャで、このあとの [open] が開けないようにする。開ける場合では何もしない
 * @property open 起動したフィクスチャで、項目を開く
 */
private class OpenCase(
    val name: String,
    val browserOpener: () -> FakeBrowserOpener = { FakeBrowserOpener() },
    val fail: (ControllerFixture) -> Unit = {},
    val open: (ControllerFixture) -> Unit,
)

/** ルートフォルダの項目 [index] を選んでから、[open] で開く。 */
private fun selectingRootItem(index: Int, open: (CloudMarksController) -> Unit): (ControllerFixture) -> Unit = { fixture ->
    fixture.controller.selectItem(ROOT_ITEMS[index].id, SelectionMode.TOGGLE)
    open(fixture.controller)
}

// runCurrent が ExperimentalCoroutinesApi であるため。
@OptIn(ExperimentalCoroutinesApi::class)
class CloudMarksControllerLastOpenedTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    /** マニフェストと保存済みの設定を置き、[arrange] のあとに起動したフィクスチャ。端末の時計は [clock]。 */
    private fun TestScope.started(
        browserOpener: FakeBrowserOpener = FakeBrowserOpener(),
        clock: Clock = FixedClock,
        arrange: (ControllerFixture) -> Unit = {},
    ): ControllerFixture {
        val fixture =
            ControllerFixture(this, temporaryFolder, browserOpener = browserOpener, itemSharer = FakeItemSharer(), clock = clock)
        fixture.store.seed()
        fixture.storeSettings()
        arrange(fixture)
        fixture.controller.start()
        runCurrent()
        return fixture
    }

    // 項目を 1 つだけ開けたら、その項目と、その項目が入っているフォルダと、開いた日時を最後に開いた項目として覚え、記録のファイルに書く。開き方は、
    // 一覧の既定のブラウザ、ブラウザを調べずに開く既定のブラウザ、メニューで選んだブラウザ（項目、選んだ 1 つの項目、直下の項目が 1 つの
    // フォルダ）、ほかのアプリ。直下の項目が 1 つのフォルダは、開いているフォルダでなく、項目を読んでいないフォルダ
    @Test
    fun singleOpenedItemIsRememberedWithFolder() = runTest {
        val cases = listOf(
            OpenCase("一覧の既定のブラウザ", open = { it.controller.openItem(rootItemRef(1)) }) to openedInRoot(1),
            OpenCase(
                "ブラウザを調べずに開く既定のブラウザ",
                browserOpener = { FakeBrowserOpener(browsers = listOf(FIREFOX)) },
                open = { it.controller.openItem(rootItemRef(1)) },
            ) to openedInRoot(1),
            OpenCase("メニューで選んだブラウザ", open = { it.controller.openItem(rootItemRef(1), FIREFOX) }) to openedInRoot(1),
            OpenCase("選んだ 1 つの項目", open = selectingRootItem(1) { it.openSelectedItems(FIREFOX) }) to openedInRoot(1),
            OpenCase("直下の項目が 1 つのフォルダ", open = { it.controller.openFolderItems(FOLDER_A, CHROME) }) to
                openedIn(FOLDER_A, A_ITEMS.single().id),
            OpenCase("ほかのアプリ", open = selectingRootItem(1) { it.openSelectedItemInOtherApp() }) to openedInRoot(1),
        )
        cases.forEach { (case, expected) ->
            val fixture = started(browserOpener = case.browserOpener())

            case.open(fixture)
            runCurrent()

            assertEquals(expected, fixture.state.lastOpenedItem, case.name)
            assertEquals(expected, fixture.recordedLastOpened(), case.name)
        }
    }

    // 開けなければ覚えない。前に開いた項目を、状態にも記録のファイルにも残す。開けないのは、一覧の既定のブラウザと、
    // ブラウザを調べずに開く既定のブラウザを起動できないとき、ほかのアプリで開こうとして、受け取れるアプリが無いか、一覧を出せないとき
    @Test
    fun failedOpenKeepsPreviousItem() = runTest {
        val launchFailed = BrowserOpenResult.LaunchFailed(detail = null)
        val openSecondInOtherApp = selectingRootItem(1) { it.openSelectedItemInOtherApp() }
        val cases = listOf(
            OpenCase(
                "一覧の既定のブラウザ",
                fail = { it.browserOpener.browserResult = launchFailed },
                open = { it.controller.openItem(rootItemRef(1)) },
            ),
            OpenCase(
                "ブラウザを調べずに開く既定のブラウザ",
                browserOpener = { FakeBrowserOpener(browsers = listOf(FIREFOX)) },
                fail = { it.browserOpener.defaultResult = launchFailed },
                open = { it.controller.openItem(rootItemRef(1)) },
            ),
            OpenCase(
                "ほかのアプリで、受け取れるアプリが無い",
                fail = { it.sharer.result = ItemShareResult.NoApp },
                open = openSecondInOtherApp,
            ),
            OpenCase(
                "ほかのアプリで、一覧を出せない",
                fail = { it.sharer.result = ItemShareResult.Failed },
                open = openSecondInOtherApp,
            ),
        )
        cases.forEach { case ->
            val fixture = started(browserOpener = case.browserOpener())
            fixture.controller.openItem(rootItemRef(0))
            runCurrent()
            assertEquals(openedInRoot(0), fixture.state.lastOpenedItem, case.name)
            case.fail(fixture)

            case.open(fixture)
            runCurrent()

            assertNotNull(fixture.state.browserNotice, case.name)
            assertEquals(openedInRoot(0), fixture.state.lastOpenedItem, case.name)
            assertEquals(openedInRoot(0), fixture.recordedLastOpened(), case.name)
        }
    }

    // 2 つ以上をまとめて開いたとき（選んだ項目、フォルダの直下）と、共有したときは、最後に開いた項目を替えない。
    // まとめて開く項目と共有する項目には、前に開いた項目と違う項目を先頭に置く
    @Test
    fun multipleOpenAndShareKeepLastOpened() = runTest {
        val fixture = started()
        fixture.controller.openItem(rootItemRef(1))
        runCurrent()
        assertEquals(openedInRoot(1), fixture.state.lastOpenedItem)

        ROOT_ITEMS.forEach { fixture.controller.selectItem(it.id, SelectionMode.TOGGLE) }
        fixture.controller.openSelectedItems(CHROME)
        fixture.controller.clearSelection()
        fixture.controller.openFolderItems(ROOT_ID, CHROME)
        fixture.controller.selectItem(ROOT_ITEMS[0].id, SelectionMode.TOGGLE)
        fixture.controller.shareSelectedItem()
        runCurrent()

        assertEquals(
            listOf(listOf(ROOT_ITEMS[1]), ROOT_ITEMS, ROOT_ITEMS).map { items -> items.map { it.url } },
            fixture.browserOpener.opened.map { request -> request.tabs.map { it.url } },
        )
        assertEquals(listOf(ROOT_ITEMS[0].url to ROOT_ITEMS[0].title), fixture.sharer.shared)
        assertEquals(openedInRoot(1), fixture.state.lastOpenedItem)
        assertEquals(openedInRoot(1), fixture.recordedLastOpened())
    }

    // 最後に開いた項目は、作り直したコントローラも、起動すると記録のファイルから読む
    @Test
    fun lastOpenedIsKeptAcrossControllers() = runTest {
        val first = started()
        first.controller.openItem(rootItemRef(1))
        runCurrent()

        val recreated = ControllerFixture(this, temporaryFolder, directory = first.directory)
        assertNull(recreated.state.lastOpenedItem)
        recreated.controller.start()
        runCurrent()

        assertEquals(openedInRoot(1), recreated.state.lastOpenedItem)
    }

    // 同じ項目を同じフォルダで開き直したときも、開いた日時を替え、記録のファイルにも書く
    @Test
    fun reopenedItemUpdatesOpenedAt() = runTest {
        val clock = TestClock(FixedClock.now())
        val fixture = started(clock = clock)
        fixture.controller.openItem(rootItemRef(1))
        runCurrent()
        assertEquals(openedInRoot(1), fixture.state.lastOpenedItem)

        clock.current += 5.minutes
        fixture.controller.openItem(rootItemRef(1))
        runCurrent()

        val reopened = openedInRoot(1).copy(openedAt = OPENED_AT + 5.minutes)
        assertEquals(reopened, fixture.state.lastOpenedItem)
        assertEquals(reopened, fixture.recordedLastOpened())
    }

    // フォルダの ID も開いた日時も持たない記録の項目は、起動して読めた項目に見つかったら、そのフォルダを記録する。開いた日時は無いまま
    @Test
    fun recordWithoutFolderGetsFolderOfLoadedItem() = runTest {
        val fixture = started { fixture ->
            Files.createDirectories(fixture.appFiles.stateDirectory)
            Files.writeString(fixture.appFiles.lastOpenedItemFile, """{"itemId":"${ROOT_ITEMS[1].id}"}""")
        }

        val expected = openedInRoot(1).copy(openedAt = null)
        assertEquals(expected, fixture.state.lastOpenedItem)
        assertEquals(expected, fixture.recordedLastOpened())
    }

    // 記録が壊れていれば、まだ何も開いていないものとして起動し、ログに書く。画面には何も出さない
    @Test
    fun brokenRecordStartsWithoutLastOpened() = runTest {
        val fixture = started { fixture ->
            Files.createDirectories(fixture.appFiles.stateDirectory)
            Files.writeString(fixture.appFiles.lastOpenedItemFile, "not json")
        }

        assertNull(fixture.state.lastOpenedItem)
        assertEquals(1, fixture.logs.count { it.startsWith("最後に開いた項目の記録が") })
        assertEquals(Screen.MAIN, fixture.state.screen)
        assertNull(fixture.state.browserNotice)
    }

    // 記録を書けなくても、ログに書くだけで、画面には何も出さない。最後に開いた項目は状態に入れる
    @Test
    fun writeFailureIsOnlyLogged() = runTest {
        val fixture = started { fixture -> Files.createDirectories(fixture.appFiles.lastOpenedItemFile.resolve("child")) }

        fixture.controller.openItem(rootItemRef(1))
        runCurrent()

        assertEquals(openedInRoot(1), fixture.state.lastOpenedItem)
        assertEquals(1, fixture.logs.count { it.startsWith("最後に開いた項目の記録を書けなかった") })
        assertNull(fixture.state.browserNotice)
    }

    // 最後に開いた項目を別のフォルダへ移すと、移した先のフォルダを状態と記録に入れる。消しても、最後に開いた項目と記録はそのまま
    @Test
    fun movedItemFolderIsFollowedAndDeleteKeepsRecord() = runTest {
        val fixture = started()
        val opened = ROOT_ITEMS[0].id
        fixture.controller.openItem(ItemRef(ROOT_ID, opened))
        runCurrent()

        fixture.controller.moveItems(ROOT_ID, listOf(opened), FOLDER_A)
        runCurrent()
        assertEquals(WriteOutcome.Written, fixture.state.write.outcome)
        assertEquals(openedIn(FOLDER_A, opened), fixture.state.lastOpenedItem)
        assertEquals(openedIn(FOLDER_A, opened), fixture.recordedLastOpened())

        fixture.controller.openFolder(FOLDER_A)
        runCurrent()
        fixture.controller.selectItem(opened, SelectionMode.SINGLE)
        fixture.controller.deleteSelectedItems()
        runCurrent()
        assertEquals(WriteOutcome.Written, fixture.state.write.outcome)

        assertEquals(openedIn(FOLDER_A, opened), fixture.state.lastOpenedItem)
        assertEquals(openedIn(FOLDER_A, opened), fixture.recordedLastOpened())
    }

    // ほかの書き手が最後に開いた項目を別のフォルダへ移したあと、読み直して元のフォルダに無くても、記録は替えない。
    // 移した先のフォルダの項目を読むと、そのフォルダを状態と記録に入れる
    @Test
    fun itemMovedByOtherWriterIsFollowedWhenDestinationIsRead() = runTest {
        val fixture = started()
        fixture.controller.openItem(rootItemRef(1))
        runCurrent()
        fixture.store.replaceItemsAsOtherWriter(ROOT_ID, fileId(30), listOf(ROOT_ITEMS[0]))
        fixture.store.replaceItemsAsOtherWriter(FOLDER_A, fileId(31), A_ITEMS + ROOT_ITEMS[1])

        fixture.controller.reload()
        runCurrent()
        assertEquals(FolderReadResult.Loaded(listOf(ROOT_ITEMS[0])), fixture.state.browse.currentItems)
        assertEquals(openedInRoot(1), fixture.state.lastOpenedItem)
        assertEquals(openedInRoot(1), fixture.recordedLastOpened())

        fixture.controller.openFolder(FOLDER_A)
        runCurrent()
        assertIs<FolderReadResult.Loaded>(fixture.state.browse.currentItems)
        assertEquals(openedIn(FOLDER_A, ROOT_ITEMS[1].id), fixture.state.lastOpenedItem)
        assertEquals(openedIn(FOLDER_A, ROOT_ITEMS[1].id), fixture.recordedLastOpened())
    }
}

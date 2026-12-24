package to.sava.cloudmarksmultiplatform.app

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import to.sava.cloudmarksmultiplatform.browse.BrowseView
import to.sava.cloudmarksmultiplatform.browse.SelectionMode
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore
import to.sava.cloudmarksmultiplatform.settings.ConnectionSettings
import to.sava.cloudmarksmultiplatform.settings.SETTINGS
import to.sava.cloudmarksmultiplatform.settings.SettingsForm
import to.sava.cloudmarksmultiplatform.storage.FolderEntry
import to.sava.cloudmarksmultiplatform.storage.Manifest
import to.sava.cloudmarksmultiplatform.storage.itemsFileKey
import to.sava.cloudmarksmultiplatform.sync.FOLDER_A
import to.sava.cloudmarksmultiplatform.sync.FOLDER_B
import to.sava.cloudmarksmultiplatform.sync.FolderReadResult
import to.sava.cloudmarksmultiplatform.sync.ROOT_FILE_ID
import to.sava.cloudmarksmultiplatform.sync.ROOT_ID
import to.sava.cloudmarksmultiplatform.sync.ROOT_ITEMS
import to.sava.cloudmarksmultiplatform.sync.fileId
import to.sava.cloudmarksmultiplatform.sync.folderId
import to.sava.cloudmarksmultiplatform.sync.gets
import to.sava.cloudmarksmultiplatform.sync.initialManifest
import to.sava.cloudmarksmultiplatform.sync.item
import to.sava.cloudmarksmultiplatform.sync.itemsFileBody
import to.sava.cloudmarksmultiplatform.sync.seed
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** A の子のフォルダ。 */
private val FOLDER_A1 = folderId(3)

/** A1 の項目ファイルの ID。 */
private val A1_FILE_ID = fileId(7)

/** A1 の項目。 */
private val A1_ITEMS = listOf(item(7))

/** プレフィックスだけが [SETTINGS] と違う接続先。バケットが同じなので、同じストレージ（同じツリー）を読む。 */
private val OTHER_PREFIX = SETTINGS.copy(prefix = "other_prefix")

/** ルートフォルダ（項目 2 つ）→ A（項目 1 つ。→ A1（項目 1 つ））、B（項目なし）のマニフェスト。 */
private fun manifestWithA1(): Manifest =
    initialManifest().let { manifest ->
        val a1 = FolderEntry(FOLDER_A1, FOLDER_A, "A1", A1_FILE_ID, A1_ITEMS.size)
        manifest.copy(folders = manifest.folders.flatMap { if (it.id == FOLDER_A) listOf(it, a1) else listOf(it) })
    }

/** [manifestWithA1] と、ルートフォルダと A と A1 の項目ファイルを置く。 */
private fun FakeObjectStore.seedWithA1() {
    seed(manifestWithA1())
    overwrite(itemsFileKey(prefix, FOLDER_A1, A1_FILE_ID), itemsFileBody(FOLDER_A1, A1_ITEMS))
}

/** 接続先 [settings] の、開いているフォルダとツリーで開いているノードの記録のファイル。 */
private fun ControllerFixture.browseViewPath(settings: ConnectionSettings = SETTINGS): Path =
    browseViewFile(appFiles.stateDirectory, settings.bucket, settings.prefix)

/** 接続先 [settings] の記録にある、開いているフォルダとツリーで開いているノード。無ければ null。 */
private fun ControllerFixture.recordedView(settings: ConnectionSettings = SETTINGS): BrowseView? =
    BrowseViewFile(browseViewPath(settings)) {}.read()

/** 接続先 [settings] の記録として、開いているフォルダとツリーで開いているノード [view] を置く。 */
private fun ControllerFixture.placeView(view: BrowseView, settings: ConnectionSettings = SETTINGS) {
    BrowseViewFile(browseViewPath(settings)) {}.write(view)
}

/** 設定の画面を開き、接続先を [settings] にして保存する。 */
private fun ControllerFixture.saveTarget(settings: ConnectionSettings) {
    controller.openSettings()
    controller.editSettings(SettingsForm.of(settings))
    controller.saveSettings()
}

// runCurrent が ExperimentalCoroutinesApi であるため。
@OptIn(ExperimentalCoroutinesApi::class)
class CloudMarksControllerBrowseViewTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    /** A の下に A1 のあるマニフェストと保存済みの設定を置き、[arrange] のあとに起動したフィクスチャ。 */
    private fun TestScope.started(arrange: (ControllerFixture) -> Unit = {}): ControllerFixture {
        val fixture = ControllerFixture(this, temporaryFolder)
        fixture.store.seedWithA1()
        fixture.storeSettings()
        arrange(fixture)
        fixture.controller.start()
        runCurrent()
        return fixture
    }

    // 記録がある状態で起動すると、記録したフォルダを開き、ツリーでは記録したノードと、開いたフォルダの祖先を開く。履歴は空。
    // 復元したフォルダの項目はマニフェストと一緒に読んで見せ、ルートフォルダの項目は読まない
    @Test
    fun recordedViewIsRestoredOnStart() = runTest {
        val fixture = started { it.placeView(BrowseView(FOLDER_A1, setOf(FOLDER_B))) }

        val browse = fixture.state.browse
        assertEquals(FOLDER_A1, browse.currentFolderId)
        assertEquals(setOf(FOLDER_B, FOLDER_A, ROOT_ID), browse.expandedFolders)
        assertEquals(emptyList(), browse.history)
        assertEquals(FolderReadResult.Loaded(A1_ITEMS), browse.currentItems)
        assertEquals(1, fixture.store.gets { it == fixture.itemsKey(FOLDER_A1, A1_FILE_ID) }.size)
        assertEquals(0, fixture.store.gets { it == fixture.itemsKey(ROOT_ID, ROOT_FILE_ID) }.size)
    }

    // 記録が無ければ、ルートフォルダを開き、ツリーではルートフォルダだけを開く。読めたら、その組を記録のファイルに書く
    @Test
    fun withoutRecordStartsAtRootAndRecordsIt() = runTest {
        val fixture = started()

        assertEquals(ROOT_ID, fixture.state.browse.currentFolderId)
        assertEquals(setOf(ROOT_ID), fixture.state.browse.expandedFolders)
        assertEquals(BrowseView(ROOT_ID, setOf(ROOT_ID)), fixture.recordedView())
    }

    // フォルダを開く・ノードを開閉する・戻ると、開いているフォルダとツリーで開いているノードの組を記録のファイルに書く
    @Test
    fun changesAreRecorded() = runTest {
        val fixture = started { it.recordStaleFileDeletion() }

        fixture.controller.openFolder(FOLDER_A1)
        runCurrent()
        assertEquals(BrowseView(FOLDER_A1, setOf(ROOT_ID, FOLDER_A, FOLDER_A1)), fixture.recordedView())

        fixture.controller.toggleExpanded(FOLDER_A)
        runCurrent()
        assertEquals(BrowseView(FOLDER_A1, setOf(ROOT_ID, FOLDER_A1)), fixture.recordedView())

        fixture.controller.back()
        runCurrent()
        assertEquals(BrowseView(ROOT_ID, setOf(ROOT_ID, FOLDER_A1)), fixture.recordedView())
        assertEquals(emptyList(), fixture.logs)
    }

    // 開いているフォルダとツリーで開いているノードの組が替わらなければ（項目を選ぶ、検索を開く、同じツリーを読み直す）書かない
    @Test
    fun sameViewIsNotRewritten() = runTest {
        val fixture = started()
        Files.delete(fixture.browseViewPath())

        fixture.controller.selectItem(ROOT_ITEMS[0].id, SelectionMode.SINGLE)
        fixture.controller.openSearch()
        runCurrent()
        fixture.controller.closeSearch()
        fixture.controller.reload()
        runCurrent()
        assertFalse(fixture.browseViewPath().exists())

        fixture.controller.toggleExpanded(FOLDER_A)
        runCurrent()
        assertEquals(BrowseView(ROOT_ID, setOf(ROOT_ID, FOLDER_A)), fixture.recordedView())
    }

    // 起動して読み終える前は、ツリーで開いているノードを替えても記録のファイルに書かない。読めたら、復元した組を書く
    @Test
    fun nothingIsWrittenBeforeTreeIsRead() = runTest {
        val placed = BrowseView(FOLDER_A1, setOf(FOLDER_B))
        val fixture = ControllerFixture(this, temporaryFolder)
        fixture.store.seedWithA1()
        fixture.storeSettings()
        fixture.placeView(placed)
        val gate = fixture.stopNextGet(fixture.isManifest)
        fixture.controller.start()
        runCurrent()

        fixture.controller.toggleExpanded(ROOT_ID)
        runCurrent()
        assertNull(fixture.state.browse.tree)
        assertEquals(placed, fixture.recordedView())

        gate.complete(Unit)
        runCurrent()
        assertEquals(FOLDER_A1, fixture.state.browse.currentFolderId)
        assertEquals(BrowseView(FOLDER_A1, setOf(FOLDER_B, FOLDER_A, ROOT_ID)), fixture.recordedView())
    }

    // 起動して読めなければ（つながらない）、記録のファイルに書かず、復元する記録を持ったままにする。読み直して読めたら復元する
    @Test
    fun recordIsRestoredAfterFailedStart() = runTest {
        val placed = BrowseView(FOLDER_A1, setOf(FOLDER_B))
        val fixture = started {
            it.placeView(placed)
            it.store.unreachable = true
        }
        assertNull(fixture.state.browse.tree)
        assertEquals(placed, fixture.state.browse.viewToRestore)
        assertEquals(placed, fixture.recordedView())

        fixture.store.unreachable = false
        fixture.controller.reload()
        runCurrent()

        assertEquals(FOLDER_A1, fixture.state.browse.currentFolderId)
        assertEquals(setOf(FOLDER_B, FOLDER_A, ROOT_ID), fixture.state.browse.expandedFolders)
        assertNull(fixture.state.browse.viewToRestore)
    }

    // 設定を保存して別のプレフィックスに替えると、そのプレフィックスの記録で復元する。前のプレフィックスの記録は消さず、
    // 替えたあとの変更は替えたあとのプレフィックスの記録にだけ書く。プレフィックスをもう一度前のものにすると、その記録で復元する
    @Test
    fun switchingPrefixRestoresItsRecordAndKeepsPrevious() = runTest {
        val fixture = started()
        fixture.controller.openFolder(FOLDER_A1)
        runCurrent()
        val first = BrowseView(FOLDER_A1, setOf(ROOT_ID, FOLDER_A, FOLDER_A1))
        fixture.placeView(BrowseView(FOLDER_B, setOf(FOLDER_A1)), OTHER_PREFIX)

        fixture.saveTarget(OTHER_PREFIX)
        runCurrent()

        assertEquals(Screen.MAIN, fixture.state.screen)
        assertEquals(FOLDER_B, fixture.state.browse.currentFolderId)
        assertEquals(setOf(FOLDER_A1, ROOT_ID), fixture.state.browse.expandedFolders)
        assertEquals(emptyList(), fixture.state.browse.history)
        assertEquals(first, fixture.recordedView(SETTINGS))

        fixture.controller.toggleExpanded(FOLDER_A1)
        runCurrent()
        assertEquals(BrowseView(FOLDER_B, setOf(ROOT_ID)), fixture.recordedView(OTHER_PREFIX))
        assertEquals(first, fixture.recordedView(SETTINGS))

        fixture.saveTarget(SETTINGS)
        runCurrent()

        assertEquals(FOLDER_A1, fixture.state.browse.currentFolderId)
        assertEquals(first.expandedFolders, fixture.state.browse.expandedFolders)
        assertEquals(BrowseView(FOLDER_B, setOf(ROOT_ID)), fixture.recordedView(OTHER_PREFIX))
    }

    // 接続先を替えて保存した直後、マニフェストを読み終える前は、前の接続先の記録にも新しい接続先の記録にも書かない
    @Test
    fun nothingIsWrittenRightAfterSwitching() = runTest {
        val fixture = started()
        fixture.controller.openFolder(FOLDER_A1)
        runCurrent()
        val first = BrowseView(FOLDER_A1, setOf(ROOT_ID, FOLDER_A, FOLDER_A1))
        val placed = BrowseView(FOLDER_B, setOf(FOLDER_A1))
        fixture.placeView(placed, OTHER_PREFIX)
        val gate = fixture.stopNextGet(fixture.isManifest)

        fixture.saveTarget(OTHER_PREFIX)
        runCurrent()

        assertNull(fixture.state.browse.tree)
        assertEquals(first, fixture.recordedView(SETTINGS))
        assertEquals(placed, fixture.recordedView(OTHER_PREFIX))

        gate.complete(Unit)
        runCurrent()
        assertEquals(FOLDER_B, fixture.state.browse.currentFolderId)
        assertEquals(first, fixture.recordedView(SETTINGS))
    }

    // 同じ接続先で設定を保存し直しても（リージョンだけを変える）、開いていたフォルダとツリーで開いていたノードを復元し、
    // そのフォルダの項目をマニフェストと一緒に読んで見せる。開いているフォルダ自身のノードを閉じていれば、閉じたまま復元する
    @Test
    fun savingSameTargetKeepsView() = runTest {
        val fixture = started()
        fixture.controller.openFolder(FOLDER_A1)
        fixture.controller.toggleExpanded(FOLDER_A1)
        runCurrent()
        assertEquals(BrowseView(FOLDER_A1, setOf(ROOT_ID, FOLDER_A)), fixture.state.browse.currentView)

        fixture.saveTarget(SETTINGS.copy(region = "us-east-1"))
        runCurrent()

        assertEquals(Screen.MAIN, fixture.state.screen)
        assertEquals(BrowseView(FOLDER_A1, setOf(ROOT_ID, FOLDER_A)), fixture.state.browse.currentView)
        assertEquals(FolderReadResult.Loaded(A1_ITEMS), fixture.state.browse.currentItems)
    }

    // 記録が壊れていれば、記録が無いときと同じくルートフォルダを開き、ログに書く。画面には何も出さない
    @Test
    fun brokenRecordStartsAtRoot() = runTest {
        val fixture = started {
            Files.createDirectories(it.appFiles.stateDirectory)
            Files.writeString(it.browseViewPath(), "not json")
        }

        assertEquals(Screen.MAIN, fixture.state.screen)
        assertEquals(ROOT_ID, fixture.state.browse.currentFolderId)
        assertEquals(setOf(ROOT_ID), fixture.state.browse.expandedFolders)
        assertEquals(1, fixture.logs.count { it.startsWith("開いているフォルダとツリーで開いているノードの記録が") })
        assertNull(fixture.state.write.outcome)
    }

    // 記録を書けなくても、ログに書くだけで、画面には何も出さない。開いたフォルダは状態に入れる
    @Test
    fun writeFailureIsOnlyLogged() = runTest {
        val fixture = started { Files.createDirectories(it.browseViewPath().resolve("child")) }
        val writeFailures = { fixture.logs.count { it.startsWith("開いているフォルダとツリーで開いているノードの記録を書けなかった") } }
        assertEquals(1, writeFailures())

        fixture.controller.openFolder(FOLDER_A)
        runCurrent()

        assertEquals(FOLDER_A, fixture.state.browse.currentFolderId)
        assertEquals(2, writeFailures())
        assertNull(fixture.state.write.outcome)
        assertNull(fixture.state.browserNotice)
    }
}

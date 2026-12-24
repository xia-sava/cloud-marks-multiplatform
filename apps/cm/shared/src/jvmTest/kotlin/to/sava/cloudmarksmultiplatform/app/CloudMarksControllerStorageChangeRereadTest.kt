package to.sava.cloudmarksmultiplatform.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import to.sava.cloudmarksmultiplatform.browse.SelectionMode
import to.sava.cloudmarksmultiplatform.browser.CHROME
import to.sava.cloudmarksmultiplatform.operations.ItemRef
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.GetFault
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.PutFault
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.Request
import to.sava.cloudmarksmultiplatform.remote.UNREACHABLE_DETAIL
import to.sava.cloudmarksmultiplatform.settings.SETTINGS
import to.sava.cloudmarksmultiplatform.settings.SettingsForm
import to.sava.cloudmarksmultiplatform.storage.Item
import to.sava.cloudmarksmultiplatform.storage.Manifest
import to.sava.cloudmarksmultiplatform.storage.devicesKeyPrefix
import to.sava.cloudmarksmultiplatform.sync.A_FILE_ID
import to.sava.cloudmarksmultiplatform.sync.FOLDER_A
import to.sava.cloudmarksmultiplatform.sync.FolderReadResult
import to.sava.cloudmarksmultiplatform.sync.ROOT_ID
import to.sava.cloudmarksmultiplatform.sync.ROOT_ITEMS
import to.sava.cloudmarksmultiplatform.sync.SyncFailure
import to.sava.cloudmarksmultiplatform.sync.addFolderAsOtherWriter
import to.sava.cloudmarksmultiplatform.sync.fileId
import to.sava.cloudmarksmultiplatform.sync.folderId
import to.sava.cloudmarksmultiplatform.sync.gets
import to.sava.cloudmarksmultiplatform.sync.item
import to.sava.cloudmarksmultiplatform.sync.replaceItemsAsOtherWriter
import to.sava.cloudmarksmultiplatform.sync.seed
import to.sava.cloudmarksmultiplatform.sync.storedItems
import to.sava.cloudmarksmultiplatform.sync.storedManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ほかの書き手がルートフォルダの項目を替えたあとの、項目とそのファイルの ID。 */
private val OTHER_ROOT_ITEMS = listOf(item(1), item(2), item(5))
private val OTHER_ROOT_FILE_ID = fileId(50)

/** ほかの書き手がフォルダ A の項目を替えたあとの、項目とそのファイルの ID。 */
private val OTHER_A_ITEMS = listOf(item(3), item(6))
private val OTHER_A_FILE_ID = fileId(51)

/** 替えたあとの接続先のバケット。 */
private const val OTHER_BUCKET = "other-bucket"

private val UNREACHABLE = SyncFailure.Unreachable(UNREACHABLE_DETAIL)

/** マニフェストの GET の数。 */
private val ControllerFixture.manifestGets: Int get() = store.gets(isManifest).size

/** 端末ファイルの一覧の数。マニフェストを読めたときに 1 回ずつ読む。 */
private val ControllerFixture.deviceLists: Int
    get() = store.requests.filterIsInstance<Request.ListPage>().count { it.key == devicesKeyPrefix(store.prefix) }

/** ルートフォルダの子のフォルダの名前。いまの状態のツリーのもの。 */
private val ControllerFixture.shownFolderNames: List<String> get() = state.browse.currentChildren.map { it.name }

/** S3 に置いてあるマニフェストが指す、ルートフォルダの項目。 */
private val ControllerFixture.storedRootItems: List<Item> get() = store.storedItems(store.storedManifest(), ROOT_ID)

/**
 * 前に読めたツリーがあるときの、S3 から読み直すきっかけの知らせによる読み直し（`docs/storage-format.md` の「オフラインのとき」）。
 * 利用者の操作を止めずに裏で読み直すことと、操作や利用者の読み直しと重なったとき。
 */
// runCurrent が ExperimentalCoroutinesApi であるため。
@OptIn(ExperimentalCoroutinesApi::class)
class CloudMarksControllerStorageChangeRereadTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    /** マニフェストと保存済みの設定を置いて起動し、ルートフォルダを開いたフィクスチャ。 */
    private fun TestScope.started(arrange: (ControllerFixture) -> Unit = {}): ControllerFixture {
        val fixture = ControllerFixture(this, temporaryFolder)
        fixture.store.seed()
        fixture.storeSettings()
        arrange(fixture)
        fixture.controller.start()
        runCurrent()
        return fixture
    }

    /** 知らせを出し、進められるところまで進める。 */
    private suspend fun TestScope.notifyStorageChange(fixture: ControllerFixture) {
        fixture.storageChanges.emit(Unit)
        runCurrent()
    }

    /**
     * ほかの書き手がルートフォルダの項目を [OTHER_ROOT_ITEMS] に替えたあとに知らせを出し、新しいマニフェストを読み終えて、
     * 項目ファイルの GET で止まっているところまで進める。止めた GET を進めるものを返す。
     */
    private suspend fun TestScope.rereadStoppedAfterManifest(fixture: ControllerFixture): CompletableDeferred<Unit> {
        fixture.store.replaceItemsAsOtherWriter(ROOT_ID, OTHER_ROOT_FILE_ID, OTHER_ROOT_ITEMS)
        val gate = fixture.stopNextGet { it == fixture.itemsKey(ROOT_ID, OTHER_ROOT_FILE_ID) }
        notifyStorageChange(fixture)
        return gate
    }

    /** S3 につながらないあいだに、ルートフォルダの項目 0 を消して溜め、またつながるようにする。 */
    private fun TestScope.pendDelete(fixture: ControllerFixture) {
        fixture.store.unreachable = true
        fixture.controller.deleteItem(rootItemRef(0))
        runCurrent()
        fixture.store.unreachable = false
        assertEquals(setOf(rootItemRef(0)), fixture.state.browse.pendingDeletes)
    }

    /** これから状態に入るツリーのマニフェストを、入った順に集める。 */
    private fun TestScope.collectingManifests(fixture: ControllerFixture): List<Manifest?> =
        mutableListOf<Manifest?>().also { seen ->
            backgroundScope.launch(Dispatchers.Unconfined) {
                fixture.controller.state.collect { seen += it.browse.tree?.manifest }
            }
        }

    // 読み直しているあいだも、マニフェストを読んでいる最中にせず、操作・以前の状態に戻すこと・読み直すボタンを受け付ける。
    // 読み終えたら新しいツリーに替える
    @Test
    fun rereadDoesNotStopUser() = runTest {
        val fixture = started()
        val gate = rereadStoppedAfterManifest(fixture)

        val during = fixture.state
        assertFalse(during.browse.loading)
        assertTrue(during.canWrite)
        assertTrue(during.canRestore)
        assertTrue(during.canReload)
        assertEquals(FolderReadResult.Loaded(ROOT_ITEMS), during.browse.currentItems)

        gate.complete(Unit)
        runCurrent()

        assertEquals(fixture.store.storedManifest(), fixture.state.browse.tree?.manifest)
        assertEquals(FolderReadResult.Loaded(OTHER_ROOT_ITEMS), fixture.state.browse.currentItems)
    }

    // 読めたツリーがまだ無いときは、マニフェストを読んでいる最中にして読む（起動したときの読み込みに失敗したあとの知らせ）
    @Test
    fun rereadWithoutTreeIsLoading() = runTest {
        val fixture = started { it.store.unreachable = true }
        assertNull(fixture.state.browse.tree)
        fixture.store.unreachable = false
        val gate = fixture.stopNextGet(fixture.isManifest)

        notifyStorageChange(fixture)

        assertTrue(fixture.state.browse.loading)
        gate.complete(Unit)
        runCurrent()
        assertFalse(fixture.state.browse.loading)
        assertEquals(fixture.store.storedManifest(), fixture.state.browse.tree?.manifest)
    }

    // 読み直しているあいだに操作を書き始めると、読み直しを取り消す。先に読んだマニフェストのツリーは状態に入れない。
    // 書けたあとに 1 回だけ読み直し、端末ファイルも読む
    @Test
    fun writeCancelsRereadAndRereadsOnceAfterwards() = runTest {
        val fixture = started()
        val gate = rereadStoppedAfterManifest(fixture)
        val cancelledManifest = fixture.store.storedManifest()
        val manifestGetsBefore = fixture.manifestGets
        val deviceListsBefore = fixture.deviceLists
        val seenManifests = collectingManifests(fixture)

        fixture.controller.createFolder(ROOT_ID, "C")
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf(CANCELLED), fixture.events)
        assertEquals(WriteOutcome.Written, fixture.state.write.outcome)
        assertFalse(cancelledManifest in seenManifests)
        assertEquals(fixture.store.storedManifest(), fixture.state.browse.tree?.manifest)
        assertEquals(listOf("A", "B", "C"), fixture.shownFolderNames)
        assertEquals(FolderReadResult.Loaded(OTHER_ROOT_ITEMS), fixture.state.browse.currentItems)
        // 書き込みの手順 1 と、そのあとの読み直し
        assertEquals(manifestGetsBefore + 2, fixture.manifestGets)
        assertEquals(deviceListsBefore + 1, fixture.deviceLists)
    }

    // 取り消した読み直しが終わるまで、書き込みは S3 を読み始めない。取り消しが届く前に読み終えていても、その結果を状態に入れない
    @Test
    fun writeWaitsForCancelledRereadToEnd() = runTest {
        val fixture = started()
        val treeBefore = fixture.state.browse.tree
        fixture.store.replaceItemsAsOtherWriter(ROOT_ID, OTHER_ROOT_FILE_ID, OTHER_ROOT_ITEMS)
        val rereadGate = CompletableDeferred<Unit>()
        fixture.store.onNextGet(GetFault.RunBefore { withContext(NonCancellable) { rereadGate.await() } }, fixture.isManifest)
        notifyStorageChange(fixture)
        val manifestGetsBefore = fixture.manifestGets

        fixture.controller.createFolder(ROOT_ID, "C")
        runCurrent()
        assertTrue(fixture.state.write.writing)
        assertEquals(manifestGetsBefore, fixture.manifestGets)

        val writeGate = fixture.stopNextGet(fixture.isManifest)
        rereadGate.complete(Unit)
        runCurrent()
        assertEquals(manifestGetsBefore + 1, fixture.manifestGets)
        assertEquals(treeBefore, fixture.state.browse.tree)

        writeGate.complete(Unit)
        runCurrent()
        assertEquals(fixture.store.storedManifest(), fixture.state.browse.tree?.manifest)
        assertEquals(listOf("A", "B", "C"), fixture.shownFolderNames)
    }

    // 利用者の読み直しも、取り消した読み直しが終わるまで S3 を読み始めない
    @Test
    fun userReloadWaitsForCancelledRereadToEnd() = runTest {
        val fixture = started()
        val rereadGate = CompletableDeferred<Unit>()
        fixture.store.onNextGet(GetFault.RunBefore { withContext(NonCancellable) { rereadGate.await() } }, fixture.isManifest)
        notifyStorageChange(fixture)
        val manifestGetsBefore = fixture.manifestGets

        fixture.controller.reload()
        runCurrent()
        assertTrue(fixture.state.browse.loading)
        assertEquals(manifestGetsBefore, fixture.manifestGets)

        rereadGate.complete(Unit)
        runCurrent()

        assertFalse(fixture.state.browse.loading)
        assertEquals(manifestGetsBefore + 1, fixture.manifestGets)
    }

    // 読み直しを取り消した書き込みが失敗しても、書き終えたあとに 1 回だけ読み直す。その読み直しに成功しても失敗しても、繰り返さない
    @Test
    fun failedWriteRereadsOnce() = runTest {
        val cases: List<Triple<String, (ControllerFixture) -> Unit, Boolean>> = listOf(
            Triple("書き込みだけが失敗する", { it.store.onNextPut(PutFault.Forbidden, it.isManifest) }, true),
            Triple("書き込みも読み直しも S3 につながらない", { it.store.unreachable = true }, false),
        )
        cases.forEach { (name, breakStore, rereads) ->
            val fixture = started()
            rereadStoppedAfterManifest(fixture)
            val manifestGetsBefore = fixture.manifestGets
            breakStore(fixture)

            fixture.controller.createFolder(ROOT_ID, "C")
            runCurrent()

            assertEquals(listOf(CANCELLED), fixture.events, name)
            assertTrue(fixture.state.write.outcome is WriteOutcome.Failed, "$name: ${fixture.state.write.outcome}")
            // 書き込みの手順 1 と、そのあとの読み直し
            assertEquals(manifestGetsBefore + 2, fixture.manifestGets, name)
            assertNull(fixture.state.browse.failure, name)
            assertEquals(rereads, fixture.state.browse.tree?.manifest == fixture.store.storedManifest(), name)
        }
    }

    // 読み直しているあいだに利用者が読み直すと、知らせによる読み直しを取り消し、マニフェストを読んでいる最中にして読む。
    // 利用者の読み直しで最新を読むので、読み終えたあとにやり直さない
    @Test
    fun userReloadReplacesReread() = runTest {
        val fixture = started()
        val rereadGate = rereadStoppedAfterManifest(fixture)
        notifyStorageChange(fixture)
        val manifestGetsBefore = fixture.manifestGets
        val reloadGate = fixture.stopNextGet(fixture.isManifest)

        fixture.controller.reload()
        assertTrue(fixture.state.browse.loading)
        runCurrent()
        assertEquals(listOf(CANCELLED), fixture.events)
        rereadGate.complete(Unit)
        runCurrent()
        assertTrue(fixture.state.browse.loading)

        reloadGate.complete(Unit)
        runCurrent()

        assertFalse(fixture.state.browse.loading)
        assertEquals(manifestGetsBefore + 1, fixture.manifestGets)
        assertEquals(FolderReadResult.Loaded(OTHER_ROOT_ITEMS), fixture.state.browse.currentItems)
    }

    // 知らせによる読み直しのあいだに来た知らせは、読み終えたあとの 1 回の読み直しにまとめる
    @Test
    fun storageChangesDuringRereadAreMerged() = runTest {
        val fixture = started()
        val gate = rereadStoppedAfterManifest(fixture)
        val manifestGetsBefore = fixture.manifestGets
        repeat(2) { notifyStorageChange(fixture) }
        assertEquals(manifestGetsBefore, fixture.manifestGets)

        gate.complete(Unit)
        runCurrent()

        assertEquals(manifestGetsBefore + 1, fixture.manifestGets)
    }

    // 読み直しを取り消した書き込みの最中に知らせが来ても、書き終えたあとの読み直しは 1 回にまとめる
    @Test
    fun cancelledRereadAndStorageChangeDuringWriteAreMerged() = runTest {
        val fixture = started()
        rereadStoppedAfterManifest(fixture)
        val putGate = fixture.stopNextPut(fixture.isManifest)
        fixture.controller.createFolder(ROOT_ID, "C")
        runCurrent()
        val manifestGetsBefore = fixture.manifestGets

        notifyStorageChange(fixture)
        putGate.complete(Unit)
        runCurrent()

        assertEquals(WriteOutcome.Written, fixture.state.write.outcome)
        assertEquals(manifestGetsBefore + 1, fixture.manifestGets)
    }

    // 書いている最中に知らせを覚えても、書き終えたときにメインの画面でなければ捨てる。メインの画面へ戻っても、次に書き終えたときも、
    // 捨てた知らせのためには読み直さない
    @Test
    fun rememberedStorageChangeIsDroppedWhenMainScreenIsLeft() = runTest {
        val fixture = started()
        val gate = fixture.stopNextPut(fixture.isManifest)
        fixture.controller.createFolder(ROOT_ID, "C")
        runCurrent()
        notifyStorageChange(fixture)
        fixture.controller.openSettings()
        val manifestGetsBefore = fixture.manifestGets

        gate.complete(Unit)
        runCurrent()
        assertFalse(fixture.state.write.writing)
        assertEquals(manifestGetsBefore, fixture.manifestGets)

        fixture.controller.back()
        runCurrent()
        assertEquals(Screen.MAIN, fixture.state.screen)
        assertEquals(manifestGetsBefore, fixture.manifestGets)

        fixture.controller.createFolder(ROOT_ID, "D")
        runCurrent()
        // 書き込みの手順 1 だけ
        assertEquals(manifestGetsBefore + 1, fixture.manifestGets)
    }

    // 読み直しているあいだに接続先を替えると、その読み直しも、覚えていた知らせも捨てる。新しい接続先でも、そのあとの知らせで読み直す
    @Test
    fun storageChangeIsRereadAfterTargetChangedDuringReread() = runTest {
        val fixture = started()
        rereadStoppedAfterManifest(fixture)
        notifyStorageChange(fixture)
        val otherStore = fixture.addStore(OTHER_BUCKET).apply { seed() }

        fixture.controller.openSettings()
        fixture.controller.editSettings(SettingsForm.of(SETTINGS.copy(bucket = OTHER_BUCKET)))
        fixture.controller.saveSettings()
        runCurrent()
        assertEquals(listOf(CANCELLED, CLOSED), fixture.events)
        assertEquals(Screen.MAIN, fixture.state.screen)
        assertEquals(1, otherStore.gets(fixture.isManifest).size)

        otherStore.addFolderAsOtherWriter(folderId(7))
        notifyStorageChange(fixture)

        assertEquals(2, otherStore.gets(fixture.isManifest).size)
        assertEquals(otherStore.storedManifest(), fixture.state.browse.tree?.manifest)
    }

    // S3 につながらずに失敗しても、失敗の帯を新しく出さず、ログにだけ書く。続けて読み直さない
    @Test
    fun unreachableRereadIsNotShown() = runTest {
        val fixture = started()
        val before = fixture.state
        val manifestGetsBefore = fixture.manifestGets
        fixture.logs.clear()
        fixture.store.unreachable = true

        notifyStorageChange(fixture)

        assertEquals(before, fixture.state)
        assertEquals(manifestGetsBefore + 1, fixture.manifestGets)
        assertEquals(listOf("知らせを受けて読み直そうとして、S3 につながらなかった: $UNREACHABLE"), fixture.logs)
    }

    // 利用者の読み直しの失敗で出ている帯は、知らせによる読み直しがつながらずに失敗しても残し、読めたら消す
    @Test
    fun shownFailureStaysUntilRereadSucceeds() = runTest {
        val fixture = started()
        fixture.store.unreachable = true
        fixture.controller.reload()
        runCurrent()
        assertEquals(UNREACHABLE, fixture.state.browse.failure)

        notifyStorageChange(fixture)
        assertEquals(UNREACHABLE, fixture.state.browse.failure)

        fixture.store.unreachable = false
        notifyStorageChange(fixture)
        assertNull(fixture.state.browse.failure)
    }

    // S3 につながらないほかの失敗は、利用者の読み直しと同じく帯に出す
    @Test
    fun otherRereadFailureIsShown() = runTest {
        val fixture = started()
        fixture.store.onNextGet(GetFault.Forbidden, fixture.isManifest)

        notifyStorageChange(fixture)

        assertEquals(SyncFailure.Forbidden, fixture.state.browse.failure)
        assertNotNull(fixture.state.browse.tree)
    }

    // 読み直したあとに溜めた削除を書くあいだは、操作を書いている最中にして、ほかの操作も読み直しも受け付けない。
    // そのあいだに来た知らせは、書き終えたあとの 1 回の読み直しにまとめる
    @Test
    fun pendingDeletesAreWrittenAsOperation() = runTest {
        val fixture = started()
        pendDelete(fixture)
        val gate = fixture.stopNextPut(fixture.isManifest)

        notifyStorageChange(fixture)

        assertTrue(fixture.state.write.writing)
        assertFalse(fixture.state.canWrite)
        assertFalse(fixture.state.canReload)
        fixture.controller.createFolder(ROOT_ID, "C")
        val manifestGetsBefore = fixture.manifestGets
        repeat(2) { notifyStorageChange(fixture) }
        assertEquals(manifestGetsBefore, fixture.manifestGets)
        gate.complete(Unit)
        runCurrent()

        assertFalse(fixture.state.write.writing)
        assertEquals(manifestGetsBefore + 1, fixture.manifestGets)
        assertEquals(emptySet(), fixture.state.browse.pendingDeletes)
        assertEquals(listOf(ROOT_ITEMS[1]), fixture.storedRootItems)
        assertEquals(listOf("A", "B"), fixture.shownFolderNames)
    }

    // 溜めた削除を書けなくても、読み直しと書き込みを繰り返さない
    @Test
    fun failedPendingDeletesAreNotRetriedInLoop() = runTest {
        val fixture = started()
        pendDelete(fixture)
        val manifestGetsBefore = fixture.manifestGets
        fixture.store.onNextPut(PutFault.Forbidden, fixture.isManifest)

        notifyStorageChange(fixture)

        // 知らせによる読み直しと、溜めた削除を書く手順 1
        assertEquals(manifestGetsBefore + 2, fixture.manifestGets)
        assertEquals(WriteOutcome.Failed(SyncFailure.Forbidden), fixture.state.write.outcome)
        assertEquals(setOf(rootItemRef(0)), fixture.state.browse.pendingDeletes)
    }

    // 読み直しているあいだに開いたフォルダの項目ファイルが無くても、重ねて読み直さず、読み終えたツリーでそのフォルダを読む
    @Test
    fun missingFolderFileDuringRereadIsReadAfterwards() = runTest {
        val fixture = started()
        val gate = rereadStoppedAfterManifest(fixture)
        fixture.store.replaceItemsAsOtherWriter(FOLDER_A, OTHER_A_FILE_ID, OTHER_A_ITEMS)
        fixture.store.remove(fixture.itemsKey(FOLDER_A, A_FILE_ID))

        fixture.controller.openFolder(FOLDER_A)
        runCurrent()
        assertFalse(fixture.state.browse.loading)
        assertEquals(emptyList(), fixture.events)

        gate.complete(Unit)
        runCurrent()

        assertFalse(fixture.state.browse.loading)
        assertEquals(FolderReadResult.Loaded(OTHER_A_ITEMS), fixture.state.browse.currentItems)
    }

    // 溜めた削除を書かない読み直し（ブラウザで開くフォルダの項目ファイルが無かったとき）が取り消した分は、そのあとに読み直して、溜めた削除を書く
    @Test
    fun rereadIsRetriedAfterReadingWithoutPendingDeletes() = runTest {
        val fixture = started()
        pendDelete(fixture)
        rereadStoppedAfterManifest(fixture)
        fixture.store.replaceItemsAsOtherWriter(FOLDER_A, OTHER_A_FILE_ID, OTHER_A_ITEMS)
        fixture.store.remove(fixture.itemsKey(FOLDER_A, A_FILE_ID))

        fixture.controller.openFolderItems(FOLDER_A, CHROME)
        runCurrent()

        assertEquals(listOf(CANCELLED), fixture.events)
        assertEquals(1, fixture.browserOpener.opened.size)
        assertEquals(emptySet(), fixture.state.browse.pendingDeletes)
        assertEquals(OTHER_ROOT_ITEMS.drop(1), fixture.storedRootItems)
    }

    // 検索を開いているときは、前に読んだフォルダの中身が変わっていれば、その項目も一緒に読む。検索のための読み込みの最中にならずに、結果が新しくなる
    @Test
    fun rereadWhileSearchingIsNotSearchLoading() = runTest {
        val fixture = started()
        fixture.controller.openSearch()
        runCurrent()
        fixture.store.replaceItemsAsOtherWriter(FOLDER_A, OTHER_A_FILE_ID, OTHER_A_ITEMS)
        val seenLoading = mutableListOf<Boolean>()
        backgroundScope.launch(Dispatchers.Unconfined) {
            fixture.controller.state.collect { seenLoading += it.browse.searchLoading || it.browse.loading }
        }

        notifyStorageChange(fixture)

        assertEquals(OTHER_A_ITEMS, fixture.state.browse.loadedItemsOf(FOLDER_A))
        assertEquals(setOf(false), seenLoading.toSet())
    }

    // 読み直しているあいだに選んだ項目は、読み終えても選んだまま残り、読み終える前に溜めた削除を元に戻すこともできる
    @Test
    fun selectionAndUndoDuringRereadAreKept() = runTest {
        val fixture = started()
        pendDelete(fixture)
        val gate = rereadStoppedAfterManifest(fixture)

        fixture.controller.selectItem(ROOT_ITEMS[1].id, SelectionMode.SINGLE)
        assertTrue(fixture.controller.undoDelete())
        gate.complete(Unit)
        runCurrent()

        assertEquals(setOf(ROOT_ITEMS[1].id), fixture.state.browse.selectedItemIds)
        assertEquals(emptySet<ItemRef>(), fixture.state.browse.pendingDeletes)
        assertEquals(OTHER_ROOT_ITEMS, fixture.storedRootItems)
        assertEquals(FolderReadResult.Loaded(OTHER_ROOT_ITEMS), fixture.state.browse.currentItems)
    }
}

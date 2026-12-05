package to.sava.cloudmarksmultiplatform.browse

import to.sava.cloudmarksmultiplatform.sync.FolderReadResult
import to.sava.cloudmarksmultiplatform.sync.LoadedTree
import to.sava.cloudmarksmultiplatform.sync.SyncFailure
import to.sava.cloudmarksmultiplatform.sync.TreeReadResult
import to.sava.cloudmarksmultiplatform.sync.folderId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** ツリーに無いフォルダの ID。 */
private val UNKNOWN_FOLDER = folderId(99)

/** 復元する記録 [view] を持ち、まだツリーを読んでいない状態。 */
private fun browseToRestore(view: BrowseView?): BrowseState = BrowseState().withViewToRestore(view)

/** 復元する記録 [view] を持つ状態で、初めてツリー [tree] を読めたあとの状態。 */
private fun restored(view: BrowseView?, tree: LoadedTree = loadedTree()): BrowseState =
    browseToRestore(view).startLoading().withTreeRead(TreeReadResult.Readable(tree))

class BrowseViewTest {
    // 初めてツリーを読めたとき、記録したフォルダがツリーにあれば、それを開く。ツリーでは、記録したノードと、開くフォルダの祖先を開く。
    // 開くフォルダ自身は、記録したノードに無ければ開かない。履歴は空のまま。復元する記録は捨てる
    @Test
    fun recordedFolderAndNodesAreRestored() {
        val state = restored(BrowseView(A1A, setOf(ROOT, B)))

        assertEquals(A1A, state.currentFolderId)
        assertEquals(setOf(ROOT, B, A1, A), state.expandedFolders)
        assertEquals(emptyList(), state.history)
        assertNull(state.viewToRestore)
    }

    // 記録したノードがルートフォルダを含まなくても、開くフォルダの祖先として開く。開くフォルダ自身が記録したノードにあれば開く
    @Test
    fun ancestorsAreAddedAndCurrentFolderFollowsRecord() {
        assertEquals(setOf(A2, A, ROOT), restored(BrowseView(A1, setOf(A2))).expandedFolders)
        assertEquals(setOf(A1, A, ROOT), restored(BrowseView(A1, setOf(A1))).expandedFolders)
    }

    // 記録したフォルダがツリーに無ければ、ルートフォルダを開く。ツリーでは、記録したノードを開く（ルートフォルダの祖先は無い）
    @Test
    fun missingRecordedFolderOpensRoot() {
        val state = restored(BrowseView(UNKNOWN_FOLDER, setOf(A, B)))

        assertEquals(ROOT, state.currentFolderId)
        assertEquals(setOf(A, B), state.expandedFolders)
        assertNull(state.viewToRestore)
    }

    // 記録したノードのうち、ツリーに無いものは開かない。記録したフォルダが消えていれば（A1 とその子孫の A1a を除いたツリー）、ルートフォルダを開く
    @Test
    fun nodesMissingFromTreeAreDropped() {
        val state = restored(BrowseView(A1A, setOf(UNKNOWN_FOLDER, A1, A1A, A2)), loadedTree(treeEntries(without = setOf(A1))))

        assertEquals(ROOT, state.currentFolderId)
        assertEquals(setOf(A2), state.expandedFolders)
    }

    // 記録したフォルダも記録したノードも 1 つもツリーに無ければ、記録が無いときと同じく、ツリーではルートフォルダだけを開く。
    // 記録したフォルダがツリーにあれば、ノードが空でも記録のとおり（ルートフォルダも閉じたまま）にする
    @Test
    fun recordWithNothingLeftOpensRootNode() {
        assertEquals(setOf(ROOT), restored(BrowseView(UNKNOWN_FOLDER, setOf(UNKNOWN_FOLDER))).expandedFolders)
        assertEquals(setOf(ROOT), restored(BrowseView(UNKNOWN_FOLDER, emptySet())).expandedFolders)
        assertEquals(emptySet(), restored(BrowseView(ROOT, emptySet())).expandedFolders)
    }

    // 復元する記録が無ければ、ルートフォルダを開き、ツリーではルートフォルダだけを開く
    @Test
    fun withoutRecordOpensRoot() {
        val state = restored(null)

        assertEquals(browseWithTree(), state)
        assertEquals(ROOT, state.currentFolderId)
        assertEquals(setOf(ROOT), state.expandedFolders)
    }

    // 読むだけにするツリーとして読めたときも、記録で復元する
    @Test
    fun readOnlyTreeAlsoRestores() {
        val state = browseToRestore(BrowseView(B, setOf(A))).startLoading().withTreeRead(TreeReadResult.ReadOnly(loadedTree()))

        assertEquals(B, state.currentFolderId)
        assertEquals(setOf(A, ROOT), state.expandedFolders)
        assertNull(state.viewToRestore)
    }

    // 復元するフォルダの項目をツリーと一緒に読んでいれば、その項目を見せ、そのフォルダの項目を読み直さない
    @Test
    fun restoredFolderUsesItemsReadWithTree() {
        val state = restored(BrowseView(A1, setOf(ROOT)), loadedTree(loadedItems = mapOf(A1 to A1_ITEMS)))

        assertEquals(FolderReadResult.Loaded(A1_ITEMS), state.currentItems)
        assertNull(state.folderToLoad())
    }

    // 読めなかったときは、復元する記録を持ったままにし、次に読めたときに復元する
    @Test
    fun recordIsKeptUntilTreeIsRead() {
        val view = BrowseView(A1A, setOf(B))
        val failed = browseToRestore(view).startLoading().withTreeRead(TreeReadResult.Failed(SyncFailure.ManifestNotFound))

        assertEquals(view, failed.viewToRestore)
        assertNull(failed.tree)
        assertNull(failed.currentFolderId)

        val state = failed.startLoading().withTreeRead(TreeReadResult.Readable(loadedTree()))
        assertEquals(A1A, state.currentFolderId)
        assertEquals(setOf(B, A1, A, ROOT), state.expandedFolders)
        assertNull(state.viewToRestore)
    }

    // 2 回目からは復元しない。ツリーがあるときに復元する記録を持たせて読み直しても、開いているフォルダとツリーで開いているノードは
    // そのままにし、復元する記録は捨てる
    @Test
    fun laterReadsDoNotRestore() {
        val changed = restored(BrowseView(A1A, setOf(B))).openFolder(A2).toggleExpanded(B)

        val reread = changed.withViewToRestore(BrowseView(B, setOf(A1)))
            .startLoading()
            .withTreeRead(TreeReadResult.Readable(loadedTree(eTag = "\"etag-2\"")))

        assertEquals(A2, reread.currentFolderId)
        assertEquals(changed.expandedFolders, reread.expandedFolders)
        assertEquals(changed.history, reread.history)
        assertNull(reread.viewToRestore)
    }

    // ツリーを捨てると、復元する記録も捨てる。そのあと初めてツリーを読めても復元しない
    @Test
    fun clearedDropsRecord() {
        val cleared = browseToRestore(BrowseView(A1A, setOf(B))).cleared()

        assertNull(cleared.viewToRestore)
        assertEquals(browseWithTree(), cleared.startLoading().withTreeRead(TreeReadResult.Readable(loadedTree())))
    }

    // 新しく読んだツリーで開くフォルダ。ツリーがまだ無ければ、復元する記録のフォルダがツリーにあればそれ、無いか記録が無ければルートフォルダ。
    // ツリーがあれば、復元する記録によらず、開いているフォルダがツリーにあればそれ、無ければルートフォルダ
    @Test
    fun folderToOpenFollowsRecordOnlyBeforeTree() {
        val tree = loadedTree().state
        val withoutA1 = loadedTree(treeEntries(without = setOf(A1))).state
        val opened = browseWithTree().openFolder(A1A)
        val cases = listOf(
            Triple("ツリーが無く、記録したフォルダがある", browseToRestore(BrowseView(A1, setOf(ROOT))), A1),
            Triple("ツリーが無く、記録したフォルダが無い", browseToRestore(BrowseView(UNKNOWN_FOLDER, setOf(ROOT))), ROOT),
            Triple("ツリーが無く、記録も無い", browseToRestore(null), ROOT),
            Triple("ツリーがあり、記録もある", opened.withViewToRestore(BrowseView(B, setOf(ROOT))), A1A),
        )
        cases.forEach { (name, state, expected) ->
            assertEquals(expected, state.folderToOpenIn(tree), name)
        }
        assertEquals(ROOT, opened.folderToOpenIn(withoutA1))
    }

    // 開いているフォルダとツリーで開いているノードの組は、ツリーがあるときだけ出す。ノードを開閉すると替わる
    @Test
    fun currentViewExistsOnlyWithTree() {
        assertNull(BrowseState().currentView)
        assertNull(browseToRestore(BrowseView(A1, setOf(ROOT))).currentView)

        val state = browseWithTree().openFolder(A1)
        assertEquals(BrowseView(A1, setOf(ROOT, A, A1)), state.currentView)
        assertEquals(BrowseView(A1, setOf(ROOT, A1)), state.toggleExpanded(A).currentView)
    }
}

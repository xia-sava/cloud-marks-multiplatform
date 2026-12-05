package to.sava.cloudmarksmultiplatform.browse

import to.sava.cloudmarksmultiplatform.operations.ItemRef
import to.sava.cloudmarksmultiplatform.storage.Item
import to.sava.cloudmarksmultiplatform.sync.folderId
import to.sava.cloudmarksmultiplatform.sync.item
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** ツリーに無いフォルダの ID。 */
private val UNKNOWN_FOLDER = folderId(99)

/** [treeEntries] のツリーを読み、[loadedItems] のフォルダの項目を読んだ状態。ルートフォルダを開いている。 */
private fun browseWithItems(loadedItems: Map<String, List<Item>>): BrowseState = browseWithTree(loadedTree(loadedItems = loadedItems))

class BrowseLastOpenedItemTest {
    // 項目が入っているフォルダは、フォルダの読めた項目で見つかればそのフォルダ。記録したフォルダと違っても、見つけたフォルダにする
    @Test
    fun loadedItemDecidesFolder() {
        val state = browseWithItems(mapOf(A1 to A1_ITEMS))

        assertEquals(A1, state.loadedFolderOfItem(item(2).id))
        assertEquals(A1, state.folderOfItem(item(2).id, recordedFolderId = B))
        assertEquals(A1, state.folderOfItem(item(2).id, recordedFolderId = null))
    }

    // 項目を持つフォルダが複数あれば、ツリーの行きがけ順で最初のもの（ルートフォルダ → A → A1 → A1a → A2 → B の順）。
    // フォルダの ID から項目への対応の並びには依らない
    @Test
    fun firstFolderInPreorderWins() {
        val cases = listOf(
            mapOf(B to listOf(item(5)), A2 to listOf(item(5))) to A2,
            mapOf(A2 to listOf(item(5)), A1A to listOf(item(5))) to A1A,
            mapOf(A1A to listOf(item(5)), ROOT to listOf(item(5))) to ROOT,
        )
        cases.forEach { (loadedItems, expected) ->
            val state = browseWithItems(loadedItems)

            assertEquals(expected, state.loadedFolderOfItem(item(5).id), loadedItems.keys.toString())
        }
    }

    // フォルダの読めた項目に無ければ、項目を読んでいない記録したフォルダにする。記録したフォルダがいまのツリーに無いか、
    // 記録が無ければ決まらない（null）。項目を持たないフォルダは、マニフェストだけで読めた（空の）ものとして扱われるので、
    // 項目ファイルを持つ A1 を、項目を読んでいないフォルダに使う
    @Test
    fun recordedFolderIsUsedWhenNotLoaded() {
        val state = browseWithItems(emptyMap())

        assertNull(state.loadedFolderOfItem(item(9).id))
        assertEquals(A1, state.folderOfItem(item(9).id, recordedFolderId = A1))
        assertNull(state.folderOfItem(item(9).id, recordedFolderId = UNKNOWN_FOLDER))
        assertNull(state.folderOfItem(item(9).id, recordedFolderId = null))
    }

    // 記録したフォルダの項目を読めていて、そこに項目が無ければ（消したか、項目を読んでいないフォルダへ移した）決まらない（null）。
    // 溜めた削除の項目も、そこに無いものとする
    @Test
    fun recordedFolderIsNotUsedWhenLoadedWithoutItem() {
        val state = browseWithItems(mapOf(A1 to A1_ITEMS))
        val pending = state.withPendingDeletes(setOf(ItemRef(A1, item(2).id)))

        assertNull(state.folderOfItem(item(9).id, recordedFolderId = A1))
        assertEquals(emptySet(), state.foldersContainingItem(item(9).id, recordedFolderId = A1))
        assertNull(pending.folderOfItem(item(2).id, recordedFolderId = A1))
    }

    // 溜めた削除の項目は、項目を持つフォルダとして数えない。ほかのフォルダの読めた項目にあれば、そのフォルダにする
    @Test
    fun pendingDeleteItemsAreNotCounted() {
        val pending = setOf(ItemRef(A1, item(2).id))
        val onlyInA1 = browseWithItems(mapOf(A1 to A1_ITEMS)).withPendingDeletes(pending)
        val alsoInB = browseWithItems(mapOf(A1 to A1_ITEMS, B to listOf(item(2)))).withPendingDeletes(pending)

        assertNull(onlyInA1.loadedFolderOfItem(item(2).id))
        assertEquals(B, alsoInB.loadedFolderOfItem(item(2).id))
        assertEquals(B, alsoInB.folderOfItem(item(2).id, recordedFolderId = A2))
    }

    // ルートフォルダから項目が入っているフォルダまでのフォルダは、そのフォルダ自身と祖先で、ルートフォルダを含まない。
    // 項目がルートフォルダの直下にあれば空
    @Test
    fun foldersContainingItemExcludeRoot() {
        val state = browseWithItems(mapOf(A1A to listOf(item(5)), ROOT to listOf(item(6))))

        assertEquals(setOf(A1A, A1, A), state.foldersContainingItem(item(5).id, recordedFolderId = null))
        assertEquals(setOf(A1, A), state.foldersContainingItem(item(9).id, recordedFolderId = A1))
        assertEquals(emptySet(), state.foldersContainingItem(item(6).id, recordedFolderId = null))
        assertEquals(emptySet(), state.foldersContainingItem(item(9).id, recordedFolderId = ROOT))
    }

    // ツリーが無いか、項目が入っているフォルダが決まらなければ空
    @Test
    fun foldersContainingItemAreEmptyWithoutFolder() {
        val state = browseWithItems(mapOf(A1 to A1_ITEMS))

        assertEquals(emptySet(), BrowseState().foldersContainingItem(item(1).id, recordedFolderId = A1))
        assertNull(BrowseState().folderOfItem(item(1).id, recordedFolderId = A1))
        assertEquals(emptySet(), state.foldersContainingItem(item(9).id, recordedFolderId = UNKNOWN_FOLDER))
        assertEquals(emptySet(), state.foldersContainingItem(item(9).id, recordedFolderId = null))
    }
}

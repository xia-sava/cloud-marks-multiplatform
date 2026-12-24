package to.sava.cloudmarksmultiplatform.browse

import to.sava.cloudmarksmultiplatform.operations.FolderNode
import to.sava.cloudmarksmultiplatform.operations.ItemRef
import to.sava.cloudmarksmultiplatform.operations.TreeState
import to.sava.cloudmarksmultiplatform.storage.Item
import to.sava.cloudmarksmultiplatform.sync.FolderReadResult
import to.sava.cloudmarksmultiplatform.sync.LoadedTree
import to.sava.cloudmarksmultiplatform.sync.SyncFailure
import to.sava.cloudmarksmultiplatform.sync.TreeReadResult

/** リストで項目を選ぶときの、選び方。 */
enum class SelectionMode {
    /**
     * その項目だけを選ぶ。選んでいない項目の右クリックとドラッグ、タッチで選んでいる項目が無いときの押下、キーボードでの押下。
     * マウスのふつうのクリックは、選ばずに項目を開く。タッチの画面の振る舞いで動かすプラットフォームでは、選んでいる項目が無いときの
     * タッチとキーボードでの押下も、選ばずに項目を開く。
     */
    SINGLE,

    /**
     * その項目を、選んでいなければ足し、選んでいれば外す。マウスでは Ctrl+クリック。
     * タッチでは、選んでいる項目が無いときの長押し（選ぶ状態に入る）と、選んでいる項目があるあいだの押下と長押し。
     */
    TOGGLE,

    /** 範囲の起点から押した項目までの、リストの並びで連続する項目を選ぶ。Shift+クリック。 */
    RANGE,
}

/**
 * 項目を押したときの修飾キーから決める選び方。Shift を押していれば [SelectionMode.RANGE]（Ctrl も押していても）、
 * Ctrl だけを押していれば [SelectionMode.TOGGLE]、どちらも押していなければ [SelectionMode.SINGLE]。
 */
fun selectionModeOf(ctrlPressed: Boolean, shiftPressed: Boolean): SelectionMode =
    when {
        shiftPressed -> SelectionMode.RANGE
        ctrlPressed -> SelectionMode.TOGGLE
        else -> SelectionMode.SINGLE
    }

/**
 * メインの画面の、開いているフォルダとツリーで開いているノードの組。端末ごとの記録として、接続先ごとに書く。
 * 起動したときと設定を保存したときに、その接続先の記録を読み、初めてツリーを読めたときに復元する（[BrowseState.viewToRestore]）。
 *
 * @property currentFolderId 開いているフォルダ
 * @property expandedFolders ツリーで開いているノード
 */
data class BrowseView(val currentFolderId: String, val expandedFolders: Set<String>)

/**
 * メインの画面の状態。読んだマニフェストのツリー、開いているフォルダとその履歴、ツリーで開いているノード、選んでいる項目、
 * ツリーの枠とドロワーの出し入れ、初めてツリーを読めたときに復元する、開いているフォルダとツリーで開いているノードの記録。
 * 不変の値で、変えるたびに新しい値を作る。
 *
 * 狭い画面でだけ、ドロワーが開く（[drawerOpen] が true になるのは [wideLayout] が false のときだけ）。
 *
 * @property tree 読んだマニフェストのツリー。まだ読めていなければ null。読み直しに失敗しても、前に読めたものを残す
 * @property readOnly [tree] のマニフェストが、読むだけにするもの（`version` が知っているバージョンより新しい）か
 * @property loading マニフェストを読んでいる最中か。そのあいだは、データを変える操作と読み直しを受け付けず、進み具合の線を出す。
 * 前に読めたツリーがあるときの、知らせによる読み直し（[to.sava.cloudmarksmultiplatform.app.CloudMarksController]）は裏で行い、これに含めない
 * @property failure 最後にマニフェストを読んだときの失敗。読めたか、失敗の帯を閉じたら null。知らせによる読み直しが S3 につながらずに
 * 失敗したときは替えない（[withUnreachableReread]）
 * @property currentFolderId 開いているフォルダ。[tree] が null なら null
 * @property history 戻る先のフォルダ。最後が、直前に開いていたもの
 * @property expandedFolders ツリーで開いているノード
 * @property folderReads フォルダの項目を読んだ結果。[tree] のマニフェストで読んだものと、前のツリーで読んだもののうち、
 * [tree] でも項目ファイルの ID が同じフォルダの読めた結果と壊れていた結果を持つ。まだ読んでいないフォルダと、
 * 読んでいる最中のフォルダは含まない。[FolderReadResult.Missing] は、そのあとにマニフェストを読み直しているあいだだけ持つ
 * @property loadingFolders 項目を読んでいる最中のフォルダ。同時に読むフォルダの数の上限のために、読み始めるのを待っているフォルダも含む。
 * 待っているあいだに読む必要が無くなったフォルダは、読まずに外す（[withoutFolderLoading]）
 * @property selectedItemIds リストで選んでいる、開いているフォルダの項目。開いているフォルダの読めた項目にあるものだけを持つ
 * @property selectionAnchorId 範囲で選ぶときの起点にする、開いているフォルダの項目。その項目だけを選んだときと、
 * 選ぶ・外すを切り替えたときに押した項目になる。無ければ null
 * @property wideLayout 広い画面か。広ければツリーの枠を出し、狭ければツリーをドロワーにする
 * @property treePaneVisible 広い画面で、ツリーの枠を出すか
 * @property drawerOpen 狭い画面で、ドロワーが開いているか
 * @property pendingDeletes 溜めた削除の対象（S3 につながらないために端末に溜めた、項目の削除）。リストとフォルダの件数から消して見せる。
 * [tree] と [folderReads] は読んだままで持ち、見せるとき（[currentItems]・[itemCountOf]・[shownItems]）に除く
 * @property search 項目の検索の状態。検索を閉じていれば null。ツリーを読み直しても残し、[cleared] で捨てる
 * @property viewToRestore 初めてツリーを読めたときに復元する、開いているフォルダとツリーで開いているノードの記録。無ければ null。
 * ツリーを読めたら捨て、読めなければ次に読めるまで持つ（[withTreeRead]）。[cleared] でも捨てる
 */
data class BrowseState(
    val tree: LoadedTree? = null,
    val readOnly: Boolean = false,
    val loading: Boolean = false,
    val failure: SyncFailure? = null,
    val currentFolderId: String? = null,
    val history: List<String> = emptyList(),
    val expandedFolders: Set<String> = emptySet(),
    val folderReads: Map<String, FolderReadResult> = emptyMap(),
    val loadingFolders: Set<String> = emptySet(),
    val selectedItemIds: Set<String> = emptySet(),
    val selectionAnchorId: String? = null,
    val wideLayout: Boolean = true,
    val treePaneVisible: Boolean = true,
    val drawerOpen: Boolean = false,
    val pendingDeletes: Set<ItemRef> = emptySet(),
    val search: ItemSearchState? = null,
    val viewToRestore: BrowseView? = null,
) {
    /** 開いているフォルダ。 */
    val currentFolder: FolderNode? get() = currentFolderId?.let { tree?.state?.folders?.get(it) }

    /** 開いているフォルダとツリーで開いているノードの組。ツリーが無ければ null。 */
    val currentView: BrowseView?
        get() = currentFolderId?.takeIf { tree != null }?.let { BrowseView(it, expandedFolders) }

    /** 開いているフォルダの子のフォルダ。マニフェストの行の順。 */
    val currentChildren: List<FolderNode>
        get() = currentFolder?.children.orEmpty().mapNotNull { tree?.state?.folders?.get(it) }

    /** 開いているフォルダの項目を読んだ結果。読めた項目からは、溜めた削除の項目を除く。まだ読んでいなければ（読んでいる最中も）null。 */
    val currentItems: FolderReadResult?
        get() = currentFolderId?.let { folderId ->
            folderReads[folderId]?.let { read ->
                if (read is FolderReadResult.Loaded && hidesItemsOf(folderId)) {
                    FolderReadResult.Loaded(shownItems(folderId, read.items))
                } else {
                    read
                }
            }
        }

    /** 開いているフォルダの、読めた項目。溜めた削除の項目は除く。表示の並び順。読めていなければ空。 */
    val currentLoadedItems: List<Item> get() = (currentItems as? FolderReadResult.Loaded)?.items.orEmpty()

    /** 開いているフォルダの項目のうち、選んでいるもの。表示の並び順。 */
    val selectedItems: List<Item> get() = currentLoadedItems.filter { it.id in selectedItemIds }

    /** フォルダ [folderId] の項目 [items] から、溜めた削除の項目を除いたもの。並びは変えない。 */
    fun shownItems(folderId: String, items: List<Item>): List<Item> {
        if (!hidesItemsOf(folderId)) return items
        return items.filterNot { ItemRef(folderId, it.id) in pendingDeletes }
    }

    /** フォルダ [folderId] の、読めた項目。溜めた削除の項目は除く。表示の並び順。読めていなければ空。 */
    fun loadedItemsOf(folderId: String): List<Item> =
        (folderReads[folderId] as? FolderReadResult.Loaded)?.let { shownItems(folderId, it.items) }.orEmpty()

    /**
     * 項目 [ref] を、そのフォルダの読めた項目（[loadedItemsOf]。溜めた削除の項目は除く）から引く。
     * そのフォルダの項目を読めていないか、溜めた削除の項目か、読めた項目に無ければ null。
     */
    fun loadedItemOf(ref: ItemRef): Item? = loadedItemsOf(ref.folderId).firstOrNull { it.id == ref.itemId }

    /**
     * 項目 [itemId] を持つフォルダを、フォルダの読めた項目（[loadedItemsOf]。溜めた削除の項目は除く）から探す。
     * 持つフォルダが複数あれば、ツリーの行きがけ順で最初のもの。見つからなければ null。
     */
    fun loadedFolderOfItem(itemId: String): String? =
        tree?.state?.foldersInPreorder().orEmpty()
            .map { it.id }
            .firstOrNull { folderId -> loadedItemsOf(folderId).any { it.id == itemId } }

    /**
     * 項目 [itemId] が入っているフォルダ。フォルダの読めた項目で見つかれば（[loadedFolderOfItem]）、そのフォルダ。
     * 見つからなければ、記録したフォルダ [recordedFolderId]。ただし、それがいまのツリーに無いか null なら null。
     * 記録したフォルダの項目を読めていれば、項目はそこにも無い（溜めた削除の項目を含む）ので null。
     */
    fun folderOfItem(itemId: String, recordedFolderId: String?): String? =
        loadedFolderOfItem(itemId) ?: recordedFolderId?.takeIf {
            tree?.state?.folders?.containsKey(it) == true && folderReads[it] !is FolderReadResult.Loaded
        }

    /**
     * ルートフォルダから、項目 [itemId] が入っているフォルダ（[folderOfItem]）までのフォルダ。そのフォルダ自身と祖先のうち、
     * ルートフォルダを除くもの。項目がルートフォルダの直下にあるか、ツリーが無いか、入っているフォルダが決まらなければ空。
     */
    fun foldersContainingItem(itemId: String, recordedFolderId: String?): Set<String> {
        val treeState = tree?.state ?: return emptySet()
        return folderOfItem(itemId, recordedFolderId)
            ?.let { folderId -> (treeState.ancestorsOf(folderId) + folderId).toSet() - treeState.rootId }
            .orEmpty()
    }

    /**
     * フォルダ [folderId] の直下の項目の数。溜めた削除の項目は数えない。ツリーに無いフォルダは 0。
     *
     * 項目を読んであれば、読めた項目のうち溜めた削除でないものの数。読んでいなければ、マニフェストの `count` から、
     * そのフォルダを指す溜めた削除の数を引いたもの（0 未満にはしない）。
     */
    fun itemCountOf(folderId: String): Int {
        val node = tree?.state?.folders?.get(folderId) ?: return 0
        val loaded = (folderReads[folderId] as? FolderReadResult.Loaded)?.items
            ?: return (node.count - pendingDeletes.count { it.folderId == folderId }).coerceAtLeast(0)
        return shownItems(folderId, loaded).size
    }

    /** フォルダ [folderId] と、その子孫のフォルダの項目の数の合計。各フォルダの数は [itemCountOf]。ツリーに無いフォルダは 0。 */
    fun itemCountWithDescendantsOf(folderId: String): Int =
        tree?.state?.itemCountWithDescendants(folderId, ::itemCountOf) ?: 0

    /**
     * 溜めた削除の対象を [targets] にする。開いているフォルダの項目のうち溜めた削除になったものは、選んでいる項目と、
     * 範囲で選ぶときの起点から外す。
     */
    fun withPendingDeletes(targets: Set<ItemRef>): BrowseState {
        val hidden = currentFolderId?.let { folderId -> targets.filter { it.folderId == folderId }.map { it.itemId }.toSet() }.orEmpty()
        return copy(
            pendingDeletes = targets,
            selectedItemIds = selectedItemIds - hidden,
            selectionAnchorId = selectionAnchorId?.takeUnless { it in hidden },
        )
    }

    /** フォルダ [folderId] の項目に、溜めた削除の対象があるか。 */
    private fun hidesItemsOf(folderId: String): Boolean = pendingDeletes.any { it.folderId == folderId }

    /** 戻る操作でできることがあるか。ドロワーが開いているか、検索を開いているか、履歴があるとき。 */
    val canGoBack: Boolean get() = drawerOpen || search != null || history.isNotEmpty()

    /** マニフェストを読み始める。 */
    fun startLoading(): BrowseState = copy(loading = true)

    /**
     * マニフェストを読んだときの失敗の帯を閉じる。失敗を、次に読むまで持たない。
     * ツリーがまだ読めていなければ、失敗は帯ではなくリストに出すので、何もしない。
     */
    fun dismissFailure(): BrowseState = if (tree == null) this else copy(failure = null)

    /**
     * マニフェストのツリーと、それに係る状態（溜めた削除と、初めてツリーを読めたときに復元する記録（[viewToRestore]）を含む）を捨てる。
     * 画面の幅の区分と、ツリーの枠を出すかだけを残す。接続先を替えたときに使う。
     */
    fun cleared(): BrowseState = BrowseState(wideLayout = wideLayout, treePaneVisible = treePaneVisible)

    /** 初めてツリーを読めたときに復元する、開いているフォルダとツリーで開いているノードの記録を [view] にする。null なら復元しない。 */
    fun withViewToRestore(view: BrowseView?): BrowseState = copy(viewToRestore = view)

    /**
     * 新しく読んだツリー [next] で開くフォルダ。ツリーがあれば、開いているフォルダが [next] に残っていればそれ。
     * ツリーがまだ無ければ、復元する記録（[viewToRestore]）があり、記録したフォルダが [next] にあればそれ。どちらでもなければルートフォルダ。
     */
    fun folderToOpenIn(next: TreeState): String =
        (if (tree == null) viewToRestore?.currentFolderId else currentFolderId)?.takeIf { it in next.folders } ?: next.rootId

    /**
     * 知らせによる読み直しで、新しく読んだツリー [next] と一緒に項目を読むフォルダ。開くフォルダ（[folderToOpenIn]）と、検索を開いていれば、
     * いま読んだ結果（[folderReads]）を持っていて、[next] に引き継げない（[keptReadsFor]）フォルダ。読んだことのあるフォルダの中身が変わっても、
     * 読み直したツリーに替えたときに検索のための読み込みの最中（[searchLoading]）にならない。まだ読んだ結果の無いフォルダは含めず、
     * 検索のための読み込み（[foldersToLoadForSearch]）で読む。
     */
    fun foldersToRereadIn(next: TreeState): Set<String> {
        val changedFolders = if (search == null) emptySet() else (folderReads.keys intersect next.folders.keys) - keptReadsFor(next).keys
        return changedFolders + folderToOpenIn(next)
    }

    /**
     * マニフェストを読んだ結果を受け取る。
     *
     * 読めたらマニフェストのツリーを替える。開いていたフォルダが新しいツリーに残っていればそのまま開き、消えていればルートフォルダを開く。
     * 履歴とツリーで開いているノードからは、新しいツリーに無いフォルダを除く。
     * 初めてツリーを読んだときは、復元する記録（[viewToRestore]）があれば、記録したフォルダが新しいツリーにあればそれを、無ければルートフォルダを
     * 開く（[folderToOpenIn]）。ツリーでは、記録したノードのうち新しいツリーにあるものと、開くフォルダの祖先を開く（[expandedFoldersIn]）。
     * 開くフォルダ自身は、記録したノードに無ければ開かない。復元する記録が無ければ、ルートフォルダを開き、ツリーではルートフォルダだけを開く。
     * どちらのときも履歴は空のまま。読めたら、復元する記録を捨てる。
     * 選んでいた項目は、開いているフォルダが替わらなければ、新しいツリーと一緒に読んだそのフォルダの項目にまだあるものだけを残す。
     * 範囲で選ぶときの起点も、同じくまだあれば残す。
     * 項目を読んだ結果は、新しいツリーと一緒に読んだものに、いまのツリーで読んだ結果のうち引き継げるもの（[keptReadsFor]）を足して持つ。
     * 同じフォルダなら、新しいツリーと一緒に読んだものが優先する。
     *
     * 読めなければ、前に読めたツリーを残したまま、失敗を持つ。復元する記録も持ったままにし、次に読めたときに復元する。
     * 項目ファイルが無かった（[FolderReadResult.Missing]）フォルダは、その失敗で読めなかったとする（開き直すと読み直す）。
     */
    fun withTreeRead(result: TreeReadResult): BrowseState =
        when (result) {
            is TreeReadResult.Readable -> withTree(result.tree, readOnly = false)
            is TreeReadResult.ReadOnly -> withTree(result.tree, readOnly = true)
            is TreeReadResult.Failed -> withMissingFoldersFailed(result.failure).copy(loading = false, failure = result.failure)
        }

    /**
     * 知らせによる読み直しが、S3 につながらずに [unreachable] で失敗したことを受け取る。前に読めたツリーと、失敗の帯（[failure]）は替えない。
     * 項目ファイルが無かった（[FolderReadResult.Missing]）フォルダは、[withTreeRead] と同じく、その失敗で読めなかったとする。
     */
    fun withUnreachableReread(unreachable: SyncFailure.Unreachable): BrowseState = withMissingFoldersFailed(unreachable)

    /** 項目ファイルが無かった（[FolderReadResult.Missing]）フォルダを、マニフェストを読み直せなかった失敗 [failure] で読めなかったとする。 */
    private fun withMissingFoldersFailed(failure: SyncFailure): BrowseState =
        copy(
            folderReads = folderReads.mapValues { (_, read) ->
                if (read is FolderReadResult.Missing) FolderReadResult.Failed(failure) else read
            },
        )

    /**
     * 操作を書けたときの、書いたあとのツリー [written] を受け取る。読み書きできるツリーとして替える。
     *
     * [written] が持つ項目は、操作の適用に要ったフォルダのものだけなので、いまのツリーで読んだ結果のうち引き継げるもの
     * （[keptReadsFor]）を引き継ぐ。[written] が持つ項目は、引き継いだものより優先する。
     * 選んでいた項目と範囲で選ぶときの起点は、引き継いだ項目にまだあるものだけを残す。
     */
    fun withWrittenTree(written: LoadedTree): BrowseState = withTree(written, readOnly = false)

    /**
     * いまのツリーで読んだ結果のうち、新しいツリー [next] に引き継ぐもの。項目を読めた結果（[FolderReadResult.Loaded]）と、
     * 項目ファイルが壊れていた結果（[FolderReadResult.Broken]）で、[next] でも項目ファイルの ID（[FolderNode.itemsFileId]）が
     * 同じフォルダのもの（項目ファイルは置くたびに新しい ID なので、ID が同じなら中身も同じ）。
     * 読めなかった結果（[FolderReadResult.Failed]）と項目ファイルが無かった結果（[FolderReadResult.Missing]）は引き継がず、読み直せるようにする。
     */
    private fun keptReadsFor(next: TreeState): Map<String, FolderReadResult> {
        val currentFolders = tree?.state?.folders.orEmpty()
        val nextFolders = next.folders
        return folderReads.filter { (folderId, read) ->
            val current = currentFolders[folderId]
            val upcoming = nextFolders[folderId]
            (read is FolderReadResult.Loaded || read is FolderReadResult.Broken) &&
                current != null && upcoming != null && upcoming.itemsFileId == current.itemsFileId
        }
    }

    /**
     * フォルダ [folderId] を開く。開いていたフォルダを履歴に積み、ドロワーを閉じる。ツリーでは、そのフォルダ自身と祖先を開く。
     *
     * 検索を開いていれば閉じる。開いているフォルダと同じなら、履歴に積まずにドロワーと検索だけを閉じる。ツリーに無いフォルダは開かない。
     */
    fun openFolder(folderId: String): BrowseState {
        val folders = tree?.state?.folders ?: return this
        if (folderId !in folders) return this
        if (folderId == currentFolderId) return copy(drawerOpen = false, search = null)
        return showFolder(folderId, history + listOfNotNull(currentFolderId)).copy(drawerOpen = false, search = null)
    }

    /**
     * 項目 [ref] が入っているフォルダを開き、その項目だけを選ぶ。検索を閉じる。
     * フォルダは [openFolder] と同じに開く（履歴に積み、開いているフォルダと同じなら積まない）。
     * 項目が開いたフォルダの読めた項目に無ければ、選ばない。ツリーに無いフォルダなら何もしない。
     */
    fun openFolderOf(ref: ItemRef): BrowseState {
        if (tree?.state?.folders?.containsKey(ref.folderId) != true) return this
        return openFolder(ref.folderId).selectItem(ref.itemId, SelectionMode.SINGLE)
    }

    /**
     * 戻る。ドロワーが開いていれば閉じるだけにする。そうでなく検索を開いていれば、検索を閉じるだけにする。
     * どちらでもなければ、履歴の最後のフォルダを開き、履歴から除く。履歴も無ければ何もしない。親のフォルダへは上がらない。
     */
    fun back(): BrowseState =
        when {
            drawerOpen -> copy(drawerOpen = false)
            search != null -> closeSearch()
            history.isNotEmpty() -> showFolder(history.last(), history.dropLast(1))
            else -> this
        }

    /**
     * 検索を開く。入力した語を空にし、ドロワーを閉じ、選んでいる項目と範囲で選ぶときの起点を外す。
     * 前に読めなかった（失敗した）フォルダは、読んだ結果を除いて読み直せるようにする。既に開いていれば何もしない。
     */
    fun openSearch(): BrowseState =
        if (search != null) {
            this
        } else {
            copy(
                search = ItemSearchState(),
                drawerOpen = false,
                selectedItemIds = emptySet(),
                selectionAnchorId = null,
                folderReads = folderReads.filterValues { it !is FolderReadResult.Failed },
            )
        }

    /** 検索の入力した語を [query] にする。検索を閉じていれば何もしない。 */
    fun withSearchQuery(query: String): BrowseState = search?.let { copy(search = it.copy(query = query)) } ?: this

    /** 検索を閉じる。 */
    fun closeSearch(): BrowseState = copy(search = null)

    /**
     * 検索のために項目を読む必要があるフォルダの ID。項目を読んだ結果が無く、読んでいる最中でもないフォルダ。ツリーの行きがけ順。
     * 読んだ結果が [FolderReadResult.Missing] のフォルダは、マニフェストを読み直しているあいだだけなので、読む必要があるものに含めない。
     */
    fun foldersToLoadForSearch(): List<String> =
        tree?.state?.foldersInPreorder().orEmpty().map { it.id }.filter { it !in folderReads && it !in loadingFolders }

    /**
     * 検索のための読み込みの最中か。検索を開いていて、次のどれかに当たるとき。検索のために項目を読む必要があるフォルダがある
     * （[foldersToLoadForSearch]）、項目を読んでいる最中のフォルダがある、項目ファイルが無かった（[FolderReadResult.Missing]）
     * フォルダがある（そのあとにマニフェストを読み直す）、マニフェストを読んでいる最中。検索を閉じていれば false。
     */
    val searchLoading: Boolean
        get() = search != null &&
            (loading || loadingFolders.isNotEmpty() || folderReads.values.any { it is FolderReadResult.Missing } ||
                foldersToLoadForSearch().isNotEmpty())

    /**
     * 検索で項目を読めなかったフォルダの ID。読んだ結果が [FolderReadResult.Failed] か [FolderReadResult.Broken] のフォルダ。ツリーの行きがけ順。
     * [FolderReadResult.Missing] は、そのあとにマニフェストを読み直しているあいだだけ持つので含めない。
     */
    fun unreadableFoldersForSearch(): List<String> =
        tree?.state?.foldersInPreorder().orEmpty().map { it.id }.filter {
            val read = folderReads[it]
            read is FolderReadResult.Failed || read is FolderReadResult.Broken
        }

    /** ツリーのノード [folderId] を開く、または閉じる。 */
    fun toggleExpanded(folderId: String): BrowseState = copy(expandedFolders = expandedFolders.withToggled(folderId))

    /**
     * 開いているフォルダの項目 [itemId] を、[mode] の選び方で選ぶ。開いているフォルダの読めた項目に無ければ何もしない。
     *
     * [SelectionMode.SINGLE] と [SelectionMode.TOGGLE] は、範囲で選ぶときの起点を [itemId] にする。
     * [SelectionMode.RANGE] は起点を替えない。起点が無いか、開いているフォルダの読めた項目に無ければ、[SelectionMode.SINGLE] と同じにする。
     */
    fun selectItem(itemId: String, mode: SelectionMode): BrowseState {
        val ids = currentLoadedItems.map { it.id }
        val index = ids.indexOf(itemId)
        if (index < 0) return this
        val anchorIndex = selectionAnchorId?.let { ids.indexOf(it) } ?: -1
        return when {
            mode == SelectionMode.TOGGLE -> copy(
                selectedItemIds = if (itemId in selectedItemIds) selectedItemIds - itemId else selectedItemIds + itemId,
                selectionAnchorId = itemId,
            )
            mode == SelectionMode.RANGE && anchorIndex >= 0 ->
                copy(selectedItemIds = ids.slice(minOf(anchorIndex, index)..maxOf(anchorIndex, index)).toSet())
            else -> copy(selectedItemIds = setOf(itemId), selectionAnchorId = itemId)
        }
    }

    /** 選んでいる項目と、範囲で選ぶときの起点を外す。 */
    fun clearSelection(): BrowseState = copy(selectedItemIds = emptySet(), selectionAnchorId = null)

    /** ツリーを出し入れする。広い画面ではツリーの枠を、狭い画面ではドロワーを。 */
    fun toggleTreePane(): BrowseState =
        if (wideLayout) copy(treePaneVisible = !treePaneVisible) else copy(drawerOpen = !drawerOpen)

    /** ドロワーを閉じる。 */
    fun closeDrawer(): BrowseState = copy(drawerOpen = false)

    /** 画面の幅の区分を受け取る。区分が替わったら、ドロワーを閉じる。 */
    fun withWideLayout(wide: Boolean): BrowseState =
        if (wide == wideLayout) this else copy(wideLayout = wide, drawerOpen = false)

    /** 開いているフォルダの項目を読む必要があれば、その ID。読んだ結果があるか、読んでいる最中なら null。 */
    fun folderToLoad(): String? =
        currentFolderId?.takeIf { tree != null && it !in folderReads && it !in loadingFolders }

    /** フォルダ [folderId] の項目を読み始める。 */
    fun withFolderLoading(folderId: String): BrowseState = copy(loadingFolders = loadingFolders + folderId)

    /** フォルダ [folderId] の項目を、読まずにやめる。読んでいる最中のフォルダから外し、読んだ結果は替えない。 */
    fun withoutFolderLoading(folderId: String): BrowseState = copy(loadingFolders = loadingFolders - folderId)

    /**
     * ETag が [eTag] のマニフェストのツリーで、フォルダ [folderId] の項目を読んだ結果を受け取る。
     * いまのツリーのマニフェストの ETag と違えば、前のツリーで読んだものなので捨てる。
     * [FolderReadResult.Missing] を渡したら、呼び出し側は、マニフェストを読んでいる最中（[loading]）でなければ、続けてマニフェストを読み直し、
     * その結果を [withTreeRead] に渡す。読んでいる最中なら読み直さず、読み終えたマニフェストのツリーで、そのフォルダの項目をもう一度読む。
     */
    fun withFolderRead(eTag: String, folderId: String, result: FolderReadResult): BrowseState =
        if (tree?.eTag != eTag) {
            this
        } else {
            copy(folderReads = folderReads + (folderId to result), loadingFolders = loadingFolders - folderId)
        }

    /**
     * ツリーを [loaded] に替える。項目の読みは、[loaded] と一緒に読んだものに、いまのツリーから引き継げるもの（[keptReadsFor]）を足して持つ。
     * 同じフォルダなら [loaded] と一緒に読んだものが優先する。
     * 開くフォルダは [folderToOpenIn]、ツリーで開いているノードは [expandedFoldersIn] で決める。ツリーがまだ無く、復元する記録
     * （[viewToRestore]）があれば、それで決める。復元する記録は捨てる。
     */
    private fun withTree(loaded: LoadedTree, readOnly: Boolean): BrowseState {
        val folders = loaded.state.folders
        val current = folderToOpenIn(loaded.state)
        val reads = keptReadsFor(loaded.state) + loaded.state.items.mapValues { (_, items) -> FolderReadResult.Loaded(items) } +
            loaded.brokenFolders.mapValues { (_, problem) -> FolderReadResult.Broken(problem) }
        val remainingIds = if (current == currentFolderId) {
            (reads[current] as? FolderReadResult.Loaded)?.items.orEmpty().map { it.id }.toSet()
        } else {
            emptySet()
        }
        return copy(
            tree = loaded,
            readOnly = readOnly,
            loading = false,
            failure = null,
            currentFolderId = current,
            history = history.filter { it in folders }.withoutRepeats(current),
            expandedFolders = expandedFoldersIn(loaded.state, current),
            folderReads = reads,
            loadingFolders = emptySet(),
            selectedItemIds = selectedItemIds intersect remainingIds,
            selectionAnchorId = selectionAnchorId?.takeIf { it in remainingIds },
            viewToRestore = null,
        )
    }

    /**
     * 新しく読んだツリー [next] で、フォルダ [current] を開くときの、ツリーで開いているノード。
     * ツリーがあれば、いまのノードのうち [next] にあるもの。ツリーがまだ無ければ、復元する記録（[viewToRestore]）があれば、記録したノードの
     * うち [next] にあるものに、[current] の祖先を足したもの（[current] 自身は足さない）。ただし、記録したフォルダも記録したノードも
     * 1 つも [next] に無ければ、記録が無いときと同じにする。復元する記録が無ければ、ルートフォルダだけ。
     */
    private fun expandedFoldersIn(next: TreeState, current: String): Set<String> {
        if (tree != null) return expandedFolders.filter { it in next.folders }.toSet()
        val rootOnly = setOf(next.rootId)
        return viewToRestore?.let { view ->
            val kept = view.expandedFolders.filter { it in next.folders }.toSet()
            rootOnly.takeIf { kept.isEmpty() && view.currentFolderId !in next.folders } ?: (kept + next.ancestorsOf(current))
        } ?: rootOnly
    }

    /**
     * [folderId] を開いているフォルダにし、履歴を [newHistory] にする。選んでいた項目と範囲で選ぶときの起点を外し、
     * ツリーでそのフォルダ自身と祖先を開く。前に読めなかった（失敗した）フォルダは、読んだ結果を除いて読み直せるようにする。
     */
    private fun showFolder(folderId: String, newHistory: List<String>): BrowseState {
        val ancestors = tree?.state?.ancestorsOf(folderId).orEmpty()
        val retry = folderReads[folderId] is FolderReadResult.Failed
        return copy(
            currentFolderId = folderId,
            history = newHistory,
            selectedItemIds = emptySet(),
            selectionAnchorId = null,
            expandedFolders = expandedFolders + ancestors + folderId,
            folderReads = if (retry) folderReads - folderId else folderReads,
        )
    }
}

/** 続けて同じフォルダが並ぶところを 1 つにし、末尾の、開いているフォルダ [current] と同じものを除く。 */
private fun List<String>.withoutRepeats(current: String): List<String> =
    buildList {
        for (folderId in this@withoutRepeats) {
            if (lastOrNull() != folderId) add(folderId)
        }
    }.dropLastWhile { it == current }

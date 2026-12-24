package to.sava.cloudmarksmultiplatform.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import org.junit.rules.TemporaryFolder
import to.sava.cloudmarksmultiplatform.AppFiles
import to.sava.cloudmarksmultiplatform.browser.FakeBrowserOpener
import to.sava.cloudmarksmultiplatform.browser.FakeItemSharer
import to.sava.cloudmarksmultiplatform.favicon.FaviconSource
import to.sava.cloudmarksmultiplatform.favicon.NoFavicons
import to.sava.cloudmarksmultiplatform.operations.ItemRef
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.GetFault
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.PutFault
import to.sava.cloudmarksmultiplatform.settings.ConnectionSettings
import to.sava.cloudmarksmultiplatform.settings.FakeSecretProtector
import to.sava.cloudmarksmultiplatform.settings.SETTINGS
import to.sava.cloudmarksmultiplatform.settings.SecretProtector
import to.sava.cloudmarksmultiplatform.settings.SettingsFile
import to.sava.cloudmarksmultiplatform.settings.SettingsWriteResult
import to.sava.cloudmarksmultiplatform.storage.devicesKeyPrefix
import to.sava.cloudmarksmultiplatform.storage.itemsFileKey
import to.sava.cloudmarksmultiplatform.storage.manifestKey
import to.sava.cloudmarksmultiplatform.storage.truncatedToMilliseconds
import to.sava.cloudmarksmultiplatform.sync.FixedClock
import to.sava.cloudmarksmultiplatform.sync.InMemorySyncCache
import to.sava.cloudmarksmultiplatform.sync.ROOT_ID
import to.sava.cloudmarksmultiplatform.sync.ROOT_ITEMS
import to.sava.cloudmarksmultiplatform.sync.StorageSync
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.TestTimeSource

/** 起きたことの記録（ControllerFixture.events）の、接続を閉じたこと。 */
internal const val CLOSED = "closed"

/** 起きたことの記録（ControllerFixture.events）の、止めた GET かバージョンの一覧が取り消されたこと。 */
internal const val CANCELLED = "cancelled"

/** フィクスチャのコントローラに渡す、端末の名前の既定。 */
internal const val DEFAULT_DEVICE_NAME = "TEST-PC"

/** フィクスチャの時計が [FixedClock] のときに、項目を開いた日時。 */
internal val OPENED_AT: Instant = FixedClock.now().truncatedToMilliseconds()

/** 差し替えられる端末の時計。[now] が返す時刻を [current] で替える。 */
internal class TestClock(var current: Instant) : Clock {
    override fun now(): Instant = current
}

/**
 * 一時ディレクトリの下のファイルの場所、偽のストレージ、偽の暗号化と、それらを使うコントローラ。
 *
 * 接続は、作るたびに [connected] に、閉じるたびに [closed] に、その設定を記録する。接続は [addStore] で登録した
 * バケットならそのストレージを、それ以外は [store] を使う。
 * 再送と再適用の前の待ちは時間を使わないので、どの処理も仮想の時間を進めない。
 *
 * @param scope コントローラの処理を走らせるスコープ
 * @param ioDispatcher コントローラが、設定のファイルの読み書きなどに使う
 * @param temporaryFolder この中に、フィクスチャごとに新しいディレクトリを作る
 * @param clock 古いファイルの削除の経過を測り、項目を開いた日時を取る時計
 * @param directory ファイルを置くディレクトリ。前のフィクスチャと同じものを渡すと、そのファイルを読むコントローラを作り直せる。
 * 渡さなければ、[temporaryFolder] の中に新しく作る
 * @param store [addStore] で登録していないバケットの接続が使うストレージ。前のフィクスチャと同じものを渡すと、その続きから読み書きする
 * @param browserOpener コントローラが項目をブラウザで開く仕組み。ブラウザを起動せず、頼まれたことを記録する
 * @param itemSharer コントローラが項目をほかのアプリで開く仕組みと共有する仕組み。アプリの一覧を出さず、頼まれたことを記録する。
 * null なら、持たないプラットフォームとして振る舞う
 * @param favicons コントローラが項目の favicon を返す仕組み。既定は、何も取りに行かない [NoFavicons]
 */
internal class ControllerFixture(
    scope: CoroutineScope,
    ioDispatcher: CoroutineDispatcher,
    temporaryFolder: TemporaryFolder,
    val protector: SecretProtector = FakeSecretProtector(),
    val clock: Clock = Clock.System,
    val directory: Path = temporaryFolder.newFolder().toPath(),
    val store: FakeObjectStore = FakeObjectStore(),
    val browserOpener: FakeBrowserOpener = FakeBrowserOpener(),
    val itemSharer: FakeItemSharer? = null,
    val favicons: FaviconSource = NoFavicons,
) {
    /**
     * コントローラの処理を [scope] の `backgroundScope` で走らせ、`runCurrent` で進める（`advanceUntilIdle` は
     * `backgroundScope` の処理を待たない）。どの処理も仮想の時間を進めないので、`runCurrent` で終わりまで進む。
     */
    constructor(
        scope: TestScope,
        temporaryFolder: TemporaryFolder,
        protector: SecretProtector = FakeSecretProtector(),
        clock: Clock = Clock.System,
        directory: Path = temporaryFolder.newFolder().toPath(),
        store: FakeObjectStore = FakeObjectStore(),
        browserOpener: FakeBrowserOpener = FakeBrowserOpener(),
        itemSharer: FakeItemSharer? = null,
        favicons: FaviconSource = NoFavicons,
    ) : this(
        scope = scope.backgroundScope,
        ioDispatcher = StandardTestDispatcher(scope.testScheduler),
        temporaryFolder = temporaryFolder,
        protector = protector,
        clock = clock,
        directory = directory,
        store = store,
        browserOpener = browserOpener,
        itemSharer = itemSharer,
        favicons = favicons,
    )

    val appFiles = AppFiles(
        settingsFile = directory.resolve("settings.json"),
        cacheDirectory = directory.resolve("cache"),
        logDirectory = directory.resolve("logs"),
        stateDirectory = directory.resolve("state"),
        deviceSettingsFile = directory.resolve("device.json"),
        commandDirectory = directory.resolve("commands"),
        updateDirectory = directory.resolve("updates"),
    )
    private val storesByBucket = mutableMapOf<String, FakeObjectStore>()
    val connected = mutableListOf<ConnectionSettings>()
    val closed = mutableListOf<ConnectionSettings>()
    val logs = mutableListOf<String>()

    /** 接続を閉じたこと（[CLOSED]）と、止めた GET かバージョンの一覧（[stopNextGet] など）が取り消されたこと（[CANCELLED]）。起きた順。 */
    val events = mutableListOf<String>()

    /** 接続を作る直前に走らせる。 */
    var onConnect: () -> Unit = {}

    /**
     * コントローラへ渡す、S3 から読み直すきっかけの知らせ。流すと知らせを出したことになる。コントローラが受け取るのを待たずに
     * `tryEmit` で流せるよう、1 つだけ溜める。
     */
    val storageChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val controller = CloudMarksController(
        appFiles = appFiles,
        protector = protector,
        connect = { settings ->
            onConnect()
            connected += settings
            val sync = StorageSync(
                store = storesByBucket[settings.bucket] ?: store,
                cache = InMemorySyncCache(),
                updatedBy = "desktop",
                timeSource = TestTimeSource(),
                wait = {},
            )
            Connection(sync) {
                closed += settings
                events += CLOSED
            }
        },
        log = { logs += it },
        scope = scope,
        storageChanges = storageChanges,
        defaultDeviceName = DEFAULT_DEVICE_NAME,
        browserOpener = browserOpener,
        itemSharer = itemSharer,
        favicons = favicons,
        ioDispatcher = ioDispatcher,
        clock = clock,
    )

    val state: AppState get() = controller.state.value

    val settingsFile: SettingsFile get() = SettingsFile(appFiles.settingsFile, FakeSecretProtector())

    /** 保存済みの設定として [settings] を置く。 */
    fun storeSettings(settings: ConnectionSettings = SETTINGS) {
        assertEquals(SettingsWriteResult.Success, settingsFile.write(settings))
    }

    /** バケット [bucket] の接続が使う、[store] とは別のストレージを作る。 */
    fun addStore(bucket: String): FakeObjectStore = FakeObjectStore().also { storesByBucket[bucket] = it }

    val isManifest: (String) -> Boolean = { key -> key == manifestKey(store.prefix) }

    /** [store] の、フォルダ [folderId] の項目ファイル [fileId] のキー。 */
    fun itemsKey(folderId: String, fileId: String): String = itemsFileKey(store.prefix, folderId, fileId)

    /**
     * [store] の、[key] に合う次の GET を止める。返したものを完了させると進む。
     * 止めているあいだに取り消されたら、[events] に [CANCELLED] を記録する。
     */
    fun stopNextGet(key: (String) -> Boolean): CompletableDeferred<Unit> {
        val gate = CompletableDeferred<Unit>()
        store.onNextGet(
            GetFault.RunBefore {
                try {
                    gate.await()
                } catch (cancellation: CancellationException) {
                    events += CANCELLED
                    throw cancellation
                }
            },
            key,
        )
        return gate
    }

    /** [store] の、[key] に合う次の PUT を止める。返したものを完了させると進む。 */
    fun stopNextPut(key: (String) -> Boolean): CompletableDeferred<Unit> =
        CompletableDeferred<Unit>().also { gate -> store.onNextPut(PutFault.RunBefore { gate.await() }, key) }
}

/** [ControllerFixture.store] が受けた、マニフェストと項目ファイルへのリクエスト。受けた順。端末ファイルへのものは含めない。 */
internal val ControllerFixture.treeRequests: List<FakeObjectStore.Request>
    get() = store.requests.filterNot { it.key.startsWith(devicesKeyPrefix(store.prefix)) }

/** 接続先 [SETTINGS] の、古いファイルの削除を最後に終えた時刻を記録するファイル。 */
internal val ControllerFixture.staleFileDeletionRecord: Path
    get() = lastStaleFileDeletionFile(appFiles.stateDirectory, SETTINGS.bucket, SETTINGS.prefix)

/**
 * 接続先 [SETTINGS] で前に古いファイルの削除を終えた時刻として、[time] を記録しておく。既定はフィクスチャの時計のいまの時刻で、
 * 間隔を過ぎていないので、起動しても古いファイルの削除は走らない。
 */
internal fun ControllerFixture.recordStaleFileDeletion(time: Instant = clock.now()) {
    Files.createDirectories(staleFileDeletionRecord.parent)
    Files.writeString(staleFileDeletionRecord, "$time\n")
}

/** フィクスチャに渡した、項目をほかのアプリで開く仕組みと共有する仕組み。渡していなければ失敗する。 */
internal val ControllerFixture.sharer: FakeItemSharer get() = checkNotNull(itemSharer)

/** ルートフォルダの項目 [index]（[ROOT_ITEMS]）と、そのフォルダの組。 */
internal fun rootItemRef(index: Int): ItemRef = ItemRef(ROOT_ID, ROOT_ITEMS[index].id)

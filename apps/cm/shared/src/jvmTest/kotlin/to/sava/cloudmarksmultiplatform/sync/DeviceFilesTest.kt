package to.sava.cloudmarksmultiplatform.sync

import kotlinx.coroutines.test.runTest
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.DeleteFault
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.GetFault
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.ListFault
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.PutFault
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.Request
import to.sava.cloudmarksmultiplatform.remote.PutCondition
import to.sava.cloudmarksmultiplatform.storage.DeviceFile
import to.sava.cloudmarksmultiplatform.storage.OpenedItem
import to.sava.cloudmarksmultiplatform.storage.deviceFileKey
import to.sava.cloudmarksmultiplatform.storage.devicesKeyPrefix
import to.sava.cloudmarksmultiplatform.storage.encodeDeviceFile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

private val OWN = deviceId(1)
private val PHONE = deviceId(2)
private val TABLET = deviceId(3)

private val PHONE_FILE = DeviceFile("Pixel 9", "blue", OpenedItem(itemId(1), ROOT_ID, ADDED))
private val TABLET_FILE = DeviceFile("タブレット", "red", opened = null)

private fun FakeObjectStore.keyOf(deviceId: String): String = deviceFileKey(prefix, deviceId)

/** 端末ファイルの読み書きと削除（[StorageSync.readDeviceFiles]・[StorageSync.writeDeviceFile]・[StorageSync.deleteDeviceFile]）。 */
class DeviceFilesTest {
    /** この端末と、ほかの 2 つの端末の端末ファイルを置いたもの。 */
    private fun fixtureWithDevices(): SyncFixture =
        SyncFixture().apply {
            store.placeDeviceFile(OWN, DeviceFile("この端末", "green", opened = null))
            store.placeDeviceFile(PHONE, PHONE_FILE)
            store.placeDeviceFile(TABLET, TABLET_FILE)
        }

    // devices/ の一覧をページングして最後まで読み、形に合うキーのうち、自分のもの以外だけを GET する
    @Test
    fun readsOtherDevicesAcrossPages() = runTest {
        val fixture = fixtureWithDevices()
        val devices = devicesKeyPrefix(fixture.store.prefix)
        listOf("note.json", "$PHONE.json.gz", "sub/$PHONE.json").forEach { fixture.store.overwrite(devices + it, byteArrayOf(1)) }
        fixture.store.listPageSize = 2

        val result = fixture.sync.readDeviceFiles(OWN)

        assertEquals(
            DeviceFilesReadResult.Read(listOf(OtherDevice(PHONE, PHONE_FILE), OtherDevice(TABLET, TABLET_FILE)), emptyMap()),
            result,
        )
        assertEquals(3, fixture.store.requests.count { it is Request.ListPage && it.key == devices })
        assertEquals(listOf(PHONE, TABLET).map(fixture.store::keyOf), fixture.store.gets { true }.map { it.key }.sorted())
    }

    // 端末の ID をまだ振っていなければ、形に合うものをすべて読む。1 つも無ければ、読めて空
    @Test
    fun readsAllWithoutOwnId() = runTest {
        val devices = assertIs<DeviceFilesReadResult.Read>(fixtureWithDevices().sync.readDeviceFiles(ownDeviceId = null)).devices
        val empty = SyncFixture().sync.readDeviceFiles(ownDeviceId = null)

        assertEquals(listOf(OWN, PHONE, TABLET), devices.map { it.id })
        assertEquals(DeviceFilesReadResult.Read(emptyList(), emptyMap()), empty)
    }

    // 壊れている端末ファイルと、version が新しい端末ファイルと、一覧のあとに消されていた端末ファイルは、その端末だけを無いものとする。
    // 使えなかった理由は、初めて読んだときだけ返す
    @Test
    fun unusableFilesAreSkipped() = runTest {
        val fixture = fixtureWithDevices()
        val newer = deviceId(4)
        val removed = deviceId(5)
        fixture.store.overwrite(fixture.store.keyOf(TABLET), "not json".encodeToByteArray())
        fixture.store.overwrite(
            fixture.store.keyOf(newer),
            encodeDeviceFile(TABLET_FILE).decodeToString().replace("\"version\":1", "\"version\":2").encodeToByteArray(),
        )
        fixture.store.placeDeviceFile(removed, TABLET_FILE)
        fixture.store.onNextGet(GetFault.RunBefore { fixture.store.remove(fixture.store.keyOf(removed)) }) { it == fixture.store.keyOf(removed) }

        val first = assertIs<DeviceFilesReadResult.Read>(fixture.sync.readDeviceFiles(OWN))
        val second = fixture.sync.readDeviceFiles(OWN)

        assertEquals(listOf(OtherDevice(PHONE, PHONE_FILE)), first.devices)
        assertEquals(setOf(TABLET, newer), first.newlyUnusable.keys)
        assertEquals(DeviceFilesReadResult.Read(listOf(OtherDevice(PHONE, PHONE_FILE)), emptyMap()), second)
    }

    // もう一度読むと、前に読んだ ETag を If-None-Match に付け、変わっていなければ前に読んだものを使い、変わっていれば新しいものを使う。
    // 消された端末ファイルは、前に読んだものが残らない
    @Test
    fun rereadUsesETagOfKnownFiles() = runTest {
        val fixture = SyncFixture()
        val phoneETag = fixture.store.placeDeviceFile(PHONE, PHONE_FILE)
        val tabletETag = fixture.store.placeDeviceFile(TABLET, TABLET_FILE)
        fixture.sync.readDeviceFiles(OWN)
        val renamed = TABLET_FILE.copy(name = "居間のタブレット")
        fixture.store.placeDeviceFile(TABLET, renamed)
        val requestsBefore = fixture.store.requests.size

        val reread = fixture.sync.readDeviceFiles(OWN)

        assertEquals(DeviceFilesReadResult.Read(listOf(OtherDevice(PHONE, PHONE_FILE), OtherDevice(TABLET, renamed)), emptyMap()), reread)
        assertEquals(
            setOf(Request.Get(fixture.store.keyOf(PHONE), phoneETag), Request.Get(fixture.store.keyOf(TABLET), tabletETag)),
            fixture.store.requests.drop(requestsBefore).filterIsInstance<Request.Get>().toSet(),
        )

        fixture.store.remove(fixture.store.keyOf(PHONE))
        assertEquals(
            listOf(TABLET),
            assertIs<DeviceFilesReadResult.Read>(fixture.sync.readDeviceFiles(OWN)).devices.map { it.id },
        )
    }

    // 一覧か、どれかの端末ファイルの GET が失敗したら、読めなかったとし、失敗の種類を返す
    @Test
    fun failedListOrGetIsFailure() = runTest {
        val cases: List<Pair<(FakeObjectStore) -> Unit, SyncFailure>> = listOf(
            { store: FakeObjectStore -> store.onNextList(ListFault.Forbidden) } to SyncFailure.Forbidden,
            { store: FakeObjectStore -> store.onNextList(ListFault.ServerError) } to SyncFailure.Unreachable("HTTP 500"),
            { store: FakeObjectStore -> store.onNextGet(GetFault.Forbidden) { it == store.keyOf(TABLET) } } to SyncFailure.Forbidden,
            { store: FakeObjectStore -> store.onNextGet(GetFault.ServerError) { it == store.keyOf(PHONE) } } to
                SyncFailure.Unreachable("HTTP 500"),
        )
        cases.forEach { (arrange, expected) ->
            val fixture = fixtureWithDevices()
            arrange(fixture.store)

            assertEquals(DeviceFilesReadResult.Failed(expected), fixture.sync.readDeviceFiles(OWN), "$expected")
        }
    }

    // 書くときは、条件を付けず、圧縮せずに application/json で PUT する。既にあれば置き換える
    @Test
    fun writesWithoutCondition() = runTest {
        val fixture = fixtureWithDevices()
        val file = DeviceFile("この端末", "teal", OpenedItem(itemId(2), folder = null))

        assertEquals(DeviceFileWriteResult.Success, fixture.sync.writeDeviceFile(OWN, file))

        val put = fixture.store.puts { true }.single()
        assertEquals(fixture.store.keyOf(OWN), put.key)
        assertEquals(PutCondition.Unconditional, put.condition)
        assertEquals("application/json", put.contentType)
        assertContentEquals(encodeDeviceFile(file), put.body)
        assertEquals(file, fixture.store.storedDeviceFile(OWN))
    }

    // 書けなければ、再送せずに失敗の種類を返す。結果が不明なものは、つながらないための失敗とする
    @Test
    fun failedWriteIsNotResent() = runTest {
        val cases = listOf(
            PutFault.Forbidden to SyncFailure.Forbidden,
            PutFault.UnknownWithoutWrite to SyncFailure.Unreachable("リクエストが届かなかった"),
            PutFault.Conflict to SyncFailure.Busy,
        )
        cases.forEach { (fault, expected) ->
            val fixture = SyncFixture()
            fixture.store.onNextPut(fault)

            assertEquals(DeviceFileWriteResult.Failed(expected), fixture.sync.writeDeviceFile(OWN, TABLET_FILE), "$expected")
            assertEquals(1, fixture.store.puts { true }.size, "$expected")
            assertEquals(emptyList(), fixture.waits, "$expected")
        }
    }

    // 消すと、その端末ファイルだけが無くなる。既に無くても、消せたとする。失敗したら失敗の種類を返す
    @Test
    fun deletesOnlyGivenDevice() = runTest {
        val fixture = fixtureWithDevices()

        assertEquals(DeviceFileWriteResult.Success, fixture.sync.deleteDeviceFile(PHONE))
        assertEquals(DeviceFileWriteResult.Success, fixture.sync.deleteDeviceFile(PHONE))
        assertNull(fixture.store.storedDeviceFile(PHONE))
        assertEquals(TABLET_FILE, fixture.store.storedDeviceFile(TABLET))

        fixture.store.onNextDelete(DeleteFault.Forbidden)
        assertEquals(DeviceFileWriteResult.Failed(SyncFailure.Forbidden), fixture.sync.deleteDeviceFile(TABLET))
        fixture.store.onNextDelete(DeleteFault.ServerError)
        assertEquals(DeviceFileWriteResult.Failed(SyncFailure.Unreachable("HTTP 500")), fixture.sync.deleteDeviceFile(TABLET))
        assertEquals(TABLET_FILE, fixture.store.storedDeviceFile(TABLET))
    }

    // 以前の状態に戻すこと（戻せる時点の一覧、その時点のマニフェストの読み込み、戻すこと）は、端末ファイルへリクエストを送らず、
    // いまの端末ファイルをそのまま残す
    @Test
    fun restoringRevisionLeavesDeviceFiles() = runTest {
        val fixture = SyncFixture().apply { store.seed() }
        fixture.store.placeDeviceFile(PHONE, TABLET_FILE)
        val revision = fixture.currentManifestRevision()
        fixture.store.replaceItemsAsOtherWriter(ROOT_ID, fileId(30), listOf(item(9)))
        fixture.store.placeDeviceFile(PHONE, PHONE_FILE)

        assertEquals(RevisionListResult.Listed(listOf(revision)), fixture.sync.listRevisions())
        assertIs<RestoreResult.Success>(fixture.sync.restoreRevision(fixture.loadRevision(revision)))

        assertEquals(ROOT_ITEMS, fixture.store.storedItems(fixture.store.storedManifest(), ROOT_ID))
        assertEquals(emptyList(), fixture.store.requests.filter { it.key.startsWith(devicesKeyPrefix(fixture.store.prefix)) })
        assertEquals(PHONE_FILE, fixture.store.storedDeviceFile(PHONE))
    }

    // 古いファイルの削除は、猶予を過ぎた端末ファイルにも触らない
    @Test
    fun staleFileDeletionLeavesDeviceFiles() = runTest {
        val fixture = fixtureWithDevices().apply { store.seed() }
        fixture.store.serverTime += STALE_FILE_GRACE_PERIOD * 2

        assertIs<DeleteStaleFilesResult.Success>(fixture.sync.deleteStaleFiles())

        assertEquals(PHONE_FILE, fixture.store.storedDeviceFile(PHONE))
        assertEquals(emptyList(), fixture.store.requests.filterIsInstance<Request.Delete>())
    }
}

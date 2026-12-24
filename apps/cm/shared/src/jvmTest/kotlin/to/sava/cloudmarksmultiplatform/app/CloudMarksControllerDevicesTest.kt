package to.sava.cloudmarksmultiplatform.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.DeleteFault
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.GetFault
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.ListFault
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.PutFault
import to.sava.cloudmarksmultiplatform.remote.FakeObjectStore.Request
import to.sava.cloudmarksmultiplatform.settings.ConnectionSettings
import to.sava.cloudmarksmultiplatform.settings.DeviceSettings
import to.sava.cloudmarksmultiplatform.settings.DeviceSettingsFile
import to.sava.cloudmarksmultiplatform.settings.OwnDevice
import to.sava.cloudmarksmultiplatform.settings.SETTINGS
import to.sava.cloudmarksmultiplatform.settings.SettingsForm
import to.sava.cloudmarksmultiplatform.storage.DeviceColor
import to.sava.cloudmarksmultiplatform.storage.DeviceFile
import to.sava.cloudmarksmultiplatform.storage.DeviceFileDecodeResult
import to.sava.cloudmarksmultiplatform.storage.OpenedItem
import to.sava.cloudmarksmultiplatform.storage.decodeDeviceFile
import to.sava.cloudmarksmultiplatform.storage.deviceFileKey
import to.sava.cloudmarksmultiplatform.storage.devicesKeyPrefix
import to.sava.cloudmarksmultiplatform.storage.isUuidShape
import to.sava.cloudmarksmultiplatform.sync.A_ITEMS
import to.sava.cloudmarksmultiplatform.sync.FOLDER_A
import to.sava.cloudmarksmultiplatform.sync.FixedClock
import to.sava.cloudmarksmultiplatform.sync.OtherDevice
import to.sava.cloudmarksmultiplatform.sync.ROOT_ID
import to.sava.cloudmarksmultiplatform.sync.ROOT_ITEMS
import to.sava.cloudmarksmultiplatform.sync.SyncFailure
import to.sava.cloudmarksmultiplatform.sync.deviceId
import to.sava.cloudmarksmultiplatform.sync.fileId
import to.sava.cloudmarksmultiplatform.sync.initialManifest
import to.sava.cloudmarksmultiplatform.sync.placeDeviceFile
import to.sava.cloudmarksmultiplatform.sync.puts
import to.sava.cloudmarksmultiplatform.sync.replaceItemsAsOtherWriter
import to.sava.cloudmarksmultiplatform.sync.seed
import to.sava.cloudmarksmultiplatform.sync.storedDeviceFile
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

private val PHONE = deviceId(2)
private val TABLET = deviceId(3)

private val PHONE_FILE = DeviceFile("Pixel 9", "red", OpenedItem(ROOT_ITEMS[0].id, ROOT_ID, OPENED_AT))
private val TABLET_FILE = DeviceFile("居間のタブレット", "orange", opened = null)

/** 名前の順に並べた、ほかの端末。 */
private val OTHERS = listOf(OtherDevice(PHONE, PHONE_FILE), OtherDevice(TABLET, TABLET_FILE))

/** この端末の ID と色を決めてある、端末ごとの設定。 */
private val DECIDED = DeviceSettings(ownDevice = OwnDevice(id = deviceId(1), color = DeviceColor.GREEN))

/** ルートフォルダの項目 [index] を [OPENED_AT] に開いたときの、端末ファイルの `opened`。 */
private fun openedRootItem(index: Int): OpenedItem = OpenedItem(ROOT_ITEMS[index].id, ROOT_ID, OPENED_AT)

/** [DECIDED] の端末が、まだ何も開いていないときの端末ファイル。 */
private val DECIDED_FILE = DeviceFile(DEFAULT_DEVICE_NAME, "green", opened = null)

private val FakeObjectStore.isDeviceKey: (String) -> Boolean get() = { it.startsWith(devicesKeyPrefix(prefix)) }

/** 端末ファイルの PUT の中身。受けた順。 */
private fun FakeObjectStore.devicePuts(): List<DeviceFile> =
    puts(isDeviceKey).map { assertIs<DeviceFileDecodeResult.Readable>(decodeDeviceFile(it.body)).file }

/** [ControllerFixture.store] が受けた、端末ファイルへのリクエスト。受けた順。 */
private fun ControllerFixture.deviceRequests(): List<Request> = store.requests.filter { store.isDeviceKey(it.key) }

/** 端末ごとの設定を [settings] にしておく。 */
private fun ControllerFixture.placeDeviceSettings(settings: DeviceSettings) {
    assertTrue(DeviceSettingsFile(appFiles.deviceSettingsFile) {}.write(settings))
}

/** 端末ごとの設定のファイルにある、この端末の ID・名前・色。 */
private fun ControllerFixture.recordedOwnDevice(): OwnDevice = DeviceSettingsFile(appFiles.deviceSettingsFile) {}.read().ownDevice

/** 設定の画面を開き、接続先を [settings] にして保存する。 */
private fun ControllerFixture.saveTarget(settings: ConnectionSettings) {
    controller.openSettings()
    controller.editSettings(SettingsForm.of(settings))
    controller.saveSettings()
}

/** 端末ファイルでの、最後に開いた項目の見せ合い（`docs/storage-format.md` の「端末ファイルの読み書き」）。 */
// runCurrent が ExperimentalCoroutinesApi であるため。
@OptIn(ExperimentalCoroutinesApi::class)
class CloudMarksControllerDevicesTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val clock = TestClock(FixedClock.now())

    /** マニフェストと保存済みの設定を置き、[arrange] のあとに起動したフィクスチャ。 */
    private fun TestScope.started(
        deletesDeviceFiles: Boolean = true,
        arrange: (ControllerFixture) -> Unit = {},
    ): ControllerFixture {
        val fixture = ControllerFixture(this, temporaryFolder, deletesDeviceFiles = deletesDeviceFiles, clock = clock)
        fixture.store.seed()
        fixture.storeSettings()
        arrange(fixture)
        fixture.controller.start()
        runCurrent()
        return fixture
    }

    /** この端末の ID と色を決めてあり、ほかの端末の端末ファイルを置いて起動したフィクスチャ。 */
    private fun TestScope.startedWithOthers(
        deletesDeviceFiles: Boolean = true,
        arrange: (ControllerFixture) -> Unit = {},
    ): ControllerFixture =
        started(deletesDeviceFiles) { fixture ->
            fixture.placeDeviceSettings(DECIDED)
            OTHERS.forEach { fixture.store.placeDeviceFile(it.id, it.file) }
            arrange(fixture)
        }

    // 初めて起動すると、ほかの端末の端末ファイルを読んで、使われていない色のうち並びの先のものに決め、端末の ID を振って端末のファイルに
    // 書き、名前の既定と合わせて端末ファイルを書く。操作を書いた結果にも、書いている最中にもしない
    @Test
    fun firstStartDecidesColorAndWritesOwnFile() = runTest {
        val fixture = started { fixture -> OTHERS.forEach { fixture.store.placeDeviceFile(it.id, it.file) } }

        val own = fixture.recordedOwnDevice()
        assertTrue(isUuidShape(assertNotNull(own.id)))
        assertEquals(OwnDevice(own.id, name = null, color = DeviceColor.YELLOW), own)
        assertEquals(own, fixture.state.devices.ownDevice)
        assertEquals(DeviceFile(DEFAULT_DEVICE_NAME, "yellow", opened = null), fixture.store.storedDeviceFile(own.id))
        assertEquals(OTHERS, fixture.state.devices.others)
        assertEquals(WriteState(), fixture.state.write)
    }

    // 書く中身が最後に書けたものと同じなら、読み直しても、起動し直しても書かない。ID も色も替えない
    @Test
    fun unchangedContentIsNotWrittenAgain() = runTest {
        val fixture = started()
        val own = fixture.recordedOwnDevice()
        assertEquals(1, fixture.store.devicePuts().size)

        fixture.controller.reload()
        runCurrent()
        assertEquals(1, fixture.store.devicePuts().size)
        fixture.controller.close()

        val restarted = ControllerFixture(this, temporaryFolder, directory = fixture.directory)
        restarted.store.seed()
        restarted.controller.start()
        runCurrent()

        assertEquals(own, restarted.state.devices.ownDevice)
        assertEquals(emptyList(), restarted.store.devicePuts())
    }

    // 項目を 1 つだけ開くと、その項目とフォルダと開いた日時を書く。同じ項目を開き直したときも、開いた日時が替わるので書く
    @Test
    fun openingItemWritesOpened() = runTest {
        val fixture = started { it.placeDeviceSettings(DECIDED) }

        fixture.controller.openItem(rootItemRef(1))
        runCurrent()
        clock.current += 5.minutes
        fixture.controller.openItem(rootItemRef(1))
        runCurrent()

        val expected = listOf(
            DECIDED_FILE,
            DECIDED_FILE.copy(opened = openedRootItem(1)),
            DECIDED_FILE.copy(opened = openedRootItem(1).copy(at = OPENED_AT + 5.minutes)),
        )
        assertEquals(expected, fixture.store.devicePuts())
    }

    // 最後に開いた項目が別のフォルダに見つかると、フォルダだけを替えて書く。項目が消えても、書き換えない
    @Test
    fun movedItemWritesNewFolderAndDeletedItemKeepsOpened() = runTest {
        val fixture = started { it.placeDeviceSettings(DECIDED) }
        fixture.controller.openItem(rootItemRef(1))
        runCurrent()
        fixture.store.replaceItemsAsOtherWriter(ROOT_ID, fileId(30), listOf(ROOT_ITEMS[0]))
        fixture.store.replaceItemsAsOtherWriter(FOLDER_A, fileId(31), A_ITEMS + ROOT_ITEMS[1])
        fixture.controller.reload()
        runCurrent()
        assertEquals(DECIDED_FILE.copy(opened = openedRootItem(1)), fixture.store.devicePuts().last())

        fixture.controller.openFolder(FOLDER_A)
        runCurrent()
        val moved = DECIDED_FILE.copy(opened = openedRootItem(1).copy(folder = FOLDER_A))
        assertEquals(moved, fixture.store.devicePuts().last())

        val putsBefore = fixture.store.devicePuts().size
        fixture.controller.deleteItems(setOf(ROOT_ITEMS[1].id))
        runCurrent()
        fixture.controller.reload()
        runCurrent()
        assertEquals(WriteState(undoableDelete = fixture.state.write.undoableDelete), fixture.state.write)
        assertEquals(putsBefore, fixture.store.devicePuts().size)
        assertEquals(moved, fixture.store.storedDeviceFile(deviceId(1)))
    }

    // 開いた日時も端末の欄も無い古い記録を読んで起動しても、開いた日時を省いて端末ファイルを書く
    @Test
    fun oldLocalRecordsAreWrittenWithoutOpenedAt() = runTest {
        val fixture = started { fixture ->
            Files.writeString(fixture.appFiles.deviceSettingsFile, """{"scale":100,"loadAtOnce":3,"loadAhead":20}""")
            Files.createDirectories(fixture.appFiles.stateDirectory)
            Files.writeString(fixture.appFiles.lastOpenedItemFile, """{"itemId":"${A_ITEMS[0].id}","folderId":"$FOLDER_A"}""")
        }

        val opened = OpenedItem(A_ITEMS[0].id, FOLDER_A, at = null)
        assertEquals(listOf(DeviceFile(DEFAULT_DEVICE_NAME, "red", opened)), fixture.store.devicePuts())
    }

    // 色をまだ決めていなければ、ほかの端末の端末ファイルを読めるまで書かず、読めたら色を決めて書く。読めないあいだに利用者が色を選べば書く
    @Test
    fun undecidedColorWaitsForOthers() = runTest {
        val unreadable: (ControllerFixture) -> Unit = { it.store.onNextList(ListFault.ServerError, key = it.store.isDeviceKey) }
        val waiting = started(arrange = unreadable)
        waiting.controller.openItem(rootItemRef(0))
        runCurrent()
        assertNull(waiting.state.devices.ownDevice.color)
        assertEquals(emptyList(), waiting.store.devicePuts())
        assertNull(waiting.state.devices.readFailure)

        waiting.controller.reload()
        runCurrent()
        assertEquals(listOf(DeviceFile(DEFAULT_DEVICE_NAME, "red", openedRootItem(0))), waiting.store.devicePuts())

        val choosing = started(arrange = unreadable)
        choosing.controller.setDeviceColor(DeviceColor.PINK)
        runCurrent()
        assertEquals(listOf(DeviceFile(DEFAULT_DEVICE_NAME, "pink", opened = null)), choosing.store.devicePuts())
        assertEquals(DeviceColor.PINK, choosing.recordedOwnDevice().color)
    }

    // S3 につながらないために書けなければ、利用者に伝えず、次に読めたときに、最新の中身だけを書く
    @Test
    fun unreachableWriteIsRetriedWithLatestContent() = runTest {
        val fixture = started { it.placeDeviceSettings(DECIDED) }
        fixture.store.unreachable = true
        fixture.controller.openItem(rootItemRef(0))
        runCurrent()
        fixture.controller.openItem(rootItemRef(1))
        runCurrent()
        assertNull(fixture.state.devices.writeFailure)
        assertEquals(DECIDED_FILE, fixture.store.storedDeviceFile(deviceId(1)))
        val putsBefore = fixture.store.devicePuts().size

        fixture.store.unreachable = false
        fixture.controller.reload()
        runCurrent()

        assertEquals(listOf(DECIDED_FILE.copy(opened = openedRootItem(1))), fixture.store.devicePuts().drop(putsBefore))
    }

    // つながらないため以外で書けなければ、起動ごとに 1 回だけ利用者に伝える。閉じたあとにまた書けなくても伝えない。
    // ツリーの読み書きは止めない
    @Test
    fun forbiddenWriteIsNotifiedOnce() = runTest {
        val fixture = started { fixture ->
            fixture.placeDeviceSettings(DECIDED)
            repeat(2) { fixture.store.onNextPut(PutFault.Forbidden, key = fixture.store.isDeviceKey) }
        }
        assertEquals(SyncFailure.Forbidden, fixture.state.devices.writeFailure)
        assertNull(fixture.state.browse.failure)
        assertNull(fixture.state.write.outcome)

        fixture.controller.dismissDeviceWriteFailure()
        fixture.controller.openItem(rootItemRef(0))
        runCurrent()

        assertEquals(2, fixture.store.devicePuts().size)
        assertNull(fixture.state.devices.writeFailure)
        assertTrue(fixture.state.canWrite)
    }

    // つながらないため以外で読めなければ、起動ごとに 1 回だけ利用者に伝え、前に読めたものを見せ続ける
    @Test
    fun forbiddenReadIsNotifiedOnceAndKeepsOthers() = runTest {
        val fixture = startedWithOthers()
        val reloadForbidden = {
            fixture.store.onNextList(ListFault.Forbidden, key = fixture.store.isDeviceKey)
            fixture.controller.reload()
            runCurrent()
        }

        reloadForbidden()
        assertEquals(SyncFailure.Forbidden, fixture.state.devices.readFailure)
        assertEquals(OTHERS, fixture.state.devices.others)
        assertNull(fixture.state.browse.failure)

        fixture.controller.dismissDeviceReadFailure()
        reloadForbidden()
        assertNull(fixture.state.devices.readFailure)
        assertEquals(OTHERS, fixture.state.devices.others)
    }

    // 書いているあいだに続けて変わったら、書き終えてから、最新の中身だけを 1 回書く。そのあいだも、操作と読み直しを受け付ける
    @Test
    fun writesAreSerializedAndCollapsed() = runTest {
        val fixture = started { it.placeDeviceSettings(DECIDED) }
        val gate = CompletableDeferred<Unit>()
        fixture.store.onNextPut(PutFault.RunBefore { gate.await() }, key = fixture.store.isDeviceKey)
        val putsBefore = fixture.store.devicePuts().size

        fixture.controller.openItem(rootItemRef(0))
        runCurrent()
        fixture.controller.openItem(rootItemRef(1))
        runCurrent()
        fixture.controller.setDeviceColor(DeviceColor.BLUE)
        runCurrent()
        assertEquals(1, fixture.store.devicePuts().size - putsBefore)
        assertTrue(fixture.state.canWrite)
        assertTrue(fixture.state.canReload)
        gate.complete(Unit)
        runCurrent()

        assertEquals(
            listOf(DECIDED_FILE.copy(opened = openedRootItem(0)), DeviceFile(DEFAULT_DEVICE_NAME, "blue", openedRootItem(1))),
            fixture.store.devicePuts().drop(putsBefore),
        )
    }

    // 読むだけのマニフェストでは、ほかの端末の端末ファイルを読むが、この端末の端末ファイルは書かない
    @Test
    fun readOnlyManifestReadsButDoesNotWrite() = runTest {
        val fixture = startedWithOthers { it.store.seed(initialManifest(version = 2)) }
        assertTrue(fixture.state.browse.readOnly)

        fixture.controller.openItem(rootItemRef(0))
        runCurrent()

        assertEquals(OTHERS, fixture.state.devices.others)
        assertEquals(emptyList(), fixture.store.devicePuts())
    }

    // 起動してからマニフェストを一度も読めていなければ、名前や色を変えても、端末ファイルを読まず、書きもしない。読めたら、最新の中身を書く
    @Test
    fun nothingIsWrittenUntilManifestIsRead() = runTest {
        val fixture = started { fixture ->
            fixture.placeDeviceSettings(DECIDED)
            fixture.store.onNextGet(GetFault.Forbidden, key = fixture.isManifest)
        }
        fixture.controller.setDeviceColor(DeviceColor.PURPLE)
        runCurrent()
        assertEquals(emptyList(), fixture.deviceRequests())

        fixture.controller.reload()
        runCurrent()
        assertEquals(listOf(DECIDED_FILE.copy(color = "purple")), fixture.store.devicePuts())
    }

    // マニフェストを一度読めていれば、読み直しに失敗したあとでも、項目を開くと書く。失敗した読み直しでは、端末ファイルを読まない
    @Test
    fun openingItemAfterFailedRereadStillWrites() = runTest {
        listOf(GetFault.Forbidden, GetFault.ServerError).forEach { fault ->
            val fixture = started { it.placeDeviceSettings(DECIDED) }
            val requestsBefore = fixture.deviceRequests().size
            fixture.store.onNextGet(fault, key = fixture.isManifest)
            fixture.controller.reload()
            runCurrent()
            assertNotNull(fixture.state.browse.failure)
            assertEquals(requestsBefore, fixture.deviceRequests().size)

            fixture.controller.openItem(rootItemRef(0))
            runCurrent()

            assertEquals(DECIDED_FILE.copy(opened = openedRootItem(0)), fixture.store.storedDeviceFile(deviceId(1)), "$fault")
        }
    }

    // 書く中身もほかの端末の端末ファイルも変わっていなければ、読み直し 1 回で端末ファイルへ出るリクエストは、一覧 1 回と、ほかの端末の
    // 端末ファイルごとの条件付きの GET 1 回だけ
    @Test
    fun unchangedReloadSendsOnlyListAndConditionalGets() = runTest {
        val fixture = startedWithOthers()
        val requestsBefore = fixture.deviceRequests().size

        fixture.controller.reload()
        runCurrent()

        val prefix = fixture.store.prefix
        val conditionalGets = OTHERS.map { deviceFileKey(prefix, it.id) }
            .map { key -> Request.Get(key, ifNoneMatch = assertNotNull(fixture.store.objectAt(key)).eTag) }
        assertEquals(
            listOf<Request>(Request.ListPage(devicesKeyPrefix(prefix), continuationToken = null)) + conditionalGets,
            fixture.deviceRequests().drop(requestsBefore),
        )
        assertEquals(OTHERS, fixture.state.devices.others)
    }

    // 書けなかったことと読めなかったことは、利用者が閉じなくても、次に書けたとき・読めたときに消える
    @Test
    fun reportedFailuresClearOnNextSuccess() = runTest {
        val fixture = started { fixture ->
            fixture.placeDeviceSettings(DECIDED)
            fixture.store.onNextPut(PutFault.Forbidden, key = fixture.store.isDeviceKey)
            fixture.store.onNextList(ListFault.Forbidden, key = fixture.store.isDeviceKey)
        }
        assertEquals(SyncFailure.Forbidden, fixture.state.devices.writeFailure)
        assertEquals(SyncFailure.Forbidden, fixture.state.devices.readFailure)

        fixture.controller.openItem(rootItemRef(0))
        runCurrent()
        assertNull(fixture.state.devices.writeFailure)
        assertEquals(SyncFailure.Forbidden, fixture.state.devices.readFailure)

        fixture.controller.reload()
        runCurrent()
        assertNull(fixture.state.devices.readFailure)
    }

    // 起動ごとに 1 回だけ伝えることは、接続先を替えても戻らない。前の接続先で伝えていれば、新しい接続先で書けなくても読めなくても伝えない
    @Test
    fun changingTargetDoesNotResetNotifiedOnce() = runTest {
        val refuseOnce = { store: FakeObjectStore ->
            store.onNextPut(PutFault.Forbidden, key = store.isDeviceKey)
            store.onNextList(ListFault.Forbidden, key = store.isDeviceKey)
        }
        val fixture = started { fixture ->
            fixture.placeDeviceSettings(DECIDED)
            refuseOnce(fixture.store)
        }
        assertEquals(SyncFailure.Forbidden, fixture.state.devices.writeFailure)
        assertEquals(SyncFailure.Forbidden, fixture.state.devices.readFailure)
        val otherStore = fixture.addStore("other-bucket").apply { seed() }
        refuseOnce(otherStore)

        fixture.saveTarget(SETTINGS.copy(bucket = "other-bucket"))
        runCurrent()

        assertEquals(Screen.MAIN, fixture.state.screen)
        assertEquals(1, otherStore.devicePuts().size)
        assertNull(otherStore.storedDeviceFile(deviceId(1)))
        assertNull(fixture.state.devices.writeFailure)
        assertNull(fixture.state.devices.readFailure)
    }

    // 接続先を替えると、前の接続先の読み込みを取り消してほかの端末の表示を空にし、新しい接続先で読み書きする。最後に書けた中身は
    // 接続先ごとに持つので、新しい接続先には、前の接続先に書けた中身と同じでも書く
    @Test
    fun changingTargetRestartsOnNewTarget() = runTest {
        val fixture = startedWithOthers()
        val otherStore = fixture.addStore("other-bucket").apply {
            seed()
            placeDeviceFile(TABLET, TABLET_FILE)
        }
        val otherGate = CompletableDeferred<Unit>()
        otherStore.onNextList(ListFault.RunBefore { otherGate.await() }, key = otherStore.isDeviceKey)
        val oldGate = CompletableDeferred<Unit>()
        fixture.store.onNextList(ListFault.RunBefore { oldGate.await() }, key = fixture.store.isDeviceKey)
        fixture.controller.reload()
        runCurrent()
        assertEquals(OTHERS, fixture.state.devices.others)

        fixture.saveTarget(SETTINGS.copy(bucket = "other-bucket"))
        runCurrent()
        oldGate.complete(Unit)
        runCurrent()
        assertEquals(emptyList(), fixture.state.devices.others)

        otherGate.complete(Unit)
        runCurrent()
        assertEquals(listOf(OtherDevice(TABLET, TABLET_FILE)), fixture.state.devices.others)
        assertEquals(DECIDED_FILE, otherStore.storedDeviceFile(deviceId(1)))
        assertEquals(1, fixture.store.devicePuts().size)
    }

    // 名前は前後の空白を除いてすぐに反映し、端末のファイルに書く。S3 には、続けて替えることが落ち着いてから、最後の名前だけを書く。
    // 落ち着くまでは、ほかのきっかけ（読み直し）でも書かない。空の名前は受け付けない
    @Test
    fun nameIsWrittenAfterItSettles() = runTest {
        val fixture = started { it.placeDeviceSettings(DECIDED) }
        val putsBefore = fixture.store.devicePuts().size

        listOf("書", "書斎", " 書斎の PC ").forEach { name ->
            fixture.controller.setDeviceName(name)
            advanceTimeBy(DEVICE_NAME_SETTLE_DELAY - 100.milliseconds)
            runCurrent()
        }
        fixture.controller.setDeviceName("  ")
        fixture.controller.reload()
        runCurrent()
        assertEquals("書斎の PC", fixture.state.devices.ownName)
        assertEquals("書斎の PC", fixture.recordedOwnDevice().name)
        assertEquals(putsBefore, fixture.store.devicePuts().size)

        advanceTimeBy(101.milliseconds)
        runCurrent()
        assertEquals(listOf(DECIDED_FILE.copy(name = "書斎の PC")), fixture.store.devicePuts().drop(putsBefore))
    }

    // 端末の ID を端末のファイルに書けなければ、ID を振らず、端末ファイルも書かない。書けるようになったら、次の機会に書く
    @Test
    fun deviceIdMustBeStoredBeforeWriting() = runTest {
        val fixture = started { Files.createDirectories(it.appFiles.deviceSettingsFile.resolve("child")) }
        assertNull(fixture.state.devices.ownDevice.id)
        assertEquals(emptyList(), fixture.store.devicePuts())

        Files.delete(fixture.appFiles.deviceSettingsFile.resolve("child"))
        Files.delete(fixture.appFiles.deviceSettingsFile)
        fixture.controller.reload()
        runCurrent()

        assertEquals(1, fixture.store.devicePuts().size)
        assertEquals(fixture.recordedOwnDevice(), fixture.state.devices.ownDevice)
    }

    // ほかの端末を消すと、端末ファイルを消し、一覧からすぐに除く。消しているあいだに一覧を読み直していても、消した端末は戻らない
    @Test
    fun deletedDeviceDisappearsAtOnce() = runTest {
        val fixture = startedWithOthers()
        val gate = CompletableDeferred<Unit>()
        fixture.store.onNextGet(GetFault.RunBefore { gate.await() }) { it.endsWith("/$PHONE.json") }
        fixture.controller.reload()
        runCurrent()

        fixture.controller.deleteDevice(PHONE)
        runCurrent()
        assertEquals(setOf(PHONE), fixture.state.devices.deleting)
        gate.complete(Unit)
        runCurrent()

        assertNull(fixture.store.storedDeviceFile(PHONE))
        assertEquals(listOf(OtherDevice(TABLET, TABLET_FILE)), fixture.state.devices.others)
        assertEquals(emptySet(), fixture.state.devices.deleting)
    }

    // 消せなければ、端末を一覧に残して、つながらないための失敗も含めて毎回伝える。次に消せたら、伝えたことを消す
    @Test
    fun failedDeletionIsReported() = runTest {
        val fixture = startedWithOthers()
        val faults = listOf(DeleteFault.Forbidden to SyncFailure.Forbidden, DeleteFault.ServerError to SyncFailure.Unreachable("HTTP 500"))
        faults.forEach { (fault, expected) ->
            fixture.store.onNextDelete(fault)
            fixture.controller.deleteDevice(PHONE)
            runCurrent()

            assertEquals(expected, fixture.state.devices.deleteFailure)
            assertEquals(OTHERS, fixture.state.devices.others)
        }

        fixture.controller.deleteDevice(PHONE)
        runCurrent()
        assertNull(fixture.state.devices.deleteFailure)
        assertEquals(listOf(TABLET), fixture.state.devices.others.map { it.id })
    }

    // 消せないプラットフォームでは、頼まれても消さない。一覧に無い端末（この端末自身を含む）も消さない
    @Test
    fun deletionIsRefusedWhenNotAllowed() = runTest {
        val notAllowed = startedWithOthers(deletesDeviceFiles = false)
        notAllowed.controller.deleteDevice(PHONE)
        runCurrent()
        assertFalse(notAllowed.state.devices.canDelete)
        assertEquals(PHONE_FILE, notAllowed.store.storedDeviceFile(PHONE))

        val allowed = startedWithOthers()
        allowed.controller.deleteDevice(deviceId(1))
        runCurrent()
        assertEquals(DECIDED_FILE, allowed.store.storedDeviceFile(deviceId(1)))
    }

    // この端末の端末ファイルをほかの端末が消しても、読み直しただけでは書かず、項目を開いたら、同じ端末の ID でまた書く
    @Test
    fun deletedOwnFileIsWrittenAgainOnOpen() = runTest {
        val fixture = started { it.placeDeviceSettings(DECIDED) }
        fixture.controller.openItem(rootItemRef(0))
        runCurrent()
        fixture.store.remove(devicesKeyPrefix(fixture.store.prefix) + "${deviceId(1)}.json")

        fixture.controller.reload()
        runCurrent()
        assertNull(fixture.store.storedDeviceFile(deviceId(1)))

        clock.current += 1.minutes
        fixture.controller.openItem(rootItemRef(0))
        runCurrent()
        assertEquals(
            DECIDED_FILE.copy(opened = openedRootItem(0).copy(at = OPENED_AT + 1.minutes)),
            fixture.store.storedDeviceFile(deviceId(1)),
        )
    }

    // マニフェストを新しく作ったときも、読めたときと同じく端末ファイルを書く
    @Test
    fun creatingManifestWritesOwnFile() = runTest {
        val fixture = ControllerFixture(this, temporaryFolder, clock = clock)
        fixture.placeDeviceSettings(DECIDED)
        fixture.controller.start()
        runCurrent()
        fixture.controller.editSettings(SettingsForm.of(SETTINGS).copy(secret = SETTINGS.credentials.secretAccessKey))
        fixture.controller.saveSettings()
        runCurrent()
        assertEquals(SettingsStatus.ManifestNotFound, fixture.state.settings.status)
        assertEquals(emptyList(), fixture.store.devicePuts())

        fixture.controller.createManifest()
        runCurrent()

        assertEquals(Screen.MAIN, fixture.state.screen)
        assertEquals(listOf(DECIDED_FILE), fixture.store.devicePuts())
    }
}

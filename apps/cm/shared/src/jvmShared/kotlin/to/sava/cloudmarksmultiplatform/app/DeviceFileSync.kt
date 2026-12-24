package to.sava.cloudmarksmultiplatform.app

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import to.sava.cloudmarksmultiplatform.settings.ConnectionSettings
import to.sava.cloudmarksmultiplatform.settings.OwnDevice
import to.sava.cloudmarksmultiplatform.storage.DeviceColor
import to.sava.cloudmarksmultiplatform.storage.DeviceFile
import to.sava.cloudmarksmultiplatform.storage.OpenedItem
import to.sava.cloudmarksmultiplatform.storage.newId
import to.sava.cloudmarksmultiplatform.sync.DeviceFileWriteResult
import to.sava.cloudmarksmultiplatform.sync.DeviceFilesReadResult
import to.sava.cloudmarksmultiplatform.sync.OtherDevice
import to.sava.cloudmarksmultiplatform.sync.StorageSync
import to.sava.cloudmarksmultiplatform.sync.SyncFailure
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/** 端末の名前を変えてから、続けて変わらなければ入力が落ち着いたとみなす長さ。そのあいだは端末ファイルを書かない。 */
internal val DEVICE_NAME_SETTLE_DELAY = 1.seconds

/**
 * 端末ファイルの読み書き（`docs/storage-format.md`）を、フォルダと項目の読み書きとは別に、裏で進める。
 *
 * 状態は [state] の [AppState.devices] に入れる。書く中身は、書くときの [state] から作る（[deviceFileToWrite]）。続けて頼まれた書き込みは、
 * 1 つずつ順に行い、書いているあいだに頼まれたものは最新の中身の 1 回にまとめる。書く中身が、その接続先へ最後に書けた中身
 * （[WrittenDeviceFileRecord]）と同じなら書かない。
 *
 * 失敗はログに書く。S3 につながらないための失敗（[SyncFailure.Unreachable]）は利用者に伝えず、次に頼まれたときにやり直す。ほかの失敗は、
 * 読むことと書くことのそれぞれについて、このオブジェクトを作ってから 1 回だけ利用者に伝える（[DevicesState.readFailure]・
 * [DevicesState.writeFailure]）。端末ファイルを消せなかったことは、利用者が頼んだことなので、毎回伝える（[DevicesState.deleteFailure]）。
 *
 * メインのスレッドで使う。
 *
 * @param scope 端末の名前の入力が落ち着くのを待つことに使う
 * @param stateDirectory 記録を置くディレクトリ（[to.sava.cloudmarksmultiplatform.AppFiles.stateDirectory]）
 * @param storeDeviceSettings いまの端末ごとの設定を、端末ごとの設定のファイルに書く。書けたら true を返す
 * @param ioDispatcher 最後に書けた端末ファイルの記録の読み書きに使う
 */
internal class DeviceFileSync(
    private val state: MutableStateFlow<AppState>,
    private val scope: CoroutineScope,
    private val stateDirectory: Path,
    private val storeDeviceSettings: suspend () -> Boolean,
    private val log: (String) -> Unit,
    private val ioDispatcher: CoroutineDispatcher,
) {
    /**
     * 1 つの接続での、端末ファイルの読み書き。
     *
     * @property scope 接続を替えるときと閉じるときに取り消される、接続のスコープ
     * @property record その接続先へ最後に書けた端末ファイルの記録
     */
    private class Session(val sync: StorageSync, val scope: CoroutineScope, val record: WrittenDeviceFileRecord) {
        /** 読むことを頼まれているか。頼まれた数は数えない。 */
        val readRequests = Channel<Unit>(Channel.CONFLATED)

        /** 書くことを頼まれているか。頼まれた数は数えない。 */
        val writeRequests = Channel<Unit>(Channel.CONFLATED)

        /** ほかの端末の端末ファイルを読むことと消すことを、1 つずつ行う。消した端末が、消す前の一覧で読んだものに戻らないようにする。 */
        val othersAccessing = Mutex()
    }

    /** いまの接続での読み書き。接続を作っていなければ null。 */
    private var session: Session? = null

    /** 端末の名前の入力が落ち着くのを待つ処理。まだ名前を変えていなければ null。 */
    private var nameSettling: Job? = null

    /** 書けなかったことを利用者に伝えたか。 */
    private var writeFailureNotified = false

    /** 読めなかったことを利用者に伝えたか。 */
    private var readFailureNotified = false

    /**
     * 接続先 [settings] への接続 [sync] での読み書きを、[connectionScope] で始める。頼まれるまでは何もしない。
     * 前の接続での読み書きは、前の接続のスコープを取り消して止める。
     */
    fun connect(sync: StorageSync, settings: ConnectionSettings, connectionScope: CoroutineScope) {
        val recordPath = writtenDeviceFileRecord(stateDirectory, settings.bucket, settings.prefix)
        val started = Session(sync, connectionScope, WrittenDeviceFileRecord(recordPath, log))
        session = started
        connectionScope.launch { for (request in started.readRequests) read(started) }
        connectionScope.launch {
            var written = withContext(ioDispatcher) { started.record.read() }
            for (request in started.writeRequests) written = writeIfChanged(started, written)
        }
    }

    /** マニフェストを読めたときに呼ぶ。ほかの端末の端末ファイルを読み、この端末の端末ファイルを、書く中身が変わっていれば書く。 */
    fun onManifestRead() {
        session?.readRequests?.trySend(Unit)
        requestWrite()
    }

    /** この端末の端末ファイルを、書く中身が変わっていれば書く。最後に開いた項目か、端末の色が変わったときに呼ぶ。 */
    fun requestWrite() {
        session?.writeRequests?.trySend(Unit)
    }

    /** 端末の名前が変わったときに呼ぶ。[DEVICE_NAME_SETTLE_DELAY] のあいだ続けて変わらなければ、[requestWrite] と同じに書く。 */
    fun requestWriteAfterNameSettles() {
        nameSettling?.cancel()
        nameSettling = scope.launch { delay(DEVICE_NAME_SETTLE_DELAY) }
        requestWrite()
    }

    /**
     * ほかの端末 [deviceId] の端末ファイルを消す。消せたら、すぐに [DevicesState.others] から除く。消せないプラットフォーム、
     * [DevicesState.others] に無い端末、消している最中の端末では、何もしない。
     */
    fun delete(deviceId: String) {
        val current = session ?: return
        val devices = state.value.devices
        if (!devices.canDelete || deviceId in devices.deleting || devices.others.none { it.id == deviceId }) return
        updateDevices { it.copy(deleting = it.deleting + deviceId, deleteFailure = null) }
        current.scope.launch {
            current.othersAccessing.withLock {
                val failure = (current.sync.deleteDeviceFile(deviceId) as? DeviceFileWriteResult.Failed)?.failure
                failure?.let { log("端末 $deviceId の端末ファイルを消せなかった: $it") }
                updateDevices { latest ->
                    latest.copy(
                        others = if (failure == null) latest.others.filter { it.id != deviceId } else latest.others,
                        deleting = latest.deleting - deviceId,
                        deleteFailure = failure,
                    )
                }
            }
        }
    }

    /** 端末の名前の入力が落ち着くのを待つ処理を取り消す。接続のスコープは、呼ぶ側が取り消す。 */
    fun close() {
        nameSettling?.cancel()
    }

    /** ほかの端末の端末ファイルを読み、状態に入れる。端末の色をまだ決めていなければ、既定の色に決める。読めなければ、前に読めたものを残す。 */
    private suspend fun read(current: Session) {
        val result = current.othersAccessing.withLock {
            current.sync.readDeviceFiles(state.value.devices.ownDevice.id).also { if (it is DeviceFilesReadResult.Read) showOthers(it) }
        }
        when (result) {
            is DeviceFilesReadResult.Read -> decideDefaultColor()
            is DeviceFilesReadResult.Failed -> {
                log("ほかの端末の端末ファイルを読めなかった: ${result.failure}")
                if (readFailureNotified || result.failure is SyncFailure.Unreachable) return
                readFailureNotified = true
                updateDevices { it.copy(readFailure = result.failure) }
            }
        }
    }

    /** 読めた端末ファイル [read] を、名前の順にして状態に入れる。読んでいるあいだにこの端末の ID を振って書いたものは除く。 */
    private fun showOthers(read: DeviceFilesReadResult.Read) {
        read.newlyUnusable.forEach { (deviceId, reason) -> log("端末 $deviceId の端末ファイルを使わない: $reason") }
        updateDevices { devices ->
            devices.copy(
                others = read.devices
                    .filter { it.id != devices.ownDevice.id }
                    .sortedWith(compareBy<OtherDevice> { it.file.name }.thenBy { it.id }),
                readFailure = null,
            )
        }
    }

    /** 端末の色をまだ決めていなければ、ほかの端末が使っている色から既定の色（[DeviceColor.defaultFor]）を決め、端末ファイルを書く。 */
    private suspend fun decideDefaultColor() {
        val devices = state.value.devices
        if (devices.ownDevice.color != null) return
        val color = DeviceColor.defaultFor(devices.others.mapNotNull { DeviceColor.ofId(it.file.color) })
        updateOwnDevice { it.copy(color = color) }
        storeDeviceSettings()
        requestWrite()
    }

    /**
     * この端末の端末ファイルを、書く中身が最後に書けたもの [written] と違えば書く。最後に書けたものを返す。
     * 端末の名前の入力が落ち着くのを待ってから、そのときの状態で中身を作る。
     */
    private suspend fun writeIfChanged(current: Session, written: WrittenDeviceFile?): WrittenDeviceFile? {
        awaitSettledName()
        if (deviceFileToWrite() == null) return written
        val deviceId = ownDeviceId() ?: return written
        val next = deviceFileToWrite()?.let { WrittenDeviceFile(deviceId, it) } ?: return written
        if (next == written) return written
        return when (val result = current.sync.writeDeviceFile(deviceId, next.file)) {
            DeviceFileWriteResult.Success -> {
                updateDevices { it.copy(writeFailure = null) }
                withContext(ioDispatcher) { current.record.write(next) }
                next
            }
            is DeviceFileWriteResult.Failed -> {
                log("端末ファイルを書けなかった: ${result.failure}")
                if (!writeFailureNotified && result.failure !is SyncFailure.Unreachable) {
                    writeFailureNotified = true
                    updateDevices { it.copy(writeFailure = result.failure) }
                }
                written
            }
        }
    }

    /** 端末の名前の入力が落ち着くのを待つ。待っているあいだに続けて変わったら、そこから待ち直す。 */
    private suspend fun awaitSettledName() {
        while (nameSettling?.isActive == true) nameSettling?.join()
    }

    /**
     * いまの状態で書く、この端末の端末ファイル。端末の色をまだ決めていないか、いまの接続でマニフェストをまだ一度も読めていないか、
     * 読むだけのマニフェストなら（[AppState.canWriteDeviceFile]）null。
     */
    private fun deviceFileToWrite(): DeviceFile? {
        val current = state.value
        val color = current.devices.ownDevice.color ?: return null
        if (!current.canWriteDeviceFile) return null
        return DeviceFile(
            name = current.devices.ownName,
            color = color.id,
            opened = current.lastOpenedItem?.let { OpenedItem(it.itemId, it.folderId, it.openedAt) },
        )
    }

    /**
     * この端末の ID。まだ振っていなければ、振って端末ごとの設定のファイルに書く。書けなければ、振らなかったものとして null を返す
     * （次の起動で別の ID を振ると、この ID の端末ファイルが S3 に残るため）。
     */
    private suspend fun ownDeviceId(): String? {
        state.value.devices.ownDevice.id?.let { return it }
        val deviceId = newId()
        updateOwnDevice { it.copy(id = deviceId) }
        var stored = false
        try {
            stored = storeDeviceSettings()
        } finally {
            if (!stored) updateOwnDevice { it.copy(id = null) }
        }
        return deviceId.takeIf { stored }
    }

    private fun updateDevices(transform: (DevicesState) -> DevicesState) {
        state.update { it.copy(devices = transform(it.devices)) }
    }

    private fun updateOwnDevice(transform: (OwnDevice) -> OwnDevice) {
        updateDevices { it.copy(ownDevice = transform(it.ownDevice)) }
    }
}

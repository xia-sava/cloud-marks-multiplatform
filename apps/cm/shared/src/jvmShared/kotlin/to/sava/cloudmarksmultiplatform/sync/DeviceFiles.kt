package to.sava.cloudmarksmultiplatform.sync

import to.sava.cloudmarksmultiplatform.remote.DeleteObjectResult
import to.sava.cloudmarksmultiplatform.remote.GetObjectResult
import to.sava.cloudmarksmultiplatform.remote.ListObjectsResult
import to.sava.cloudmarksmultiplatform.remote.ObjectStore
import to.sava.cloudmarksmultiplatform.remote.PutCondition
import to.sava.cloudmarksmultiplatform.remote.PutObjectResult
import to.sava.cloudmarksmultiplatform.storage.DeviceFile
import to.sava.cloudmarksmultiplatform.storage.DeviceFileDecodeResult
import to.sava.cloudmarksmultiplatform.storage.decodeDeviceFile
import to.sava.cloudmarksmultiplatform.storage.deviceFileKey
import to.sava.cloudmarksmultiplatform.storage.deviceIdOfKey
import to.sava.cloudmarksmultiplatform.storage.devicesKeyPrefix
import to.sava.cloudmarksmultiplatform.storage.encodeDeviceFile

/** 端末ファイルの `Content-Type`。 */
internal const val DEVICE_FILE_CONTENT_TYPE = "application/json"

/**
 * 端末ファイルを読み、書き、消す。手順は `docs/storage-format.md` の「端末ファイルの読み書き」のとおり。
 *
 * 読んだ端末ファイルは、ETag と一緒にメモリの中だけに持ち、次に読むときの `If-None-Match` に使う。ローカルキャッシュには置かない。
 * [read] は一度に 1 つだけ呼ぶ。[write] と [delete] は、[read] と並べて呼んでもよい。
 */
internal class DeviceFiles(private val store: ObjectStore) {
    /** 前に読んだ端末ファイル。端末の ID ごと。 */
    private var known: Map<String, DeviceFileRead.Received> = emptyMap()

    /**
     * `<プレフィックス>/devices/` の一覧を最後まで読み、`devices/<UUID>.json` の形に厳密に合うキーのうち、端末 [ownDeviceId] のもの以外を
     * GET する。前に読んだものから変わっていなければ（`304`）、前に読んだものを使う。
     *
     * 壊れている端末ファイル、`version` が知っているバージョンより新しい端末ファイル、一覧のあとに消されていた（`404`）端末ファイルは、
     * その端末だけを無いものとする。一覧か、どれかの GET がほかの失敗をしたら、読めなかったとする。
     *
     * @param ownDeviceId この端末の ID。まだ振っていなければ null
     */
    suspend fun read(ownDeviceId: String?): DeviceFilesReadResult {
        val objects = when (val listed = store.list(devicesKeyPrefix(store.prefix))) {
            is ListObjectsResult.Listed -> listed.objects
            ListObjectsResult.Forbidden, is ListObjectsResult.Unknown, is ListObjectsResult.Failed ->
                return DeviceFilesReadResult.Failed(listFailureOf(listed))
        }
        val deviceIds = objects.mapNotNull { deviceIdOfKey(store.prefix, it.key) }.filter { it != ownDeviceId }
        val before = known
        val reads = mapConcurrently(deviceIds) { deviceId -> deviceId to readOne(deviceId, before[deviceId]) }
        reads.firstNotNullOfOrNull { (_, read) -> (read as? DeviceFileRead.Failed)?.failure }
            ?.let { return DeviceFilesReadResult.Failed(it) }
        val received = reads.mapNotNull { (deviceId, read) -> (read as? DeviceFileRead.Received)?.let { deviceId to it } }.toMap()
        known = received
        return DeviceFilesReadResult.Read(
            devices = received.mapNotNull { (deviceId, read) ->
                (read.decoded as? DeviceFileDecodeResult.Readable)?.let { OtherDevice(deviceId, it.file) }
            },
            newlyUnusable = received
                .filter { (deviceId, read) -> read != before[deviceId] }
                .mapNotNull { (deviceId, read) -> describeUnusable(read.decoded)?.let { deviceId to it } }
                .toMap(),
        )
    }

    /** 端末 [deviceId] の端末ファイルを [file] にする。書き手はその端末だけなので、条件を付けずに PUT し、再送はしない。 */
    suspend fun write(deviceId: String, file: DeviceFile): DeviceFileWriteResult {
        val key = deviceFileKey(store.prefix, deviceId)
        return when (val result = store.put(key, encodeDeviceFile(file), DEVICE_FILE_CONTENT_TYPE, PutCondition.Unconditional)) {
            is PutObjectResult.Success -> DeviceFileWriteResult.Success
            is PutObjectResult.Unknown -> DeviceFileWriteResult.Failed(SyncFailure.Unreachable(result.detail))
            PutObjectResult.Forbidden -> DeviceFileWriteResult.Failed(SyncFailure.Forbidden)
            PutObjectResult.Conflict, PutObjectResult.PreconditionFailed -> DeviceFileWriteResult.Failed(SyncFailure.Busy)
            PutObjectResult.NotFound -> DeviceFileWriteResult.Failed(SyncFailure.Other(PUT_NOT_FOUND_DETAIL))
            is PutObjectResult.Failed -> DeviceFileWriteResult.Failed(SyncFailure.Other(result.detail))
        }
    }

    /** 端末 [deviceId] の端末ファイルを消す。既に無くても、消せたとする。 */
    suspend fun delete(deviceId: String): DeviceFileWriteResult =
        when (val result = store.delete(deviceFileKey(store.prefix, deviceId))) {
            DeleteObjectResult.Success -> DeviceFileWriteResult.Success
            DeleteObjectResult.Forbidden -> DeviceFileWriteResult.Failed(SyncFailure.Forbidden)
            is DeleteObjectResult.Unknown -> DeviceFileWriteResult.Failed(SyncFailure.Unreachable(result.detail))
            is DeleteObjectResult.Failed -> DeviceFileWriteResult.Failed(SyncFailure.Other(result.detail))
        }

    /** 端末 [deviceId] の端末ファイルを GET する。前に読んだもの [before] があれば、その ETag を `If-None-Match` に付ける。 */
    private suspend fun readOne(deviceId: String, before: DeviceFileRead.Received?): DeviceFileRead =
        when (val response = store.get(deviceFileKey(store.prefix, deviceId), before?.eTag)) {
            is GetObjectResult.Found -> DeviceFileRead.Received(response.eTag, decodeDeviceFile(response.body))
            GetObjectResult.NotFound -> DeviceFileRead.Missing
            GetObjectResult.NotModified -> before ?: DeviceFileRead.Failed(getFailureOf(response))
            GetObjectResult.Forbidden, is GetObjectResult.Unknown, is GetObjectResult.Failed ->
                DeviceFileRead.Failed(getFailureOf(response))
        }

    /** 端末ファイルを読んだ結果 [decoded] が使えないなら、その理由。使えれば null。 */
    private fun describeUnusable(decoded: DeviceFileDecodeResult): String? =
        when (decoded) {
            is DeviceFileDecodeResult.Readable -> null
            is DeviceFileDecodeResult.NewerVersion -> "形式のバージョンが新しい: ${decoded.version}"
            is DeviceFileDecodeResult.Corrupt -> "壊れている: ${decoded.problem}"
        }
}

/** 端末ファイル 1 つを GET した結果。 */
private sealed interface DeviceFileRead {
    /** 中身を受け取った。[decoded] は、読んで検証した結果。使えないものも含む。 */
    class Received(val eTag: String, val decoded: DeviceFileDecodeResult) : DeviceFileRead

    /** 無い（`404`）。 */
    data object Missing : DeviceFileRead

    class Failed(val failure: SyncFailure) : DeviceFileRead
}

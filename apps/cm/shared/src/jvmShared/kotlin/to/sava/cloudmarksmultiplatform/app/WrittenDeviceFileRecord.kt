package to.sava.cloudmarksmultiplatform.app

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import to.sava.cloudmarksmultiplatform.files.describeIoFailure
import to.sava.cloudmarksmultiplatform.files.readUtf8File
import to.sava.cloudmarksmultiplatform.files.replaceFileAtomically
import to.sava.cloudmarksmultiplatform.storage.DeviceFile
import to.sava.cloudmarksmultiplatform.storage.DeviceFileDecodeResult
import to.sava.cloudmarksmultiplatform.storage.decodeDeviceFile
import to.sava.cloudmarksmultiplatform.storage.deviceFileJson
import to.sava.cloudmarksmultiplatform.sync.connectionName
import java.io.IOException
import java.nio.file.NoSuchFileException
import java.nio.file.Path

private val writtenDeviceFileJson = Json { ignoreUnknownKeys = true }

/** 最後に書けた端末ファイルの記録のファイルの、名前の末尾。名前の頭は、接続先から決まる名前（[connectionName]）。 */
private const val WRITTEN_DEVICE_FILE_SUFFIX = ".written-device-file.json"

/**
 * 接続先のバケット [bucket] とプレフィックス [prefix] の、最後に書けた端末ファイルの記録のファイル。
 *
 * @param stateDirectory 記録を置くディレクトリ（[to.sava.cloudmarksmultiplatform.AppFiles.stateDirectory]）
 */
internal fun writtenDeviceFileRecord(stateDirectory: Path, bucket: String, prefix: String): Path =
    stateDirectory.resolve(connectionName(bucket, prefix) + WRITTEN_DEVICE_FILE_SUFFIX)

/** 最後に書けた端末ファイル。[deviceId] は書いたときのこの端末の ID、[file] は書いた中身。 */
internal data class WrittenDeviceFile(val deviceId: String, val file: DeviceFile)

/** ファイルに書く形。[file] は、端末ファイルと同じ形のオブジェクト。 */
@Serializable
private class StoredWrittenDeviceFile(val deviceId: String, val file: JsonObject)

/**
 * 最後に書けた端末ファイルの記録のファイル（JSON。`{"deviceId":"…","file":{…}}`）を読み書きする。接続先ごとに 1 つのファイル
 * （[writtenDeviceFileRecord]）にする。書く中身が、これと違うときだけ端末ファイルを書く（[DeviceFileSync]）。
 *
 * 端末ごとの記録で、S3 には載せない。形式のバージョンの欄は持たず、読むときは知らない欄を無視する。
 * 読み書きの失敗は [log] にだけ書き、利用者には見せない。
 *
 * 読み書きはブロックする。呼び出し側が I/O 用のスレッドで呼ぶ。
 *
 * @param path 記録のファイル。親のディレクトリは、書くときに無ければ作る
 * @param log 読み書きの失敗と、記録の形でないことを書く。ファイルが無いことは書かない
 */
internal class WrittenDeviceFileRecord(private val path: Path, private val log: (String) -> Unit) {
    /**
     * 最後に書けた端末ファイルを読む。ファイルが無いか、読めないか、記録の形でなければ（JSON として読めない・欄が無いか型が合わない・
     * `file` が端末ファイルとして読めない）null。
     */
    fun read(): WrittenDeviceFile? {
        val text = try {
            readUtf8File(path)
        } catch (e: NoSuchFileException) {
            return null
        } catch (e: IOException) {
            log("最後に書けた端末ファイルの記録を読めなかった: ${describeIoFailure(e)}")
            return null
        }
        val stored = try {
            writtenDeviceFileJson.decodeFromString(StoredWrittenDeviceFile.serializer(), text)
        } catch (e: SerializationException) {
            log("最後に書けた端末ファイルの記録が、JSON として読めないか、形の合わない値がある")
            return null
        }
        return when (val decoded = decodeDeviceFile(stored.file.toString().encodeToByteArray())) {
            is DeviceFileDecodeResult.Readable -> WrittenDeviceFile(stored.deviceId, decoded.file)
            is DeviceFileDecodeResult.NewerVersion, is DeviceFileDecodeResult.Corrupt -> {
                log("最後に書けた端末ファイルの記録の中身を、端末ファイルとして読めない")
                null
            }
        }
    }

    /**
     * 最後に書けた端末ファイル [written] を書く。同じディレクトリの一時ファイルに書いてから、ファイルを置き換える。
     * 書けなければログに書く。
     */
    fun write(written: WrittenDeviceFile) {
        val stored = StoredWrittenDeviceFile(written.deviceId, deviceFileJson(written.file))
        val text = writtenDeviceFileJson.encodeToString(StoredWrittenDeviceFile.serializer(), stored)
        try {
            replaceFileAtomically(path, text.encodeToByteArray())
        } catch (e: IOException) {
            log("最後に書けた端末ファイルの記録を書けなかった: ${describeIoFailure(e)}")
        }
    }
}

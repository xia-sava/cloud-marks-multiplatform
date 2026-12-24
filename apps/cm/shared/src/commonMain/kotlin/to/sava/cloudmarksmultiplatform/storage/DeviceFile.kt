package to.sava.cloudmarksmultiplatform.storage

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Instant

/** このクライアントが知っている、端末ファイルの形式のバージョン。マニフェストの形式のバージョン（[SUPPORTED_FORMAT_VERSION]）とは別に数える。 */
const val SUPPORTED_DEVICE_FILE_VERSION = 1

internal const val DEVICE_FORMAT = "cloud-marks-device"

/**
 * 端末の色。並びは、色の既定を選ぶときの順。
 *
 * @property id 端末ファイルの `color` の値
 */
enum class DeviceColor(val id: String) {
    RED("red"),
    ORANGE("orange"),
    YELLOW("yellow"),
    GREEN("green"),
    TEAL("teal"),
    BLUE("blue"),
    PURPLE("purple"),
    PINK("pink"),
    ;

    companion object {
        /** 端末ファイルの `color` の値が [id] の色。知らない値なら null。 */
        fun ofId(id: String): DeviceColor? = entries.firstOrNull { it.id == id }

        /**
         * ほかの端末が色 [used] を使っているときの、端末の色の既定。使っている端末が最も少ない色のうち、並びの先のもの。
         * 使われていない色があれば、そのうち並びの先のものになる。
         */
        fun defaultFor(used: List<DeviceColor>): DeviceColor = entries.minBy { color -> used.count { it == color } }
    }
}

/**
 * 端末が最後に開いた項目。
 *
 * @property item 項目の ID
 * @property folder 項目が入っているフォルダの ID。分からなければ null
 * @property at 開いた日時。開いた日時の記録が無ければ null
 */
data class OpenedItem(val item: String, val folder: String?, val at: Instant? = null)

/**
 * 端末ファイル。`format` と `version` は定数なので持たない。
 *
 * @property name 端末の名前。空でない
 * @property color 端末の色の値（[DeviceColor.id]）。読み手は知らない値も受け入れる
 * @property opened 最後に開いた項目。まだ何も開いていなければ null
 */
data class DeviceFile(val name: String, val color: String, val opened: OpenedItem?)

/** 端末ファイルを読んだ結果。 */
sealed interface DeviceFileDecodeResult {
    /** 読めた。 */
    data class Readable(val file: DeviceFile) : DeviceFileDecodeResult

    /** `version` が知っているバージョンより新しい。ほかの欄は確かめていない。 */
    data class NewerVersion(val version: Int) : DeviceFileDecodeResult

    /** 壊れている。 */
    data class Corrupt(val problem: StorageProblem) : DeviceFileDecodeResult
}

/**
 * 端末ファイルを、LF で終わる 1 行の JSON のオブジェクトの、UTF-8 のバイト列にする。
 *
 * 日時（`opened.at`）はミリ秒未満を切り捨てて書く。書いた値と読み直した値を等しくするには、呼び出し側が [truncatedToMilliseconds] を
 * 通した値を渡す。
 */
fun encodeDeviceFile(file: DeviceFile): ByteArray = "${deviceFileJson(file)}\n".encodeToByteArray()

/**
 * バイト列 [bytes] を端末ファイルとして読み、検証する。`format`、`version`、残りの欄の順に確かめる。
 * `version` が [knownVersion] より新しければ、残りは確かめず [DeviceFileDecodeResult.NewerVersion] を返す。
 *
 * @param knownVersion このクライアントが知っている、端末ファイルの形式のバージョン
 */
fun decodeDeviceFile(bytes: ByteArray, knownVersion: Int = SUPPORTED_DEVICE_FILE_VERSION): DeviceFileDecodeResult =
    try {
        val fields = JsonFields(line = null, parseDeviceFileObject(bytes))
        val version = readDeviceFileVersion(fields)
        if (version > knownVersion) {
            DeviceFileDecodeResult.NewerVersion(version)
        } else {
            DeviceFileDecodeResult.Readable(readDeviceFile(fields))
        }
    } catch (e: StorageProblemException) {
        DeviceFileDecodeResult.Corrupt(e.problem)
    }

/** 端末ファイル [file] の JSON のオブジェクト。日時は、ミリ秒未満を切り捨てる。 */
internal fun deviceFileJson(file: DeviceFile): JsonObject = buildJsonObject {
    put("format", DEVICE_FORMAT)
    put("version", SUPPORTED_DEVICE_FILE_VERSION)
    put("name", file.name)
    put("color", file.color)
    put("opened", file.opened?.let(::openedItemJson) ?: JsonNull)
}

private fun openedItemJson(opened: OpenedItem): JsonObject = buildJsonObject {
    put("item", opened.item)
    put("folder", opened.folder)
    opened.at?.let { put("at", formatTimestamp(it)) }
}

private fun parseDeviceFileObject(bytes: ByteArray): JsonObject {
    val text = try {
        bytes.decodeToString(throwOnInvalidSequence = true)
    } catch (e: CharacterCodingException) {
        throwStorageProblem(line = null, "UTF-8 として読めない")
    }
    if (text.startsWith(BYTE_ORDER_MARK)) throwStorageProblem(line = null, "BOM がある")
    val element = try {
        Json.parseToJsonElement(text)
    } catch (e: IllegalArgumentException) {
        throwStorageProblem(line = null, "JSON として読めない")
    }
    return element as? JsonObject ?: throwStorageProblem(line = null, "JSON のオブジェクトでない")
}

/** `format` と `version` を確かめ、`version` を返す。 */
private fun readDeviceFileVersion(fields: JsonFields): Int {
    fields.requireFormat(DEVICE_FORMAT)
    return fields.integer("version").also { if (it < 1) fields.fail("`version` が 1 未満: $it") }
}

private fun readDeviceFile(fields: JsonFields): DeviceFile {
    val file = DeviceFile(
        name = fields.string("name"),
        color = fields.string("color"),
        opened = fields.nullableObject("opened")?.let(::readOpenedItem),
    )
    if (file.name.isEmpty()) fields.fail("`name` が空")
    return file
}

private fun readOpenedItem(fields: JsonFields): OpenedItem =
    OpenedItem(
        item = fields.uuid("item"),
        folder = fields.nullableUuid("folder"),
        at = fields.optionalInstant("at"),
    )

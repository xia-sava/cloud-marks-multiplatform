package to.sava.cloudmarksmultiplatform.app

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import to.sava.cloudmarksmultiplatform.files.describeIoFailure
import to.sava.cloudmarksmultiplatform.files.readUtf8File
import to.sava.cloudmarksmultiplatform.files.replaceFileAtomically
import to.sava.cloudmarksmultiplatform.storage.formatTimestamp
import to.sava.cloudmarksmultiplatform.storage.isUuidShape
import to.sava.cloudmarksmultiplatform.storage.truncatedToMilliseconds
import java.io.IOException
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.time.Instant

private val lastOpenedItemJson = Json { ignoreUnknownKeys = true }

/**
 * ファイルに書く形。[itemId] は最後に開いた項目の ID、[folderId] はその項目が入っているフォルダの ID（欄が無ければ null）、
 * [openedAt] は開いた日時（RFC 3339 の UTC。欄が無ければ null）。
 */
@Serializable
private class StoredLastOpenedItem(val itemId: String, val folderId: String? = null, val openedAt: String? = null)

/**
 * 最後に開いた項目の記録のファイル（JSON。`{"itemId":"…","folderId":"…","openedAt":"…"}`）を読み書きする。
 *
 * 端末ごとの記録で、このファイルは接続先によらず端末に 1 つだけ持つ。ほかの端末には、同じ内容を端末ファイルに入れて見せる
 * （[DeviceFileSync]）。形式のバージョンの欄は持たず、読むときは知らない欄を無視する。
 * `folderId` の欄が無いか `null` の記録も読み、そのときは、項目が入っているフォルダを分からないものとする。`openedAt` の欄が無いか
 * `null` の記録も読み、そのときは、開いた日時を分からないものとする。
 * 読み書きの失敗は [log] にだけ書き、利用者には見せない。
 *
 * 読み書きはブロックする。呼び出し側が I/O 用のスレッドで呼ぶ。
 *
 * @param path 記録のファイル（[to.sava.cloudmarksmultiplatform.AppFiles.lastOpenedItemFile]）。親のディレクトリは、書くときに無ければ作る
 * @param log 読み書きの失敗と、記録の形でないことを書く。ファイルが無いことは書かない
 */
internal class LastOpenedItemFile(private val path: Path, private val log: (String) -> Unit) {
    /**
     * 最後に開いた項目を読む。開いた日時のミリ秒未満は切り捨てる。ファイルが無いか、読めないか、記録の形でなければ（JSON として読めない・`itemId` が無いか
     * 文字列でない・`folderId` か `openedAt` が文字列でない・ID が UUID の形でない・`openedAt` が日時として読めない）null。
     */
    fun read(): LastOpenedItem? {
        val text = try {
            readUtf8File(path)
        } catch (e: NoSuchFileException) {
            return null
        } catch (e: IOException) {
            log("最後に開いた項目の記録を読めなかった: ${describeIoFailure(e)}")
            return null
        }
        val stored = try {
            lastOpenedItemJson.decodeFromString(StoredLastOpenedItem.serializer(), text)
        } catch (e: SerializationException) {
            log("最後に開いた項目の記録が、JSON として読めないか、形の合わない値がある")
            return null
        }
        if (!isUuidShape(stored.itemId) || stored.folderId?.let(::isUuidShape) == false) {
            log("最後に開いた項目の記録の ID が、UUID の形でない")
            return null
        }
        val openedAt = try {
            stored.openedAt?.let { Instant.parse(it).truncatedToMilliseconds() }
        } catch (e: IllegalArgumentException) {
            log("最後に開いた項目の記録の開いた日時が、日時として読めない")
            return null
        }
        return LastOpenedItem(stored.itemId, stored.folderId, openedAt)
    }

    /**
     * 最後に開いた項目 [item] を書く。項目が入っているフォルダが分からなければ `folderId` の欄を、開いた日時が分からなければ `openedAt` の
     * 欄を書かない。日時は、ミリ秒未満を切り捨てて書く。
     * 同じディレクトリの一時ファイルに書いてから、ファイルを置き換える。書けなければログに書く。
     */
    fun write(item: LastOpenedItem) {
        val stored = StoredLastOpenedItem(item.itemId, item.folderId, item.openedAt?.let(::formatTimestamp))
        val text = lastOpenedItemJson.encodeToString(StoredLastOpenedItem.serializer(), stored)
        try {
            replaceFileAtomically(path, text.encodeToByteArray())
        } catch (e: IOException) {
            log("最後に開いた項目の記録を書けなかった: ${describeIoFailure(e)}")
        }
    }
}

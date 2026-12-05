package to.sava.cloudmarksmultiplatform.app

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import to.sava.cloudmarksmultiplatform.browse.BrowseView
import to.sava.cloudmarksmultiplatform.files.describeIoFailure
import to.sava.cloudmarksmultiplatform.files.readUtf8File
import to.sava.cloudmarksmultiplatform.files.replaceFileAtomically
import to.sava.cloudmarksmultiplatform.storage.isUuidShape
import to.sava.cloudmarksmultiplatform.sync.connectionName
import java.io.IOException
import java.nio.file.NoSuchFileException
import java.nio.file.Path

private val browseViewJson = Json { ignoreUnknownKeys = true }

/**
 * 開いているフォルダとツリーで開いているノードの記録のファイルの、名前の末尾。名前の頭は、接続先から決まる名前（[connectionName]）。
 */
private const val BROWSE_VIEW_FILE_SUFFIX = ".browse-view.json"

/**
 * 接続先のバケット [bucket] とプレフィックス [prefix] の、開いているフォルダとツリーで開いているノードの記録のファイル。
 *
 * @param stateDirectory 記録を置くディレクトリ（[to.sava.cloudmarksmultiplatform.AppFiles.stateDirectory]）
 */
internal fun browseViewFile(stateDirectory: Path, bucket: String, prefix: String): Path =
    stateDirectory.resolve(connectionName(bucket, prefix) + BROWSE_VIEW_FILE_SUFFIX)

/** ファイルに書く形。[currentFolderId] は開いているフォルダの ID、[expandedFolders] はツリーで開いているノードの ID の並び。 */
@Serializable
private class StoredBrowseView(val currentFolderId: String, val expandedFolders: List<String>)

/**
 * メインの画面の、開いているフォルダとツリーで開いているノードの記録のファイル
 * （JSON。`{"currentFolderId":"…","expandedFolders":["…"]}`）を読み書きする。接続先ごとに 1 つのファイル（[browseViewFile]）にする。
 *
 * 端末ごとの記録で、S3 には載せない。形式のバージョンの欄は持たず、読むときは知らない欄を無視する。
 * 読み書きの失敗は [log] にだけ書き、利用者には見せない。
 *
 * 読み書きはブロックする。呼び出し側が I/O 用のスレッドで呼ぶ。
 *
 * @param path 記録のファイル。親のディレクトリは、書くときに無ければ作る
 * @param log 読み書きの失敗と、記録の形でないことを書く。ファイルが無いことは書かない
 */
internal class BrowseViewFile(private val path: Path, private val log: (String) -> Unit) {
    /**
     * 開いているフォルダとツリーで開いているノードを読む。ツリーで開いているノードに同じ ID が 2 度以上書かれていれば、1 つにする。
     * ファイルが無いか、読めないか、記録の形でなければ（JSON として読めない・欄が無いか型が合わない・ID が 1 つでも UUID の形でない）null。
     */
    fun read(): BrowseView? {
        val text = try {
            readUtf8File(path)
        } catch (e: NoSuchFileException) {
            return null
        } catch (e: IOException) {
            log("開いているフォルダとツリーで開いているノードの記録を読めなかった: ${describeIoFailure(e)}")
            return null
        }
        val stored = try {
            browseViewJson.decodeFromString(StoredBrowseView.serializer(), text)
        } catch (e: SerializationException) {
            log("開いているフォルダとツリーで開いているノードの記録が、JSON として読めないか、形の合わない値がある")
            return null
        }
        if (!isUuidShape(stored.currentFolderId) || stored.expandedFolders.any { !isUuidShape(it) }) {
            log("開いているフォルダとツリーで開いているノードの記録の ID が、UUID の形でない")
            return null
        }
        return BrowseView(stored.currentFolderId, stored.expandedFolders.toSet())
    }

    /**
     * 開いているフォルダとツリーで開いているノード [view] を書く。ツリーで開いているノードは、[BrowseView.expandedFolders] の並びで書く。
     * 同じディレクトリの一時ファイルに書いてから、ファイルを置き換える。書けなければログに書く。
     */
    fun write(view: BrowseView) {
        val stored = StoredBrowseView(view.currentFolderId, view.expandedFolders.toList())
        val text = browseViewJson.encodeToString(StoredBrowseView.serializer(), stored)
        try {
            replaceFileAtomically(path, text.encodeToByteArray())
        } catch (e: IOException) {
            log("開いているフォルダとツリーで開いているノードの記録を書けなかった: ${describeIoFailure(e)}")
        }
    }
}

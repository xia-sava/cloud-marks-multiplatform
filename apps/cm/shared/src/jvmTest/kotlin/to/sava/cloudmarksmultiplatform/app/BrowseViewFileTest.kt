package to.sava.cloudmarksmultiplatform.app

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import to.sava.cloudmarksmultiplatform.browse.BrowseView
import to.sava.cloudmarksmultiplatform.sync.connectionName
import to.sava.cloudmarksmultiplatform.sync.folderId
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 開いているフォルダとツリーで開いているノード。並びを確かめるため、ツリーで開いているノードは ID の順と違う順に並べる。 */
private val VIEW = BrowseView(folderId(3), linkedSetOf(folderId(2), folderId(0), folderId(1)))

class BrowseViewFileTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    /** まだ無いディレクトリの下の、開いているフォルダとツリーで開いているノードの記録のファイル。 */
    private val directory: Path by lazy { temporaryFolder.root.toPath().resolve("state") }
    private val path: Path by lazy { directory.resolve("browse-view.json") }
    private val logs = mutableListOf<String>()

    private fun file(): BrowseViewFile = BrowseViewFile(path) { logs += it }

    /** [text] を、記録のファイルとしてそのまま置く。 */
    private fun placeRaw(text: String) {
        Files.createDirectories(directory)
        Files.writeString(path, text)
    }

    // 書いた記録を読み直すと、同じ開いているフォルダと、同じ並びのツリーで開いているノードが返る。
    // 親のディレクトリが無ければ作り、一時ファイルを残さない
    @Test
    fun writtenViewReadsBack() {
        file().write(VIEW)

        val read = file().read()
        assertEquals(VIEW, read)
        assertEquals(VIEW.expandedFolders.toList(), read?.expandedFolders?.toList())
        assertEquals(listOf("browse-view.json"), directory.listDirectoryEntries().map { it.name })
        assertEquals(emptyList(), logs)
    }

    // ファイルには、開いているフォルダを currentFolderId の欄に、ツリーで開いているノードを expandedFolders の欄に書く。
    // ツリーで開いているノードが無ければ、空の並びを書き、読み直すと空になる
    @Test
    fun viewIsWrittenAsJson() {
        file().write(BrowseView(folderId(1), linkedSetOf(folderId(0))))
        assertEquals("""{"currentFolderId":"${folderId(1)}","expandedFolders":["${folderId(0)}"]}""", Files.readString(path))

        file().write(BrowseView(folderId(1), emptySet()))
        assertEquals("""{"currentFolderId":"${folderId(1)}","expandedFolders":[]}""", Files.readString(path))
        assertEquals(BrowseView(folderId(1), emptySet()), file().read())
    }

    // ファイルが無ければ、記録は無いもの（null）とする。ログには書かない
    @Test
    fun missingFileIsNull() {
        assertNull(file().read())
        assertEquals(emptyList(), logs)
    }

    // 同じノードが 2 度書かれていれば、1 つにする。知らない欄は無視して読む
    @Test
    fun duplicatesAndUnknownKeysAreTolerated() {
        placeRaw("""{"currentFolderId":"${folderId(1)}","expandedFolders":["${folderId(0)}","${folderId(0)}"],"other":true}""")

        assertEquals(BrowseView(folderId(1), setOf(folderId(0))), file().read())
        assertEquals(emptyList(), logs)
    }

    // 記録の形でなければ（JSON でない・オブジェクトでない・欄が無いか型が合わない・ID が 1 つでも小文字の UUID の形でない）、
    // 記録は無いもの（null）とし、ログに書く
    @Test
    fun brokenRecordIsNullAndLogged() {
        val current = """"currentFolderId":"${folderId(1)}""""
        val expanded = """"expandedFolders":["${folderId(0)}"]"""
        val cases = listOf(
            "not json",
            "[]",
            "{}",
            "{$current}",
            "{$expanded}",
            """{"currentFolderId":null,$expanded}""",
            """{"currentFolderId":1,$expanded}""",
            """{$current,"expandedFolders":"${folderId(0)}"}""",
            """{$current,"expandedFolders":[1]}""",
            """{"currentFolderId":"not-a-uuid",$expanded}""",
            """{$current,"expandedFolders":["${folderId(0)}","not-a-uuid"]}""",
            """{"currentFolderId":"ABCDEF00-0000-4000-8000-000000000001",$expanded}""",
        )
        cases.forEach { text ->
            logs.clear()
            placeRaw(text)

            assertNull(file().read(), text)
            assertEquals(1, logs.size, text)
        }
    }

    // 読めなければ（記録の場所がディレクトリ）、例外を投げずに無いもの（null）とし、ログに書く
    @Test
    fun readFailureIsNullAndLogged() {
        Files.createDirectories(path)

        assertNull(file().read())
        assertEquals(1, logs.size)
        assertTrue(logs.single().startsWith("開いているフォルダとツリーで開いているノードの記録を読めなかった"))
    }

    // 書けなければ（置き換え先が、中身のあるディレクトリ）、例外を投げずにログに書く
    @Test
    fun writeFailureIsLogged() {
        Files.createDirectories(path.resolve("child"))

        file().write(VIEW)

        assertEquals(1, logs.size)
        assertTrue(logs.single().startsWith("開いているフォルダとツリーで開いているノードの記録を書けなかった"))
    }

    // 記録のファイルは接続先ごとに分かれ、名前は接続先から決まる名前に `.browse-view.json` を付けたもの。
    // 前後の / だけが違うプレフィックスは同じ接続先。同じ接続先の溜めた削除の記録のファイルとは別のファイル
    @Test
    fun fileIsPerConnection() {
        val stateDirectory = temporaryFolder.root.toPath()
        val file = browseViewFile(stateDirectory, "bucket", "prefix")

        assertEquals(stateDirectory, file.parent)
        assertEquals(connectionName("bucket", "prefix") + ".browse-view.json", file.name)
        assertEquals(file, browseViewFile(stateDirectory, "bucket", "/prefix/"))
        assertNotEquals(file, browseViewFile(stateDirectory, "other", "prefix"))
        assertNotEquals(file, browseViewFile(stateDirectory, "bucket", "other"))
        assertNotEquals(file, pendingDeletesFile(stateDirectory, "bucket", "prefix"))
    }
}

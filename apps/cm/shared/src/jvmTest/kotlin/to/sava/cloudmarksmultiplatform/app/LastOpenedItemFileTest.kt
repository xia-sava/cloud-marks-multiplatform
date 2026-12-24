package to.sava.cloudmarksmultiplatform.app

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import to.sava.cloudmarksmultiplatform.sync.folderId
import to.sava.cloudmarksmultiplatform.sync.itemId
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class LastOpenedItemFileTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    /** まだ無いディレクトリの下の、最後に開いた項目の記録のファイル。 */
    private val directory: Path by lazy { temporaryFolder.root.toPath().resolve("state") }
    private val path: Path by lazy { directory.resolve("last-opened-item.json") }
    private val logs = mutableListOf<String>()

    private fun file(): LastOpenedItemFile = LastOpenedItemFile(path) { logs += it }

    /** [text] を、記録のファイルとしてそのまま置く。 */
    private fun placeRaw(text: String) {
        Files.createDirectories(directory)
        Files.writeString(path, text)
    }

    // 書いた項目とフォルダを読み直すと、同じものが返る。書き直すと新しいものに替わる。親のディレクトリが無ければ作り、一時ファイルを残さない
    @Test
    fun writtenItemReadsBack() {
        file().write(LastOpenedItem(itemId(1), folderId(1)))
        assertEquals(LastOpenedItem(itemId(1), folderId(1)), file().read())

        file().write(LastOpenedItem(itemId(2), folderId(2)))
        assertEquals(LastOpenedItem(itemId(2), folderId(2)), file().read())

        assertEquals(listOf("last-opened-item.json"), directory.listDirectoryEntries().map { it.name })
        assertEquals(emptyList(), logs)
    }

    // ファイルには、項目の ID を itemId の欄に、フォルダの ID を folderId の欄に、開いた日時を openedAt の欄に書く。フォルダが
    // 分からなければ folderId の欄を、開いた日時が分からなければ openedAt の欄を書かない
    @Test
    fun itemIsWrittenAsJson() {
        val cases = listOf(
            LastOpenedItem(itemId(1), folderId(1), OPENED_AT) to
                """{"itemId":"${itemId(1)}","folderId":"${folderId(1)}","openedAt":"2026-11-16T12:34:56.789Z"}""",
            LastOpenedItem(itemId(1), folderId(1)) to """{"itemId":"${itemId(1)}","folderId":"${folderId(1)}"}""",
            LastOpenedItem(itemId(1), null) to """{"itemId":"${itemId(1)}"}""",
        )
        cases.forEach { (item, expected) ->
            file().write(item)

            assertEquals(expected, Files.readString(path), item.toString())
            assertEquals(item, file().read(), item.toString())
        }
    }

    // folderId と openedAt の欄が無い記録も読み、フォルダも開いた日時も分からない（null）ものとする。openedAt だけが無い記録も読む。
    // ログには書かない
    @Test
    fun recordsWithoutOptionalFieldsAreRead() {
        val cases = listOf(
            """{"itemId":"${itemId(1)}"}""" to LastOpenedItem(itemId(1), folderId = null, openedAt = null),
            """{"itemId":"${itemId(1)}","folderId":"${folderId(1)}"}""" to LastOpenedItem(itemId(1), folderId(1), openedAt = null),
        )
        cases.forEach { (text, expected) ->
            placeRaw(text)

            assertEquals(expected, file().read(), text)
        }
        assertEquals(emptyList(), logs)
    }

    // 開いた日時は、小数部の桁数によらず読み、ミリ秒未満を切り捨てる。ログには書かない
    @Test
    fun openedAtIsReadInMilliseconds() {
        val cases = mapOf(
            "2026-11-16T12:34:56.789999Z" to OPENED_AT,
            "2026-11-16T12:34:56Z" to Instant.parse("2026-11-16T12:34:56Z"),
        )
        cases.forEach { (text, expected) ->
            placeRaw("""{"itemId":"${itemId(1)}","folderId":"${folderId(1)}","openedAt":"$text"}""")

            assertEquals(LastOpenedItem(itemId(1), folderId(1), expected), file().read(), text)
        }
        assertEquals(emptyList(), logs)
    }

    // ファイルが無ければ、まだ何も開いていないもの（null）とする。ログには書かない
    @Test
    fun missingFileIsNull() {
        assertNull(file().read())
        assertEquals(emptyList(), logs)
    }

    // 記録の形でなければ（JSON でない・オブジェクトでない・itemId が無いか文字列でない・folderId か openedAt が文字列でない・
    // 小文字の UUID の形でない・日時として読めない）、まだ何も開いていないものとし、ログに書く。folderId か openedAt だけが
    // 形に合わなくても、記録全体を読まない
    @Test
    fun brokenRecordIsNullAndLogged() {
        val cases = listOf(
            "not json",
            "[]",
            "{}",
            """{"itemId":1}""",
            """{"itemId":null}""",
            """{"itemId":"not-a-uuid"}""",
            """{"itemId":"ABCDEF00-0000-4000-8000-000000000001"}""",
            """{"itemId":"not-a-uuid","folderId":"${folderId(1)}"}""",
            """{"itemId":"${itemId(1)}","folderId":1}""",
            """{"itemId":"${itemId(1)}","folderId":"not-a-uuid"}""",
            """{"itemId":"${itemId(1)}","folderId":"ABCDEF00-0000-4000-8000-000000000001"}""",
            """{"itemId":"${itemId(1)}","folderId":"${folderId(1)}","openedAt":1}""",
            """{"itemId":"${itemId(1)}","folderId":"${folderId(1)}","openedAt":"yesterday"}""",
        )
        cases.forEach { text ->
            logs.clear()
            placeRaw(text)

            assertNull(file().read(), text)
            assertEquals(1, logs.size, text)
        }
    }

    // 知らない欄は無視して読む
    @Test
    fun unknownKeysAreIgnored() {
        placeRaw("""{"itemId":"${itemId(1)}","folderId":"${folderId(1)}","other":true}""")

        assertEquals(LastOpenedItem(itemId(1), folderId(1)), file().read())
        assertEquals(emptyList(), logs)
    }

    // 読めなければ（記録の場所がディレクトリ）、例外を投げずに、まだ何も開いていないものとし、ログに書く
    @Test
    fun readFailureIsNullAndLogged() {
        Files.createDirectories(path)

        assertNull(file().read())
        assertEquals(1, logs.size)
        assertTrue(logs.single().startsWith("最後に開いた項目の記録を読めなかった"))
    }

    // 書けなければ（置き換え先が、中身のあるディレクトリ）、例外を投げずにログに書く
    @Test
    fun writeFailureIsLogged() {
        Files.createDirectories(path.resolve("child"))

        file().write(LastOpenedItem(itemId(1), folderId(1)))

        assertEquals(1, logs.size)
        assertTrue(logs.single().startsWith("最後に開いた項目の記録を書けなかった"))
    }
}

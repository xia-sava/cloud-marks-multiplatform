package to.sava.cloudmarksmultiplatform.app

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import to.sava.cloudmarksmultiplatform.storage.DeviceFile
import to.sava.cloudmarksmultiplatform.storage.OpenedItem
import to.sava.cloudmarksmultiplatform.sync.deviceId
import to.sava.cloudmarksmultiplatform.sync.folderId
import to.sava.cloudmarksmultiplatform.sync.itemId
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val WRITTEN = WrittenDeviceFile(deviceId(1), DeviceFile("Pixel 9", "blue", OpenedItem(itemId(1), folderId(1), OPENED_AT)))

class WrittenDeviceFileRecordTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    /** まだ無いディレクトリの下の、最後に書けた端末ファイルの記録のファイル。 */
    private val directory: Path by lazy { temporaryFolder.root.toPath().resolve("state") }
    private val path: Path by lazy { writtenDeviceFileRecord(directory, "bucket", "prefix") }
    private val logs = mutableListOf<String>()

    private fun record(): WrittenDeviceFileRecord = WrittenDeviceFileRecord(path) { logs += it }

    // 書いた端末ファイルを読み直すと、同じものが返る。書き直すと新しいものに替わる。親のディレクトリが無ければ作り、一時ファイルを残さない
    @Test
    fun writtenFileReadsBack() {
        listOf(WRITTEN, WRITTEN.copy(file = WRITTEN.file.copy(opened = null))).forEach { written ->
            record().write(written)

            assertEquals(written, record().read())
        }
        assertEquals(listOf(path.name), directory.listDirectoryEntries().map { it.name })
        assertEquals(emptyList(), logs)
    }

    // 記録のファイルは、接続先（バケットとプレフィックス）ごとに違う
    @Test
    fun recordIsSeparatePerConnection() {
        assertNotEquals(path, writtenDeviceFileRecord(directory, "bucket", "other"))
        assertNotEquals(path, writtenDeviceFileRecord(directory, "other", "prefix"))
    }

    // ファイルが無ければ null。ログには書かない
    @Test
    fun missingFileIsNull() {
        assertNull(record().read())
        assertEquals(emptyList(), logs)
    }

    // 記録の形でなければ（JSON でない・欄が無い・中身が端末ファイルとして読めない）null にし、ログに書く
    @Test
    fun brokenRecordIsNullAndLogged() {
        Files.createDirectories(directory)
        listOf("not json", "{}", """{"deviceId":"${deviceId(1)}"}""", """{"deviceId":"${deviceId(1)}","file":{}}""").forEach { text ->
            logs.clear()
            Files.writeString(path, text)

            assertNull(record().read(), text)
            assertEquals(1, logs.size, text)
        }
    }

    // 書けなければ（置き換え先が、中身のあるディレクトリ）、例外を投げずにログに書く
    @Test
    fun writeFailureIsLogged() {
        Files.createDirectories(path.resolve("child"))

        record().write(WRITTEN)

        assertTrue(logs.single().startsWith("最後に書けた端末ファイルの記録を書けなかった"))
    }
}

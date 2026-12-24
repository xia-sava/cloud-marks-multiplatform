package to.sava.cloudmarksmultiplatform.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val OPENED_AT = Instant.parse("2026-12-24T12:30:15.000Z")

/** 欄がすべて揃った `opened`。 */
private const val OPENED_JSON = """{"item":"$ITEM_1","folder":"$FOLDER_A","at":"2026-12-24T12:30:15.000Z"}"""

/** 端末ファイルの JSON。欄の値は JSON の字句で渡す。 */
private fun deviceJson(
    format: String = "\"cloud-marks-device\"",
    version: String = "1",
    name: String = "\"Pixel 9\"",
    color: String = "\"blue\"",
    opened: String = OPENED_JSON,
): String = """{"format":$format,"version":$version,"name":$name,"color":$color,"opened":$opened}"""

private fun decode(text: String): DeviceFileDecodeResult = decodeDeviceFile(text.encodeToByteArray())

class DeviceFileTest {
    // 書いた端末ファイルを読み直すと、同じものが返る。LF で終わる 1 行の JSON で、欄は文書の見本の順。開いた日時が無ければ at の欄を
    // 書かず、フォルダが分からなければ folder を null にする
    @Test
    fun writtenFileReadsBack() {
        val cases = listOf(
            OpenedItem(ITEM_1, FOLDER_A, OPENED_AT) to OPENED_JSON,
            OpenedItem(ITEM_1, FOLDER_A) to """{"item":"$ITEM_1","folder":"$FOLDER_A"}""",
            OpenedItem(ITEM_1, folder = null, OPENED_AT) to """{"item":"$ITEM_1","folder":null,"at":"2026-12-24T12:30:15.000Z"}""",
            null to "null",
        )
        cases.forEach { (opened, expectedOpened) ->
            val file = DeviceFile(name = "Pixel 9", color = "blue", opened = opened)

            val encoded = encodeDeviceFile(file)

            assertEquals(deviceJson(opened = expectedOpened) + "\n", encoded.decodeToString())
            assertEquals(DeviceFileDecodeResult.Readable(file), decodeDeviceFile(encoded))
        }
    }

    // 開いた日時は、UTC の Z 付きで小数部をちょうど 3 桁で書き、ミリ秒未満を切り捨てる
    @Test
    fun openedAtIsWrittenInMilliseconds() {
        val opened = OpenedItem(ITEM_1, FOLDER_A, Instant.parse("2026-12-24T12:30:15.678999Z"))

        val encoded = encodeDeviceFile(DeviceFile("Pixel 9", "blue", opened)).decodeToString()

        assertTrue(""""at":"2026-12-24T12:30:15.678Z"""" in encoded, encoded)
    }

    // 知らない色と、知らない欄（opened の中のものも）があっても読む。色の値はそのまま持つ
    @Test
    fun unknownColorAndFieldsAreAccepted() {
        val opened = OPENED_JSON.replace("}", ",\"x\":1}")
        val text = deviceJson(color = "\"magenta\"", opened = opened).replace("\"version\"", "\"y\":[],\"version\"")

        val file = assertIs<DeviceFileDecodeResult.Readable>(decode(text)).file

        assertEquals(DeviceFile("Pixel 9", "magenta", OpenedItem(ITEM_1, FOLDER_A, OPENED_AT)), file)
        assertNull(DeviceColor.ofId(file.color))
    }

    // version が知っているバージョンより新しければ、残りの欄が合わなくても、壊れているとはせず、新しいとする
    @Test
    fun newerVersionIsReportedBeforeOtherFields() {
        listOf(deviceJson(version = "2"), deviceJson(version = "2", name = "1", opened = "[]")).forEach { text ->
            assertEquals(DeviceFileDecodeResult.NewerVersion(2), decode(text), text)
        }
    }

    // 満たさない規則が 1 つだけの入力が、それぞれ「壊れている」になり、理由が原因の欄を挙げる
    @Test
    fun violatedRulesAreCorrupt() {
        val cases = listOf(
            CorruptCase("JSON でない", "{", null, "JSON"),
            CorruptCase("空", "", null, "JSON"),
            CorruptCase("オブジェクトでない", "[]", null, "オブジェクト"),
            CorruptCase("BOM", BOM + deviceJson(), null, "BOM"),
            CorruptCase("format 違い", deviceJson(format = "\"cloud-marks-items\""), null, "`format`"),
            CorruptCase("version が文字列", deviceJson(version = "\"1\""), null, "`version`"),
            CorruptCase("version が 0", deviceJson(version = "0"), null, "`version`"),
            CorruptCase("name が空", deviceJson(name = "\"\""), null, "`name`"),
            CorruptCase("name が文字列でない", deviceJson(name = "1"), null, "`name`"),
            CorruptCase("color が無い", deviceJson().replace("\"color\":\"blue\",", ""), null, "`color`"),
            CorruptCase("color が null", deviceJson(color = "null"), null, "`color`"),
            CorruptCase("opened が無い", deviceJson().replace(",\"opened\":$OPENED_JSON", ""), null, "`opened`"),
            CorruptCase("opened がオブジェクトでない", deviceJson(opened = "\"$ITEM_1\""), null, "`opened`"),
            CorruptCase("item が無い", deviceJson(opened = """{"folder":null}"""), null, "`item`"),
            CorruptCase("item が UUID でない", deviceJson(opened = OPENED_JSON.replace(ITEM_1, "nope")), null, "`item`"),
            CorruptCase("folder が無い", deviceJson(opened = """{"item":"$ITEM_1"}"""), null, "`folder`"),
            CorruptCase("folder が大文字の UUID", deviceJson(opened = OPENED_JSON.replace(FOLDER_A, FOLDER_A.uppercase())), null, "`folder`"),
            CorruptCase("at が日時でない", deviceJson(opened = OPENED_JSON.replace("2026-12-24T", "")), null, "`at`"),
            CorruptCase("at が null", deviceJson(opened = """{"item":"$ITEM_1","folder":null,"at":null}"""), null, "`at`"),
        )
        cases.forEach { case ->
            val problem = assertIs<DeviceFileDecodeResult.Corrupt>(decode(case.text), case.name).problem

            assertNull(problem.line, case.name)
            assertTrue(case.mention!! in problem.message, "${case.name}: $problem")
        }
    }

    // UTF-8 として読めないバイト列は壊れている
    @Test
    fun invalidUtf8IsCorrupt() {
        assertIs<DeviceFileDecodeResult.Corrupt>(decodeDeviceFile(byteArrayOf(0x7B, 0xFF.toByte(), 0x7D)))
    }

    // 色の値は、文書にある 8 つで、並びもそのとおり。どの色も、その値から引ける
    @Test
    fun colorIdsFollowDocumentOrder() {
        assertEquals(listOf("red", "orange", "yellow", "green", "teal", "blue", "purple", "pink"), DeviceColor.entries.map { it.id })
        DeviceColor.entries.forEach { assertEquals(it, DeviceColor.ofId(it.id)) }
    }

    // 色の既定は、使われていない色のうち並びの先のもの。すべて使われていれば、使っている端末が最も少ない色のうち並びの先のもの
    @Test
    fun defaultColorIsFirstLeastUsed() {
        val all = DeviceColor.entries
        val cases = listOf(
            emptyList<DeviceColor>() to DeviceColor.RED,
            listOf(DeviceColor.RED) to DeviceColor.ORANGE,
            listOf(DeviceColor.ORANGE, DeviceColor.BLUE) to DeviceColor.RED,
            listOf(DeviceColor.RED, DeviceColor.RED, DeviceColor.ORANGE) to DeviceColor.YELLOW,
            all - DeviceColor.PURPLE to DeviceColor.PURPLE,
            all to DeviceColor.RED,
            all + DeviceColor.RED + DeviceColor.ORANGE to DeviceColor.YELLOW,
            all + (all - DeviceColor.PINK) to DeviceColor.PINK,
        )
        cases.forEach { (used, expected) -> assertEquals(expected, DeviceColor.defaultFor(used), used.toString()) }
    }
}

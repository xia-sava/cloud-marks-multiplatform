package to.sava.cloudmarksmultiplatform.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 端末の ID。大文字にすると形に合わなくなるよう、英字を含める。 */
private const val DEVICE_ID = "4000000a-0000-4000-8000-000000000001"

class StorageKeysTest {
    // プレフィックスの前後の `/` を除き、途中の `/` は残す
    @Test
    fun normalizesPrefix() {
        val expectations = mapOf(
            "" to "",
            "/" to "",
            "///" to "",
            "marks" to "marks",
            "/marks/" to "marks",
            "a/b" to "a/b",
            "//a//b//" to "a//b",
        )

        expectations.forEach { (input, expected) -> assertEquals(expected, normalizePrefix(input), input) }
    }

    // マニフェストのキーは、プレフィックスが空なら manifest.jsonl.gz から始まり、あれば `/` でつなぐ
    @Test
    fun buildsManifestKey() {
        assertEquals("manifest.jsonl.gz", manifestKey(""))
        assertEquals("manifest.jsonl.gz", manifestKey("/"))
        assertEquals("marks/manifest.jsonl.gz", manifestKey("/marks/"))
    }

    // 項目ファイルのキーは folders/<フォルダの ID>/<ファイルの ID>.jsonl.gz
    @Test
    fun buildsItemsFileKey() {
        assertEquals("folders/$FOLDER_A/$FILE_ID.jsonl.gz", itemsFileKey("", FOLDER_A, FILE_ID))
        assertEquals("a/b/folders/$FOLDER_A/$FILE_ID.jsonl.gz", itemsFileKey("a/b/", FOLDER_A, FILE_ID))
    }

    // 端末ファイルのキーは devices/<端末の ID>.json。一覧のプレフィックスは devices/
    @Test
    fun buildsDeviceFileKey() {
        assertEquals("devices/$DEVICE_ID.json", deviceFileKey("", DEVICE_ID))
        assertEquals("a/b/devices/$DEVICE_ID.json", deviceFileKey("a/b/", DEVICE_ID))
        assertEquals("devices/", devicesKeyPrefix("/"))
        assertEquals("a/b/devices/", devicesKeyPrefix("a/b/"))
    }

    // devices/<UUID>.json の形に厳密に合うキーからだけ、端末の ID を取り出す
    @Test
    fun readsDeviceIdOnlyFromExactKey() {
        listOf("", "marks").forEach { prefix ->
            val directory = devicesKeyPrefix(prefix)
            assertEquals(DEVICE_ID, deviceIdOfKey(prefix, "$directory$DEVICE_ID.json"))
            listOf(
                directory,
                "$directory$DEVICE_ID",
                "$directory$DEVICE_ID.json.json",
                "$directory$DEVICE_ID.json.gz",
                "${directory}sub/$DEVICE_ID.json",
                "$directory${DEVICE_ID.uppercase()}.json",
                "${directory}note.json",
                "$DEVICE_ID.json",
                "other/$directory$DEVICE_ID.json",
            ).forEach { key -> assertNull(deviceIdOfKey(prefix, key), key) }
        }
    }

    // 新しい ID は小文字・ハイフン区切りの UUID（バージョン 4）の形で、毎回違う
    @Test
    fun generatesLowercaseVersion4Uuid() {
        val ids = List(20) { newId() }

        assertTrue(ids.all { isUuidShape(it) && it[14] == '4' }, ids.toString())
        assertEquals(ids.size, ids.toSet().size)
    }
}

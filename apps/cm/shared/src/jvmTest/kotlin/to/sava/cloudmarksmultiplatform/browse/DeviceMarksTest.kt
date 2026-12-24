package to.sava.cloudmarksmultiplatform.browse

import to.sava.cloudmarksmultiplatform.operations.ItemRef
import to.sava.cloudmarksmultiplatform.storage.DeviceColor
import to.sava.cloudmarksmultiplatform.storage.DeviceFile
import to.sava.cloudmarksmultiplatform.storage.Item
import to.sava.cloudmarksmultiplatform.storage.OpenedItem
import to.sava.cloudmarksmultiplatform.sync.OtherDevice
import to.sava.cloudmarksmultiplatform.sync.deviceId
import to.sava.cloudmarksmultiplatform.sync.folderId
import to.sava.cloudmarksmultiplatform.sync.item
import kotlin.test.Test
import kotlin.test.assertEquals

/** ツリーの全フォルダ。 */
private val ALL_FOLDERS = listOf(ROOT, A, A1, A1A, A2, B)

/** 項目 [n]（[item]）を、フォルダ [folder] で最後に開いた端末 [id]。 */
private fun deviceOpening(id: Int, n: Int, folder: String?, color: String = "blue"): OtherDevice =
    OtherDevice(deviceId(id), DeviceFile("device-$id", color, OpenedItem(item(n).id, folder)))

/** [device] の丸が出るフォルダ。 */
private fun BrowseState.foldersMarkedBy(device: OtherDevice): Set<String> =
    deviceMarksOf(listOf(device)).let { marks -> ALL_FOLDERS.filter { marks.ofFolder(it).isNotEmpty() }.toSet() }

private fun browseWithItems(loadedItems: Map<String, List<Item>>): BrowseState = browseWithTree(loadedTree(loadedItems = loadedItems))

class DeviceMarksTest {
    // 項目には、その項目を最後に開いた端末の目印を、渡した端末の順に出す。目印は端末の名前と色を持ち、知らない色は null にする。
    // 何も開いていない端末の目印は、どこにも出さない
    @Test
    fun itemMarksListDevicesInOrder() {
        val none = OtherDevice(deviceId(9), DeviceFile("none", "red", opened = null))
        val devices = listOf(deviceOpening(2, n = 1, A1, "magenta"), none, deviceOpening(1, n = 1, A1, "teal"), deviceOpening(3, n = 2, A1))

        val marks = browseWithItems(emptyMap()).deviceMarksOf(devices)

        assertEquals(
            listOf(DeviceMark(deviceId(2), "device-2", color = null), DeviceMark(deviceId(1), "device-1", DeviceColor.TEAL)),
            marks.ofItem(item(1).id),
        )
        assertEquals(listOf(DeviceMark(deviceId(3), "device-3", DeviceColor.BLUE)), marks.ofItem(item(2).id))
        assertEquals(emptyList(), marks.ofItem(item(3).id))
        assertEquals(listOf(deviceId(2), deviceId(1), deviceId(3)), marks.ofFolder(A).map { it.deviceId })
        assertEquals(marks.ofFolder(A), marks.ofFolder(A1))
        assertEquals(emptyList(), marks.ofFolder(ROOT) + marks.ofFolder(B) + marks.ofFolder(A2) + marks.ofFolder(A1A))
    }

    // フォルダの目印は、項目を読めていなければ端末ファイルのフォルダまでの、読めた項目で別のフォルダに見つかればそのフォルダまでの
    // フォルダに出す。ルートフォルダには出さない
    @Test
    fun folderMarksFollowLoadedItems() {
        val unread = browseWithItems(emptyMap())
        val loadedInA1a = browseWithItems(mapOf(A1A to listOf(item(5))))

        assertEquals(setOf(A, A1), unread.foldersMarkedBy(deviceOpening(1, n = 1, A1)))
        assertEquals(setOf(A, A1, A1A), loadedInA1a.foldersMarkedBy(deviceOpening(1, n = 5, B)))
        assertEquals(setOf(A, A1, A1A), loadedInA1a.foldersMarkedBy(deviceOpening(1, n = 5, folder = null)))
        assertEquals(emptySet(), unread.foldersMarkedBy(deviceOpening(1, n = 1, ROOT)))
    }

    // 項目が入っているフォルダが決まらなければ、どのフォルダにも出さない：フォルダが分からない、いまのツリーに無いフォルダ、
    // フォルダの項目を読めていてそこに無い
    @Test
    fun unknownFolderHasNoMarks() {
        val loaded = browseWithItems(mapOf(A1 to A1_ITEMS))

        listOf(null, folderId(99), A1).forEach { folder ->
            assertEquals(emptySet(), loaded.foldersMarkedBy(deviceOpening(1, n = 9, folder)), "$folder")
        }
    }

    // 溜めた削除の項目は消えたものとして扱い、そのフォルダの項目を読めていても、まだ読んでいなくても、フォルダに出さない。
    // ほかのフォルダの読めた項目にあれば、そのフォルダに出す
    @Test
    fun pendingDeleteItemsHaveNoFolderMarks() {
        val pending = setOf(ItemRef(A1, item(2).id))
        val device = deviceOpening(1, n = 2, A1)

        val unread = browseWithItems(emptyMap()).withPendingDeletes(pending)
        val loaded = browseWithItems(mapOf(A1 to A1_ITEMS)).withPendingDeletes(pending)
        val alsoInB = browseWithItems(mapOf(B to listOf(item(2)))).withPendingDeletes(pending)

        assertEquals(emptySet(), unread.foldersMarkedBy(device))
        assertEquals(emptySet(), loaded.foldersMarkedBy(device))
        assertEquals(setOf(B), alsoInB.foldersMarkedBy(device))
    }

    // ツリーをまだ読めていなければ、フォルダに出さない
    @Test
    fun noFolderMarksWithoutTree() {
        assertEquals(emptySet(), BrowseState().foldersMarkedBy(deviceOpening(1, n = 1, A1)))
    }
}

package to.sava.cloudmarksmultiplatform.browse

import to.sava.cloudmarksmultiplatform.operations.ItemRef
import to.sava.cloudmarksmultiplatform.storage.DeviceColor
import to.sava.cloudmarksmultiplatform.storage.OpenedItem
import to.sava.cloudmarksmultiplatform.sync.OtherDevice

/**
 * ほかの端末が最後に開いた項目と、それが入っているフォルダの行に出す、その端末の目印。
 *
 * @property name 端末の名前
 * @property color 端末の色。知らない値なら null で、灰色で見せる
 */
data class DeviceMark(val deviceId: String, val name: String, val color: DeviceColor?)

/** 端末ファイルから作った、この端末の目印。 */
val OtherDevice.mark: DeviceMark get() = DeviceMark(id, file.name, DeviceColor.ofId(file.color))

/** 項目とフォルダの行に出す、ほかの端末の目印。どの並びも、渡した端末の順。 */
class DeviceMarks internal constructor(
    private val marksByItem: Map<String, List<DeviceMark>>,
    private val marksByFolder: Map<String, List<DeviceMark>>,
) {
    /** 最後に開いた項目が [itemId] の端末の目印。 */
    fun ofItem(itemId: String): List<DeviceMark> = marksByItem[itemId].orEmpty()

    /** ルートフォルダから最後に開いた項目が入っているフォルダまで（ルートフォルダは除く）に [folderId] がある端末の目印。 */
    fun ofFolder(folderId: String): List<DeviceMark> = marksByFolder[folderId].orEmpty()
}

/**
 * ほかの端末 [others] の目印。項目が入っているフォルダは、この端末の最後に開いた項目と同じに決める（[BrowseState.foldersContainingItem]）。
 * 項目がフォルダの読めた項目に見つかればそのフォルダ、見つからなければ端末ファイルに書いてあるフォルダで、そのフォルダの項目を読めていて
 * そこに無ければ、どのフォルダにも出さない。溜めた削除の項目は、消えたものとして扱う。
 */
fun BrowseState.deviceMarksOf(others: List<OtherDevice>): DeviceMarks {
    val opened = others.mapNotNull { device -> device.file.opened?.let { device.mark to it } }
    return DeviceMarks(
        marksByItem = opened.groupBy({ (_, item) -> item.item }, { (mark, _) -> mark }),
        marksByFolder = opened
            .flatMap { (mark, item) -> foldersContainingItem(item.item, recordedFolderOf(item)).map { folderId -> folderId to mark } }
            .groupBy({ (folderId, _) -> folderId }, { (_, mark) -> mark }),
    )
}

/** 端末ファイルに書いてある、項目 [opened] が入っているフォルダ。そのフォルダの溜めた削除の項目なら null。 */
private fun BrowseState.recordedFolderOf(opened: OpenedItem): String? =
    opened.folder?.takeUnless { ItemRef(it, opened.item) in pendingDeletes }

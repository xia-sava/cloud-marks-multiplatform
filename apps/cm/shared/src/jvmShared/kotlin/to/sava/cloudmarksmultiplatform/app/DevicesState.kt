package to.sava.cloudmarksmultiplatform.app

import to.sava.cloudmarksmultiplatform.settings.OwnDevice
import to.sava.cloudmarksmultiplatform.sync.OtherDevice
import to.sava.cloudmarksmultiplatform.sync.SyncFailure

/**
 * 最後に開いた項目を見せ合う端末の状態（`docs/storage-format.md` の「端末ファイル」）。
 *
 * @property ownDevice この端末の ID・名前・色。端末ごとの設定のファイルに持つ
 * @property defaultName 利用者がこの端末の名前を入れていないときに使う名前。Android では機種の名前、デスクトップではコンピューターの名前
 * @property others ほかの端末。端末ファイルを最後に読めたときのもので、名前の順。設定を保存して接続を作り直したら、読めるまで空
 * @property canDelete ほかの端末の端末ファイルを消せるプラットフォームか。偽なら、設定の画面の端末の一覧に、削除のボタンを出さない
 * @property deleting 端末ファイルを消している最中の端末の ID
 * @property writeFailure この端末の端末ファイルを書けなかった失敗。利用者に伝えることが無いか、閉じたら null
 * @property readFailure ほかの端末の端末ファイルを読めなかった失敗。利用者に伝えることが無いか、閉じたら null
 * @property deleteFailure 端末ファイルを消せなかった失敗。無いか、次に消し始めたら null
 */
data class DevicesState(
    val ownDevice: OwnDevice = OwnDevice(),
    val defaultName: String = "",
    val others: List<OtherDevice> = emptyList(),
    val canDelete: Boolean = false,
    val deleting: Set<String> = emptySet(),
    val writeFailure: SyncFailure? = null,
    val readFailure: SyncFailure? = null,
    val deleteFailure: SyncFailure? = null,
) {
    /** この端末の名前。利用者が入れていなければ [defaultName]。 */
    val ownName: String get() = ownDevice.name ?: defaultName

    /** 接続を作り直すときの、前の接続で読んだものと、前の接続での読み書きの様子を捨てたもの。 */
    fun disconnected(): DevicesState =
        copy(others = emptyList(), deleting = emptySet(), writeFailure = null, readFailure = null, deleteFailure = null)
}

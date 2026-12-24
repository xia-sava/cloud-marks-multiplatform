package to.sava.cloudmarksmultiplatform.app

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** プロセスで初めて画面が前面に出たことを、起動して画面を出したときのものとみなす、プロセスを始めてからの長さ。 */
internal val STARTUP_FOREGROUND_LIMIT: Duration = 5.seconds

/**
 * アプリの画面が前面に戻ったことの知らせ。プロセスを始めたときに 1 つだけ作り、[returns] を、ネットワークにつながったことの知らせなどと合わせて
 * `createCloudMarksController` の `storageChanges` に渡して、前面に戻るたびに S3 から読み直させる。
 *
 * 画面が前面に出るたびに [onForeground] を呼ぶ。Android は画面（Activity）の `onStart` で、デスクトップはウィンドウがほかのアプリから
 * フォーカスを受け取ったときに呼ぶ。作ってから [STARTUP_FOREGROUND_LIMIT] のうちの初めての呼び出しは、起動して画面を出したときのもので、
 * コントローラが起動したときに読むので知らせない。画面を前面に出さずに起動して、あとで初めて前面に出たときは知らせる。
 * 集めている側がまだ受け取っていない知らせは、1 つにまとめる。集めている側が無いあいだの知らせは捨てる。
 * [onForeground] はメインのスレッドから呼ぶ。
 *
 * @param timeSource プロセスを始めてからの経過を測るモノトニッククロック。Android は端末の休止中も進む時計を渡す
 */
class ForegroundReturns(timeSource: TimeSource) {
    private val notifications = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** 作った時点。 */
    private val created = timeSource.markNow()

    /** [onForeground] を呼んだことがあるか。 */
    private var shown = false

    /** 画面が前面に戻ったことの知らせ。 */
    val returns: Flow<Unit> = notifications.asSharedFlow()

    /** 画面が前面に出たときに呼ぶ。起動して画面を出したときのものでなければ、前面に戻ったことを知らせる。 */
    fun onForeground() {
        val startup = !shown && created.elapsedNow() < STARTUP_FOREGROUND_LIMIT
        shown = true
        // 溢れたら古い知らせを捨てるので、tryEmit は断らない
        if (!startup) notifications.tryEmit(Unit)
    }
}

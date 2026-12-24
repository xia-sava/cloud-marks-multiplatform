package to.sava.cloudmarksmultiplatform.app

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

/** `NL_NETWORK_CONNECTIVITY_LEVEL_HINT` の値のうち、インターネットにつながっているもの（`InternetAccess`）。 */
internal const val CONNECTIVITY_LEVEL_INTERNET_ACCESS = 3

/**
 * Windows の PC が、インターネットにつながったことの知らせ。ネットワークのつながり方が、インターネットにつながっていない状態から
 * つながった状態へ変わるたびに知らせる（[InternetConnectionTracker]）。前面に戻ったことの知らせ（[ForegroundReturns]）などと合わせて
 * `createCloudMarksController` の `storageChanges` に渡し、つながるたびに S3 から読み直させる（溜めた削除もそのとき書く）。
 *
 * 集め始めると、つながり方の変化を受け取るコールバックを登録し（[WindowsConnectivityLevels]）、集めるのをやめると登録を解除する
 * （[callbackNotifications]）。登録した時点でつながっていても、コントローラが起動したときに読むので知らせない。
 * 集めている側が前の知らせを扱っているあいだに来た知らせは、1 つにまとめる。
 * 登録できなければ、理由を [log] に書き、知らせを出さずに終わる。
 *
 * DLL の読み込みだけを [Dispatchers.IO] で行う。登録と解除は集めている側のディスパッチャーで行うので、集めるのをやめたあとに
 * 同じディスパッチャーへ積んだ処理（アプリを終えることなど）より先に、解除が終わる。
 *
 * @param log 登録できなかったとき、つながり方の変化を扱えなかったとき、登録を解除できなかったときに書く
 */
fun windowsNetworkAvailability(log: (String) -> Unit): Flow<Unit> =
    networkAvailability(log) { WindowsConnectivityLevels.load(log) }

/**
 * [load] で使えるようにした [ConnectivityLevels] に登録して、インターネットにつながったことを知らせる Flow
 * （[windowsNetworkAvailability]）。[load] か登録が [ConnectivityLevelsException] になったら、理由を [log] に書き、知らせを出さずに終わる。
 *
 * @param ioDispatcher [load] を呼ぶディスパッチャー
 */
internal fun networkAvailability(
    log: (String) -> Unit,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    load: () -> ConnectivityLevels,
): Flow<Unit> = flow {
    val levels = withContext(ioDispatcher) { load() }
    emitAll(
        callbackNotifications { notify ->
            val tracker = InternetConnectionTracker()
            levels.register { level -> if (tracker.connects(level)) notify() }
        },
    )
}.catch { e ->
    if (e !is ConnectivityLevelsException) throw e
    log("ネットワークにつながったことを見張れなかった: ${e.message}")
}

/** ネットワークのつながり方の変化を受け取る口。 */
internal fun interface ConnectivityLevels {
    /**
     * ネットワークのつながり方が変わるたびに、[onLevel] を呼ぶように登録する。渡すのは `NL_NETWORK_CONNECTIVITY_LEVEL_HINT` の値。
     * 登録した時点のつながり方でも、最初に 1 回呼ぶ。最初の 1 回を呼ぶスレッドと、この関数が返る前と後のどちらに呼ぶかは決まっていない。
     * そのあとは、登録したのとは別のスレッドで呼ぶ。
     *
     * 登録を解除する関数を返す。解除する関数は、呼んでいる最中の [onLevel] が終わるのを待って返り、そのあとは [onLevel] を呼ばない。
     * [onLevel] の中からは呼ばない。
     *
     * @throws ConnectivityLevelsException 登録できなかった
     */
    fun register(onLevel: (level: Int) -> Unit): () -> Unit
}

/** ネットワークのつながり方の変化を受け取れない。[message] は後から追うための短い文。 */
internal class ConnectivityLevelsException(override val message: String) : Exception(message)

/**
 * ネットワークのつながり方の移り変わりから、インターネットにつながったときを見つける。初めて渡されたつながり方は、
 * 比べる元にするだけで、つながったときとはしない。複数のスレッドから呼べる。
 */
internal class InternetConnectionTracker {
    /** 前に渡されたつながり方が、インターネットにつながっているものだったか。まだ渡されていなければ null。 */
    private val connected = AtomicReference<Boolean?>(null)

    /**
     * つながり方が [level]（`NL_NETWORK_CONNECTIVITY_LEVEL_HINT` の値）になったことを受け、インターネットにつながっていない状態から
     * つながった状態へ変わったかを返す。
     */
    fun connects(level: Int): Boolean {
        val connectedNow = hasInternetAccess(level)
        return connected.getAndSet(connectedNow) == false && connectedNow
    }
}

/**
 * つながり方 [level] が、インターネットにつながっているものか。まだ分からない（`Unknown`）、つながっていない（`None`）、
 * ローカルのネットワークだけ（`LocalAccess`）、ログインの画面を通る前の公衆無線 LAN など（`ConstrainedInternetAccess`）、
 * アプリから見えないネットワーク（`Hidden`）と、知らない値は、つながっていないとする。
 */
private fun hasInternetAccess(level: Int): Boolean = level == CONNECTIVITY_LEVEL_INTERNET_ACCESS

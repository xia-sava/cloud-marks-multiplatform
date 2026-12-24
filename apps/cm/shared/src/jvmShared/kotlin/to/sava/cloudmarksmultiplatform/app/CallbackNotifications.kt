package to.sava.cloudmarksmultiplatform.app

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/**
 * [register] で登録したコールバックが呼ばれるたびに知らせる Flow。集め始めるたびに [register] を呼び、集めるのをやめると、
 * [register] が返した関数で登録を解除する。集めている側が前の知らせを扱っているあいだに来た知らせは、1 つにまとめる。
 * 登録と解除は、集めている側のディスパッチャーで行う。[register] が投げた例外は、集めている側へ伝わる。
 *
 * @param register 知らせる関数を受け取ってコールバックを登録し、登録を解除する関数を返す。知らせる関数は、どのスレッドから呼んでもよい
 */
internal fun callbackNotifications(register: (notify: () -> Unit) -> () -> Unit): Flow<Unit> =
    callbackFlow {
        // 知らせを 1 つにまとめるので、trySend が断るのは、集めるのをやめて閉じたあとだけ
        val unregister = register { trySend(Unit) }
        awaitClose(unregister)
    }.conflate()

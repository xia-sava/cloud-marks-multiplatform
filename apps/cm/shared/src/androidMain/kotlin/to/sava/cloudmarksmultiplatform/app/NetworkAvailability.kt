package to.sava.cloudmarksmultiplatform.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.flow.Flow

/**
 * Android の端末が、既定のネットワークにつながったことの知らせ。`ConnectivityManager.registerDefaultNetworkCallback` の
 * `onAvailable` のたびに知らせる。前面に戻ったことの知らせ（[ForegroundReturns]）と合わせて `createCloudMarksController` の
 * `storageChanges` に渡し、つながるたびに S3 から読み直させる（溜めた削除もそのとき書く）。
 *
 * 集め始めるとコールバックを登録し、集めるのをやめると登録を解除する（[callbackNotifications]）。登録したときに既定のネットワークがあれば、
 * そのネットワークについてもすぐに知らせる。集めている側が前の知らせを扱っているあいだに来た知らせは、1 つにまとめる。
 * `AndroidManifest.xml` に `ACCESS_NETWORK_STATE` の権限が要る。
 */
fun defaultNetworkAvailability(context: Context): Flow<Unit> {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    return callbackNotifications { notify ->
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                notify()
            }
        }
        connectivity.registerDefaultNetworkCallback(callback)
        return@callbackNotifications { connectivity.unregisterNetworkCallback(callback) }
    }
}

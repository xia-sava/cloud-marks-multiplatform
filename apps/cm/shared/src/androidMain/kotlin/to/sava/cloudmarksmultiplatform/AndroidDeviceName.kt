package to.sava.cloudmarksmultiplatform

import android.os.Build

/** 機種の名前を取れないときの、端末の名前。 */
private const val FALLBACK_DEVICE_NAME = "Android"

/** Android のアプリの、端末の名前の既定。機種の名前 [model]（`Build.MODEL`）の前後の空白を除いたもの。無いか空なら `Android`。 */
fun androidDeviceName(model: String? = Build.MODEL): String = model?.trim()?.ifEmpty { null } ?: FALLBACK_DEVICE_NAME

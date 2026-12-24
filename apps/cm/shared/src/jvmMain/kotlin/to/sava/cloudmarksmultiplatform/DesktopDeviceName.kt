package to.sava.cloudmarksmultiplatform

/** Windows で、コンピューターの名前を持つ環境変数。 */
private const val COMPUTER_NAME = "COMPUTERNAME"

/** コンピューターの名前を取れないときの、端末の名前。 */
private const val FALLBACK_DEVICE_NAME = "Windows"

/**
 * デスクトップのアプリの、端末の名前の既定。コンピューターの名前 [computerName]（環境変数 `COMPUTERNAME` の値）の前後の空白を除いたもの。
 * 無いか空なら `Windows`。
 */
fun desktopDeviceName(computerName: String? = System.getenv(COMPUTER_NAME)): String =
    computerName?.trim()?.ifEmpty { null } ?: FALLBACK_DEVICE_NAME

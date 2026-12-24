package to.sava.cloudmarksmultiplatform.app

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.TestTimeSource

/** `NL_NETWORK_CONNECTIVITY_LEVEL_HINT` の値のうち、インターネットにつながっていないもの。 */
private const val UNKNOWN = 0
private const val NONE = 1
private const val LOCAL_ACCESS = 2
private const val CONSTRAINED_INTERNET_ACCESS = 4
private const val HIDDEN = 5

/** `NL_NETWORK_CONNECTIVITY_LEVEL_HINT` に無い値。 */
private const val UNDEFINED_LEVEL = 6

private const val INTERNET_ACCESS = CONNECTIVITY_LEVEL_INTERNET_ACCESS

/** インターネットにつながっていないつながり方。 */
private val DISCONNECTED_LEVELS = listOf(UNKNOWN, NONE, LOCAL_ACCESS, CONSTRAINED_INTERNET_ACCESS, HIDDEN, UNDEFINED_LEVEL)

/** インターネットにつながっているつながり方。 */
private val CONNECTED_LEVELS = listOf(INTERNET_ACCESS)

/** 登録の様子を記録し、つながり方の変化をテストから起こす [ConnectivityLevels]。登録すると、[initialLevel] で 1 回呼ぶ。 */
private class FakeConnectivityLevels(private val initialLevel: Int) : ConnectivityLevels {
    /** 登録しているコールバック。登録していなければ null。 */
    var onLevel: ((Int) -> Unit)? = null
        private set

    override fun register(onLevel: (level: Int) -> Unit): () -> Unit {
        this.onLevel = onLevel
        onLevel(initialLevel)
        return { this.onLevel = null }
    }

    /** つながり方が [level] に変わったことにする。 */
    fun change(level: Int) {
        assertNotNull(onLevel)(level)
    }
}

// runCurrent が ExperimentalCoroutinesApi であるため。
@OptIn(ExperimentalCoroutinesApi::class)
class WindowsNetworkAvailabilityTest {
    private val logs = mutableListOf<String>()

    private fun TestScope.availability(load: () -> ConnectivityLevels): Flow<Unit> =
        networkAvailability({ logs += it }, StandardTestDispatcher(testScheduler), load)

    /** 集め始めた知らせ。 */
    private class Collecting(val job: Job, val received: () -> Int)

    private fun TestScope.collecting(source: Flow<Unit>): Collecting {
        var count = 0
        val job = backgroundScope.launch { source.collect { count++ } }
        runCurrent()
        return Collecting(job) { count }
    }

    // 初めて渡されたつながり方は、つながっているものでも、つながったときとしない
    @Test
    fun firstLevelIsOnlyBaseline() {
        (DISCONNECTED_LEVELS + CONNECTED_LEVELS).forEach { level ->
            assertFalse(InternetConnectionTracker().connects(level), "$level")
        }
    }

    // つながっていない状態からつながった状態へ変わったときだけ、つながったときとする
    @Test
    fun connectsOnlyFromDisconnectedToConnected() {
        val levels = DISCONNECTED_LEVELS + CONNECTED_LEVELS
        levels.forEach { before ->
            levels.forEach { after ->
                val tracker = InternetConnectionTracker()
                tracker.connects(before)

                val expected = before in DISCONNECTED_LEVELS && after in CONNECTED_LEVELS
                assertEquals(expected, tracker.connects(after), "$before から $after")
            }
        }
    }

    // 切れてからつながり直すたびに、つながったときとする。つながったままの変化と、切れたままの変化を挟んでも変わらない。
    // ログインの画面を通る前の公衆無線 LAN（ConstrainedInternetAccess）では、通ったあとにつながったときとする
    @Test
    fun connectsOncePerReconnection() {
        val tracker = InternetConnectionTracker()
        val transitions = listOf(
            INTERNET_ACCESS to false,
            NONE to false,
            LOCAL_ACCESS to false,
            CONSTRAINED_INTERNET_ACCESS to false,
            INTERNET_ACCESS to true,
            INTERNET_ACCESS to false,
            NONE to false,
            INTERNET_ACCESS to true,
        )

        assertEquals(transitions.map { it.second }, transitions.map { (level, _) -> tracker.connects(level) })
    }

    // 登録した時点でつながっていれば知らせず、切れてからつながったときに知らせる
    @Test
    fun notifiesOnReconnection() = runTest {
        val levels = FakeConnectivityLevels(INTERNET_ACCESS)
        val collecting = collecting(availability { levels })
        assertEquals(0, collecting.received())

        levels.change(NONE)
        runCurrent()
        assertEquals(0, collecting.received())

        levels.change(INTERNET_ACCESS)
        runCurrent()
        assertEquals(1, collecting.received())
        assertEquals(emptyList(), logs)
    }

    // つながらないまま起動しても、つながったときに知らせる
    @Test
    fun notifiesWhenConnectedAfterStartingOffline() = runTest {
        val levels = FakeConnectivityLevels(NONE)
        val collecting = collecting(availability { levels })
        assertEquals(0, collecting.received())

        levels.change(INTERNET_ACCESS)
        runCurrent()

        assertEquals(1, collecting.received())
    }

    // ほかの知らせと合わせて集めていても、集めるのをやめると登録を解除する。解除は、やめたあとに同じディスパッチャーへ積んだ処理より先に終わる
    @Test
    fun unregistersBeforeWorkQueuedAfterCancellation() = runTest {
        val levels = FakeConnectivityLevels(NONE)
        val collecting = collecting(merge(ForegroundReturns(TestTimeSource()).returns, availability { levels }))
        assertNotNull(levels.onLevel)
        var unregisteredBefore = false

        collecting.job.cancel()
        backgroundScope.launch { unregisteredBefore = levels.onLevel == null }
        runCurrent()

        assertTrue(unregisteredBefore)
    }

    // 関数を使えないときも、登録に失敗したときも、理由をログに 1 行書いて、知らせを出さずに終わる
    @Test
    fun failureIsLoggedAndEndsWithoutNotification() = runTest {
        val failures: List<() -> ConnectivityLevels> = listOf(
            { throw ConnectivityLevelsException("使えない理由") },
            { ConnectivityLevels { throw ConnectivityLevelsException("使えない理由") } },
        )
        failures.forEach { load ->
            logs.clear()

            val collecting = collecting(availability(load))

            assertTrue(collecting.job.isCompleted)
            assertFalse(collecting.job.isCancelled)
            assertEquals(0, collecting.received())
            assertEquals(listOf("ネットワークにつながったことを見張れなかった: 使えない理由"), logs)
        }
    }

    // ネットワークを見張れずに終わっても、合わせたほかの知らせは続く
    @Test
    fun otherNotificationsContinueAfterFailure() = runTest {
        val foregroundReturns = ForegroundReturns(TestTimeSource()).apply { onForeground() }
        val failing = availability { throw ConnectivityLevelsException("使えない理由") }
        val collecting = collecting(merge(failing, foregroundReturns.returns))
        assertEquals(1, logs.size)

        foregroundReturns.onForeground()
        runCurrent()

        assertEquals(1, collecting.received())
    }
}

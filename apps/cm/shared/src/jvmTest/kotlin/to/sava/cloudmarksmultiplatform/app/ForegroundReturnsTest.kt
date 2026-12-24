package to.sava.cloudmarksmultiplatform.app

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

// runCurrent が ExperimentalCoroutinesApi であるため。
@OptIn(ExperimentalCoroutinesApi::class)
class ForegroundReturnsTest {
    private val timeSource = TestTimeSource()
    private val returns = ForegroundReturns(timeSource)

    /** [returns] の知らせを集め始め、受け取った知らせの数を返す関数を返す。 */
    private fun TestScope.collecting(): () -> Int {
        var count = 0
        backgroundScope.launch { returns.returns.collect { count++ } }
        runCurrent()
        return { count }
    }

    // 起動して画面を出したときは知らせず、2 回目からは前面に出るたびに知らせる
    @Test
    fun startupForegroundIsNotNotified() = runTest {
        val received = collecting()

        timeSource += STARTUP_FOREGROUND_LIMIT - 1.milliseconds
        returns.onForeground()
        runCurrent()
        assertEquals(0, received())

        returns.onForeground()
        runCurrent()
        assertEquals(1, received())

        returns.onForeground()
        runCurrent()
        assertEquals(2, received())
    }

    // 画面を前面に出さずに起動して、あとで初めて前面に出たときは知らせる
    @Test
    fun firstForegroundLongAfterStartupIsNotified() = runTest {
        val received = collecting()

        timeSource += STARTUP_FOREGROUND_LIMIT
        returns.onForeground()
        runCurrent()

        assertEquals(1, received())
    }

    // 集めている側がまだ受け取っていない知らせは、1 つにまとめる
    @Test
    fun pendingReturnsAreMerged() = runTest {
        val received = collecting()
        returns.onForeground()

        returns.onForeground()
        returns.onForeground()
        runCurrent()

        assertEquals(1, received())
    }

    // 集めている側が無いあいだの知らせは捨て、あとから集め始めても受け取らない
    @Test
    fun returnsWithoutCollectorAreDropped() = runTest {
        returns.onForeground()
        returns.onForeground()

        val received = collecting()
        runCurrent()

        assertEquals(0, received())
    }
}

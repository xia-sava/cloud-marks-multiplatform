package to.sava.cloudmarksmultiplatform.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.JAVA_INT
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** Windows からコールバックが呼ばれるのを待つ上限（秒）。 */
private const val CALLBACK_WAIT_LIMIT_SECONDS = 10L

/** `NL_NETWORK_CONNECTIVITY_LEVEL_HINT` の値の範囲。 */
private val CONNECTIVITY_LEVELS = 0..5

/** `NL_NETWORK_CONNECTIVITY_HINT` のバイト数。 */
private const val CONNECTIVITY_HINT_BYTES = 12L

/** 続けて登録と解除をする回数。 */
private const val REPEATED_REGISTRATIONS = 20

/** 登録した Flow を集めておく時間。登録した時点のつながり方でコールバックが呼ばれるより長くとる。 */
private val COLLECTING_TIME = 300.milliseconds

/**
 * Windows のネットワークのつながり方の変化を受け取るコールバックを、実際に登録して解除する。PC のネットワークには触らない。
 * Windows でだけ走るものと、Windows でないときだけ走るものがある。
 */
class WindowsConnectivityLevelsTest {
    private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows")

    /** ログに書かれた文。コールバックのスレッドからも書かれる。 */
    private val logs = CopyOnWriteArrayList<String>()

    private fun assumeWindows() {
        assumeTrue("ネットワークのつながり方の変化は Windows でだけ受け取れる", isWindows)
    }

    // 登録すると、登録した時点のつながり方で呼ばれる。解除したあとは、ログに何も書かれていない
    @Test
    fun registrationReportsCurrentLevel() {
        assumeWindows()
        val received = LinkedBlockingQueue<Int>()

        val unregister = WindowsConnectivityLevels.load { logs += it }.register { received += it }
        val level = received.poll(CALLBACK_WAIT_LIMIT_SECONDS, TimeUnit.SECONDS)
        unregister()

        assertTrue(assertNotNull(level) in CONNECTIVITY_LEVELS, "$level")
        assertEquals(emptyList(), logs)
    }

    // コールバックが呼ばれるのを待たずに解除しても、続けて登録と解除をしても、落ちない
    @Test
    fun repeatedRegistrationsAreReleased() {
        assumeWindows()
        val levels = WindowsConnectivityLevels.load { logs += it }

        repeat(REPEATED_REGISTRATIONS) { levels.register {}.invoke() }

        assertEquals(emptyList(), logs)
    }

    // コールバックの中の例外は Windows へ出さず、ログに書く。そのあとも解除できる
    @Test
    fun exceptionInCallbackIsLogged() {
        assumeWindows()
        val logged = LinkedBlockingQueue<String>()

        val unregister = WindowsConnectivityLevels.load { logged += it }.register { throw IllegalStateException("callback broke") }
        val message = logged.poll(CALLBACK_WAIT_LIMIT_SECONDS, TimeUnit.SECONDS)
        unregister()

        assertEquals("ネットワークのつながり方の変化を扱えなかった: IllegalStateException: callback broke", message)
    }

    // 実際の登録から組み立てた知らせを集めてやめても、ログに何も書かれない
    @Test
    fun collectingNotificationsRegistersAndUnregisters() {
        assumeWindows()

        runBlocking(Dispatchers.Default) {
            val collecting = launch { windowsNetworkAvailability { logs += it }.collect {} }
            delay(COLLECTING_TIME)
            assertTrue(collecting.isActive)
            collecting.cancelAndJoin()
        }

        assertEquals(emptyList(), logs)
    }

    // 構造体の大きさは 12 バイトで、先頭の欄をつながり方として渡す
    @Test
    fun callbackPassesLevelOfHint() {
        assertEquals(CONNECTIVITY_HINT_BYTES, CONNECTIVITY_HINT.byteSize())
        val received = mutableListOf<Int>()
        val callback = ConnectivityHintCallback({ received += it }, { logs += it })

        Arena.ofConfined().use { arena ->
            val hint = arena.allocate(CONNECTIVITY_HINT).apply { set(JAVA_INT, 0, CONNECTIVITY_LEVEL_INTERNET_ACCESS) }
            callback.onConnectivityHintChange(MemorySegment.NULL, hint)
        }

        assertEquals(listOf(CONNECTIVITY_LEVEL_INTERNET_ACCESS), received)
        assertEquals(emptyList(), logs)
    }

    // ログに書くことまで失敗しても、コールバックは例外を外へ出さない
    @Test
    fun callbackDoesNotThrowEvenIfLoggingFails() {
        val attempts = AtomicInteger()
        val callback = ConnectivityHintCallback(
            onLevel = { throw IllegalStateException("callback broke") },
            log = {
                attempts.incrementAndGet()
                throw IllegalStateException("log broke")
            },
        )

        Arena.ofConfined().use { arena -> callback.onConnectivityHintChange(MemorySegment.NULL, arena.allocate(CONNECTIVITY_HINT)) }

        assertEquals(1, attempts.get())
    }

    // Windows でなければ使えないものとして失敗し、知らせは理由をログに書いて終わる
    @Test
    fun unavailableOutsideWindows() {
        assumeFalse("Windows でないときだけ確かめる", isWindows)

        assertFailsWith<ConnectivityLevelsException> { WindowsConnectivityLevels.load { logs += it } }

        runBlocking { windowsNetworkAvailability { logs += it }.collect {} }
        assertTrue(logs.single().startsWith("ネットワークにつながったことを見張れなかった: "), "$logs")
    }
}

package to.sava.cloudmarksmultiplatform.window

import org.junit.Assume.assumeFalse
import java.awt.Dialog
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Window
import java.awt.event.WindowEvent
import java.awt.event.WindowEvent.WINDOW_GAINED_FOCUS
import java.awt.event.WindowEvent.WINDOW_LOST_FOCUS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** ウィンドウのオブジェクトは作るだけで、画面に出さない。作れない環境（画面の無い CI など）では、ウィンドウの要るテストを走らせない。 */
class ReturnFromOtherAppTest {
    private fun assumeWindowsCanBeCreated() {
        assumeFalse("ウィンドウを作れない環境", GraphicsEnvironment.isHeadless())
    }

    // フォーカスを失ったウィンドウがこのアプリに無ければ、ほかのアプリから受け取ったとする
    @Test
    fun focusWithoutOppositeWindowIsFromOtherApp() {
        assertTrue(isFocusFromOtherApp(null))
    }

    // フォーカスを失ったのがこのアプリのウィンドウ（ダイアログなど）なら、ほかのアプリから受け取ったとしない
    @Test
    fun focusFromOwnWindowIsNotFromOtherApp() {
        assumeWindowsCanBeCreated()

        assertFalse(isFocusFromOtherApp(Dialog(Frame())))
    }

    // ほかのアプリからフォーカスを受け取ったときだけ呼ぶ。自分のダイアログから戻ったときと、フォーカスを失ったときは呼ばない
    @Test
    fun listenerCallsOnlyOnFocusFromOtherApp() {
        assumeWindowsCanBeCreated()
        val window = Frame()
        val dialog = Dialog(window)
        var returns = 0
        val listener = returnFromOtherAppListener { returns++ }
        fun focusEvent(id: Int, opposite: Window?) = WindowEvent(window, id, opposite)

        listener.windowGainedFocus(focusEvent(WINDOW_GAINED_FOCUS, dialog))
        assertEquals(0, returns)

        listener.windowLostFocus(focusEvent(WINDOW_LOST_FOCUS, null))
        assertEquals(0, returns)

        listener.windowGainedFocus(focusEvent(WINDOW_GAINED_FOCUS, null))
        assertEquals(1, returns)
    }
}

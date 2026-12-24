package to.sava.cloudmarksmultiplatform.window

import java.awt.Window
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener

/**
 * ウィンドウがほかのアプリからフォーカスを受け取るたびに [onReturn] を呼ぶリスナー（[isFocusFromOtherApp]）。最小化を解いたときも、
 * フォーカスを受け取るので 1 回呼ぶ。アプリ自身のダイアログやポップアップからフォーカスが戻っただけでは呼ばない。
 * [Window.addWindowFocusListener] に渡す。[onReturn] は、AWT のイベントを扱うスレッドで呼ぶ。
 */
fun returnFromOtherAppListener(onReturn: () -> Unit): WindowFocusListener = object : WindowAdapter() {
    override fun windowGainedFocus(event: WindowEvent) {
        if (isFocusFromOtherApp(event.oppositeWindow)) onReturn()
    }
}

/**
 * ウィンドウがフォーカスを受け取ったとき、それまでフォーカスを持っていたのがほかのアプリか。
 *
 * @param oppositeWindow フォーカスを失ったウィンドウ（[WindowEvent.getOppositeWindow]）。このアプリのウィンドウだけが入り、
 * ほかのアプリのウィンドウだったときと、どのウィンドウもフォーカスを持っていなかったときは null
 */
internal fun isFocusFromOtherApp(oppositeWindow: Window?): Boolean = oppositeWindow == null

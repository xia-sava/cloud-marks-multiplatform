package to.sava.cloudmarksmultiplatform.app

import to.sava.cloudmarksmultiplatform.files.describeIllegalCaller
import to.sava.cloudmarksmultiplatform.files.describeThrowable
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.StructLayout
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.invoke.MethodHandle
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType

private const val IPHLPAPI = "iphlpapi.dll"
private const val NOTIFY_NETWORK_CONNECTIVITY_HINT_CHANGE = "NotifyNetworkConnectivityHintChange"
private const val CANCEL_MIB_CHANGE_NOTIFY2 = "CancelMibChangeNotify2"

/** 成功を表す戻り値。 */
private const val NO_ERROR = 0

/** `BOOLEAN` の真。 */
private const val TRUE: Byte = 1

/** `NL_NETWORK_CONNECTIVITY_HINT` の、値を読む欄の名前。 */
private const val CONNECTIVITY_LEVEL = "ConnectivityLevel"

/** `NL_NETWORK_CONNECTIVITY_HINT` の終わりの、大きさを 4 バイトの倍数に揃えるパディングのバイト数。 */
private const val CONNECTIVITY_HINT_PADDING_BYTES = 1L

/**
 * `NL_NETWORK_CONNECTIVITY_HINT`。`NL_NETWORK_CONNECTIVITY_LEVEL_HINT`・`NL_NETWORK_CONNECTIVITY_COST_HINT`（どちらも列挙）と、
 * 3 つの `BOOLEAN`。
 */
internal val CONNECTIVITY_HINT: StructLayout = MemoryLayout.structLayout(
    JAVA_INT.withName(CONNECTIVITY_LEVEL),
    JAVA_INT.withName("ConnectivityCost"),
    JAVA_BYTE.withName("ApproachingDataLimit"),
    JAVA_BYTE.withName("OverDataLimit"),
    JAVA_BYTE.withName("Roaming"),
    MemoryLayout.paddingLayout(CONNECTIVITY_HINT_PADDING_BYTES),
)
private val CONNECTIVITY_LEVEL_OFFSET = CONNECTIVITY_HINT.byteOffset(MemoryLayout.PathElement.groupElement(CONNECTIVITY_LEVEL))

/**
 * `iphlpapi` の `NotifyNetworkConnectivityHintChange` を FFM（`java.lang.foreign`）で呼んで、Windows のネットワークのつながり方の
 * 変化を受け取る [ConnectivityLevels]。解除は `CancelMibChangeNotify2` で行う。
 *
 * 警告を出さずに呼ぶには、JVM の起動引数に `--enable-native-access=ALL-UNNAMED` が要る。[load] で DLL を読み込む。
 * `NotifyNetworkConnectivityHintChange` は、Windows 10 のバージョン 2004 からある。
 * Windows でない、DLL を読み込めない、関数が無い、関数を呼べないときは [ConnectivityLevelsException] になる。
 */
internal class WindowsConnectivityLevels private constructor(
    private val iphlpapi: Iphlpapi,
    private val log: (String) -> Unit,
) : ConnectivityLevels {
    override fun register(onLevel: (level: Int) -> Unit): () -> Unit = linked {
        // コールバックは別のスレッドで呼ばれるので、どのスレッドからも使える Arena に置く
        val arena = Arena.ofShared()
        val handle = try {
            iphlpapi.notifyConnectivityHintChange(arena, ConnectivityHintCallback(onLevel, log))
        } catch (e: Throwable) {
            arena.close()
            throw e
        }
        return@linked { unregister(handle, arena) }
    }

    /**
     * 登録 [handle] を解除し、そのコールバックを置いた [arena] を閉じる。`CancelMibChangeNotify2` は、呼んでいる最中のコールバックが
     * 終わるのを待って返る。解除できなければコールバックがまだ呼ばれうるので、[arena] を閉じずに、理由をログに書く。
     */
    private fun unregister(handle: MemorySegment, arena: Arena) {
        val status = iphlpapi.cancelNotification(handle)
        if (status != NO_ERROR) {
            log("ネットワークのつながり方の変化を受け取るのをやめられなかった: ${failure(CANCEL_MIB_CHANGE_NOTIFY2, status)}")
            return
        }
        arena.close()
    }

    companion object {
        /**
         * DLL を読み込み、関数を探して呼び出せるようにする。ブロックする。呼び出し側が I/O 用のスレッドで呼ぶ。
         *
         * @param log つながり方の変化を扱えなかったときと、登録を解除できなかったときに書く
         * @throws ConnectivityLevelsException 使えない
         */
        fun load(log: (String) -> Unit): WindowsConnectivityLevels = linked { WindowsConnectivityLevels(Iphlpapi(), log) }
    }
}

/** ネイティブの関数を使う [block] を走らせる。DLL を読み込めない・関数を呼べないときは [ConnectivityLevelsException] にする。 */
private fun <T> linked(block: () -> T): T =
    try {
        block()
    } catch (e: IllegalArgumentException) {
        // DLL を読み込めない、または関数を探せない、関数や構造体のレイアウトを組めない
        throw ConnectivityLevelsException(describeThrowable(e))
    } catch (e: UnsupportedOperationException) {
        // この JVM がネイティブの関数の呼び出しに対応していない
        throw ConnectivityLevelsException(describeThrowable(e))
    } catch (e: IllegalCallerException) {
        // ネイティブの関数の呼び出しが許されていない
        throw ConnectivityLevelsException(describeIllegalCaller(e))
    }

private fun failure(function: String, status: Int): String = "$function が失敗した（$status）"

/**
 * `NotifyNetworkConnectivityHintChange` に渡すコールバック。Windows のスレッドで呼ばれ、つながり方を [onLevel] に渡す。
 *
 * ネイティブの関数から呼ばれるので、例外を外へ出すと JVM が落ちる。[onLevel] の例外は [log] に書き、[log] も失敗したら標準エラーへ出す。
 */
internal class ConnectivityHintCallback(private val onLevel: (level: Int) -> Unit, private val log: (String) -> Unit) {
    /**
     * `VOID (PVOID CallerContext, NL_NETWORK_CONNECTIVITY_HINT ConnectivityHint)`。構造体は値で渡り、[connectivityHint] は、
     * 呼ばれているあいだだけ読める。
     */
    fun onConnectivityHintChange(callerContext: MemorySegment, connectivityHint: MemorySegment) {
        try {
            onLevel(connectivityHint.get(JAVA_INT, CONNECTIVITY_LEVEL_OFFSET))
        } catch (e: Throwable) {
            reportFailure(e)
        }
    }

    private fun reportFailure(cause: Throwable) {
        try {
            log("ネットワークのつながり方の変化を扱えなかった: ${describeThrowable(cause)}")
        } catch (e: Throwable) {
            System.err.println("ネットワークのつながり方の変化を扱えなかったことを、ログに書けなかった: ${describeThrowable(e)}")
        }
    }
}

/** `iphlpapi` の関数を呼ぶ。作るときに DLL を読み込み、関数を探して呼び出せるようにする。 */
private class Iphlpapi {
    private val linker = Linker.nativeLinker()
    private val library = SymbolLookup.libraryLookup(IPHLPAPI, Arena.global())

    /** `DWORD NotifyNetworkConnectivityHintChange(PNETWORK_CONNECTIVITY_HINT_CHANGE_CALLBACK, PVOID, BOOLEAN, PHANDLE)`。 */
    private val notifyNetworkConnectivityHintChange = downcall(
        NOTIFY_NETWORK_CONNECTIVITY_HINT_CHANGE,
        FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_BYTE, ADDRESS),
    )

    /** `DWORD CancelMibChangeNotify2(HANDLE)`。 */
    private val cancelMibChangeNotify2 = downcall(CANCEL_MIB_CHANGE_NOTIFY2, FunctionDescriptor.of(JAVA_INT, ADDRESS))

    /** [ConnectivityHintCallback.onConnectivityHintChange]。 */
    private val onConnectivityHintChange: MethodHandle = MethodHandles.lookup().findVirtual(
        ConnectivityHintCallback::class.java,
        ConnectivityHintCallback::onConnectivityHintChange.name,
        MethodType.methodType(Void.TYPE, MemorySegment::class.java, MemorySegment::class.java),
    )

    private fun downcall(name: String, descriptor: FunctionDescriptor): MethodHandle =
        library.find(name)
            .orElseThrow { IllegalArgumentException("$name が見つからない") }
            .let { linker.downcallHandle(it, descriptor) }

    /**
     * [callback] を [arena] の中に置いて `NotifyNetworkConnectivityHintChange` で登録し、登録のハンドルを返す。
     * 登録した時点のつながり方でも、最初に 1 回呼ばせる（`InitialNotification`）。`CallerContext` には null を渡す。
     */
    fun notifyConnectivityHintChange(arena: Arena, callback: ConnectivityHintCallback): MemorySegment {
        val stub = linker.upcallStub(
            onConnectivityHintChange.bindTo(callback),
            FunctionDescriptor.ofVoid(ADDRESS, CONNECTIVITY_HINT),
            arena,
        )
        val handle = arena.allocate(ADDRESS)
        val status = notifyNetworkConnectivityHintChange.invoke(stub, MemorySegment.NULL, TRUE, handle) as Int
        if (status != NO_ERROR) throw ConnectivityLevelsException(failure(NOTIFY_NETWORK_CONNECTIVITY_HINT_CHANGE, status))
        return handle.get(ADDRESS, 0)
    }

    /** 登録 [handle] を `CancelMibChangeNotify2` で解除し、戻り値を返す。 */
    fun cancelNotification(handle: MemorySegment): Int = cancelMibChangeNotify2.invoke(handle) as Int
}

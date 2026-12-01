package com.thegaultfamily.openbotglasses

import com.macedonga.visor.kit.protocol.LayoutBox
import com.macedonga.visor.kit.protocol.LayoutEnd
import com.macedonga.visor.kit.protocol.InputAction
import com.macedonga.visor.kit.protocol.LayoutIconName
import kotlinx.coroutines.*

/** A display visit survives redraws, but never a dismissal. Only wearer input extends it. */
internal class DisplaySession(private val scope: CoroutineScope, private val onTimeout: suspend () -> Unit) {
    var visible = false; private set
    var revision = 0L; private set
    private var timer: Job? = null
    private var paintedRevision = -1L
    private var current = emptyMap<String, suspend () -> Unit>()
    private var pending = emptyMap<String, suspend () -> Unit>()
    fun open(): Long {
        if (!visible) { visible = true; revision++; touch() }
        return revision
    }
    /** A new response gets a full reading window, even when the processing view is almost expired. */
    fun responseArrived(): Long {
        val visit=open()
        touch()
        return visit
    }
    fun touch() {
        if (!visible) return
        timer?.cancel()
        timer = scope.launch { delay(20_000); timer = null; onTimeout() }
    }
    fun stage(actions: Map<String, suspend () -> Unit>) { pending = actions.toMap() }
    fun commit(visit: Long) {
        if (visible && revision == visit) {
            current = pending; pending = emptyMap()
            // A cold toolkit start must not consume the wearer's reading time. Redraws do not extend it.
            if (paintedRevision != visit) { paintedRevision = visit; touch() }
        }
    }
    fun rollback() { pending = emptyMap() }
    fun hasAction(id:String):Boolean = id in pending || id in current
    fun take(id: String): (suspend () -> Unit)? {
        val action = pending[id] ?: current[id] ?: return null
        current = current - id; pending = pending - id
        touch()
        return action
    }
    fun externallyClosed(showing: Boolean, reason: LayoutEnd?): Boolean {
        // Initial state snapshots and echoes of our own close must not erase a newer visit.
        return !showing && reason != null && reason != LayoutEnd.CLOSED
    }
    fun hide() {
        visible = false; revision++; timer?.cancel(); timer = null
        current = emptyMap(); pending = emptyMap()
    }
}

internal fun LayoutBox.responseActions(done: String, answer: String? = null) {
    buttons {
        button(done, "Dismiss") { primary = true; icon = LayoutIconName.X }
        if (answer != null) button(answer, "Answer question") { icon = LayoutIconName.PENCIL_SQUARE }
    }
}

/** Vertical gestures page text; horizontal gestures navigate actions for pending questions. */
internal fun readerPage(current: Int, count: Int, action: InputAction): Int = when(action) {
    InputAction.NAV_DOWN -> (current+1).coerceAtMost(count-1)
    InputAction.NAV_UP -> (current-1).coerceAtLeast(0)
    else -> current
}

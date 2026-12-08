package kr.snu.etlassistant.etl

import android.content.Context
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A review belongs to one call. Nothing is approved by model text. [Request.origin] is the Codex thread of the calling turn
 * (null if unknown). Several conversations can answer at once (2026-11-27), so turn boundaries cancel only their own requests.
 * 2026-12-08 (user decision): leaving the chat screen no longer denies. While no screen is attached the request is shown as a
 * notification ([notices]) whose buttons carry a one-time secret for that request only; either place can answer within 5 minutes.
 */
class WriteApprovalGate(private val timeoutMillis: Long = TIMEOUT_MS) {
    data class Request(val id: String, val operation: String, val details: String, val destructive: Boolean, val origin: String? = null,
                       val items: List<Item> = emptyList())
    /** 목록 확인(일괄 추가)의 한 줄. [selectable]이 아니면 고를 수 없다(형식 오류). [checked]는 처음 체크 상태. */
    data class Item(val text: String, val checked: Boolean, val selectable: Boolean)
    /** A pending request plus the answer key only its notification buttons carry. */
    data class Notice(val request: Request, val secret: String)
    class Denied : Exception("변경을 승인하지 않아 실행하지 않았어요. 다시 실행하려면 사용자가 새로 요청해야 해요.")
    private class Waiting(val request: Request, val secret: String, val deadline: Long) {
        val done = CountDownLatch(1)
        var approved = false
        /** 사용자가 고른 줄(목록 확인). null이면 처음 체크된 줄([Item.checked]). */
        var selected: Set<Int>? = null
    }
    private val lock = Any()
    private var host: String? = null
    private val waiting = linkedMapOf<String, Waiting>()
    val listeners = CopyOnWriteArraySet<() -> Unit>()
    private fun changed() = listeners.forEach { runCatching { it() } }

    /** A new screen shows pending requests itself; an older screen's dialogs stop being able to answer (host id changes). */
    fun attachHost(): String {
        val id = UUID.randomUUID().toString()
        synchronized(lock) { host = id }
        changed()
        return id
    }

    /** Pending requests keep waiting and move to notifications. */
    fun detachHost(id: String) {
        synchronized(lock) {
            if (host != id) return
            host = null
        }
        changed()
    }

    fun cancelAll() {
        synchronized(lock) { cancelLocked() }
        changed()
    }

    private fun cancelLocked() {
        waiting.values.forEach { it.approved = false; it.done.countDown() }
        waiting.clear()
    }

    /** One turn began or ended: deny that thread's requests, and requests whose thread is unknown. */
    fun cancelOrigin(origin: String?) {
        val any = synchronized(lock) {
            val hit = waiting.values.filter { it.request.origin == null || it.request.origin == origin }
            hit.forEach { it.approved = false; it.done.countDown(); waiting.remove(it.request.id) }
            hit.isNotEmpty()
        }
        if (any) changed()
    }

    /**
     * Automatic additions run under the gate lock but no longer need the chat screen (2026-12-08): a turn keeps running after
     * the user leaves the screen, and denying its final add lost the user's request. Budget/mode checks stay in [action].
     */
    fun <T> executeAutomatic(action: () -> T): T = synchronized(lock) { action() }

    fun pending(): List<Request> = synchronized(lock) { waiting.values.filter { it.done.count != 0L }.map { it.request } }

    /** Requests to show as notifications: only while no chat screen is attached to show the dialog. */
    fun notices(): List<Notice> = synchronized(lock) {
        if (host != null) emptyList() else waiting.values.filter { it.done.count != 0L }.map { Notice(it.request, it.secret) }
    }

    /** In-app dialog: only the current screen's host id. Stale dialogs, another host's token, and repeated answers fail. */
    fun decide(hostId: String, requestId: String, approved: Boolean, selected: Set<Int>? = null): Boolean =
        resolve(requestId, approved, selected) { host == hostId }

    /** Notification button: only the secret minted for this request, once. */
    fun decideFromNotification(requestId: String, secret: String, approved: Boolean): Boolean =
        resolve(requestId, approved, null) { MessageDigest.isEqual(it.secret.toByteArray(), secret.toByteArray()) }

    private fun resolve(requestId: String, approved: Boolean, selected: Set<Int>?, allowed: (Waiting) -> Boolean): Boolean {
        val accepted = synchronized(lock) {
            val w = waiting[requestId]
            if (w == null || w.done.count == 0L || !allowed(w)) false
            else {
                w.approved = approved && System.nanoTime() < w.deadline
                w.selected = selected
                w.done.countDown()
                true
            }
        }
        if (accepted) changed()
        return accepted
    }

    /** The approved immutable preview and this closure are bound in app memory, never supplied as a tool token. */
    fun <T> execute(operation: String, details: String, destructive: Boolean = false, origin: String? = null, action: () -> T): T =
        review(operation, details, destructive, origin, emptyList()) { action() }

    /** [execute]에 목록을 붙인 것: [action]은 고른 줄 번호(넣을 수 있는 줄만)를 받는다. 알림의 [허용]은 처음 체크된 줄. */
    fun <T> review(operation: String, details: String, destructive: Boolean, origin: String?, items: List<Item>, action: (Set<Int>) -> T): T {
        val w = synchronized(lock) {
            val request = Request(UUID.randomUUID().toString(), operation, details, destructive, origin, items)
            Waiting(request, UUID.randomUUID().toString(), System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis))
                .also { waiting[request.id] = it }
        }
        changed()
        try {
            val answered = try { w.done.await(timeoutMillis, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
            // Keep turn cancellation atomic with the short local write.
            return synchronized(lock) {
                if (!answered || !w.approved || waiting[w.request.id] !== w || System.nanoTime() >= w.deadline) throw Denied()
                waiting.remove(w.request.id)
                val picked = w.selected ?: items.indices.filter { items[it].checked }.toSet()
                action(picked.filter { it in items.indices && items[it].selectable }.toSet())
            }
        } finally {
            synchronized(lock) { waiting.remove(w.request.id) }
            changed()
        }
    }

    companion object {
        /** Codex's MCP `tool_timeout_sec` (EtlService) must stay above this. */
        const val TIMEOUT_MS = 300_000L
    }
}

/** The chat screen's dialog or the [WriteConfirmNotifier] notification answers these requests; tool callers only create requests. */
object AiWriteApproval {
    private val gate = WriteApprovalGate()
    private val budget = WriteTurnBudget()
    val listeners get() = gate.listeners
    fun attachHost() = gate.attachHost()
    fun detachHost(id: String) = gate.detachHost(id)
    /** A turn of thread [origin] starts or ends. Other conversations' pending reviews stay open. */
    fun beginTurn(origin: String) { gate.cancelOrigin(origin); budget.beginTurn(origin) }
    fun endTurn(origin: String?) { gate.cancelOrigin(origin); if (origin != null) budget.endTurn(origin) }
    /** Deny only [origin]'s pending reviews (the user stopped that answer). */
    fun cancelFor(origin: String?) = gate.cancelOrigin(origin)
    /** Session teardown: deny everything. */
    fun cancelAll() { gate.cancelAll(); budget.endAll() }
    fun pending() = gate.pending()
    fun decide(hostId: String, requestId: String, approved: Boolean, selected: Set<Int>? = null) = gate.decide(hostId, requestId, approved, selected)
    fun decideFromNotification(requestId: String, secret: String, approved: Boolean) = gate.decideFromNotification(requestId, secret, approved)
    fun notices() = gate.notices()
    fun <T> execute(context: Context, scope: WriteScope, kind: WriteKind, operation: String, details: String, action: () -> T): T {
        WriteConfirmNotifier.install(context)
        val settings = WritePolicySettings(context)
        return runner.run(scope, kind, settings::mode, kr.snu.etlassistant.mcp.ToolOrigin.current(), operation, details, action)
    }
    /** 목록 확인(일괄 추가): 끔이 아니면 모드와 관계없이 늘 묻고 자동 한도에 세지 않는다. */
    fun <T> review(context: Context, scope: WriteScope, operation: String, details: String, items: List<WriteApprovalGate.Item>, action: (Set<Int>) -> T): T {
        WriteConfirmNotifier.install(context)
        val settings = WritePolicySettings(context)
        return runner.review(scope, settings::mode, kr.snu.etlassistant.mcp.ToolOrigin.current(), operation, details, items, action)
    }
    private val runner = WriteRunner(gate, budget)
}

/** [AiWriteApproval.execute]의 판정·실행 순서(Context 없이 시험할 수 있게 뺐다). [modeOf]는 실행 직전에 다시 읽는다. */
internal class WriteRunner(private val gate: WriteApprovalGate, private val budget: WriteTurnBudget) {
    private fun requireEnabled(scope: WriteScope, modeOf: (WriteScope) -> WriteMode) {
        if (modeOf(scope) == WriteMode.OFF) throw EtlException("설정에서 비서의 ${scope.label} 변경이 꺼져 있어요")
    }

    fun <T> run(scope: WriteScope, kind: WriteKind, modeOf: (WriteScope) -> WriteMode, origin: String?,
                operation: String, details: String, action: () -> T): T = try {
        val checkedAction = {
            // Settings may have changed while a confirmation was open.
            requireEnabled(scope, modeOf)
            action()
        }
        val mode = modeOf(scope)
        if (WritePolicy.direct(scope, kind, mode)) {
            // A new user-requested phone-local file: no dialog, no foreground host, no automatic budget (2026-11-28).
            checkedAction()
        } else {
            val permit = budget.claim(mode, kind, origin ?: "")
            when (permit.decision) {
                WritePolicy.Decision.DENY -> { requireEnabled(scope, modeOf); throw EtlException("변경이 취소되었어요") }
                WritePolicy.Decision.ASK -> gate.execute(operation, details, destructive = kind != WriteKind.ADD, origin = origin, action = checkedAction)
                WritePolicy.Decision.AUTO -> gate.executeAutomatic {
                    if (!budget.isCurrent(permit) || modeOf(scope) != WriteMode.AUTO_ADD) throw WriteApprovalGate.Denied()
                    checkedAction()
                }
            }
        }
    } catch (e: WriteApprovalGate.Denied) {
        throw EtlException(e.message ?: "변경이 취소되었어요")
    }

    /** 목록 확인: 사용자가 목록을 직접 보므로 [budget]을 쓰지 않는다. 끔은 묻기 전과 넣기 직전에 거절. */
    fun <T> review(scope: WriteScope, modeOf: (WriteScope) -> WriteMode, origin: String?, operation: String, details: String,
                   items: List<WriteApprovalGate.Item>, action: (Set<Int>) -> T): T = try {
        requireEnabled(scope, modeOf)
        gate.review(operation, details, false, origin, items) { picked -> requireEnabled(scope, modeOf); action(picked) }
    } catch (e: WriteApprovalGate.Denied) {
        throw EtlException(e.message ?: "변경이 취소되었어요")
    }
}

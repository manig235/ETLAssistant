package kr.snu.youngmini.desktop

import kr.snu.etlassistant.codex.AppServerClient
import kr.snu.etlassistant.codex.ModelCatalog
import kr.snu.etlassistant.etl.NoticeSummaries
import kr.snu.etlassistant.etl.NoticeSummary
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 일정 공지 알림의 AI 요약(2026-12-07, Android `notify/NoticeAiSummary`와 같은 설정·요청 순서). 사용자가 동의했을 때만,
 * eTL 확인에서 새 일정 공지가 있을 때만 **채팅과 별개의** app-server를 잠깐 띄워 한 턴으로 요약하고 바로 내린다.
 *
 * - 채팅 인스턴스([DesktopEngine])에는 eTL MCP·쓰기 도구가 붙어 있어 신뢰할 수 없는 공지 본문을 그 앞에 두지 않는다.
 *   별도 CODEX_HOME(`codex-summary-home`)·빈 작업 폴더·MCP 없는 설정([config]). 로그인 갱신만 채팅과 같은 [DesktopAuth]로 직렬화한다.
 * - ephemeral 스레드, 기본 지침 교체(`baseInstructions`), 실행 환경 없음(`environments: []`), 승인 없음·읽기 전용, outputSchema(엄격 JSON).
 *   턴 중에 메시지·추론 말고 다른 항목이나 서버 요청이 오면 결과를 버린다. 답은 [NoticeSummaries.parseAi]가 다시 검증한다.
 * - 전체 [TOTAL_MS] 상한, 동시에 하나, 실패하면 빈 결과(호출한 쪽이 기기 안 추출로 알린다). 공지 내용·답은 어디에도 기록하지 않는다.
 */
class NoticeAi(
    private val paths: AppPaths,
    private val auth: DesktopAuth,
    private val binary: () -> File = { DesktopRuntime.ensure(paths) {} },
    /** 시험용: 로그인 없이 가짜 모델 공급자를 붙인다. */
    private val login: Boolean = true,
    private val configText: (String) -> String = { it },
) {
    private val running = AtomicBoolean(false)

    /** 동의했고 ChatGPT 로그인이 있는가(Windows에는 API 키 방식·가상 eTL이 없다). */
    fun available(consent: Boolean) = consent && auth.hasLogin()

    /** 블로킹(IO 스레드에서). 실패·시간 초과·이미 도는 중이면 빈 맵. */
    fun summarize(items: List<NoticeSummaries.Input>): Map<Long, NoticeSummary> {
        val pick = items.take(NoticeSummaries.MAX_PER_CHECK)
        if (pick.isEmpty() || !running.compareAndSet(false, true)) return emptyMap()
        val started = System.nanoTime()
        fun leftMs() = TOTAL_MS - (System.nanoTime() - started) / 1_000_000
        fun leftSec() = (leftMs() / 1000).coerceAtLeast(1)
        var child: Process? = null
        var client: AppServerClient? = null
        try {
            val credentials = if (login) auth.credentials() ?: return emptyMap() else null
            val home = File(paths.root, "codex-summary-home").apply { mkdirs() }
            val workspace = File(paths.root, "summary-workspace").apply { mkdirs() }
            atomicWrite(File(home, "config.toml"), configText(config()).toByteArray())
            val p = DesktopEngine.appServer(binary(), home, workspace).start()
            child = p
            // stderr에는 서버가 준 글이 섞일 수 있어 기록하지 않고 비우기만 한다.
            Thread({ p.errorStream.use { input -> val buf = ByteArray(8192); while (input.read(buf) >= 0) {} } }, "youngmini-summary-stderr").apply { isDaemon = true }.start()
            val answer = CompletableFuture<String?>()
            val lastText = AtomicReference<String?>(null)
            val violation = AtomicBoolean(false)
            val c = AppServerClient(p,
                onNotification = { method, params ->
                    when (method) {
                        "item/started", "item/completed" -> {
                            val item = params.optJSONObject("item")
                            val type = item?.optString("type").orEmpty()
                            if (type !in ALLOWED_ITEMS) { violation.set(true); answer.complete(null) }
                            else if (method == "item/completed" && type == "agentMessage") lastText.set(item?.optString("text"))
                        }
                        "turn/completed" -> answer.complete(if (params.optJSONObject("turn")?.optString("status") == "completed") lastText.get() else null)
                        "error" -> if (!params.optBoolean("willRetry", false)) answer.complete(null)
                    }
                },
                // 승인 요청 같은 서버 요청은 요약 턴에서 오면 안 된다(클라이언트가 이미 거절한다). 결과를 버린다.
                onServerRequest = { _, _ -> violation.set(true); answer.complete(null) },
                refreshChatGptTokens = { params, reply ->
                    Thread({
                        reply(if (!login) null else runCatching { auth.credentials(true, params.opt("previousAccountId") as? String)?.externalParams() }.getOrNull())
                    }, "youngmini-summary-auth").apply { isDaemon = true }.start()
                },
                onClosed = { answer.complete(null) })
            client = c
            c.start()
            c.request("initialize", JSONObject()
                .put("clientInfo", JSONObject().put("name", "youngmini_windows_summary").put("title", "영민이").put("version", "0.1.0"))
                .put("capabilities", JSONObject().put("experimentalApi", true)), leftSec())
            c.notify("initialized")
            credentials?.let { c.request("account/login/start", it.externalParams().put("type", "chatgptAuthTokens"), leftSec()) }
            val models = runCatching { ModelCatalog.parse(c.request("model/list", JSONObject(), leftSec())) }.getOrDefault(emptyList())
            val model = models.firstOrNull { it.isDefault } ?: models.firstOrNull()
            val start = JSONObject().put("cwd", workspace.path)
                .put("approvalPolicy", "never").put("sandbox", "read-only").put("ephemeral", true)
                .put("baseInstructions", NoticeSummaries.INSTRUCTIONS)
                .put("environments", JSONArray())
            model?.let { start.put("model", it.model) }
            val thread = c.request("thread/start", start, leftSec()).optJSONObject("thread")?.optString("id")?.takeIf { it.isNotEmpty() }
                ?: return emptyMap()
            val turn = JSONObject().put("threadId", thread)
                .put("input", JSONArray().put(JSONObject().put("type", "text").put("text", NoticeSummaries.prompt(pick)).put("text_elements", JSONArray())))
                .put("outputSchema", NoticeSummaries.outputSchema())
            NoticeSummaries.pickEffort(model?.efforts?.map { it.effort }.orEmpty())?.let { turn.put("effort", it) }
            c.request("turn/start", turn, leftSec())
            val text = answer.get(leftMs().coerceAtLeast(1), TimeUnit.MILLISECONDS)
            if (violation.get()) return emptyMap()
            return NoticeSummaries.parseAi(text, pick.map { it.id }.toSet())
        } catch (_: TimeoutException) {
            return emptyMap()
        } catch (_: Exception) {
            return emptyMap()
        } finally {
            client?.close()
            child?.let { p ->
                runCatching { p.toHandle().descendants().forEach { it.destroy() } } // code-mode host
                p.destroy()
                runCatching { if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroyForcibly() }
            }
            running.set(false)
        }
    }

    companion object {
        const val TOTAL_MS = 90_000L
        private val ALLOWED_ITEMS = setOf("userMessage", "agentMessage", "reasoning")

        /** Android `CodexConfig.summaryToml`과 같은 내용: MCP 서버 없음, 도구가 되는 기능은 모두 끔. */
        fun config() = buildString {
            appendLine("web_search = \"disabled\"")
            appendLine("cli_auth_credentials_store = \"ephemeral\"")
            appendLine("[features]")
            // sleep_tool: Android 설정에 없는 한 줄. 요약 턴에 쓸 일이 없고 켜 두면 모델이 90초 상한까지 잠들 수 있다.
            listOf("apps", "plugins", "shell_tool", "unified_exec", "view_image", "multi_agent", "goals", "image_generation", "memories", "sleep_tool")
                .forEach { appendLine("$it = false") }
            appendLine("[tools.experimental_request_user_input]")
            appendLine("enabled = false")
            appendLine("[tools.update_plan]")
            appendLine("enabled = false")
            appendLine("[skills]")
            appendLine("include_instructions = false")
            appendLine("[skills.bundled]")
            appendLine("enabled = false")
            appendLine("[shell_environment_policy]")
            appendLine("inherit = \"none\"")
            appendLine("[analytics]")
            appendLine("enabled = false")
            appendLine("[feedback]")
            appendLine("enabled = false")
            appendLine("[otel]")
            appendLine("metrics_exporter = \"none\"")
        }
    }
}

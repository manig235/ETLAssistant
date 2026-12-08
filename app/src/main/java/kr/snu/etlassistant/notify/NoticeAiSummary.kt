package kr.snu.etlassistant.notify

import android.content.Context
import kr.snu.etlassistant.codex.AppServerClient
import kr.snu.etlassistant.codex.AppSettings
import kr.snu.etlassistant.codex.CodexSession
import kr.snu.etlassistant.codex.ModelCatalog
import kr.snu.etlassistant.etl.ChatGptSecretStore
import kr.snu.etlassistant.etl.DemoMode
import kr.snu.etlassistant.etl.NoticeSummaries
import kr.snu.etlassistant.etl.NoticeSummary
import kr.snu.etlassistant.phase0.CodexRunner
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 일정 공지 알림의 AI 요약(2026-12-07, 사용자가 동의했을 때만). 주기 확인 작업([NotifyRunner])의 eTL 전체 조회이 새 일정 공지를 알리기 직전에만
 * Codex app-server를 **따로 하나** 잠깐 띄워 한 턴으로 요약하고 바로 내린다. 평소 확인은 지금처럼 Codex 없이 돈다.
 *
 * - 채팅 세션([CodexSession])과 섞지 않는다: 채팅 인스턴스에는 eTL MCP·쓰기 도구가 붙어 있어서 공지 본문(신뢰할 수 없는 데이터)을
 *   그 앞에 두면 안 된다. 그래서 채팅이 떠 있어도 쓰지 않고, 채팅의 시작·멈춤([kr.snu.etlassistant.codex.IdleStop])도 건드리지 않는다.
 *   별도 CODEX_HOME(`codex-summary-home`)·빈 작업 폴더·도구 없는 설정([kr.snu.etlassistant.etl.CodexConfig.summaryToml]).
 * - 스레드는 ephemeral, 기본 지침을 요약 지침으로 바꾸고(`baseInstructions`), 실행 환경 없음(`environments: []`), 승인 없음·읽기 전용,
 *   답은 outputSchema(엄격 JSON)로 받아 [NoticeSummaries.parseAi]가 다시 검증한다(모양이 틀리면 전부 버림).
 * - 턴 중에 메시지·추론 말고 다른 항목(도구 호출 등)이나 서버 요청(승인 등)이 오면 그 자리에서 버리고 기기 안 추출로 간다.
 * - 전체 [TOTAL_MS] 안에 끝나지 않거나, 로그인이 없거나, 네트워크가 막혔거나(절전·삼성 얼림), 한도에 걸리면 빈 결과(기기 안 추출).
 * - 로그에는 개수·결과 분류만 남기고 공지 내용·답은 남기지 않는다.
 */
object NoticeAiSummary {
    /** 첫 실행 안내·설정·묻는 창이 함께 쓰는 문구. */
    const val TITLE = "공지 알림 AI 요약"
    const val DESC = "시험·과제·보강 같은 일정 공지가 오면 비서가 일시·장소·준비물을 짧게 정리해 알려줘요. " +
        "공지 내용이 내 ChatGPT 계정으로 OpenAI에 전달되고 ChatGPT 사용량이 조금 들어요. 끄면 폰 안에서 찾은 일시·장소만 보여 줘요."
    /** AI 단계 전체 시간 상한(프로세스 시작부터 답까지). */
    private const val TOTAL_MS = 90_000L
    private val ALLOWED_ITEMS = setOf("userMessage", "agentMessage", "reasoning")
    private val running = AtomicBoolean(false)

    /** 동의했고, ChatGPT로 로그인돼 있고, 가상 eTL·체험용 비서가 아닌가. */
    fun available(app: Context, settings: NotifySettings): Boolean = settings.aiNoticeSummary == true && runCatching {
        !DemoMode.active && !DemoMode.trial && AppSettings.authMode == AppSettings.AUTH_CHATGPT && ChatGptSecretStore(app).has()
    }.getOrDefault(false)

    /** [items](앞 [NoticeSummaries.MAX_PER_CHECK]개)를 요약한다. 실패·시간 초과·이미 다른 요약이 도는 중이면 빈 맵. 블로킹(작업 스레드에서). */
    fun summarize(app: Context, items: List<AnnouncementItem>): Map<Long, NoticeSummary> {
        val pick = items.take(NoticeSummaries.MAX_PER_CHECK)
        if (pick.isEmpty() || !running.compareAndSet(false, true)) return emptyMap()
        val started = System.nanoTime()
        fun leftMs() = TOTAL_MS - (System.nanoTime() - started) / 1_000_000
        fun leftSec() = (leftMs() / 1000).coerceAtLeast(1)
        var proc: Process? = null
        var client: AppServerClient? = null
        try {
            val credentials = CodexSession.chatGptCredentials() ?: return emptyMap()
            val prep = CodexRunner.prepare(
                CodexRunner.appServerArgs(),
                CodexRunner.Options(useProxy = true, setSslCertFile = true, dangerFullAccess = false, summary = true),
                "공지 요약",
            ) ?: return emptyMap()
            val p = prep.pb.start()
            proc = p
            CodexRunner.pump(p.errorStream, "sum-err")
            val answer = CompletableFuture<String?>()
            val lastText = AtomicReference<String?>(null)
            val violation = AtomicBoolean(false)
            val c = AppServerClient(
                p,
                onNotification = { method, params ->
                    when (method) {
                        "item/started", "item/completed" -> {
                            val item = params.optJSONObject("item")
                            val type = item?.optString("type").orEmpty()
                            if (type !in ALLOWED_ITEMS) {
                                violation.set(true)
                                answer.complete(null)
                            } else if (method == "item/completed" && type == "agentMessage") lastText.set(item?.optString("text"))
                        }
                        "turn/completed" -> answer.complete(if (params.optJSONObject("turn")?.optString("status") == "completed") lastText.get() else null)
                        "error" -> if (!params.optBoolean("willRetry", false)) answer.complete(null)
                    }
                },
                // 승인 요청 등 서버 요청은 클라이언트가 이미 거절한다. 요약 턴에서는 오면 안 되는 것이라 결과를 버린다.
                onServerRequest = { _, _ ->
                    violation.set(true)
                    answer.complete(null)
                },
                refreshChatGptTokens = { params, reply ->
                    Thread({
                        val previous = params.optString("previousAccountId").takeIf { it.isNotBlank() && it != "null" }
                        reply(runCatching { CodexSession.chatGptCredentials(forceRefresh = true, previousAccountId = previous)?.externalParams() }.getOrNull())
                    }, "summary-auth").apply { isDaemon = true }.start()
                },
                onClosed = { answer.complete(null) },
            )
            client = c
            c.start()
            c.request("initialize", JSONObject()
                .put("clientInfo", JSONObject().put("name", "etl-android-summary").put("title", "영민이").put("version", "0.1.0"))
                .put("capabilities", JSONObject().put("experimentalApi", true)), leftSec())
            c.notify("initialized")
            c.request("account/login/start", credentials.externalParams().put("type", "chatgptAuthTokens"), leftSec())
            val models = runCatching { ModelCatalog.parse(c.request("model/list", JSONObject(), leftSec())) }.getOrDefault(emptyList())
            val model = models.firstOrNull { it.isDefault } ?: models.firstOrNull()
            val start = JSONObject().put("cwd", prep.workspace.path)
                .put("approvalPolicy", "never").put("sandbox", "read-only").put("ephemeral", true)
                .put("baseInstructions", NoticeSummaries.INSTRUCTIONS)
                .put("environments", JSONArray())
            model?.let { start.put("model", it.model) }
            val thread = c.request("thread/start", start, leftSec()).optJSONObject("thread")?.optString("id")?.takeIf { it.isNotEmpty() }
                ?: return emptyMap()
            val inputs = pick.map { NoticeSummaries.Input(it.id, it.courseName, it.title, it.postedAt, it.text) }
            val turn = JSONObject().put("threadId", thread)
                .put("input", JSONArray().put(JSONObject().put("type", "text").put("text", NoticeSummaries.prompt(inputs))))
                .put("outputSchema", NoticeSummaries.outputSchema())
            NoticeSummaries.pickEffort(model?.efforts?.map { it.effort }.orEmpty())?.let { turn.put("effort", it) }
            c.request("turn/start", turn, leftSec())
            val text = answer.get(leftMs().coerceAtLeast(1), TimeUnit.MILLISECONDS)
            if (violation.get()) {
                log("요약 버림: 도구 호출·서버 요청이 와서 기기 안 요약으로")
                return emptyMap()
            }
            return NoticeSummaries.parseAi(text, pick.map { it.id }.toSet()).also {
                log("요약: 공지 ${pick.size}개 중 ${it.size}개, ${(System.nanoTime() - started) / 1_000_000}ms")
            }
        } catch (e: java.util.concurrent.TimeoutException) {
            log("요약 시간 초과(${TOTAL_MS / 1000}초): 기기 안 요약으로")
            return emptyMap()
        } catch (e: Exception) {
            // 메시지에는 서버가 돌려준 글이 들어 있을 수 있어 클래스 이름만 남긴다.
            log("요약 실패: ${e.javaClass.simpleName}")
            return emptyMap()
        } finally {
            client?.close()
            proc?.let { p ->
                p.destroy()
                runCatching { if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroyForcibly() }
            }
            running.set(false)
        }
    }

    private fun log(msg: String) {
        runCatching { CodexRunner.log.line("[notify] AI $msg") }
    }
}

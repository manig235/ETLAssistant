package kr.snu.youngmini.desktop

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kr.snu.etlassistant.codex.ModelChoice
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

/**
 * 이슈 #17: 로그인하지 않고 그냥 켜 둔 상태에서 15초마다 도는 확인이 같은 상태를 다시 내보내면
 * 백엔드가 매번 전체 상태를 Electron으로 보내고 Electron 메인 메모리가 늘었다(0.5.4 실측 70분 38.7→54.9MB).
 */
class IdleStateTest {
    private class Backend : ChatBackend {
        override var onNotification: (String, JSONObject) -> Unit = { _, _ -> }
        override var onClosed: () -> Unit = {}
        override val authWarning: String? = null
        override fun start(progress: (String) -> Unit) {}
        override fun loggedIn() = false
        override fun models() = emptyList<kr.snu.etlassistant.codex.ModelInfo>()
        override fun login(device: Boolean, prompt: (String, String?) -> Unit) {}
        override fun cancelLogin() {}
        override fun logout() {}
        override fun thread(saved: String?, choice: ModelChoice, instructions: String) = saved ?: "thread"
        override fun send(thread: String, text: String, choice: ModelChoice) = "turn"
        override fun interrupt(thread: String, turn: String) {}
        override fun close() {}
    }

    @Test fun idleTicksDoNotRepublishAnUnchangedState() = runBlocking {
        val root = Files.createTempDirectory("youngmini-idle-state").toFile()
        val app = AppController(AppPaths(root), backend = Backend())
        val emitted = AtomicInteger()
        var watcher: Job? = null
        try {
            withContext(Dispatchers.Main) { app.start() }
            withTimeout(5000) { app.state.first { it.ready } }
            delay(1000) // 시작 직후의 첫 확인이 끝나기를 기다린다.
            val settled = app.state.value
            watcher = launch(Dispatchers.Main) { app.state.collect { if (it !== settled) emitted.incrementAndGet() } }
            delay(16_500) // 15초 확인이 적어도 한 번 더 돈다.
            assertSame(settled, app.state.value)
            assertEquals(0, emitted.get())
        } finally {
            watcher?.cancel()
            withContext(Dispatchers.Main) { app.close() }
            root.deleteRecursively()
        }
    }
}

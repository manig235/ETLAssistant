package kr.snu.youngmini.desktop

import kr.snu.etlassistant.etl.CourseAssignments
import kr.snu.etlassistant.etl.EtlAuthException
import kr.snu.etlassistant.etl.EtlBackend
import kr.snu.etlassistant.etl.EtlClient
import kr.snu.etlassistant.etl.EtlException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class AcademicPollingTest {
    @Test fun hiddenFileTabDoesNotHideFailuresFromOtherEndpoints() = runBlocking {
        val root = Files.createTempDirectory("youngmini-file-poll").toFile()
        val app = AppController(AppPaths(root))
        val denied = AtomicInteger()
        val accessible = AtomicInteger()
        val oldBackend = EtlClient.demo
        val demo = object : EtlBackend {
            @Volatile var failAnnouncements = false
            @Volatile var expiredToken = false
            override fun get(pathAndQuery: String): Any = when {
                pathAndQuery == "/api/v1/users/self" -> JSONObject()
                pathAndQuery == CourseAssignments.COURSES_PATH -> JSONArray((1L..2L).map {
                    JSONObject().put("id", it).put("name", "과목 $it").put("term", JSONObject().put("name", "2026년 2학기"))
                })
                pathAndQuery.startsWith("/api/v1/courses/1/files?") -> {
                    denied.incrementAndGet()
                    throw EtlException("denied", "forbidden")
                }
                pathAndQuery.startsWith("/api/v1/courses/2/files?") -> {
                    accessible.incrementAndGet()
                    JSONArray()
                }
                pathAndQuery.startsWith("/api/v1/announcements?") && expiredToken ->
                    throw EtlAuthException("token expired")
                pathAndQuery.startsWith("/api/v1/announcements?") && failAnnouncements ->
                    throw EtlException("announcement failed", "http-403")
                else -> JSONArray()
            }
            override fun download(rawUrl: String, out: OutputStream, maxBytes: Long): EtlClient.Download =
                error("Unexpected download")
        }
        try {
            EtlClient.demo = demo
            withContext(Dispatchers.Main) { app.connectEtl(EtlClient.DEMO_TOKEN) }
            withTimeout(15_000) {
                while (accessible.get() == 0) {
                    check(app.state.value.error == null) { app.state.value.error.orEmpty() }
                    delay(10)
                }
            }
            assertEquals(1, denied.get())
            assertFalse(app.agenda.fileWatchDue(1))
            assertFalse(app.agenda.snapshot().has("syncError"))

            demo.failAnnouncements = true
            withTimeout(15_000) {
                while (!app.agenda.snapshot().has("syncError")) {
                    withContext(Dispatchers.Main) { app.refreshAcademic() }
                    delay(20)
                }
            }
            assertEquals(1, denied.get())
            assertTrue(accessible.get() >= 2)

            demo.expiredToken = true
            withTimeout(15_000) {
                while (!app.agenda.snapshot().optString("syncError").contains("토큰")) {
                    withContext(Dispatchers.Main) { app.refreshAcademic() }
                    delay(20)
                }
            }
            assertEquals(1, denied.get())
        } finally {
            withContext(Dispatchers.Main) { app.close() }
            EtlClient.demo = oldBackend
            root.deleteRecursively()
        }
    }

    @Test fun fileWatchDeferralIsPerCourseAndSurvivesRestart() {
        val root = Files.createTempDirectory("youngmini-file-watch").toFile()
        var now = 1_800_000_000_000L
        try {
            Agenda(root) { now }.deferFileWatch(1)
            val restored = Agenda(root) { now }
            assertFalse(restored.fileWatchDue(1))
            assertTrue(restored.fileWatchDue(2))
            now += java.time.Duration.ofDays(7).toMillis()
            assertTrue(restored.fileWatchDue(1))
            restored.deferFileWatch(1)
            restored.clearAcademic()
            assertTrue(restored.fileWatchDue(1))
        } finally { root.deleteRecursively() }
    }
}

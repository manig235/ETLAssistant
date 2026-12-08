package kr.snu.youngmini.desktop

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant

/** 이슈 #17: 마감 중복 방지 기록(`fired`)과 받은 알림이 끝없이 쌓이지 않고, 정리한 뒤에도 같은 알림이 다시 오지 않는다. */
class AgendaRetentionTest {
    private val day = 86_400_000L
    private fun fired(root: File) = JSONObject(File(root, "agenda.json").readText()).getJSONObject("fired")
    private fun notices(agenda: Agenda) = agenda.snapshot().getJSONArray("notices")

    @Test fun oldDeadlineKeysExpireWithoutRepeatingTheSameReminder() {
        val root = Files.createTempDirectory("youngmini-fired-retention").toFile()
        var now = 1_800_000_000_000L
        try {
            val agenda = Agenda(root) { now }
            val course = Course(10, "회로이론", "2026-2", true)
            agenda.savePersonal(JSONObject().put("title", "보고서").put("due", now + 3_600_000).put("reminders", JSONArray(listOf(10))))
            agenda.ingest(course, listOf(JSONObject().put("id", 20).put("name", "HW1").put("due_at", Instant.ofEpochMilli(now + 3_600_000).toString())), null)
            now += 55 * 60_000; agenda.tick()
            val sent = notices(agenda).length()
            assertTrue(sent >= 2)
            assertTrue(fired(root).length() > 0)

            // 마감 40일 뒤: 기록은 정리되고, 아직 남아 있는 미완료 항목(새로 받은 과제 포함)이 알림을 다시 만들지 않는다.
            now += 40 * day
            agenda.ingest(course, listOf(JSONObject().put("id", 20).put("name", "HW1").put("due_at", Instant.ofEpochMilli(now - 40 * day + 5 * 60_000).toString())), null)
            agenda.tick()
            assertEquals(sent, notices(agenda).length())
            assertEquals(0, fired(root).length())
            val restarted = Agenda(root) { now }
            restarted.tick()
            assertEquals(sent, notices(restarted).length())
            assertEquals(0, fired(root).length())
        } finally { root.deleteRecursively() }
    }

    @Test fun recentKeysAreKeptSoDeadlinesStillFireOnce() {
        val root = Files.createTempDirectory("youngmini-fired-recent").toFile()
        var now = 1_800_000_000_000L
        try {
            val agenda = Agenda(root) { now }
            agenda.savePersonal(JSONObject().put("title", "퀴즈").put("due", now + 3_600_000).put("reminders", JSONArray(listOf(10, 0))))
            now += 55 * 60_000; agenda.tick(); assertEquals(1, notices(agenda).length())
            now += 10 * day; agenda.tick()
            assertEquals(2, notices(agenda).length()) // 마감 시각(0분 전) 알림은 한 번 더 온다(놓친 일정).
            val kept = fired(root).length()
            assertEquals(2, kept)
            now += 1 * day; agenda.tick(); assertEquals(2, notices(agenda).length()); assertEquals(kept, fired(root).length())
        } finally { root.deleteRecursively() }
    }

    @Test fun deliveredNoticesExpireButUndeliveredOnesStay() {
        val root = Files.createTempDirectory("youngmini-notice-retention").toFile()
        var now = 1_800_000_000_000L
        try {
            val agenda = Agenda(root) { now }
            agenda.notice("announcements", "공지 · 회로이론", "오래된 공지")
            agenda.notice("announcements", "공지 · 회로이론", "보내지 못한 공지")
            agenda.acknowledge(notices(agenda).getJSONObject(0).getString("id")) // 보냈지만 읽지 않음
            now += 91 * day
            agenda.notice("changes", "새 과제 · 회로이론", "HW2")
            val bodies = (0 until notices(agenda).length()).map { notices(agenda).getJSONObject(it).getString("body") }
            assertEquals(listOf("보내지 못한 공지", "HW2"), bodies)
        } finally { root.deleteRecursively() }
    }
}

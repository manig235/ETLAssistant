package kr.snu.youngmini.desktop

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

/** 2026-11-30 사용자 결정: 성적 통계 저장·지우기는 확인 창 없이 바로, 내 마감·보강/휴강 추가는 한 턴 5개까지 자동(Android 기본값과 같음). */
class ScoreWriteTest {
    @Test fun scoreStatsWritesSkipTheConfirmationButScheduleWritesStillWait() {
        val root = Files.createTempDirectory("score-write").toFile()
        val paths = AppPaths(root)
        try {
            val agenda = Agenda(root)
            val materials = Materials(paths, SecretVault(paths.secrets))
            val school = SchoolFeatures(paths, materials, agenda)
            val approvals = LocalApprovals(timeoutMillis = 200)
            val tools = SchoolTools(materials, school, agenda, paths, approvals) { true }
            val descriptions = tools.specs().associate { it.getString("name") to it.getString("description") }
            assertTrue(DesktopEngine.INSTRUCTIONS.contains(SchoolTools.AUTO_ADD_GUIDANCE))
            for (name in listOf("my_deadline_add", "timetable_change_add")) {
                assertTrue(descriptions.getValue(name).contains(SchoolTools.AUTO_ADD_GUIDANCE))
            }
            for (name in listOf("score_stats_save", "score_stats_delete")) {
                assertTrue(descriptions.getValue(name).contains("화면 확인 없이"))
            }
            val ctx = ToolContexts().register("chat-1", Project.integrated)
            for (name in listOf("my_deadline_add", "timetable_change_add")) {
                val error = assertThrows(kr.snu.etlassistant.etl.EtlException::class.java) {
                    tools.call(name, JSONObject().put("id", 1), ctx)
                }
                assertEquals("새 항목을 추가할 때는 기존 항목 ID를 지정할 수 없어요", error.message)
            }
            val saved = tools.call("score_stats_save", JSONObject().put("course", "선형대수").put("title", "중간고사")
                .put("stats", JSONObject().put("mean", 62.0).put("min", 10.0).put("max", 98.0)).put("my_score", 71.0), ctx) as JSONObject
            assertTrue(saved.getBoolean("ok"))
            assertEquals(0, approvals.snapshot().length())
            assertEquals(1, school.scoreRows().length())
            val row = school.scoreRows().getJSONObject(0)
            assertTrue((tools.call("score_stats_delete", JSONObject().put("id", row.getString("id")), ctx) as JSONObject).getBoolean("ok"))
            assertEquals(0, school.scoreRows().length())
            // 끝난 대화에서는 성적 통계도 바꾸지 않는다.
            ctx.active = false
            assertThrows(kr.snu.etlassistant.etl.EtlException::class.java) {
                tools.call("score_stats_save", JSONObject().put("course", "선형대수").put("title", "기말고사").put("stats", JSONObject().put("mean", 50.0)), ctx)
            }
            ctx.active = true
            // 보강·휴강 추가는 한 턴에 5개까지 확인 없이, 그 다음은 확인 창을 기다리다 시간 초과로 취소된다.
            fun add() = tools.call("timetable_change_add", JSONObject().put("kind", "휴강").put("course", "선형대수").put("date", "2026-12-02"), ctx)
            repeat(5) { add() }
            assertEquals(5, school.changes().size)
            assertThrows(kr.snu.etlassistant.etl.EtlException::class.java) { add() }
            assertEquals(5, school.changes().size)
            // 새 턴은 한도를 다시 받는다.
            val next = ToolContexts().register("chat-1", Project.integrated)
            tools.call("timetable_change_add", JSONObject().put("kind", "휴강").put("course", "선형대수").put("date", "2026-12-03"), next)
            assertEquals(6, school.changes().size)
            // 삭제는 항상 확인.
            assertThrows(kr.snu.etlassistant.etl.EtlException::class.java) {
                tools.call("timetable_change_delete", JSONObject().put("id", school.changes().first().id), next)
            }
            assertEquals(6, school.changes().size)
        } finally { root.deleteRecursively() }
    }
}

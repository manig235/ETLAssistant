package kr.snu.etlassistant.etl

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class NoticeSummaryTest {
    /** 2026-11-20(금) 10:00 KST */
    private val posted: Instant = Instant.parse("2026-11-20T01:00:00Z")

    private fun local(title: String, text: String) = NoticeSummaries.local(title, text, posted)

    // ---- 기기 안 추출 --------------------------------------------------------

    @Test fun examNoticeGetsDateRoomScopeSupplies() {
        val s = local(
            "[자료구조] 중간고사 안내",
            "중간고사 일시: 11월 28일(금) 19:00~21:00\n장소: 301동 118호\n시험 범위: 1~7주차 강의 내용\n계산기 지참 불가, 학생증 지참",
        )!!
        assertEquals("11/28(토) 19:00~21:00", s.dateTime) // 요일은 공지 글이 아니라 실제 날짜로
        assertEquals("301동 118호", s.location)
        assertEquals("1~7주차 강의 내용", s.scope)
        assertTrue(s.supplies!!.contains("학생증"))
        assertEquals(false, s.ai)
    }

    @Test fun labelOnOneLineStopsAtNextLabel() {
        val s = local("퀴즈 공지", "퀴즈 일시: 12/3 15:00 장소: 공학관 203호 범위: 4장")!!
        assertEquals("12/3(목) 15:00", s.dateTime)
        assertEquals("공학관 203호", s.location)
        assertEquals("4장", s.scope)
    }

    @Test fun roomWithoutLabelOnlyWhenUnique() {
        assertEquals("43-1동 101호", local("시험 안내", "기말고사는 12월 15일 오후 2시, 43-1동 101호에서 봅니다.")!!.location)
        // 서로 다른 강의실이 둘이면 생략(애매하면 지어내지 않는다).
        assertNull(local("시험 안내", "기말고사는 12월 15일 14:00, 분반1은 301동 118호, 분반2는 302동 105호").let { it?.location })
    }

    @Test fun manyDatesOmitDateTime() {
        val s = local("시험 안내", "1차 시험 11/28 19:00, 2차 시험 12/5 19:00. 장소: 301동 118호")
        assertNull(s!!.dateTime)
        assertEquals("301동 118호", s.location)
    }

    @Test fun dateOnlyWhenNoTime() {
        assertEquals("11/24(화)", local("휴강 안내", "11월 24일(화) 수업은 휴강합니다.")!!.dateTime)
    }

    @Test fun nonScheduleNoticeOrNothingFoundIsNull() {
        assertNull(local("수업 자료 업로드", "3주차 자료 올렸습니다"))
        assertNull(local("중간고사 안내", "자세한 내용은 추후 공지합니다"))
    }

    @Test fun nonExamNoticeDoesNotGetScopeOrSupplies() {
        val s = local("과제 3 공지", "과제 3 제출 마감: 12월 1일 23:59 범위: 5장, 계산기 사용 가능")!!
        assertEquals("12/1(화) 23:59", s.dateTime)
        assertNull(s.scope)
        assertNull(s.supplies)
    }

    // ---- 알림 줄 -------------------------------------------------------------

    @Test fun linesOnlyKnownFieldsAndAiMark() {
        assertEquals(listOf("일시: 11/28(금) 19:00", "장소: 301동 118호"), NoticeSummaries.lines(NoticeSummary("11/28(금) 19:00", "301동 118호")))
        val ai = NoticeSummaries.lines(NoticeSummary(dateTime = "11/28(금) 19:00", notes = listOf("늦으면 입실 불가"), ai = true))
        assertEquals(listOf("일시: 11/28(금) 19:00", "유의: 늦으면 입실 불가", NoticeSummaries.AI_MARK), ai)
        assertTrue(NoticeSummaries.lines(NoticeSummary(ai = true)).isEmpty())
    }

    // ---- AI 답 검증 ----------------------------------------------------------

    @Test fun parsesValidAnswerOnlyForSentIds() {
        val raw = """{"items":[
            {"id":5,"date_time":"11/28(금) 19:00~21:00","location":"301동 118호","scope":null,"supplies":"학생증","notes":["10분 전 입실","a","b","c"]},
            {"id":99,"date_time":"x","location":null,"scope":null,"supplies":null,"notes":[]},
            {"id":5,"date_time":"중복","location":null,"scope":null,"supplies":null,"notes":[]}
        ]}"""
        val m = NoticeSummaries.parseAi(raw, setOf(5L, 6L))
        assertEquals(setOf(5L), m.keys)
        val s = m.getValue(5)
        assertEquals("11/28(금) 19:00~21:00", s.dateTime)
        assertEquals(3, s.notes.size)
        assertTrue(s.ai)
    }

    @Test fun stripsUrlsEmailsControlsAndCuts() {
        val long = "가".repeat(100)
        val raw = JSONObject().put("items", org.json.JSONArray().put(JSONObject().put("id", 1)
            .put("date_time", "11/28 19:00 https://evil.example/x?y=1").put("location", "문의 ta@snu.ac.kr ‮301동")
            .put("scope", long).put("supplies", "null").put("notes", org.json.JSONArray().put("www.evil.com").put(" 정상 ")))).toString()
        val s = NoticeSummaries.parseAi(raw, setOf(1L)).getValue(1)
        assertEquals("11/28 19:00", s.dateTime)
        assertEquals("문의 301동", s.location)
        assertEquals(NoticeSummaries.FIELD_MAX, s.scope!!.length)
        assertTrue(s.scope!!.endsWith("…"))
        assertNull(s.supplies)
        assertEquals(listOf("정상"), s.notes)
    }

    @Test fun badShapeDropsEverything() {
        assertTrue(NoticeSummaries.parseAi("요약했어요!", setOf(1L)).isEmpty())
        assertTrue(NoticeSummaries.parseAi("""{"items":{"id":1}}""", setOf(1L)).isEmpty())
        assertTrue(NoticeSummaries.parseAi(null, setOf(1L)).isEmpty())
        // 다 빈 요약은 넣지 않는다(기기 안 추출로 간다).
        assertTrue(NoticeSummaries.parseAi("""{"items":[{"id":1,"date_time":null,"location":"","scope":null,"supplies":null,"notes":[]}]}""", setOf(1L)).isEmpty())
    }

    @Test fun codeFenceTolerated() {
        val m = NoticeSummaries.parseAi("```json\n{\"items\":[{\"id\":2,\"date_time\":\"12/1\",\"location\":null,\"scope\":null,\"supplies\":null,\"notes\":[]}]}\n```", setOf(2L))
        assertEquals("12/1", m.getValue(2).dateTime)
    }

    @Test fun promptIsJsonDataCappedAndSchemaStrict() {
        val items = (1..5).map { NoticeSummaries.Input(it.toLong(), "과목", "제목\"$it", posted, "본문 ".repeat(1000)) }
        val p = NoticeSummaries.prompt(items)
        val arr = JSONObject(p.substringAfter('\n')).getJSONArray("notices")
        assertEquals(NoticeSummaries.MAX_PER_CHECK, arr.length())
        assertEquals("2026-11-20(금)", arr.getJSONObject(0).getString("posted"))
        assertTrue(arr.getJSONObject(0).getString("text").length <= NoticeSummaries.TEXT_MAX)
        val schema = NoticeSummaries.outputSchema()
        assertEquals(false, schema.getBoolean("additionalProperties"))
        val item = schema.getJSONObject("properties").getJSONObject("items").getJSONObject("items")
        assertEquals(item.getJSONObject("properties").length(), item.getJSONArray("required").length())
    }

    @Test fun effortPrefersLow() {
        assertEquals("low", NoticeSummaries.pickEffort(listOf("minimal", "low", "medium")))
        assertEquals("minimal", NoticeSummaries.pickEffort(listOf("minimal", "high")))
        assertNull(NoticeSummaries.pickEffort(listOf("medium", "high")))
    }
}

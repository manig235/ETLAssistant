package kr.snu.etlassistant.meal

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class MealPlanTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0): Instant = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant()
    private val on = MealSettings(decision = MealDecision.ON, restaurants = listOf("student_center", "dorm"))

    @Test fun defaultsAndActive() {
        val d = MealSettings()
        assertFalse(d.isOn(Meal.BREAKFAST))
        assertTrue(d.isOn(Meal.LUNCH) && d.isOn(Meal.DINNER))
        assertEquals(7 * 60 + 30, d.minuteOf(Meal.BREAKFAST))
        assertEquals(11 * 60 + 30, d.minuteOf(Meal.LUNCH))
        assertEquals(17 * 60 + 30, d.minuteOf(Meal.DINNER))
        assertFalse(d.active) // 고르기 전
        assertFalse(on.copy(restaurants = emptyList()).active)
        assertFalse(on.copy(decision = MealDecision.DECLINED).active)
        assertFalse(on.copy(enabled = Meal.values().associateWith { false }).active)
        assertTrue(on.active)
    }

    @Test fun settingsJsonRoundTripAndBadInput() {
        val s = on.copy(minutes = on.minutes + (Meal.LUNCH to 12 * 60), weekends = true, askAfter = 5L)
        assertEquals(s, MealSettings.fromJson(s.toJson().toString()))
        assertEquals(MealSettings(), MealSettings.fromJson("not json"))
        assertEquals(MealSettings(), MealSettings.fromJson(null))
        val partial = MealSettings.fromJson("""{"decision":"ON","restaurants":["b302"],"minutes":{"lunch":9999}}""")
        assertEquals(1439, partial.minuteOf(Meal.LUNCH))
        assertTrue(partial.isOn(Meal.DINNER))
    }

    @Test fun nextAtSkipsWeekendsUnlessAsked() {
        // 2026-11-27(금) 18:00 → 다음은 월요일 11:30.
        val fri = at(2026, 11, 27, 18)
        assertEquals(at(2026, 11, 30, 11, 30), MealPlan.nextAt(on, fri, zone))
        assertEquals(at(2026, 11, 28, 11, 30), MealPlan.nextAt(on.copy(weekends = true), fri, zone))
        // 평일 낮: 점심 지나면 저녁.
        assertEquals(at(2026, 11, 30, 17, 30), MealPlan.nextAt(on, at(2026, 11, 30, 11, 30), zone))
        assertNull(MealPlan.nextAt(MealSettings(), fri, zone))
    }

    @Test fun dueWithinGraceAndNotFired() {
        val lunch = at(2026, 11, 30, 11, 30)
        assertEquals(listOf(Meal.LUNCH), MealPlan.due(on, lunch, zone, emptySet()).map { it.meal })
        assertEquals(listOf(Meal.LUNCH), MealPlan.due(on, lunch.plusSeconds(89 * 60), zone, emptySet()).map { it.meal })
        assertTrue(MealPlan.due(on, lunch.plusSeconds(91 * 60), zone, emptySet()).isEmpty()) // 너무 늦음
        assertTrue(MealPlan.due(on, lunch.minusSeconds(60), zone, emptySet()).isEmpty())
        assertTrue(MealPlan.due(on, lunch, zone, setOf("meal:2026-11-30:lunch")).isEmpty())
        assertEquals("meal:2026-11-30:lunch", MealPlan.due(on, lunch, zone, emptySet()).single().key)
        // 아침을 켜고 07:30 직후
        val bf = on.copy(enabled = on.enabled + (Meal.BREAKFAST to true))
        assertEquals(listOf(Meal.BREAKFAST), MealPlan.due(bf, at(2026, 11, 30, 7, 31), zone, emptySet()).map { it.meal })
        // 주말이면 없음
        assertTrue(MealPlan.due(on, at(2026, 11, 29, 11, 31), zone, emptySet()).isEmpty())
    }

    @Test fun needsFetchRules() {
        val today = LocalDate.of(2026, 11, 30)
        val now = 10_000_000_000L
        val menu = MealParser.parse(MealTestFixture.HTML, today, now - 3600_000L)
        assertTrue(MealPlan.needsFetch(null, today, today, now, 0L))
        assertFalse(MealPlan.needsFetch(menu, today, today, now, 0L)) // 1시간 전 → 아직 새로움
        assertTrue(MealPlan.needsFetch(menu.copy(fetchedAt = now - 4 * 3600_000L), today, today, now, 0L))
        assertFalse(MealPlan.needsFetch(menu.copy(fetchedAt = now - 4 * 3600_000L), today.plusDays(1), today, now, 0L)) // 앞날은 12시간
        val empty = DayMenu(today, emptyList(), now - 2 * 3600_000L)
        assertTrue(MealPlan.needsFetch(empty, today, today, now, 0L)) // 비었으면 1시간
        // 실패 직후 30분은 다시 시도하지 않는다.
        assertFalse(MealPlan.needsFetch(null, today, today, now, now - 60_000L))
        assertTrue(MealPlan.needsFetch(null, today, today, now, now - 31 * 60_000L))
    }

    @Test fun noticeTextOnlySelectedWithMenu() {
        val today = LocalDate.of(2026, 11, 30)
        val menu = MealParser.parse(MealTestFixture.HTML, today, 0L)
        val t = MealText.notice(Meal.LUNCH, menu, listOf("student_center", "dongwon"), today)
        assertNotNull(t)
        assertEquals("오늘 점심 · 학생회관식당 외 1곳", t!!.title)
        assertEquals("핫커리치킨텐더 6,000원 · 콩나물밥&양념장(고기 없음) 3,000원 · 병천식순대국밥 6,000원", t.text)
        assertTrue(t.bigText.startsWith("학생회관식당 · 11:00~14:30\n"))
        assertTrue(t.bigText.contains("\n\n동원관식당 · 11:00~14:00\n낙지연포탕 6,000원"))
        // 동원관은 저녁이 없어 학생회관만.
        assertEquals("오늘 저녁 · 학생회관식당", MealText.notice(Meal.DINNER, menu, listOf("dongwon", "student_center"), today)!!.title)
        // 고른 식당 모두 그 끼니가 없으면 보내지 않는다.
        assertNull(MealText.notice(Meal.DINNER, menu, listOf("dongwon", "jahayeon_3f"), today))
        assertNull(MealText.notice(Meal.LUNCH, null, listOf("student_center"), today))
        assertNull(MealText.notice(Meal.LUNCH, DayMenu(today, emptyList(), 0L), listOf("student_center"), today))
        // 뷔페는 값 있는 메뉴 먼저, 꺾쇠 머리글은 뺀다.
        val j3 = MealText.shortItems(menu.restaurant("jahayeon_3f")!!.entry(Meal.LUNCH)!!, "jahayeon_3f")
        assertEquals(listOf("뚝배기추어탕", "차돌버터솥밥&명란무침", "메추리알장조림", "느타리버섯볶음"), j3.map { it.name })
        assertEquals("내일 점심 · 학생회관식당", MealText.notice(Meal.LUNCH, menu, listOf("student_center"), today.minusDays(1))!!.title)
    }

    /** 생협 페이지(2026-12-02) 칸의 줄들 → 홈·알림에 보일 글. */
    private fun short(id: String, vararg lines: String): String =
        MealText.shortItems(MealParser.entry(lines.joinToString("\n")), id).joinToString(" · ") { MealText.item(it) }

    @Test fun firstCornerOnlyWhenCellStartsWithHeading() {
        // 두레미담: 셀프코너만 전부, 주문식 메뉴는 뺀다.
        val dure = arrayOf("<셀프코너> 7,700원", "잡곡밥", "육짬뽕탕", "닭다리살바베큐조림", "바삭돈까스*살사소스", "소세지토핑엽기떡볶이",
            "단무지", "포기김치", "그린샐러드", "오늘의차", "<주문식 메뉴>", "고등어 소금구이  : 14,000원", "철판주꾸미 볶음 : 15,000원",
            "※운영시간 : 11:00~14:00")
        assertEquals("셀프코너 7,700원 · 잡곡밥 · 육짬뽕탕 · 닭다리살바베큐조림 · 바삭돈까스*살사소스 · 소세지토핑엽기떡볶이 · 단무지 · 포기김치 · 그린샐러드 · 오늘의차",
            short("dure_midam", *dure))
        // 셀프코너 머리글만 있는 날.
        assertEquals("셀프코너 7,000원", short("dure_midam", "<셀프코너> 7,000원", "<주문식 메뉴>", "고등어 소금구이 : 14,000원"))
        // 302동 뷔페.
        assertEquals("뷔페 6,500원 · 새우볶음밥&어니언시즈닝감자튀김 · 찹스테이크 · 마제소바 · 산고추지무침 · 어묵국 · 그린샐러드&오늘의차",
            short("b302", "<뷔페> 6,500원", "새우볶음밥&어니언시즈닝감자튀김", "찹스테이크", "마제소바", "산고추지무침", "어묵국", "그린샐러드&오늘의차",
                "※운영시간: 11:30~13:30"))
        // 301동 점심: 값 없는 <식사> 머리글은 안 보이고 식사 두 개만(TAKE-OUT·교직원식당은 뺀다).
        assertEquals("제육김치덮밥&핫도그 6,500원 · (뚝)사골떡만둣국&고기산적조림 6,500원",
            short("b301", "<식사>", "제육김치덮밥&핫도그 : 6,500원", "(뚝)사골떡만둣국&고기산적조림: 6,500원", "※ 운영시간 11:30~13:30",
                "<TAKE-OUT>", "새우단호박샐러드 : 5,500원", "헬스팩 : 6,000원", "<301동1층  교직원전용식당>", "조광201_고추잡채덮밥&크림새우:  9,000원"))
        // 301동 아침: 천원의아침밥 세 개.
        assertEquals("마파두부컵밥&두유 1,000원 · 삼각김밥&어묵탕 1,000원 · 즉석떡국OR즉석라면 1,000원",
            short("b301", "<천원의아침밥>", "마파두부컵밥&두유 : 1,000원", "삼각김밥&어묵탕: 1,000원", "즉석떡국OR즉석라면: 1,000원", "※  학생증 지참"))
        // 12개까지.
        assertEquals(12, MealText.shortItems(MealParser.entry((listOf("<뷔페> 6,500원") + (1..20).map { "반찬$it" }).joinToString("\n")), "b302").size)
        // 값 없는 머리글 뒤 첫 코너가 비면 예전 규칙.
        assertEquals("새우단호박샐러드 5,500원", short("b301", "<식사>", "<TAKE-OUT>", "새우단호박샐러드 : 5,500원"))
    }

    @Test fun oldRuleWithoutLeadingHeadingOrFixedMenu() {
        // 예술계: "<A코너>…원"은 머리글이 아니다(값 있는 메뉴).
        val art = MealParser.entry(listOf("<A코너>철판)고깃집마무리볶음밥, 들기름막국수, 고구마맛탕 : 6,500원", "※ 운영시간 : 11:30 ~ 14:00",
            "<B코너>명란크림파스타, 가츠산도, 코울슬로 : 6,000원", "<C코너>셀프라면, 밥, 김치 : 3,000원").joinToString("\n"))
        assertEquals(art.items, MealText.shortItems(art, "art"))
        // 머리글로 시작하지 않는 뷔페(자하연 3층): 값 있는 메뉴 먼저 4개.
        assertEquals("뚝배기추어탕 6,000원 · 차돌버터솥밥&명란무침 6,000원 · 쌀밥 · 배추김치",
            short("jahayeon_3f", "뚝배기추어탕 : 6,000원", "차돌버터솥밥&명란무침 : 6,000원", "<+세미뷔페>", "쌀밥", "배추김치", "깍두기"))
        // 버거운버거·공대간이식당(고정 메뉴판)은 머리글로 시작해도 예전 규칙.
        assertEquals("한입강정 세트 11,100원 · 버거운치킨버거 5,200원",
            short("burger", "<버거운's 실속세트 메뉴>", "한입강정 세트 = 11,100원", "<BURGER>", "버거운치킨버거 : 5,200원 / 7,700원"))
        assertEquals("짜장면 4,800원 · 짬뽕 4,800원 · 간짜장 5,800원 · 짬뽕밥 5,300원",
            short("eng_snack", "< 메 뉴 >", "짜장면 : 4,800 원", "짬뽕 : 4,800 원", "간짜장 : 5,800 원", "짬뽕밥 : 5,300 원", "볶음밥 : 6,000 원",
                "< 사 이 드 >", "군만두 : 4,000 원"))
    }

    @Test fun noticeUsesFirstCorner() {
        val today = LocalDate.of(2026, 12, 2)
        val lunch = MealParser.entry("<뷔페> 6,500원\n찹스테이크\n어묵국\n※운영시간: 11:30~13:30")
        val menu = DayMenu(today, listOf(RestaurantMenu("b302", "302동식당", null, mapOf(Meal.LUNCH to lunch))), 0L)
        val t = MealText.notice(Meal.LUNCH, menu, listOf("b302"), today)!!
        assertEquals("뷔페 6,500원 · 찹스테이크 · 어묵국", t.text)
        assertEquals("302동식당 · 11:30~13:30\n뷔페 6,500원 · 찹스테이크 · 어묵국", t.bigText)
    }

    @Test fun summaryLine() {
        assertEquals("꺼짐", MealText.summary(MealSettings()))
        assertEquals("식당을 골라 주세요", MealText.summary(on.copy(restaurants = emptyList())))
        assertEquals("학생회관식당 외 1곳 · 점심 11:30 · 저녁 17:30", MealText.summary(on))
        assertEquals("켠 끼니가 없어요", MealText.summary(on.copy(enabled = Meal.values().associateWith { false })))
    }

    @Test fun toolArgsAndResult() {
        val today = LocalDate.of(2026, 11, 30)
        assertEquals(today, MealToolLogic.date(null, today))
        assertEquals(today.plusDays(1), MealToolLogic.date("tomorrow", today))
        assertEquals(LocalDate.of(2026, 12, 2), MealToolLogic.date("2026-12-02", today))
        assertThrows { MealToolLogic.date("2026-12-31", today) }
        assertThrows { MealToolLogic.date("next week", today) }
        assertEquals(Meal.DINNER, MealToolLogic.meal("저녁"))
        assertNull(MealToolLogic.meal(""))
        assertThrows { MealToolLogic.meal("brunch") }

        val menu = MealParser.parse(MealTestFixture.HTML, today, 0L)
        val r = MealToolLogic.result(menu, Meal.LUNCH, null, listOf("dorm"))
        val rows = r.getJSONArray("restaurants")
        assertEquals("기숙사식당", rows.getJSONObject(0).getString("name")) // 자주 가는 식당 먼저
        assertTrue(rows.getJSONObject(0).getBoolean("favorite"))
        assertTrue(rows.getJSONObject(0).getJSONObject("meals").has("lunch"))
        assertFalse(rows.getJSONObject(0).getJSONObject("meals").has("dinner"))
        assertEquals("월", r.getString("weekday"))
        val one = MealToolLogic.result(menu, null, "302", emptyList())
        assertEquals(1, one.getJSONArray("restaurants").length())
        assertTrue(one.has("hint"))
        val none = MealToolLogic.result(menu, Meal.DINNER, "자하연식당 3층", emptyList())
        assertEquals(0, none.getJSONArray("restaurants").length())
        assertTrue(none.has("note"))
        val spec: JSONObject = MealToolLogic.spec()
        assertEquals("snu_menu", spec.getString("name"))
        assertTrue(spec.getJSONObject("annotations").getBoolean("readOnlyHint"))
    }

    private fun assertThrows(block: () -> Unit) {
        try { block() } catch (_: MealException) { return }
        throw AssertionError("MealException expected")
    }
}

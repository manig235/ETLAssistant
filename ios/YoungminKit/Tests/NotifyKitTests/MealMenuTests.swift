import Foundation
import Testing
import ETLKit
@testable import NotifyKit

// 학식 메뉴(2026-11-30): 식당 ID, 생협 식단 페이지 해석, 저장, 설정·묻는 창, 끼니 알림 계획.
// 고정 응답은 2026-11-30 https://snuco.snu.ac.kr/foodmenu/에서 받은 페이지의 표 일부(학생회관·자하연 3층·302동·공대간이식당,
// 공대간이식당 메뉴는 줄였다)다.

let mealFixture = #"""
<html><body><div class="content">
<table class="menu-table">
  <thead>
  <tr>
  <td class="title">
  <a href="https://snuco.snu.ac.kr/foodmenu/?mod&orderby=ASC">
  식당  </a>
  </td>
  <td class="breakfast">아침</td>
  <td class="lunch">점심</td>
  <td class="dinner">저녁</td>
  </tr>
  </thead>
  <tbody>
<tr>
  <td class="title">
  학생회관식당 (880-5543)  </td>
  <td class="breakfast">무쇠고기국백반 : 3,000원<br />
<br />
※ 운영시간 : 08:00~10:00</td>
  <td class="lunch">핫커리치킨텐더 : 6,000원<br />
콩나물밥&amp;양념장(#) : 3,000원<br />
병천식순대국밥 : 6,000원<br />
<br />
※ 운영시간 : 11:00~14:30<br />
※ 혼잡시간 : 11:50~12:20<br />
<br />
&nbsp;</td>
  <td class="dinner">제육김치두루치기&amp;온두부 : 6,000원<br />
해물동그랑땡채소볶음(#) : 3,000원<br />
<br />
※ 운영시간 : 17:00~19:00</td>
  </tr>
<tr>
  <td class="title">
  자하연식당 3층 (880-7889)  </td>
  <td class="breakfast"></td>
  <td class="lunch">뚝배기추어탕(#) : 13,000원<br />
차돌버터솥밥&amp;명란무침 : 14,000원<br />
&lt;+세미뷔페&gt;<br />
메추리알장조림<br />
느타리버섯볶음<br />
그린샐러드<br />
열무된장국<br />
후식<br />
&lt;뷔페 특성상 메뉴의 조기품절<br />
가능성이 있으니 양해 부탁드립니다&gt;<br />
<br />
※ 운영시간 : 11:30~14:00<br />
※ 혼잡시간 : 11:30~12:30</td>
  <td class="dinner">※ 저녁 단체예약문의: 02-880-7889</td>
  </tr>
<tr>
  <td class="title">
  302동식당 (880-1939)  </td>
  <td class="breakfast"></td>
  <td class="lunch">&lt;뷔페&gt; 6,500원<br />
<br />
목살김치찌개<br />
생선까스<br />
단호박범벅<br />
<br />
※운영시간: 11:30~13:30<br />
※혼잡시간: 11:50~12:20</td>
  <td class="dinner">&lt;뷔페&gt; 6,500원<br />
<br />
핫커리&amp;치킨까스<br />
샐러드냉파스타<br />
<br />
※운영시간: 17:00~18:30</td>
  </tr>
<tr>
  <td class="title">
  * 공대간이식당 (889-8956)  </td>
  <td class="breakfast"></td>
  <td class="lunch">&lt; 메 뉴 &gt;<br />
<br />
짜장면 : 4,500 원<br />
짬뽕 : 4,500 원<br />
고기소보로 볶음밥 : 4,500 원<br />
치킨탕수육 (大) : 8,900 원<br />
<br />
&lt; 사 이 드 &gt;<br />
<br />
공기밥 : 700 원<br />
<br />
※ 운영시간 : 11 : 00 ~ 18 : 30<br />
<br />
※ 브레이크타임 : 14 : 30 ~ 15 : 30</td>
  <td class="dinner"></td>
  </tr>
</tbody>
</table>
</div></body></html>
"""#

private func mealDay(_ date: String = "2026-11-30", fetchedAt: Int64 = 0) -> MealDay {
    MealDay(date: d(date), fetchedAt: fetchedAt, rows: MealParser.parse(mealFixture)!)
}

@Suite struct MealParserTests {
    @Test func normalizesRestaurantIds() {
        let a = MealRestaurants.normalize("* 공대간이식당 (889-8956)")
        #expect(a.id == "공대간이식당")
        #expect(a.phone == "889-8956")
        #expect(a.fixed)
        let b = MealRestaurants.normalize("  자하연식당   3층 (880-7889) ")
        #expect(b.id == "자하연식당 3층")
        #expect(!b.fixed)
        // 전화번호가 아닌 괄호는 이름에 남긴다
        #expect(MealRestaurants.normalize("새식당 (본관)").id == "새식당 (본관)")
        #expect(MealRestaurants.normalize("3식당 (880-5545)").id == "3식당")
    }

    @Test func parsesRowsAndCells() throws {
        let rows = try #require(MealParser.parse(mealFixture))
        #expect(rows.map(\.id) == ["학생회관식당", "자하연식당 3층", "302동식당", "공대간이식당"])
        let hall = rows[0]
        #expect(hall.phone == "880-5543")
        let lunch = try #require(hall.cell(.lunch))
        #expect(lunch.items.map(\.display) == ["핫커리치킨텐더 6,000원", "콩나물밥&양념장 3,000원 (고기 없음)", "병천식순대국밥 6,000원"])
        #expect(lunch.hours == "11:00~14:30")
        #expect(lunch.busy == "11:50~12:20")
        #expect(hall.cell(.breakfast)?.items.first?.name == "무쇠고기국백반")
    }

    @Test func noteOnlyCellHasNoMenu() throws {
        let jahayeon = try #require(MealParser.parse(mealFixture)?.first { $0.id == "자하연식당 3층" })
        #expect(jahayeon.cell(.dinner) == nil)
        #expect(jahayeon.cells[.dinner]?.notes == ["저녁 단체예약문의: 02-880-7889"])
        #expect(jahayeon.cell(.breakfast) == nil)
        let lunch = try #require(jahayeon.cell(.lunch))
        // "<+세미뷔페>" 제목은 빼고, 여러 줄 꺾쇠 안내는 안내로 모은다
        #expect(!lunch.items.contains { $0.name.contains("세미뷔페") })
        #expect(lunch.notes.contains("뷔페 특성상 메뉴의 조기품절 가능성이 있으니 양해 부탁드립니다"))
        #expect(lunch.items.first?.noMeat == true)
    }

    @Test func buffetPriceLineAndSpacedTimes() throws {
        let rows = try #require(MealParser.parse(mealFixture))
        let buffet = try #require(rows.first { $0.id == "302동식당" }?.cell(.lunch))
        #expect(buffet.items.first == MealItem("<뷔페>", price: "6,500원"))
        #expect(buffet.items.map(\.name).contains("목살김치찌개"))
        #expect(buffet.hours == "11:30~13:30")
        let fixed = try #require(rows.first { $0.id == "공대간이식당" })
        #expect(fixed.fixedMenu)
        let c = try #require(fixed.cell(.lunch))
        #expect(c.hours == "11:00~18:30")
        #expect(c.items.first == MealItem("짜장면", price: "4,500원"))
        #expect(c.items.contains(MealItem("치킨탕수육 (大)", price: "8,900원")))
        #expect(!c.items.contains { $0.name.hasPrefix("<") })
        #expect(c.notes == ["브레이크타임 : 14 : 30 ~ 15 : 30"])
        #expect(fixed.cell(.dinner) == nil)
    }

    @Test func missingTableIsFailureButEmptyBodyIsNoMenu() {
        #expect(MealParser.parse("<html><body>점검 중</body></html>") == nil)
        let empty = #"<table class="menu-table"><thead><tr><td class="title">식당</td></tr></thead><tbody></tbody></table>"#
        #expect(MealParser.parse(empty) == [])
    }

    @Test func decodesEntities() {
        #expect(MealParser.decodeEntities("A&amp;B &lt;x&gt; &#8211; &#x41;") == "A&B <x> – A")
        #expect(MealParser.decodeEntities("&amp;lt;") == "&lt;")
    }

    @Test func codecRoundTrips() {
        let day = mealDay(fetchedAt: 123)
        #expect(MealCodec.fromObject(MealCodec.toObject(day)) == day)
    }

    @Test func stripsPhpSlashes() {
        // 생협 페이지는 따옴표·역슬래시를 addslashes처럼 이스케이프해 보낸다.
        #expect(MealParser.text(#"&lt;버거운\'s 실속세트 메뉴&gt;<br />A\"B\\C"#) == [#"<버거운's 실속세트 메뉴>"#, #"A"B\C"#])
    }

    @Test func realPageQuirksOf20261201() throws {
        let rows = try #require(MealParser.parse(mealFixtureDec1))
        // 콜론 없는 "※ 운영시간 11:30~13:30", 이용시간 안내는 안내로.
        let b301 = try #require(rows.first { $0.id == "301동식당" }?.cell(.lunch))
        #expect(b301.hours == "11:30~13:30")
        #expect(b301.notes == ["교직원이용시간 : 11:30~12:15", "학생 및 대학원생 이용시간 12:15~13:30"])
        // 시간 줄 끝에 붙은 다음 머리글을 떼고(역슬래시도 남지 않음), 두 번 붙어 온 메뉴판은 한 번만.
        let burger = try #require(rows.first { $0.id == "버거운버거" }?.cell(.lunch))
        #expect(burger.hours == "학기중 평일, 주말 09~20시 / 라스트오더 19시:40분")
        #expect(burger.items.count == 2)
        #expect(!burger.items.contains { $0.name.contains("\\") || $0.name.contains("버거운") })
        // "운영 시간 9 : 30 ~ 19 : 00"
        let b220 = try #require(rows.first { $0.id == "220동식당" }?.cell(.lunch))
        #expect(b220.hours == "9:30~19:00")
        #expect(b220.notes == ["라스트 오더 18 : 45"])
    }
}

/// 2026-12-01 https://snuco.snu.ac.kr/foodmenu/?date=2026-12-01 에서 문제가 된 칸만 줄인 것.
let mealFixtureDec1 = #"""
<table class="menu-table"><tbody>
<tr>
  <td class="title">
  301동식당 (889-8955)  </td>
  <td class="breakfast"></td>
  <td class="lunch">&lt;식사&gt;<br />
중국식볶음밥&amp;자장소스 : 6,500원<br />
※ 운영시간 11:30~13:30<br />
<br />
&lt;301동1층 교직원전용식당&gt;<br />
뚝배기김치우동&amp;유부초밥&amp;돈가스: 9,000원<br />
※ 교직원이용시간 : 11:30~12:15<br />
※ 학생 및 대학원생 이용시간 12:15~13:30</td>
  <td class="dinner"></td>
</tr>
<tr>
  <td class="title">
  * 버거운버거 (878-9288)  </td>
  <td class="breakfast"></td>
  <td class="lunch">&lt;버거운\'s 실속세트 메뉴&gt;<br />
<br />
한입떡말이 세트 - 눈꽃치즈떡볶이 + 김말이 10조각 = 6,900원<br />
<br />
매콤김소떡 : 4,600원<br />
&lt; 위 메뉴외에도 다양한 메뉴가 준비되어 있습니다&gt;<br />
<br />
※ 운영시간 : 학기중 평일, 주말 09 ~ 20시 / 라스트오더 19시:40분&lt;버거운\'s 실속세트 메뉴&gt;<br />
<br />
한입떡말이 세트 - 눈꽃치즈떡볶이 + 김말이 10조각 = 6,900원<br />
<br />
매콤김소떡 : 4,600원<br />
&lt; 위 메뉴외에도 다양한 메뉴가 준비되어 있습니다&gt;<br />
<br />
※ 운영시간 : 학기중 평일, 주말 09 ~ 20시 / 라스트오더 19시:40분</td>
  <td class="dinner"></td>
</tr>
<tr>
  <td class="title">
  * 220동식당 (887-1123)  </td>
  <td class="breakfast"></td>
  <td class="lunch">유부우동 : 5,500원<br />
※ 운영 시간 9 : 30 ~ 19 : 00<br />
※ 라스트 오더 18 : 45</td>
  <td class="dinner"></td>
</tr>
</tbody></table>
"""#

@Suite struct MealStoreTests {
    let now = kst("2026-11-30 09:00")

    @Test func staleDaysAndBackoff() {
        let store = MealMenuStore(InMemoryStore())
        let today = d("2026-11-30")
        let days = [d("2026-11-29"), today, d("2026-12-01")]
        #expect(store.stale(days, today: today, nowMs: now.epochMilli) == [today, d("2026-12-01")])
        store.save(mealDay(fetchedAt: now.epochMilli), today: today)
        #expect(store.stale(days, today: today, nowMs: now.epochMilli) == [d("2026-12-01")])
        // 6시간이 지나면 다시 받는다
        #expect(store.stale(days, today: today, nowMs: now.h(6).epochMilli) == [today, d("2026-12-01")])
        // 실패 직후 30분은 받지 않는다
        store.markFailed(nowMs: now.epochMilli)
        #expect(store.stale(days, today: today, nowMs: now.secs(60).epochMilli).isEmpty)
        #expect(!store.stale(days, today: today, nowMs: now.h(1).epochMilli).isEmpty)
    }

    @Test func prunesOldDaysAndListsSeenRestaurants() {
        let store = MealMenuStore(InMemoryStore())
        store.save(mealDay("2026-11-20"), today: d("2026-11-20"))
        store.save(MealDay(date: d("2026-11-30"), fetchedAt: 1, rows: [MealRow(id: "새식당")]), today: d("2026-11-30"))
        #expect(store.day(d("2026-11-20")) == nil)
        #expect(store.seenRestaurants() == ["새식당"])
        let groups = MealRestaurants.grouped(extra: ["새식당", "302동식당"])
        #expect(groups.last?.name == MealRestaurants.OTHER_AREA)
        #expect(groups.last?.ids.last == "새식당")
        #expect(groups.flatMap { $0.ids }.filter { $0 == "302동식당" }.count == 1)
    }
}

@Suite struct MealSettingsTests {
    @Test func defaultsAreOffWithLunchAndDinner() {
        let s = MealSettingsStore(InMemoryStore()).load()
        #expect(!s.enabled && !s.active)
        #expect(!s.isOn(.breakfast) && s.isOn(.lunch) && s.isOn(.dinner))
        #expect(s.minutes(.breakfast) == 7 * 60 + 30 && s.minutes(.lunch) == 11 * 60 + 30 && s.minutes(.dinner) == 17 * 60 + 30)
        #expect(s.summary == "꺼짐")
    }

    @Test func chooseSaveAndSummary() {
        let store = MealSettingsStore(InMemoryStore())
        store.choose(["302동식당", "학생회관식당", "302동식당"])
        var s = store.load()
        #expect(s.active)
        #expect(s.restaurants == ["302동식당", "학생회관식당"])
        #expect(store.promptState == .chosen)
        #expect(s.summary == "302동식당 외 1곳 · 점심 11:30, 저녁 17:30")
        s.mealOn[.breakfast] = true
        s.mealMinutes[.breakfast] = 8 * 60
        s.mealOn[.dinner] = false
        store.save(s)
        #expect(store.load().summary == "302동식당 외 1곳 · 아침 08:00, 점심 11:30")
        store.choose([])
        #expect(!store.load().enabled)
        #expect(store.promptState == .declined)
    }

    @Test func promptRules() {
        let store = MealSettingsStore(InMemoryStore())
        let t: Int64 = 1_800_000_000_000
        #expect(store.shouldPrompt(nowMs: t))
        store.snooze(nowMs: t)
        #expect(!store.shouldPrompt(nowMs: t + 86_400_000))
        #expect(store.shouldPrompt(nowMs: t + MealSettingsStore.SNOOZE_MS))
        store.decline()
        #expect(!store.shouldPrompt(nowMs: t + 10 * MealSettingsStore.SNOOZE_MS))
        // 이미 켜 둔 사람에게는 묻지 않는다
        #expect(!MealPromptLogic.shouldPrompt(.unasked, snoozeUntil: 0, alreadyActive: true, nowMs: t))
    }

    @Test func parsesMealWords() {
        #expect(MealKind.parse("점심") == .lunch)
        #expect(MealKind.parse(" Dinner ") == .dinner)
        #expect(MealKind.parse("조식") == .breakfast)
        #expect(MealKind.parse("야식") == nil)
    }
}

@Suite struct MealPlannerTests {
    var settings: MealSettings {
        MealSettings(enabled: true, restaurants: ["자하연식당 3층", "학생회관식당", "없는식당"])
    }

    @Test func plansLunchAndDinnerFromCachedMenu() throws {
        let now = kst("2026-11-30 09:00")
        let plan = MealPlanner.plan(settings, days: [d("2026-11-30"): mealDay()], now: now, until: now.h(24 * 7))
        #expect(plan.map(\.at) == [kst("2026-11-30 11:30"), kst("2026-11-30 17:30")])
        let lunch = plan[0].notice
        #expect(lunch.channel == .MEAL)
        #expect(lunch.tag == "meal:2026-11-30:lunch")
        #expect(lunch.title == "오늘 점심 메뉴예요")
        // 고른 순서대로, 메뉴가 있는 식당만
        #expect(lunch.text.hasPrefix("자하연식당 3층: 뚝배기추어탕 13,000원 (고기 없음) · 차돌버터솥밥&명란무침 14,000원"))
        let lines = try #require(lunch.bigText).components(separatedBy: "\n")
        #expect(lines.count == 2)
        #expect(lines[1] == "학생회관식당: 핫커리치킨텐더 6,000원 · 콩나물밥&양념장 3,000원 (고기 없음) · 병천식순대국밥 6,000원 (11:00~14:30)")
        // 저녁은 자하연 3층에 메뉴가 없어 학생회관만
        #expect(plan[1].notice.text.hasPrefix("학생회관식당: 제육김치두루치기&온두부"))
        #expect(plan[1].notice.bigText == nil)
    }

    @Test func skipsPastMealsMissingDaysAndInactive() {
        let noon = kst("2026-11-30 12:00")
        let days = [d("2026-11-30"): mealDay(), d("2026-12-01"): mealDay("2026-12-01")]
        let plan = MealPlanner.plan(settings, days: days, now: noon, until: noon.h(48))
        #expect(plan.map(\.notice.tag) == ["meal:2026-11-30:dinner", "meal:2026-12-01:lunch", "meal:2026-12-01:dinner"])
        // 12/2는 메뉴를 못 받았으니 없다
        #expect(!plan.contains { $0.notice.tag.contains("2026-12-02") })
        var off = settings
        off.enabled = false
        #expect(MealPlanner.plan(off, days: days, now: noon, until: noon.h(48)).isEmpty)
        // 메뉴가 없는 날(주말)은 보내지 않는다
        let weekend = [d("2026-11-30"): MealDay(date: d("2026-11-30"), fetchedAt: 0, rows: [])]
        #expect(MealPlanner.plan(settings, days: weekend, now: kst("2026-11-30 07:00"), until: noon.h(48)).isEmpty)
    }

    @Test func breakfastAndCustomTimes() {
        var s = settings
        s.mealOn[.breakfast] = true
        s.mealMinutes[.breakfast] = 8 * 60
        s.mealMinutes[.lunch] = 12 * 60 + 10
        let now = kst("2026-11-30 06:00")
        let plan = MealPlanner.plan(s, days: [d("2026-11-30"): mealDay()], now: now, until: now.h(24))
        #expect(plan.map(\.at) == [kst("2026-11-30 08:00"), kst("2026-11-30 12:10"), kst("2026-11-30 17:30")])
        #expect(plan[0].notice.text == "학생회관식당: 무쇠고기국백반 3,000원 (08:00~10:00)")
    }

    @Test func fixedMenuIsShortened() throws {
        let row = try #require(MealParser.parse(mealFixture)?.first { $0.id == "공대간이식당" })
        let cell = try #require(row.cell(.lunch))
        let line = MealText.line(row, cell)
        #expect(line == "공대간이식당: 짜장면 4,500원 · 짬뽕 4,500원 · 외 3개 (11:00~18:30)")
    }

    /// 2026-12-02 사용자 요청: 칸이 머리글로 시작하면 홈·알림에 첫 코너만 전부(12개까지).
    @Test func firstCornerOnlyWhenCellStartsWithHeading() throws {
        // 두레미담 점심(2026-12-02): 셀프코너 전부, 주문식 메뉴는 뺀다.
        let dure = MealParser.cell(["<셀프코너> 7,700원", "잡곡밥", "육짬뽕탕", "닭다리살바베큐조림", "바삭돈까스*살사소스", "소세지토핑엽기떡볶이",
                                    "단무지", "포기김치", "그린샐러드", "오늘의차", "<주문식 메뉴>", "고등어 소금구이 : 14,000원",
                                    "철판주꾸미 볶음 : 15,000원", "※운영시간 : 11:00~14:00"])
        #expect(dure.firstCorner == 10)
        let dureRow = MealRow(id: "두레미담", cells: [.lunch: dure])
        let dureItems = ["셀프코너 7,700원", "잡곡밥", "육짬뽕탕", "닭다리살바베큐조림", "바삭돈까스*살사소스", "소세지토핑엽기떡볶이",
                         "단무지", "포기김치", "그린샐러드", "오늘의차"]
        #expect(MealText.shortItems(dureRow, dure).map(MealText.item) == dureItems)
        #expect(MealText.line(dureRow, dure) == "두레미담: " + dureItems.joined(separator: " · ") + " (11:00~14:00)")
        // 셀프코너 머리글만 있는 날.
        let only = MealParser.cell(["<셀프코너> 7,000원", "<주문식 메뉴>", "고등어 소금구이 : 14,000원"])
        #expect(MealText.shortItems(MealRow(id: "두레미담"), only).map(MealText.item) == ["셀프코너 7,000원"])
        // 302동 뷔페: 머리글은 꺾쇠 없이 맨 앞.
        let rows = try #require(MealParser.parse(mealFixture))
        let b302 = try #require(rows.first { $0.id == "302동식당" })
        let lunch302 = try #require(b302.cell(.lunch))
        #expect(MealText.shortItems(b302, lunch302).map(MealText.item) == ["뷔페 6,500원", "목살김치찌개", "생선까스", "단호박범벅"])
        // 301동 점심: 값 없는 <식사>는 안 보이고 식사만(TAKE-OUT·교직원식당은 뺀다).
        let lunch301 = MealParser.cell(["<식사>", "제육김치덮밥&핫도그 : 6,500원", "(뚝)사골떡만둣국&고기산적조림: 6,500원", "※ 운영시간 11:30~13:30",
                                        "<TAKE-OUT>", "새우단호박샐러드 : 5,500원", "헬스팩 : 6,000원", "<301동1층 교직원전용식당>",
                                        "조광201_고추잡채덮밥&크림새우: 9,000원"])
        let b301 = MealRow(id: "301동식당", cells: [.lunch: lunch301])
        #expect(MealText.shortItems(b301, lunch301).map(MealText.item) == ["제육김치덮밥&핫도그 6,500원", "(뚝)사골떡만둣국&고기산적조림 6,500원"])
        #expect(MealText.line(b301, lunch301) == "301동식당: 제육김치덮밥&핫도그 6,500원 · (뚝)사골떡만둣국&고기산적조림 6,500원 (11:30~13:30)")
        let dec1 = try #require(MealParser.parse(mealFixtureDec1)?.first { $0.id == "301동식당" })
        let dec1Lunch = try #require(dec1.cell(.lunch))
        #expect(MealText.shortItems(dec1, dec1Lunch).map(MealText.item) == ["중국식볶음밥&자장소스 6,500원"])
        // 12개까지, 알림 줄은 나머지를 "외 N개"로.
        let many = MealParser.cell(["<뷔페> 6,500원"] + (1...20).map { "반찬\($0)" })
        let manyRow = MealRow(id: "302동식당", cells: [.lunch: many])
        #expect(MealText.shortItems(manyRow, many).count == 12)
        #expect(MealText.line(manyRow, many).hasSuffix("반찬11 · 외 9개"))
        // 값 없는 머리글 뒤 첫 코너가 비면 예전 규칙.
        let empty = MealParser.cell(["<식사>", "<TAKE-OUT>", "새우단호박샐러드 : 5,500원"])
        #expect(MealText.shortItems(MealRow(id: "301동식당"), empty).map(MealText.item) == ["새우단호박샐러드 5,500원"])
    }

    @Test func oldRuleWithoutLeadingHeadingOrFixedMenu() throws {
        let rows = try #require(MealParser.parse(mealFixture))
        // 머리글로 시작하지 않는 뷔페(자하연 3층): 값 있는 메뉴 먼저 4개.
        let j3 = try #require(rows.first { $0.id == "자하연식당 3층" })
        let j3Lunch = try #require(j3.cell(.lunch))
        #expect(j3Lunch.firstCorner == nil)
        #expect(MealText.shortItems(j3, j3Lunch).map(\.name) == ["뚝배기추어탕", "차돌버터솥밥&명란무침", "메추리알장조림", "느타리버섯볶음"])
        // 예술계: "<A코너>…원"은 머리글이 아니다.
        let art = MealParser.cell(["<A코너>철판)고깃집마무리볶음밥, 들기름막국수, 고구마맛탕 : 6,500원", "※ 운영시간 : 11:30 ~ 14:00",
                                   "<B코너>명란크림파스타, 가츠산도, 코울슬로 : 6,000원"])
        #expect(art.firstCorner == nil)
        #expect(MealText.shortItems(MealRow(id: "예술계식당"), art) == art.items)
        // 고정 메뉴판 가게(버거운버거·공대간이식당)는 머리글로 시작해도 예전 규칙.
        let burger = try #require(MealParser.parse(mealFixtureDec1)?.first { $0.id == "버거운버거" })
        let burgerLunch = try #require(burger.cell(.lunch))
        #expect(burger.fixedMenu && burgerLunch.firstCorner != nil)
        #expect(MealText.firstCorner(burger, burgerLunch) == nil)
        let snack = try #require(rows.first { $0.id == "공대간이식당" })
        let snackLunch = try #require(snack.cell(.lunch))
        #expect(snackLunch.firstCorner == 4)
        #expect(MealText.firstCorner(snack, snackLunch) == nil)
    }

    @Test func channelLabels() {
        #expect(NotificationPoster.channelName(.MEAL) == "학식 메뉴")
        #expect(NotificationPoster.importance(.MEAL) == .normal)
        #expect(NotifyHistoryLogic.channelLabel("meal") == "학식")
    }
}

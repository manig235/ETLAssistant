package kr.snu.etlassistant.debug

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import com.wanted.android.wanted.design.theme.DesignSystemTheme
import kr.snu.etlassistant.chat.ChatMeta
import kr.snu.etlassistant.chat.HomeActions
import kr.snu.etlassistant.chat.HomeLogic
import kr.snu.etlassistant.chat.HomeScreen
import kr.snu.etlassistant.chat.HomeUi
import kr.snu.etlassistant.etl.EtlLogic
import kr.snu.etlassistant.etl.FakeEtl
import kr.snu.etlassistant.etl.TimetableLogic
import kr.snu.etlassistant.meal.DayMenu
import kr.snu.etlassistant.meal.Meal
import kr.snu.etlassistant.meal.MealDecision
import kr.snu.etlassistant.meal.MealEntry
import kr.snu.etlassistant.meal.MealSettings
import kr.snu.etlassistant.meal.MenuItem
import kr.snu.etlassistant.meal.RestaurantMenu
import kr.snu.etlassistant.notify.CachedSnapshot
import kr.snu.etlassistant.notify.MyDeadline
import kr.snu.etlassistant.notify.MyKind
import kr.snu.etlassistant.notify.SnapshotCacheLogic
import kr.snu.etlassistant.notify.SnapshotFetcher
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 디버그 빌드 전용: 홈 화면(2026-11-30)을 가상 자료로만 그린다(화면 확인·스크린샷용). 저장소·세션·네트워크를 쓰지 않고
 * 버튼은 아무것도 하지 않는다. 과제·공지·시간표는 가상 eTL([FakeEtl])과 같은 자료이고, 내 마감·학식·대화는 지어낸 값이다.
 *
 *   adb shell am start -n kr.snu.etlassistant.phase0/kr.snu.etlassistant.debug.HomePreviewActivity \
 *     [--es variant full|empty|noetl] [--es theme light|dark] [--ei scroll <목록 위치>] [--ez promo true]
 * promo: 홍보용 스크린샷이라 "가상 eTL" 배너와 "[가상]"·"가상" 글자를 뺀다.
 *
 * empty: eTL은 연결됐지만 마감·공지·시간표가 하나도 없음. noetl: eTL을 아직 연결하지 않음(내 마감 하나만).
 *
 * 시각은 2026-11-30(월) 09:10 KST로 고정한다(가상 마감도 이 날 기준).
 */
class HomePreviewActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        when (intent.getStringExtra("theme")) {
            "light" -> delegate.localNightMode = AppCompatDelegate.MODE_NIGHT_NO
            "dark" -> delegate.localNightMode = AppCompatDelegate.MODE_NIGHT_YES
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val scroll = intent.getIntExtra("scroll", 0)
        val ui = when (intent.getStringExtra("variant")) {
            "empty" -> emptyUi()
            "noetl" -> noEtlUi()
            else -> fullUi()
        }
        setContent {
            DesignSystemTheme {
                var input by remember { mutableStateOf(TextFieldValue("")) }
                HomeScreen(ui, input, { input = it }, HomeActions(), listState = rememberLazyListState(scroll))
            }
        }
    }

    private val promo by lazy { intent.getBooleanExtra("promo", false) }
    private fun n(s: String) = if (promo) s.replace("[가상] ", "").replace("가상강의실", "강의실").replace("가상 ", "") else s

    private val now: Instant = LocalDateTime.of(2026, 11, 30, 9, 10).atZone(EtlLogic.KST).toInstant()
    private val today: LocalDate = LocalDate.of(2026, 11, 30)

    private fun fullUi(): HomeUi {
        val fake = FakeEtl { now }
        val names = mapOf(101L to n("[가상] 회로이론"), 102L to n("[가상] 자료구조"), 103L to n("[가상] 글쓰기"))
        val assignments = names.flatMap { (cid, name) -> SnapshotFetcher.mapAssignments(cid, name, fake.assignments(cid), now) }
        val notices = SnapshotCacheLogic.mergeAnnouncements(emptyList(),
            SnapshotFetcher.mapAnnouncements(fake.announcements(), names, now, 7).map { it.copy(title = n(it.title)) }, now.toEpochMilli())
        val snapshot = CachedSnapshot(now.minusSeconds(14 * 60).toEpochMilli(), assignments, notices)
        val custom = listOf(
            TimetableLogic.CourseMeetings(-1, n("[가상] 선형대수"), listOf(TimetableLogic.Meeting("월", "13:00", "14:15", n("가상강의실 4")))),
            TimetableLogic.CourseMeetings(-2, n("[가상] 스터디 모임"), listOf(TimetableLogic.Meeting("월", "19:00", "21:00", "도서관 세미나실"))),
        )
        val weekly = fake.weekly(now.toEpochMilli()).let { it.copy(courses = it.courses.map { c -> c.copy(name = n(c.name), meetings = c.meetings.map { m -> m.copy(room = m.room?.let(::n)) }) } + custom) }
        val changes = listOf(TimetableLogic.Change(1, today, "휴강", n("[가상] 선형대수"), courseId = -1, note = "교수 출장"))
        val mine = listOf(
            MyDeadline(1, "장학금 서류 내기", today.plusDays(1).atTime(18, 0).atZone(EtlLogic.KST).toInstant(), memo = "학생지원과"),
            MyDeadline(2, "기말고사", today.plusDays(4).atTime(14, 0).atZone(EtlLogic.KST).toInstant(), kind = MyKind.EXAM,
                end = today.plusDays(4).atTime(16, 0).atZone(EtlLogic.KST).toInstant(), location = "301동 101호", course = n("[가상] 회로이론"), supplies = "계산기"),
        )
        fun entry(vararg items: Pair<String, Int?>, hours: String) = MealEntry(items.map { (n, p) -> MenuItem(n, p) }, hours)
        val menu = DayMenu(today, listOf(
            RestaurantMenu("student_center", "학생회관식당", null, mapOf(Meal.LUNCH to entry(n("가상 돈까스") to 6000, n("가상 비빔밥") to 5000, hours = "11:00~14:30"))),
            RestaurantMenu("dure_midam", "두레미담", null, mapOf(Meal.LUNCH to entry(n("가상 정식") to 7000, hours = "11:30~13:30"))),
        ), now.toEpochMilli())
        val input = HomeLogic.Input(now, hasToken = true, demo = !promo, snapshot = snapshot, mine = mine, weekly = weekly, changes = changes,
            meal = MealSettings(MealDecision.ON, listOf("student_center", "dure_midam")), menus = mapOf(today to menu))
        val chats = listOf(ChatMeta("c1", "자료구조 과제 질문", 0, 0), ChatMeta("c2", "회로이론 시험 범위 정리", 0, 0))
        return HomeUi(
            title = "영민이",
            home = HomeLogic.build(input),
            now = now,
            conversations = HomeLogic.conversations(running = setOf("c1"), waiting = emptySet(), chats = chats),
            lastChatTitle = "회로이론 시험 범위 정리",
            activity = "eTL 과제를 보는 중…",
            currentChatId = "c2",
            pendingNotices = 2,
        )
    }

    private fun noEtlUi(): HomeUi {
        val mine = listOf(MyDeadline(1, "동아리 회비 내기", today.plusDays(2).atTime(21, 0).atZone(EtlLogic.KST).toInstant()))
        val input = HomeLogic.Input(now, hasToken = false, mine = mine)
        return HomeUi(title = "영민이", home = HomeLogic.build(input), now = now)
    }

    private fun emptyUi(): HomeUi {
        val input = HomeLogic.Input(now, hasToken = true, snapshot = CachedSnapshot(now.minusSeconds(5 * 60).toEpochMilli(), emptyList()))
        return HomeUi(title = "영민이", home = HomeLogic.build(input), now = now)
    }
}

package kr.snu.etlassistant.meal

import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 학식 알림을 받을지에 대한 사용자의 답. 고르기 전(UNDECIDED)과 "안 받을래요"(DECLINED)면 알림을 보내지 않는다. */
enum class MealDecision { UNDECIDED, ON, DECLINED }

/**
 * 학식 알림 설정. 알림은 [decision]이 ON이고 식당을 하나 이상 골랐고 켠 끼니가 있을 때만 간다([active]).
 * 기본: 아침 끔 07:30, 점심 켬 11:30, 저녁 켬 17:30, 주말 끔.
 */
data class MealSettings(
    val decision: MealDecision = MealDecision.UNDECIDED,
    val restaurants: List<String> = emptyList(),
    val enabled: Map<Meal, Boolean> = DEFAULT_ENABLED,
    val minutes: Map<Meal, Int> = DEFAULT_MINUTES,
    val weekends: Boolean = false,
    /** "나중에"를 누른 뒤 다시 물어볼 수 있는 시각(epoch millis). */
    val askAfter: Long = 0L,
) {
    fun isOn(meal: Meal): Boolean = enabled[meal] ?: DEFAULT_ENABLED.getValue(meal)
    fun minuteOf(meal: Meal): Int = (minutes[meal] ?: DEFAULT_MINUTES.getValue(meal)).coerceIn(0, 1439)

    val active: Boolean get() = decision == MealDecision.ON && restaurants.isNotEmpty() && Meal.values().any(::isOn)

    fun toJson(): JSONObject = JSONObject()
        .put("decision", decision.name)
        .put("restaurants", JSONArray(restaurants))
        .put("enabled", JSONObject().also { o -> Meal.values().forEach { o.put(it.key, isOn(it)) } })
        .put("minutes", JSONObject().also { o -> Meal.values().forEach { o.put(it.key, minuteOf(it)) } })
        .put("weekends", weekends)
        .put("askAfter", askAfter)

    companion object {
        val DEFAULT_ENABLED: Map<Meal, Boolean> = mapOf(Meal.BREAKFAST to false, Meal.LUNCH to true, Meal.DINNER to true)
        val DEFAULT_MINUTES: Map<Meal, Int> = mapOf(Meal.BREAKFAST to 7 * 60 + 30, Meal.LUNCH to 11 * 60 + 30, Meal.DINNER to 17 * 60 + 30)

        fun fromJson(raw: String?): MealSettings {
            val o = runCatching { JSONObject(raw ?: return MealSettings()) }.getOrNull() ?: return MealSettings()
            val en = o.optJSONObject("enabled")
            val mi = o.optJSONObject("minutes")
            val rs = o.optJSONArray("restaurants") ?: JSONArray()
            return MealSettings(
                decision = runCatching { MealDecision.valueOf(o.optString("decision")) }.getOrDefault(MealDecision.UNDECIDED),
                restaurants = (0 until rs.length()).map { rs.optString(it) }.filter { it.isNotBlank() }.distinct(),
                enabled = Meal.values().associateWith { m -> en?.takeIf { it.has(m.key) }?.optBoolean(m.key) ?: DEFAULT_ENABLED.getValue(m) },
                minutes = Meal.values().associateWith { m -> (mi?.takeIf { it.has(m.key) }?.optInt(m.key) ?: DEFAULT_MINUTES.getValue(m)).coerceIn(0, 1439) },
                weekends = o.optBoolean("weekends", false),
                askAfter = o.optLong("askAfter", 0L),
            )
        }
    }
}

/**
 * 알림 시점 계산(순수). 알림 시각에 네트워크로 받지 않는다: 미리 받아 둔 메뉴([DayMenu])만 쓴다.
 * 방해 금지 시간은 적용하지 않는다(사용자가 끼니마다 직접 정한 시각이라 내 마감의 직접 정한 알림과 같게 본다).
 */
object MealPlan {
    data class Slot(val date: LocalDate, val meal: Meal, val at: Instant) {
        val key: String get() = key(date, meal)
    }

    /** 알람이 늦게 울려도 이 시간 안이면 보내고, 넘으면 건너뛴다(끼니가 거의 끝났을 때 오는 메뉴 알림은 쓸모없다). */
    const val GRACE_MS = 90 * 60 * 1000L
    private const val LOOKAHEAD_DAYS = 8L

    fun key(date: LocalDate, meal: Meal): String = "meal:$date:${meal.key}"

    fun isServiceDay(date: LocalDate, s: MealSettings): Boolean =
        s.weekends || (date.dayOfWeek != DayOfWeek.SATURDAY && date.dayOfWeek != DayOfWeek.SUNDAY)

    private fun slots(s: MealSettings, from: LocalDate, days: Long, zone: ZoneId): List<Slot> =
        (0 until days).map { from.plusDays(it) }.filter { isServiceDay(it, s) }.flatMap { d ->
            Meal.values().filter(s::isOn).map { m ->
                val min = s.minuteOf(m)
                Slot(d, m, d.atTime(min / 60, min % 60).atZone(zone).toInstant())
            }
        }.sortedBy { it.at }

    /** 다음 알람 시각(지금 이후의 가장 이른 끼니). 꺼져 있으면 null. */
    fun nextAt(s: MealSettings, now: Instant, zone: ZoneId): Instant? {
        if (!s.active) return null
        return slots(s, now.atZone(zone).toLocalDate(), LOOKAHEAD_DAYS, zone).firstOrNull { it.at.isAfter(now) }?.at
    }

    /** 지금 보낼 끼니: 시각이 지났고 [GRACE_MS] 안이며 아직 안 보낸 것. */
    fun due(s: MealSettings, now: Instant, zone: ZoneId, fired: Set<String>): List<Slot> {
        if (!s.active) return emptyList()
        val today = now.atZone(zone).toLocalDate()
        return slots(s, today.minusDays(1), 2, zone).filter { !it.at.isAfter(now) && now.toEpochMilli() - it.at.toEpochMilli() <= GRACE_MS && it.key !in fired }
    }

    /** 미리 받아 둘 날짜: 오늘과 내일(알림 시각 전에 캐시가 있게). */
    fun prefetchDates(now: Instant, zone: ZoneId): List<LocalDate> = now.atZone(zone).toLocalDate().let { listOf(it, it.plusDays(1)) }

    /**
     * 이 날짜를 새로 받아야 하는가. 오늘 메뉴는 3시간, 앞으로의 메뉴는 12시간이 지나면 다시 받는다(생협이 늦게 올리거나 고칠 수 있다).
     * 메뉴가 비어 있던 날(아직 안 올라옴)은 1시간 뒤 다시 본다. 실패 직후 30분은 다시 시도하지 않는다.
     */
    fun needsFetch(cached: DayMenu?, date: LocalDate, today: LocalDate, nowMs: Long, lastAttemptMs: Long): Boolean {
        if (nowMs - lastAttemptMs in 0 until RETRY_AFTER_MS && (cached == null || cached.fetchedAt < lastAttemptMs)) return false
        if (cached == null) return true
        val age = nowMs - cached.fetchedAt
        val maxAge = when {
            cached.restaurants.none { r -> Meal.values().any { r.entry(it) != null } } -> 3600_000L
            date == today -> 3 * 3600_000L
            else -> 12 * 3600_000L
        }
        return age !in 0 until maxAge
    }

    const val RETRY_AFTER_MS = 30 * 60 * 1000L
}

/** 알림·화면 문구(순수). 해요체, 짧게. */
object MealText {
    data class Text(val title: String, val text: String, val bigText: String)

    private const val MAX_ITEMS = 4
    private const val MAX_NAME = 28

    fun price(p: Int): String = "%,d원".format(p)

    fun item(i: MenuItem): String = buildString {
        append(i.name.take(MAX_NAME))
        if (i.noMeat) append("(고기 없음)")
        i.price?.let { append(' ').append(price(it)) }
    }

    /** 첫 코너만 보일 때의 상한. */
    private const val MAX_CORNER = 12

    /**
     * 고정 메뉴판 가게(생협 제목이 `*`): 머리글(`<버거운's 실속세트 메뉴>`, `< 메 뉴 >`, `<경성 돈카츠>`)로 시작해도 예전 규칙.
     * shortcut: 아는 ID만(목록 밖 새 `*` 가게는 첫 코너 규칙), 그런 가게가 늘면 [MealParser]에서 `*`를 저장해 판정.
     */
    private val FIXED_MENU = setOf("burger", "eng_snack", "b220")

    private fun heading(i: MenuItem) = i.name.startsWith("<") && i.name.endsWith(">")

    /**
     * 홈 카드·알림에 보일 메뉴(2026-12-02 사용자 요청). 칸이 머리글로 시작하면(`<셀프코너> 7,700원`, `<뷔페> 6,500원`, `<식사>`)
     * 그 첫 코너만: 값 있는 머리글은 꺾쇠 없이 맨 앞("셀프코너 7,700원"), 다음 머리글 전까지 전부, 12개까지(주문식 메뉴·TAKE-OUT 같은 뒤 코너는 뺀다).
     * 그 밖(첫 코너가 비었을 때 포함)은 값 있는 메뉴 먼저, 없으면(뷔페 반찬) 앞에서부터 4개. 꺾쇠 머리글(`<+세미뷔페>`)은 값이 없으면 뺀다.
     */
    fun shortItems(e: MealEntry, restaurantId: String): List<MenuItem> {
        val first = e.items.firstOrNull()
        if (first != null && heading(first) && restaurantId !in FIXED_MENU) {
            val head = first.takeIf { it.price != null }?.let { it.copy(name = it.name.trim('<', '>', ' ')) }
            (listOfNotNull(head) + e.items.drop(1).takeWhile { !heading(it) }).take(MAX_CORNER).takeIf { it.isNotEmpty() }?.let { return it }
        }
        val priced = e.items.filter { it.price != null }
        val plain = e.items.filter { it.price == null && !heading(it) }
        return (priced + plain).take(MAX_ITEMS)
    }

    fun time(minute: Int): String = "%d:%02d".format(minute / 60, minute % 60)

    /** 설정 화면 한 줄: "학생회관식당 외 1곳 · 점심 11:30 · 저녁 17:30" / "꺼짐" / "식당을 골라 주세요". */
    fun summary(s: MealSettings, names: (String) -> String = { MealRestaurants.name(it) }): String = when {
        s.decision != MealDecision.ON -> "꺼짐"
        s.restaurants.isEmpty() -> "식당을 골라 주세요"
        Meal.values().none(s::isOn) -> "켠 끼니가 없어요"
        else -> {
            val first = names(s.restaurants.first()) + if (s.restaurants.size > 1) " 외 ${s.restaurants.size - 1}곳" else ""
            (listOf(first) + Meal.values().filter(s::isOn).map { "${it.label} ${time(s.minuteOf(it))}" }).joinToString(" · ")
        }
    }

    fun dayLabel(date: LocalDate, today: LocalDate): String = when (date) {
        today -> "오늘"
        today.plusDays(1) -> "내일"
        else -> "${date.monthValue}/${date.dayOfMonth}"
    }

    /**
     * 끼니 알림. 고른 식당 중 그 끼니 메뉴가 있는 곳만(고른 순서). 하나도 없으면 null(보내지 않음).
     * 제목 "오늘 점심 · 학생회관식당 외 2곳", 접힌 본문은 첫 식당의 메뉴, 펼치면 식당마다 운영 시간과 메뉴.
     */
    fun notice(meal: Meal, menu: DayMenu?, restaurants: List<String>, today: LocalDate): Text? {
        if (menu == null) return null
        val shown = restaurants.mapNotNull { id -> menu.restaurant(id)?.let { r -> r.entry(meal)?.let { r to it } } }
        if (shown.isEmpty()) return null
        val (first, firstEntry) = shown.first()
        val title = "${dayLabel(menu.date, today)} ${meal.label} · ${first.name}" + if (shown.size > 1) " 외 ${shown.size - 1}곳" else ""
        val text = shortItems(firstEntry, first.id).joinToString(" · ") { item(it) }
        val big = shown.joinToString("\n\n") { (r, e) ->
            val head = r.name + (e.hours?.let { " · $it" } ?: "")
            head + "\n" + shortItems(e, r.id).joinToString(" · ") { item(it) }
        }
        return Text(title, text, big)
    }
}

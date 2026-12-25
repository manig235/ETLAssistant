package kr.snu.etlassistant.sync

import org.json.JSONArray
import org.json.JSONObject

/*
 * 기기 간 연동(2026-12-08): 사용자가 고른 파일 하나(`youngmin-sync.json`)에 내 일정·시간표·숨김·과목별 알림·앱 설정을 두고
 * 기기마다 읽기 → 병합 → 바뀌었으면 쓰기로 맞춘다. 형식과 병합은 android.* 없이 여기 한 곳(iOS·Windows가 같은 형식을 쓴다).
 * 형식·키 목록은 docs/sync.md.
 *
 * 모든 정보는 평평한 키 → 항목으로 다룬다. 항목마다 마지막으로 바뀐 시각([SyncEntry.at])이 있고, 지운 항목은 값 없는 묘비로 30일 남긴다.
 * 키별로 늦게 바뀐 쪽이 이긴다(같으면 파일 쪽). 반복 마감의 완료·건너뛴 회차는 회차마다 따로 키라 두 기기에서 다른 회차를 끝내도 둘 다 남는다.
 */

/** 항목 하나. [data]는 정렬된 JSON 글([SyncJson.canonical]), null이면 지운 항목(묘비). [at]은 바뀐 시각(epoch ms). */
data class SyncEntry(val at: Long, val data: String?)

object SyncEngine {
    const val FORMAT = "youngmin-sync"
    const val VERSION = 1
    const val FILE_NAME = "youngmin-sync.json"
    const val TOMBSTONE_MS = 30L * 24 * 3600 * 1000

    sealed interface Read {
        data class Ok(val entries: Map<String, SyncEntry>, val school: String?) : Read
        /** 빈 파일(방금 만든 파일). */
        object Empty : Read
        /** 다른 (새) 버전이 만든 파일: 덮어쓰지 않는다. */
        data class Unsupported(val version: Int) : Read
        /** 깨졌거나 연동 파일이 아님: 덮어쓰지 않는다. */
        object Broken : Read
    }

    fun parse(text: String?): Read {
        if (text.isNullOrBlank()) return Read.Empty
        val o = try { JSONObject(text) } catch (_: Exception) { return Read.Broken }
        if (o.optString("format") != FORMAT) return Read.Broken
        val v = o.optInt("version", -1)
        if (v != VERSION) return if (v > VERSION) Read.Unsupported(v) else Read.Broken
        val e = o.optJSONObject("entries") ?: return Read.Broken
        return Read.Ok(entriesFrom(e), o.optString("school").ifBlank { null })
    }

    fun write(entries: Map<String, SyncEntry>, school: String?, now: Long): String = JSONObject()
        .put("format", FORMAT)
        .put("version", VERSION)
        .put("writtenAt", now)
        .put("school", school ?: JSONObject.NULL)
        .put("entries", entriesJson(entries))
        .toString()

    fun entriesJson(entries: Map<String, SyncEntry>): JSONObject = JSONObject().also { o ->
        entries.toSortedMap().forEach { (k, e) ->
            o.put(k, JSONObject().put("at", e.at).apply {
                if (e.data == null) put("deleted", true) else put("value", SyncJson.parseValue(e.data))
            })
        }
    }

    /** 모르는 모양의 항목은 건너뛴다. */
    fun entriesFrom(o: JSONObject): Map<String, SyncEntry> {
        val out = HashMap<String, SyncEntry>()
        for (k in o.keys()) {
            val x = o.optJSONObject(k) ?: continue
            if (!x.has("at")) continue
            val at = x.optLong("at", -1L).takeIf { it >= 0 } ?: continue
            out[k] = when {
                x.optBoolean("deleted") -> SyncEntry(at, null)
                x.has("value") -> SyncEntry(at, SyncJson.canonical(x.opt("value")))
                else -> continue
            }
        }
        return out
    }

    /**
     * 지금 기기 값([current]: 키 → 정렬된 JSON)을 지난번까지 알던 항목([known])과 비교해 바뀐 것에 [now]를 찍는다.
     * 사라진 키는 묘비가 된다. [initial](이 기기에서 연동을 막 켬)이면 원래 있던 값은 0을 찍어 파일 쪽 값이 이기게 한다
     * (새 기기의 기본 설정이 쓰던 기기의 설정을 덮지 않게).
     */
    fun stamp(known: Map<String, SyncEntry>, current: Map<String, String>, now: Long, initial: Boolean): Map<String, SyncEntry> {
        val out = HashMap(known)
        for ((k, v) in current) if (known[k]?.data != v) out[k] = SyncEntry(if (initial) 0L else now, v)
        for ((k, e) in known) if (e.data != null && k !in current) out[k] = SyncEntry(now, null)
        return out
    }

    /** 키별로 늦게 바뀐 쪽이 이긴다(같으면 [remote]). 30일 지난 묘비는 버린다. */
    fun merge(local: Map<String, SyncEntry>, remote: Map<String, SyncEntry>, now: Long): Map<String, SyncEntry> {
        val out = HashMap<String, SyncEntry>()
        for (k in local.keys + remote.keys) {
            val l = local[k]
            val r = remote[k]
            val win = when {
                l == null -> r!!
                r == null -> l
                l.at > r.at -> l
                else -> r
            }
            if (win.data == null && now - win.at > TOMBSTONE_MS) continue
            out[k] = win
        }
        return out
    }

    fun live(entries: Map<String, SyncEntry>): Map<String, String> =
        entries.mapNotNull { (k, e) -> e.data?.let { k to it } }.toMap()
}

/** 정렬된 JSON 글: 기기마다 키 순서가 달라도 같은 값이면 같은 글이 되게(안 그러면 서로 "바뀜"으로 보고 끝없이 다시 쓴다). */
object SyncJson {
    fun canonical(v: Any?): String = when (v) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> v.keys().asSequence().toList().sorted().joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonical(v.opt(it)) }
        is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canonical(v.opt(it)) }
        is String -> JSONObject.quote(v)
        is Boolean -> v.toString()
        is Int, is Long, is Short, is Byte -> v.toString()
        is Number -> v.toDouble().let { d -> if (d == Math.rint(d) && !d.isInfinite() && Math.abs(d) < 1e15) d.toLong().toString() else d.toString() }
        else -> JSONObject.quote(v.toString())
    }

    /** [canonical] 글을 JSON 값으로(파일에 그대로 넣는다). */
    fun parseValue(s: String): Any = org.json.JSONTokener(s).nextValue()

    fun obj(s: String): JSONObject? = runCatching { JSONObject(s) }.getOrNull()
}

/**
 * 저장소 ↔ 항목. 각 저장소가 앱 안에 쓰는 JSON 글을 그대로 받아 항목으로 나누고, 다시 그 모양으로 합친다(검증은 저장소의 원래 파서가 한다).
 * 키: `mine:{id}`(내 마감·시험, 완료·건너뛴 회차 빼고), `mine:{id}:done:{날짜}`, `mine:{id}:skip:{날짜}`, `class:{과목 ID}`(직접 넣은 수업),
 * `change:{id}`(보강·휴강), `hidden:{과목}:{과제}`(숨긴 과제), `course:{과목 ID}`(과목별 알림), `set:{저장소}:{키}`(앱 설정).
 */
object SyncCodec {
    const val MINE = "mine"
    const val CLASS = "class"
    const val CHANGE = "change"
    const val HIDDEN = "hidden"
    const val COURSE = "course"
    const val SET = "set"

    /**
     * 연동하는 앱 설정(저장소 → 키 → 종류: b 참/거짓, i 정수, s 글). 기기와 무관한 것만. 빼는 것: 정확한 알람·배터리 최적화(시스템 권한),
     * 캘린더 연동 대상(기기 계정), 아이콘 별칭(런처), 받은 파일 정리(그 기기 파일), 비서 쓰기 권한(기기마다 동의),
     * AI 모델·추론 강도(계정마다 목록이 다름), 화면 안내 표시 기록(1시간 전 묻는 창 닫은 횟수 `lastHourAsks` 포함),
     * 학교 공지의 본 글·확인 시각 기록(`school_notice`의 `state`). 종류가 다른 값은 받지 않는다(저장소가 읽다 죽지 않게).
     */
    val SETTINGS: Map<String, Map<String, Char>> = mapOf(
        "notify_settings" to mapOf(
            "deadlineAlerts" to 'b', "announcementAlerts" to 'b', "deadlineWindowsMinutes" to 's', "deadlineWindowsHours" to 's',
            "deadlineWindowsVersion" to 'i', "deadlineWindowsDefault2" to 'b', "briefEnabled" to 'b', "briefMinutesOfDay" to 's',
            "quietEnabled" to 'b', "quietStartMinutes" to 'i', "quietEndMinutes" to 'i', "hideContentOnLockScreen" to 'b',
            "changeAlerts" to 'b', "classAlerts" to 'b', "classLeadMinutes" to 'i', "submitAlerts" to 'b', "submitOkAlerts2" to 'b',
            "newFileAlerts" to 'b', "examDoneAlerts" to 'b', "aiNoticeSummary" to 'b',
            "lastHourMode" to 's', "morningAlarmCheck" to 'b', "resumeDate" to 's',
        ),
        // 학교 공지는 고른 게시판·키워드만. 새로 받은 게시판은 그 기기의 첫 확인이 기준선만 잡는다.
        "school_notice" to mapOf("boards" to 's', "keywords" to 's'),
        "meal_settings" to mapOf("settings" to 's'),
        "appearance" to mapOf("mode" to 's'),
        "app_settings" to mapOf("casualTone" to 'b'),
        "app_look" to mapOf("title" to 's'),
        "study_settings" to mapOf("publicExams" to 'b'),
    )

    fun domain(key: String): String = key.substringBefore(':')

    // ---- 내 마감·시험 ----

    /** [arrayJson]: `my_deadlines`의 `items`(배열). */
    fun deadlines(arrayJson: String?): Map<String, String> {
        val arr = array(arrayJson) ?: return emptyMap()
        val out = HashMap<String, String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optLong("id", 0L).takeIf { it != 0L } ?: continue
            for ((field, part) in listOf("doneDates" to "done", "skipDates" to "skip")) {
                val d = o.optJSONArray(field) ?: continue
                for (j in 0 until d.length()) d.optString(j).takeIf { it.isNotBlank() }?.let { out["$MINE:$id:$part:$it"] = "true" }
                o.remove(field)
            }
            out["$MINE:$id"] = SyncJson.canonical(o)
        }
        return out
    }

    fun deadlinesJson(live: Map<String, String>): String = JSONArray().also { arr ->
        for ((k, v) in live.toSortedMap()) {
            val parts = k.split(':')
            if (parts.size != 2 || parts[0] != MINE) continue
            val o = SyncJson.obj(v) ?: continue
            for ((field, part) in listOf("doneDates" to "done", "skipDates" to "skip")) {
                val dates = live.keys.filter { it.startsWith("$k:$part:") }.map { it.substringAfterLast(':') }.sorted()
                if (dates.isNotEmpty()) o.put(field, JSONArray(dates))
            }
            arr.put(o)
        }
    }.toString()

    // ---- 직접 넣은 수업 ----

    /** [weeklyJson]: `timetable`의 `custom`(주간 시간표 모양, 직접 넣은 수업만). */
    fun customClasses(weeklyJson: String?): Map<String, String> =
        objects(obj(weeklyJson)?.optJSONArray("courses")).associate { "$CLASS:${it.optLong("course_id")}" to SyncJson.canonical(it) }

    fun customClassesJson(live: Map<String, String>): String = JSONObject()
        .put("version", 2).put("ids", "").put("fetchedAt", 0).put("errors", JSONArray())
        .put("courses", JSONArray(of(live, CLASS)))
        .toString()

    // ---- 보강·휴강 ----

    fun changes(arrayJson: String?): Map<String, String> =
        objects(array(arrayJson)).associate { "$CHANGE:${it.optLong("id")}" to SyncJson.canonical(it) }

    fun changesJson(live: Map<String, String>): String = JSONArray(of(live, CHANGE)).toString()

    // ---- 숨긴 과제 ----

    fun hidden(stateJson: String?): Map<String, String> =
        objects(obj(stateJson)?.optJSONArray("items")).associate { "$HIDDEN:${it.optLong("course_id")}:${it.optLong("assignment_id")}" to SyncJson.canonical(it) }

    fun hiddenJson(live: Map<String, String>): String = JSONObject().put("version", 1).put("items", JSONArray(of(live, HIDDEN))).toString()

    // ---- 과목별 알림(끄기·숨기기·시간표 숨김). 받아 둔 과목 목록(known)은 캐시라 빼다 ----

    fun courses(stateJson: String?): Map<String, String> {
        val c = obj(stateJson)?.optJSONObject("courses") ?: return emptyMap()
        return c.keys().asSequence().mapNotNull { k -> c.optJSONObject(k)?.let { "$COURSE:$k" to SyncJson.canonical(it) } }.toMap()
    }

    fun coursesJson(live: Map<String, String>): String = JSONObject().put("version", 1).put("courses", JSONObject().also { o ->
        for ((k, v) in live) if (domain(k) == COURSE) SyncJson.obj(v)?.let { o.put(k.substringAfter(':'), it) }
    }).toString()

    // ---- 앱 설정(저장소의 값을 종류와 함께) ----

    fun settingKey(file: String, key: String) = "$SET:$file:$key"

    /** 저장소 값 → 항목 글(JSON 값 그대로). 종류가 [type]과 다르면 null. */
    fun setting(type: Char, value: Any?): String? = when {
        (type == 'b' && value is Boolean) || (type == 'i' && value is Int) || (type == 's' && value is String) -> SyncJson.canonical(value)
        else -> null
    }

    /** 항목 글 → 저장소 값. 종류가 [type]과 다르면 null. */
    fun settingValue(type: Char, data: String): Any? {
        val v = runCatching { SyncJson.parseValue(data) }.getOrNull()
        return when {
            type == 'b' && v is Boolean -> v
            type == 'i' && v is Number && v.toDouble() == v.toInt().toDouble() -> v.toInt()
            type == 's' && v is String -> v
            else -> null
        }
    }

    // ---- 공통 ----

    private fun of(live: Map<String, String>, domain: String): List<JSONObject> =
        live.toSortedMap().filterKeys { domain(it) == domain }.values.mapNotNull(SyncJson::obj)

    private fun array(s: String?): JSONArray? = s?.let { runCatching { JSONArray(it) }.getOrNull() }
    private fun obj(s: String?): JSONObject? = s?.let(SyncJson::obj)
    private fun objects(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }
}

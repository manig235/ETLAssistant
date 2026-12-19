package kr.snu.etlassistant.sync

import kr.snu.etlassistant.notify.MyDeadline
import kr.snu.etlassistant.notify.MyDeadlines
import kr.snu.etlassistant.notify.MyRepeat
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate

class SyncEngineTest {
    private val day = 24L * 3600 * 1000
    private val now = 100 * day

    private fun e(at: Long, data: String?) = SyncEntry(at, data)

    @Test fun bothSidesAddKeepsBoth() {
        val m = SyncEngine.merge(mapOf("mine:1" to e(now - 10, "{\"a\":1}")), mapOf("mine:2" to e(now - 5, "{\"b\":2}")), now)
        assertEquals(setOf("mine:1", "mine:2"), SyncEngine.live(m).keys)
    }

    @Test fun sameItemEditedOnBothSidesLaterWins() {
        val remote = mapOf("mine:1" to e(now - 5, "\"remote\""))
        assertEquals("\"remote\"", SyncEngine.merge(mapOf("mine:1" to e(now - 10, "\"local\"")), remote, now)["mine:1"]!!.data)
        assertEquals("\"local\"", SyncEngine.merge(mapOf("mine:1" to e(now - 1, "\"local\"")), remote, now)["mine:1"]!!.data)
        // 같은 시각이면 파일 쪽
        assertEquals("\"remote\"", SyncEngine.merge(mapOf("mine:1" to e(now - 5, "\"local\"")), remote, now)["mine:1"]!!.data)
    }

    @Test fun deletionBecomesTombstoneAndWins() {
        val known = mapOf("change:7" to e(now - 100, "{}"))
        val stamped = SyncEngine.stamp(known, emptyMap(), now - 1, initial = false)
        assertEquals(e(now - 1, null), stamped["change:7"])
        // 다른 기기에는 지우기 전 값이 남아 있다 → 묘비가 이긴다
        val merged = SyncEngine.merge(stamped, mapOf("change:7" to e(now - 100, "{}")), now)
        assertTrue("change:7" !in SyncEngine.live(merged))
        assertEquals(e(now - 1, null), merged["change:7"])
        // 지운 뒤 다른 기기에서 고친 것은 살아난다(나중 쓰기)
        assertEquals("{\"x\":1}", SyncEngine.merge(stamped, mapOf("change:7" to e(now, "{\"x\":1}")), now)["change:7"]!!.data)
    }

    @Test fun oldTombstonesExpire() {
        val old = now - SyncEngine.TOMBSTONE_MS - 1
        val m = SyncEngine.merge(mapOf("hidden:1:2" to e(old, null)), mapOf("hidden:3:4" to e(now - day, null)), now)
        assertNull(m["hidden:1:2"])
        assertEquals(e(now - day, null), m["hidden:3:4"])
    }

    @Test fun settingsMergePerKey() {
        val a = SyncCodec.settingKey("notify_settings", "quietEnabled")
        val b = SyncCodec.settingKey("appearance", "mode")
        val base = mapOf(a to e(0, "false"), b to e(0, "\"system\""))
        val local = SyncEngine.stamp(base, mapOf(a to "true", b to "\"system\""), now - 10, initial = false)
        val remote = SyncEngine.stamp(base, mapOf(a to "false", b to "\"dark\""), now - 5, initial = false)
        val live = SyncEngine.live(SyncEngine.merge(local, remote, now))
        assertEquals("true", live[a])
        assertEquals("\"dark\"", live[b])
    }

    @Test fun firstLinkLosesToFile() {
        val key = SyncCodec.settingKey("notify_settings", "briefEnabled")
        val fresh = SyncEngine.stamp(emptyMap(), mapOf(key to "true", "mine:5" to "{}"), now, initial = true)
        assertEquals(0L, fresh[key]!!.at)
        val live = SyncEngine.live(SyncEngine.merge(fresh, mapOf(key to e(0, "false")), now))
        assertEquals("false", live[key])
        assertEquals("{}", live["mine:5"]) // 이 기기에만 있던 일정은 합쳐진다
    }

    @Test fun parseRejectsUnknownVersionAndBrokenFiles() {
        assertEquals(SyncEngine.Read.Empty, SyncEngine.parse("  "))
        assertEquals(SyncEngine.Read.Broken, SyncEngine.parse("{\"format\":\"youngmin-sync\",\"version\":1"))
        assertEquals(SyncEngine.Read.Broken, SyncEngine.parse("{\"hello\":1}"))
        assertEquals(SyncEngine.Read.Broken, SyncEngine.parse("%PDF-1.4"))
        assertEquals(SyncEngine.Read.Unsupported(2), SyncEngine.parse("{\"format\":\"youngmin-sync\",\"version\":2,\"entries\":{}}"))
    }

    @Test fun writeParseRoundTripIgnoresKeyOrder() {
        val entries = mapOf(
            "mine:1" to e(5, SyncJson.canonical(JSONObject("{\"title\":\"과제\",\"due\":1733000000000,\"id\":1}"))),
            "mine:2" to e(6, null),
        )
        val text = SyncEngine.write(entries, "snu", now) + "     " // "w"로 덮어쓴 뒤 남은 공백
        val r = SyncEngine.parse(text) as SyncEngine.Read.Ok
        assertEquals(entries, r.entries)
        assertEquals("snu", r.school)
        assertEquals(SyncJson.canonical(JSONObject("{\"id\":1,\"due\":1733000000000,\"title\":\"과제\"}")), entries["mine:1"]!!.data)
    }

    @Test fun settingsRejectWrongTypes() {
        assertEquals(true, SyncCodec.settingValue('b', SyncCodec.setting('b', true)!!))
        assertEquals(30, SyncCodec.settingValue('i', SyncCodec.setting('i', 30)!!))
        assertNull(SyncCodec.setting('b', "true"))
        assertNull(SyncCodec.settingValue('b', "\"true\""))
        assertNull(SyncCodec.settingValue('i', "1.5"))
        assertNull(SyncCodec.settingValue('s', "{oops"))
        // 2026-12-08 더한 설정: 종류 표가 저장소 모양과 맞는지, 기록(묻는 창 횟수·본 글)은 빠졌는지
        assertEquals('s', SyncCodec.SETTINGS["notify_settings"]!!["lastHourMode"])
        assertEquals('b', SyncCodec.SETTINGS["notify_settings"]!!["morningAlarmCheck"])
        assertEquals(mapOf("boards" to 's', "keywords" to 's'), SyncCodec.SETTINGS["school_notice"])
        assertNull(SyncCodec.SETTINGS["notify_settings"]!!["lastHourAsks"])
    }

    @Test fun repeatingOccurrencesCompletedOnBothDevicesAreKept() {
        val d1 = LocalDate.of(2026, 12, 7)
        val d2 = LocalDate.of(2026, 12, 14)
        val item = MyDeadline(id = 1733000000000L, title = "주간 퀴즈", due = Instant.parse("2026-11-30T14:59:00Z"),
            repeat = MyRepeat(MyRepeat.Freq.WEEKLY, setOf(DayOfWeek.MONDAY)))
        fun flat(d: MyDeadline) = SyncCodec.deadlines(MyDeadlines.toJson(listOf(d)))
        val base = SyncEngine.stamp(emptyMap(), flat(item), now - day, initial = true)
        val phone = SyncEngine.stamp(base, flat(item.copy(doneDates = setOf(d1))), now - 10, initial = false)
        val tablet = SyncEngine.stamp(base, flat(item.copy(doneDates = setOf(d2), skipDates = setOf(d1.plusDays(14)))), now - 5, initial = false)
        val both = SyncEngine.merge(phone, tablet, now)
        val merged = MyDeadlines.fromJson(SyncCodec.deadlinesJson(SyncEngine.live(both)))
        assertEquals(1, merged.size)
        assertEquals(setOf(d1, d2), merged[0].doneDates)
        assertEquals(setOf(d1.plusDays(14)), merged[0].skipDates)
        // 한 기기에서 완료를 되돌리면 그 회차만 풀린다
        val undone = SyncEngine.stamp(both, flat(merged[0].copy(doneDates = setOf(d2))), now + 1, initial = false)
        assertEquals(setOf(d2), MyDeadlines.fromJson(SyncCodec.deadlinesJson(SyncEngine.live(SyncEngine.merge(undone, tablet, now + 2))))[0].doneDates)
    }

    @Test fun storeFormatsRoundTrip() {
        val changes = "[{\"id\":5,\"date\":\"2026-12-09\",\"kind\":\"휴강\",\"course\":\"회로이론\",\"course_id\":null,\"start\":null,\"end\":null,\"room\":null,\"note\":null}]"
        assertEquals(setOf("change:5"), SyncCodec.changes(changes).keys)
        assertEquals(SyncCodec.changes(changes), SyncCodec.changes(SyncCodec.changesJson(SyncCodec.changes(changes))))
        val hidden = "{\"version\":1,\"items\":[{\"course_id\":3,\"assignment_id\":4,\"name\":\"점수\",\"course\":\"수학\",\"due\":null,\"hidden_at\":1}]}"
        assertEquals(setOf("hidden:3:4"), SyncCodec.hidden(hidden).keys)
        assertEquals(SyncCodec.hidden(hidden), SyncCodec.hidden(SyncCodec.hiddenJson(SyncCodec.hidden(hidden))))
        val courses = "{\"version\":1,\"courses\":{\"9\":{\"mode\":\"hide\",\"name\":\"물리\",\"timetable\":true}},\"known\":[{\"id\":9,\"name\":\"물리\"}],\"knownAt\":3}"
        assertEquals(setOf("course:9"), SyncCodec.courses(courses).keys)
        assertEquals(SyncCodec.courses(courses), SyncCodec.courses(SyncCodec.coursesJson(SyncCodec.courses(courses))))
        val custom = "{\"version\":2,\"ids\":\"\",\"fetchedAt\":0,\"errors\":[],\"courses\":[{\"course_id\":-17,\"name\":\"스터디\",\"professor\":null,\"credits\":null,\"meetings\":[{\"day\":\"월\",\"start\":\"10:00\",\"end\":\"11:00\",\"room\":null}]}]}"
        assertEquals(setOf("class:-17"), SyncCodec.customClasses(custom).keys)
        assertEquals(SyncCodec.customClasses(custom), SyncCodec.customClasses(SyncCodec.customClassesJson(SyncCodec.customClasses(custom))))
    }
}

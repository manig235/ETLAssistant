package kr.snu.etlassistant.etl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 학교 판정(2026-12-05, 연세대 LearnUs 1차). */
class SchoolTest {

    @Test fun storedValueWinsThenExistingUsersAreSnu() {
        assertEquals(School.YONSEI, School.decide("yonsei", existingUser = true))
        assertEquals(School.SNU, School.decide("snu", existingUser = false))
        // 저장값이 없으면: 쓰던 사람은 서울대, 새 폰은 미선택(서울대처럼 동작)
        assertEquals(School.SNU, School.decide(null, existingUser = true))
        assertNull(School.decide(null, existingUser = false))
        assertEquals(School.SNU, School.decide("weird", existingUser = true))
        assertNull(School.decide("weird", existingUser = false))
        assertEquals(School.SNU, School.current) // 기본
    }

    @Test fun schoolValues() {
        assertEquals("https://myetl.snu.ac.kr/courses/5", School.SNU.courseUrl(5))
        assertEquals("https://ys.learnus.org/course/view.php?id=5", School.YONSEI.courseUrl(5))
        assertEquals("원래 문구", School.SNU.authRejected("원래 문구"))
        assertTrue("LearnUs" in School.YONSEI.authRejected("원래 문구"))
        assertEquals("https://myetl.snu.ac.kr/profile/settings", School.SNU.tokenSettingsUrl)
        assertNull(School.YONSEI.tokenSettingsUrl)
        assertTrue(School.SNU.hiddenTools.isEmpty() && School.SNU.meal && School.SNU.newFileAlerts)
        assertFalse(School.YONSEI.meal || School.YONSEI.newFileAlerts)
        // 학교별 값은 사이트 값에서 온다(토큰 저장소 이름도 사이트 ID별이라 겹치면 안 된다).
        assertEquals(MoodleLogin.YONSEI.base, School.YONSEI.origin)
        assertEquals("LearnUs", School.YONSEI.lmsName)
        val sites = School.entries.mapNotNull { it.moodle }
        assertEquals(sites.size, sites.map { it.id }.toSet().size)
        assertEquals(School.entries.size, School.entries.map { it.id }.toSet().size)
    }

    @Test fun switchWipeKeepsGeneratedFilesAndClearsMeal() {
        val sw = DemoWipe.SWITCH_CLEAR_PREFS
        assertFalse("generated_files" in sw)
        for (n in listOf("meal_settings", "meal_cache", "meal_alarm", "my_deadlines", "timetable", "etl_snapshot", "notify_history")) assertTrue(n, n in sw)
        for (n in listOf("etl_secure", "school", "demo_mode", "app_settings", "notify_settings")) assertFalse(n, n in sw)
        assertEquals(sw.size, sw.toSet().size)
        assertEquals(DemoWipe.CLEAR_PREFS - "generated_files", sw.filter { it in DemoWipe.CLEAR_PREFS })
    }
}

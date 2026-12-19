package kr.snu.etlassistant.notify

import kr.snu.etlassistant.etl.School
import kr.snu.etlassistant.widget.DeadlineWidgetLogic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** 알림·위젯 링크: 서울대는 그대로, Moodle 학교는 그 사이트 주소(과목 화면)로 대신한다. */
class SchoolLinksTest {

    @After fun reset() { School.current = School.SNU }

    private val now = Instant.parse("2026-11-20T00:00:00Z")
    private fun item(url: String?) = AssignmentItem(10, "과목", 9, "과제", now.plusSeconds(60), true, null, url, false, false)
    private fun ann(url: String?) = AnnouncementItem(4, 10, "과목", "공지", now, url, "본문")

    @Test fun snuUnchanged() {
        assertEquals("https://myetl.snu.ac.kr/", NoticeText.ETL_PREFIX)
        assertEquals("https://myetl.snu.ac.kr/courses/10/assignments/9", NoticeText.assignmentUrl(item(null)))
        assertEquals("https://myetl.snu.ac.kr/courses/10/discussion_topics/4", NoticeText.announcementUrl(ann("https://evil.example/")))
        assertEquals("https://myetl.snu.ac.kr/courses/10", NoticeText.collectionUrl(listOf(10L)))
        assertNull(NoticeText.safeUrl("https://ys.learnus.org/mod/assign/view.php?id=1"))
        assertEquals("https://myetl.snu.ac.kr/courses/10/assignments/9",
            DeadlineWidgetLogic.items(listOf(item("https://ys.learnus.org/x")), emptyList(), now).single().url)
    }

    @Test fun moodleSchoolUsesItsSite() {
        School.current = School.YONSEI
        val view = "https://ys.learnus.org/mod/assign/view.php?id=77"
        assertEquals(view, NoticeText.assignmentUrl(item(view)))
        assertEquals("https://ys.learnus.org/course/view.php?id=10", NoticeText.assignmentUrl(item(null)))
        assertEquals("https://ys.learnus.org/course/view.php?id=10", NoticeText.assignmentUrl(item("https://myetl.snu.ac.kr/courses/10/assignments/9")))
        assertEquals("https://ys.learnus.org/course/view.php?id=10", NoticeText.announcementUrl(ann(null)))
        assertEquals("https://ys.learnus.org/course/view.php?id=10", NoticeText.collectionUrl(listOf(10L)))
        assertEquals("https://ys.learnus.org/", NoticeText.collectionUrl(listOf(10L, 11L)))
        assertEquals(view, DeadlineWidgetLogic.items(listOf(item(view)), emptyList(), now).single().url)
        assertEquals("https://ys.learnus.org/course/view.php?id=10", DeadlineWidgetLogic.items(listOf(item(null)), emptyList(), now).single().url)
    }
}

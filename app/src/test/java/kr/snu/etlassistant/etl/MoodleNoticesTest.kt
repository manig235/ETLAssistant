package kr.snu.etlassistant.etl

import kr.snu.etlassistant.etl.MoodleNotices.RELOGIN_DONE
import kr.snu.etlassistant.etl.MoodleNotices.RELOGIN_PENDING
import kr.snu.etlassistant.etl.MoodleNotices.reloginStep
import kr.snu.etlassistant.notify.Channel
import kr.snu.etlassistant.notify.Notice
import kr.snu.etlassistant.notify.NoticeRouting
import kr.snu.etlassistant.notify.NoticeTap
import org.junit.Assert.assertEquals
import org.junit.Test

/** 확인 작업의 다시 로그인 알림: 세션이 있다가 끝난 때만, 한 번만, 방해 금지면 끝난 뒤. */
class MoodleNoticesTest {
    @Test fun noCookieNeverNags() {
        // 쿠키를 받은 적 없으면 확인 작업이 ended를 넘기지 않는다(forCheck가 null).
        assertEquals(null to false, reloginStep(null, ended = false, quiet = false))
    }

    @Test fun endedNotifiesOnce() {
        assertEquals(RELOGIN_PENDING to true, reloginStep(null, ended = true, quiet = false))
        // 보낸 뒤(done) 다음 확인들은 조용하다.
        assertEquals(RELOGIN_DONE to false, reloginStep(RELOGIN_DONE, ended = false, quiet = false))
    }

    @Test fun quietDefersUntilLater() {
        val (s, post) = reloginStep(null, ended = true, quiet = true)
        assertEquals(RELOGIN_PENDING to false, s to post)
        assertEquals(RELOGIN_PENDING to true, reloginStep(s, ended = false, quiet = false))
    }

    @Test fun endedLogLine() {
        val now = 100L * 3_600_000
        assertEquals("[LMS 공지] moodle session ended (yonsei): alive 26.3h, last ok 0.9h before",
            MoodleNotices.endedLine("yonsei", now - 94_680_000, now - 3_240_000, now))
        assertEquals("[LMS 공지] moodle session ended (kaist): alive ?, last ok ? before", MoodleNotices.endedLine("kaist", 0, 0, now))
    }

    @Test fun tapOpensLogin() {
        assertEquals(NoticeTap.LOGIN, NoticeRouting.tap(Notice(Channel.DEADLINE, "t", "x", tag = "moodle-relogin", login = true)))
    }
}

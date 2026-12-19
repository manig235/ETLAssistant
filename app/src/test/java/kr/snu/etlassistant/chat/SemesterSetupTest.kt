package kr.snu.etlassistant.chat

import kr.snu.etlassistant.chat.SemesterSetup.State
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class SemesterSetupTest {
    @Test fun keyUsesFetchedTermElseDate() {
        assertEquals(20263, SemesterSetup.key(20263, LocalDate.of(2027, 3, 5)))
        assertEquals(20271, SemesterSetup.key(null, LocalDate.of(2027, 3, 1)))
        assertEquals(20263, SemesterSetup.key(null, LocalDate.of(2026, 12, 8)))
        assertEquals(20263, SemesterSetup.key(null, LocalDate.of(2027, 2, 28))) // 1~2월은 지난 2학기
    }

    @Test fun visibleOncePerTermAndHiddenWithoutEtlOrInTrial() {
        assertTrue(SemesterSetup.visible(true, false, 20263, emptyMap())) // 기존 사용자: 기록이 없으니 한 번
        assertFalse(SemesterSetup.visible(false, false, 20263, emptyMap()))
        assertFalse(SemesterSetup.visible(true, true, 20263, emptyMap()))
        assertFalse(SemesterSetup.visible(true, false, 20263, mapOf(20263 to State.DONE)))
        assertFalse(SemesterSetup.visible(true, false, 20263, mapOf(20263 to State.DISMISSED)))
        assertTrue(SemesterSetup.visible(true, false, 20271, mapOf(20263 to State.DONE))) // 새 학기면 다시
    }

    @Test fun requestMentionsSyllabusOnlyForSnu() {
        assertTrue(SemesterSetup.request(true).contains("강의계획서"))
        assertFalse(SemesterSetup.request(false, "LearnUs").contains("강의계획서"))
        assertTrue(SemesterSetup.request(false, "LearnUs").contains("LearnUs 과제"))
    }
}

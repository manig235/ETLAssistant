package kr.snu.etlassistant.debug

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kr.snu.etlassistant.chat.ScoreStatsScreen
import kr.snu.etlassistant.etl.EtlLogic
import kr.snu.etlassistant.etl.ScoreSource
import kr.snu.etlassistant.etl.ScoreStatEntry
import kr.snu.etlassistant.etl.ScoreStatistics
import kr.snu.etlassistant.etl.ScoreStats
import kr.snu.etlassistant.etl.ScoreSummary
import java.time.LocalDateTime

/**
 * 디버그 빌드 전용: 성적 통계 화면을 지어낸 자료로만 그린다(홍보 스크린샷용). 저장소(ScoreStatsStore 등)·네트워크를 쓰지 않고
 * 버튼은 아무것도 하지 않는다(과목 칩만 바뀐다).
 *
 *   adb shell am start -n kr.snu.etlassistant.phase0/kr.snu.etlassistant.debug.ScoreStatsPreviewActivity [--es theme light|dark]
 */
class ScoreStatsPreviewActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        when (intent.getStringExtra("theme")) {
            "light" -> delegate.localNightMode = AppCompatDelegate.MODE_NIGHT_NO
            "dark" -> delegate.localNightMode = AppCompatDelegate.MODE_NIGHT_YES
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val rows = ScoreStats.rows(entries())
        val courses = ScoreSummary.courses(rows)
        setContent {
            var course by remember { mutableStateOf(ScoreSummary.idKey(CIRCUIT)) }
            ScoreStatsScreen(
                rows = rows, hiddenCount = 0, loading = false,
                onBack = {}, onRefresh = {}, onDelete = {}, onSetScore = { _, _, _ -> },
                courses = courses, course = course, onCourse = { course = it },
                pending = emptyList(), needsId = false, onSaveId = {}, onResolve = {},
                opening = emptySet(), onOpenFile = {}, onUpload = {},
            )
        }
    }

    private fun at(month: Int, day: Int) = LocalDateTime.of(2026, month, day, 18, 0).atZone(EtlLogic.KST).toInstant().toEpochMilli()

    private fun entries() = listOf(
        ScoreStatEntry("ann:$CIRCUIT:mid", ScoreSource.ANNOUNCEMENT, CIRCUIT, "회로이론", null, "중간고사",
            ScoreStatistics(min = 18.0, max = 98.0, mean = 63.5, q1 = 52.0, median = 64.0, q3 = 76.0, count = 87), 79.0, 100.0, at(10, 30)),
        ScoreStatEntry("etl:$CIRCUIT:3", ScoreSource.ETL, CIRCUIT, "회로이론", 3, "과제 3",
            ScoreStatistics(min = 3.0, max = 10.0, mean = 7.6), 9.5, 10.0, at(11, 13)),
        ScoreStatEntry("etl:$DS:1", ScoreSource.ETL, DS, "자료구조", 11, "HW1",
            ScoreStatistics(min = 40.0, max = 100.0, mean = 86.2), 95.0, 100.0, at(10, 2)),
    )

    private companion object {
        const val CIRCUIT = 9001L
        const val DS = 9002L
    }
}

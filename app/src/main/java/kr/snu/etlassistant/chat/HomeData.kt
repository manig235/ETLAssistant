package kr.snu.etlassistant.chat

import android.content.Context
import kr.snu.etlassistant.etl.DemoMode
import kr.snu.etlassistant.etl.EtlAuthException
import kr.snu.etlassistant.etl.EtlClient
import kr.snu.etlassistant.etl.EtlException
import kr.snu.etlassistant.etl.EtlService
import kr.snu.etlassistant.etl.Timetable
import kr.snu.etlassistant.etl.TimetableChangeStore
import kr.snu.etlassistant.etl.TimetableStore
import kr.snu.etlassistant.meal.MealCache
import kr.snu.etlassistant.meal.MealSettingsStore
import kr.snu.etlassistant.notify.CourseFilterStore
import kr.snu.etlassistant.notify.MyDeadlineStore
import kr.snu.etlassistant.notify.PendingNoticeStore
import kr.snu.etlassistant.notify.SnapshotCache
import kr.snu.etlassistant.notify.SnapshotFetcher
import java.time.Instant

/**
 * 홈 화면이 쓰는 값을 폰 안 저장소에서 읽고(네트워크 없음), 오래됐으면 eTL에서 새로 받는다. 둘 다 화면 밖 스레드에서 부른다.
 * 계산은 [HomeLogic]이 한다.
 */
object HomeData {

    /** 받아 둔 값만 읽는다(디스크, 네트워크 없음). [HomeLogic.Input.now]는 화면이 그릴 때 채운다. */
    fun load(context: Context, now: Instant = Instant.now()): HomeLogic.Input {
        val app = context.applicationContext
        val today = now.atZone(HomeLogic.ZONE).toLocalDate()
        val cache = MealCache(app)
        return HomeLogic.Input(
            now = now,
            hasToken = runCatching { EtlService.tokens(app).hasToken() }.getOrDefault(false),
            demo = DemoMode.active,
            snapshot = runCatching { SnapshotCache(app).load() }.getOrNull(),
            mine = runCatching { MyDeadlineStore(app).load() }.getOrDefault(emptyList()),
            filter = runCatching { CourseFilterStore(app).load() }.getOrDefault(kr.snu.etlassistant.notify.CourseFilter()),
            weekly = runCatching { TimetableStore(app).load() }.getOrNull(),
            changes = runCatching { TimetableChangeStore(app).load() }.getOrDefault(emptyList()),
            meal = runCatching { MealSettingsStore(app).load() }.getOrDefault(kr.snu.etlassistant.meal.MealSettings()),
            menus = listOf(today, today.plusDays(1)).mapNotNull { d -> runCatching { cache.load(d) }.getOrNull()?.let { d to it } }.toMap(),
        )
    }

    /**
     * eTL 과제·공지를 새로 받아 [SnapshotCache]에 저장한다("내 일정"과 같은 캐시, 공지는 7일). 시간표 캐시가 하루보다 오래됐으면 함께 받는다.
     * 문제가 있으면 화면에 보일 문구, 없으면 null. 토큰이 없으면 아무것도 하지 않는다.
     */
    fun refresh(context: Context, now: Instant = Instant.now()): String? {
        val app = context.applicationContext
        val token = runCatching { EtlService.tokens(app).load() }.getOrNull()
        if (token.isNullOrEmpty()) return null
        return try {
            val etl = EtlClient(token)
            // Moodle 학교는 공지를 웹 세션으로 따로 읽어 붙인다(서울대는 그대로). 읽지 못했으면 그 문구를 보인다.
            val (snapshot, noticeError) = kr.snu.etlassistant.etl.MoodleNotices.forHome(app, token,
                SnapshotFetcher.fetch(etl, now, announcementDays = HomeLogic.NOTICE_DAYS.toInt()), now, HomeLogic.NOTICE_DAYS.toInt())
            SnapshotCache(app).save(snapshot)
            // 받은 7일 공지 중 시험·과제·보강·휴강 공지는 "등록할 공지"에도 더한다(요청을 늘리지 않음).
            runCatching { PendingNoticeStore(app).record(snapshot.announcements, now) }
            val store = TimetableStore(app)
            val catalog = store.loadCatalog()
            val nowMs = now.toEpochMilli()
            if (catalog == null || catalog.metadataVersion < 2 || nowMs - catalog.fetchedAt !in 0 until Timetable.CACHE_MS) {
                // 시간표는 받지 못해도 과제·공지는 이미 저장했다(다음에 다시 시도).
                runCatching { Timetable.weekly(etl, store, nowMs) }
            }
            noticeError
        } catch (_: EtlAuthException) {
            kr.snu.etlassistant.etl.School.current.authRejected("eTL이 토큰을 거부했어요. 설정에서 토큰을 다시 저장하세요")
        } catch (e: EtlException) {
            "${kr.snu.etlassistant.etl.School.current.lmsName} 정보를 새로 받지 못했어요: ${e.message}"
        } catch (e: Exception) {
            "${kr.snu.etlassistant.etl.School.current.lmsName} 정보를 새로 받지 못했어요(${e.javaClass.simpleName})"
        }
    }
}

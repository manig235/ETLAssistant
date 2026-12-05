import AssistantKit
import ChatKit
import ETLKit
import Foundation
import NotifyKit

/// 학식 메뉴 알림의 앱 쪽(2026-11-30). iOS는 정해진 시각에 앱을 깨울 수 없어서, 앱을 열 때·백그라운드 갱신 때
/// 오늘부터 3일 메뉴를 받아 두고(`MealMenuService.refresh`, 6시간마다) 끼니 알림을 로컬 알림으로 미리 예약한다(`NotificationSync.replan`).
/// 메뉴를 못 받은 날은 예약하지 않는다. 알림을 켜지 않았으면 생협 사이트에 접속하지 않는다(비서 `snu_menu`는 물어볼 때만).
enum MealSync {
    static let settings = MealSettingsStore()
    static let service = MealMenuService()

    /// 학식 알림을 켜 둔 경우에만 오래됐거나 없는 날의 메뉴를 받는다.
    static func refreshIfNeeded(now: Date = Date()) async {
        guard School.current.meal, settings.load().active else { return } // 학식은 서울대만
        let n = await service.refresh(MealPlanner.daysToFetch(now), now: now)
        if n > 0 { DiagLog.logger.notice("meal: fetched days=\(n)") }
    }

    /// [now] 뒤 [until]까지 예약할 학식 알림(받아 둔 메뉴만, 네트워크 없음).
    static func plan(now: Date, until: Date) -> [(at: Date, notice: Notice)] {
        let s = settings.load()
        guard School.current.meal, s.active else { return [] }
        return MealPlanner.plan(s, days: service.cached(MealPlanner.daysToFetch(now)), now: now, until: until)
    }

    /// 설정을 바꾼 뒤: 필요하면 메뉴를 받고 예약을 다시 맞춘다.
    static func settingsChanged() {
        Task {
            await refreshIfNeeded()
            await NotificationSync.replan()
        }
    }

    /// 화면에서 고를 식당(알려진 13곳 + 받아 둔 메뉴에서 본 새 식당), 구역별.
    static func pickerAreas() -> [(name: String, ids: [String])] {
        MealRestaurants.grouped(extra: service.store.seenRestaurants())
    }
}

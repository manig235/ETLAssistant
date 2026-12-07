package kr.snu.etlassistant.phase0

/**
 * [RunService]를 붙잡은 수와 서비스가 실제로 떠 있는지를 함께 센다(순수, 스레드 안전).
 *
 * Android 15+의 dataSync 시간 한도로 시스템이 서비스를 멈추면(`onTimeout`) 붙잡은 수는 그대로 남는다.
 * 붙잡은 수만 보면 그 뒤 붙잡기·화면 복귀에서 서비스를 다시 띄우지 못해, Codex가 포그라운드 서비스 없이 돌며
 * 백그라운드 네트워크가 막힐 수 있었다(#45). 그래서 "떠 있음"을 따로 기록한다.
 */
class ForegroundHold {
    private var holds = 0
    private var running = false

    /** 붙잡는다. 서비스를 띄워야 하면 참(처음 붙잡거나, 붙잡은 쪽이 있는데 서비스가 멈춰 있을 때). */
    @Synchronized fun acquire(): Boolean {
        holds++
        return startIfNeeded()
    }

    /** 놓는다. 모두 놓아 서비스를 멈춰야 하면 참. */
    @Synchronized fun release(): Boolean {
        holds--
        if (holds > 0) return false
        holds = 0
        running = false
        return true
    }

    /** 붙잡은 쪽이 있는데 서비스가 멈춰 있으면 다시 띄워야 한다(화면이 앞으로 왔을 때 부른다). */
    @Synchronized fun ensure(): Boolean = holds > 0 && startIfNeeded()

    /** 서비스가 실제로 시작됐다(`onStartCommand`). 앞선 인스턴스의 늦은 파괴 알림보다 나중에 온다. */
    @Synchronized fun started() { running = true }

    /** 띄우기에 실패했다(백그라운드에서 시작 금지 등). 다음 기회에 다시 시도한다. */
    @Synchronized fun startFailed() { running = false }

    /** 시스템이 서비스를 멈췄다(시간 한도, 파괴). 붙잡은 수는 그대로 둔다. */
    @Synchronized fun stopped() { running = false }

    private fun startIfNeeded(): Boolean {
        if (running) return false
        running = true
        return true
    }
}

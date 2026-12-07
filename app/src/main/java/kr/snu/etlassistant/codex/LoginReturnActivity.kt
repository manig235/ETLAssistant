package kr.snu.etlassistant.codex

import android.app.Activity
import android.os.Bundle

/**
 * ChatGPT 로그인 콜백 페이지의 "영민이로 돌아가기"(youngmin://login-done, [ChatGptOAuth.appReturnUrl])를 받는다.
 * 브라우저가 앞에 있을 때 브라우저가 여는 것이라 Android 10+ 백그라운드 시작 제한에 걸리지 않는다.
 * 다른 앱·웹페이지도 이 주소를 열 수 있으므로 아무 값도 읽지 않고, 로그인하던 화면을 앞으로 가져오는 것만 한다.
 */
class LoginReturnActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { startActivity(CodexSession.loginReturnIntent(this)) }
        finish()
    }
}

package kr.snu.etlassistant.onboarding

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.wanted.android.wanted.design.actions.button.WantedButton
import com.wanted.android.wanted.design.loading.loading.WantedCircularProgressIndicator
import com.wanted.android.wanted.design.theme.DesignSystemTheme
import com.wanted.android.wanted.design.util.ButtonSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kr.snu.etlassistant.etl.EtlTokenCheck
import kr.snu.etlassistant.etl.CookieLoginSite
import kr.snu.etlassistant.etl.School
import kr.snu.etlassistant.phase0.CodexRunner

/**
 * 고려대 LMS 로그인으로 연결(2026-12-06, debug 전용 껍데기, 계정으로 확인 전). 토큰을 만들지 않고 로그인 세션 쿠키를 저장한다:
 * `mylms.korea.ac.kr/login` → 학교 SSO(사용자가 **직접** 로그인) → Canvas 화면에 돌아오면([KoreaLogin.isLanding]) 그 호스트의 쿠키를 잡아
 * [EtlTokenCheck.verifyAndSave](쿠키로 `GET /api/v1/users/self` 확인 → 고려대 저장소에 Keystore 암호화 저장).
 *
 * - 결과는 [EtlLoginActivity.Contract]와 같다(RESULT_OK + 표시용 이름). 그 계약이 학교가 고려대면 이 화면을 연다. 다시 로그인도 이 화면(쿠키를 바꾼다).
 * - 쿠키는 메모리에서 확인·저장만 하고 로그에는 쿠키 이름만(값 없이) 남긴다.
 * - 시작과 끝(성공·실패·취소·종료)에 WebView 쿠키·웹 저장소·캐시·기록을 지운다. 강제 종료로 못 지우면 다음 앱 시작 때 지운다([EtlLoginActivity.markDirty]).
 * - 서강대학교 eClass(2026-12-19)도 이 화면을 쓴다: 학교별 주소·착지 판정·쿠키 주소는 [CookieLoginSite](`School.cookieSite`)에서 온다.
 * - 그 학교 도메인(korea.ac.kr·sogang.ac.kr)과 하위 도메인의 https만 열고 그 밖 https는 브라우저, http·file 등은 막고, 인증 앱 스킴은 BROWSABLE로 넘긴다([schoolWebView]: JS 인터페이스·파일 접근·양식 저장·제3자 쿠키 없음).
 */
class KoreaLoginActivity : AppCompatActivity() {

    private sealed class Phase {
        object Browsing : Phase()
        object Connecting : Phase()
        data class Error(val message: String) : Phase()
    }

    private var phase by mutableStateOf<Phase>(Phase.Browsing)
    private var webView: WebView? = null
    private var wiped = false
    private lateinit var site: CookieLoginSite

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        site = School.current.cookieSite ?: run {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        enableEdgeToEdge()
        val view = schoolWebView(this).also {
            it.webViewClient = Client()
            it.setDownloadListener { _, _, _, _, _ -> toast("이 화면에서는 파일을 받을 수 없어요") }
        }
        webView = view
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val w = webView
                if (phase is Phase.Browsing && w != null && w.canGoBack()) w.goBack() else cancel()
            }
        })
        setContent { Screen(view) }
        startFresh()
    }

    override fun onDestroy() {
        wipe()
        webView?.let { w ->
            (w.parent as? ViewGroup)?.removeView(w)
            w.stopLoading()
            w.destroy()
        }
        webView = null
        super.onDestroy()
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url?.toString() ?: return true
            val nav = site.navigation(url)
            if (!request.isForMainFrame) {
                return when {
                    nav == EtlLoginLogic.Nav.LOAD || nav == EtlLoginLogic.Nav.BROWSER || url.startsWith("about:") -> false
                    nav == EtlLoginLogic.Nav.EXTERNAL_APP && request.hasGesture() -> { openAuthApp(this@KoreaLoginActivity, url); true }
                    else -> true
                }
            }
            when (nav) {
                EtlLoginLogic.Nav.LOAD -> return false
                EtlLoginLogic.Nav.BROWSER -> openBrowser(url)
                EtlLoginLogic.Nav.EXTERNAL_APP -> {
                    log("external app: ${url.substringBefore(':').take(30)}")
                    openAuthApp(this@KoreaLoginActivity, url)
                }
                EtlLoginLogic.Nav.BLOCK -> {
                    log("blocked: ${EtlLoginLogic.logUrl(url)}")
                    toast("이 화면에서는 열 수 없는 주소예요")
                }
            }
            return true
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if (wiped || phase !is Phase.Browsing || url == null || url.startsWith("about:")) return
            log("page: ${EtlLoginLogic.logUrl(url)}")
            if (site.isLanding(url)) connect()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
            log("renderer gone")
            toast("로그인 화면이 멈췄어요. 다시 시도해 주세요")
            webView = null
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
            cancel()
            return true
        }
    }

    private fun startFresh() {
        val w = webView ?: return
        phase = Phase.Browsing
        wiped = false
        EtlLoginActivity.markDirty(this)
        w.clearCache(true)
        w.clearHistory()
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            if (isDestroyed || webView !== w || wiped) return@removeAllCookies
            log("start")
            w.loadUrl(site.startUrl)
        }
    }

    /** 로그인을 마치고 LMS 화면에 왔다: 그 호스트의 쿠키를 잡고(지우기 전에) WebView는 지운 뒤, 쿠키로 확인해 저장한다. */
    private fun connect() {
        val cookie = runCatching { CookieManager.getInstance().getCookie(site.cookieUrl) }.getOrNull()
        log("landing, cookies: ${EtlLoginLogic.cookieNames(cookie).joinToString(",").ifEmpty { "없음" }}")
        if (cookie.isNullOrBlank()) return // 아직 로그인 전(쿠키가 없으면 Canvas가 로그인 화면으로 다시 보낸다)
        phase = Phase.Connecting
        wipe() // WebView 세션은 더 쓰지 않는다(서버 세션은 그대로라 저장한 쿠키로 계속 읽는다)
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) { EtlTokenCheck.verifyAndSave(applicationContext, cookie) }
            when (saved) {
                is EtlTokenCheck.Result.Saved -> {
                    log("session check: ok")
                    setResult(RESULT_OK, Intent().apply { saved.name?.let { putExtra(EtlLoginActivity.EXTRA_NAME, it) } })
                    finish()
                }
                is EtlTokenCheck.Result.Error -> {
                    log("session check: error")
                    phase = Phase.Error(saved.message)
                }
            }
        }
    }

    private fun cancel() {
        wipe()
        setResult(RESULT_CANCELED)
        finish()
    }

    /** 로그인 흔적을 지운다. 여러 번 불러도 된다. */
    private fun wipe() {
        if (wiped) return
        wiped = true
        webView?.let { w ->
            w.stopLoading()
            w.loadUrl("about:blank")
            w.clearCache(true)
            w.clearHistory()
            w.clearFormData()
            w.clearSslPreferences()
        }
        EtlLoginActivity.wipeWebData(this)
        log("wiped")
    }

    private fun openBrowser(url: String) {
        log("browser: ${EtlLoginLogic.logUrl(url)}")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            toast("링크를 열 앱이 없어요")
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun log(msg: String) {
        Log.i(TAG, msg)
        CodexRunner.log.line("[${School.current.ssoName} 웹 로그인] $msg")
    }

    @androidx.compose.runtime.Composable
    private fun Screen(view: WebView) {
        DesignSystemTheme {
            val c = DesignSystemTheme.colors
            val t = DesignSystemTheme.typography
            Column(Modifier.fillMaxSize().background(c.backgroundNeutralPrimary).systemBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { cancel() }) {
                        Icon(Icons.Outlined.Close, contentDescription = "닫기", tint = c.foregroundNeutralPrimary)
                    }
                    Text("${site.lmsName} 로그인", style = t.headline1Bold, color = c.foregroundNeutralPrimary)
                }
                Text(
                    "로그인하면 자동으로 연결돼요. 비밀번호는 학교 페이지에만 입력되고 앱에 저장되지 않아요.",
                    style = t.caption1Regular,
                    color = c.foregroundNeutralSecondary,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
                    val p = phase
                    if (p !is Phase.Browsing) {
                        Column(
                            Modifier.fillMaxSize().background(c.backgroundNeutralPrimary).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            if (p is Phase.Error) {
                                Text("연결하지 못했어요", style = t.headline2Bold, color = c.foregroundNeutralPrimary)
                                Spacer(Modifier.height(8.dp))
                                Text(p.message, style = t.body2Regular, color = c.foregroundNeutralSecondary, textAlign = TextAlign.Center)
                                Spacer(Modifier.height(20.dp))
                                WantedButton(text = "다시 로그인하기", modifier = Modifier.fillMaxWidth(), size = ButtonSize.LARGE, onClick = { startFresh() })
                            } else {
                                WantedCircularProgressIndicator()
                                Spacer(Modifier.height(16.dp))
                                Text("연결하는 중…", style = t.headline2Bold, color = c.foregroundNeutralPrimary)
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "YoungminKoreaLogin"
    }
}

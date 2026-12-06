package kr.snu.etlassistant.onboarding

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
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
import kr.snu.etlassistant.etl.MoodleLogin
import kr.snu.etlassistant.etl.MoodleNotices
import kr.snu.etlassistant.etl.School
import kr.snu.etlassistant.etl.readNBytesCompat
import kr.snu.etlassistant.phase0.CodexRunner
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom

/**
 * Moodle 학교(연세대 LearnUs 등) 로그인으로 연결(2026-12-05). 디버그 확인 화면(`debug/LearnUsProbeActivity`)에서 기기로 확인한 흐름:
 * 사이트 로그인 화면 → 학교 SSO(사용자가 **직접** 로그인) → 사이트 화면으로 가려는 순간 막고 `launch.php` →
 * `<스킴>://token=`을 가로채 서명을 확인 → [EtlTokenCheck.verifyAndSave](site_info로 확인 후 그 학교 저장소에 저장).
 *
 * - 토큰 확인 뒤 그 사이트의 웹 세션 쿠키만 [MoodleNotices.saveSession]으로 암호화 저장한다(공지 게시판 읽기용, 학교 사이트에서 활동이 없거나 만료되면 끝난다. 한 시간마다 도는 확인 작업이 목록을 읽어 이어 간다).
 *   공지를 보려고 다시 로그인할 때도 이 화면을 그대로 쓴다(토큰은 새로 받아 바꾼다).
 * - 결과는 [EtlLoginActivity.Contract]와 같다(RESULT_OK + 표시용 이름). 그 계약이 학교가 Moodle이면 이 화면을 연다.
 * - 토큰은 메모리에만, privatetoken은 버린다([MoodleLogin.parseLaunch]). 로그에는 호스트·경로·분류만.
 * - 시작과 끝(성공·실패·취소·종료)에 쿠키·웹 저장소·캐시·기록을 지운다. 강제 종료로 못 지우면 다음 앱 시작 때 지운다
 *   ([EtlLoginActivity.wipeIfInterrupted]와 같은 표시).
 * - WebView는 그 학교 도메인의 https만 열고(그 밖 https·http·file 등은 막음), 인증 앱 스킴은 BROWSABLE로 넘긴다. JS 인터페이스·파일 접근·양식 저장·제3자 쿠키 없음.
 */
class MoodleLoginActivity : AppCompatActivity() {

    private sealed class Phase {
        object Browsing : Phase()
        object Connecting : Phase()
        data class Error(val message: String) : Phase()
    }

    private var phase by mutableStateOf<Phase>(Phase.Browsing)
    private lateinit var site: MoodleLogin.Site
    private var webView: WebView? = null
    private var scheme = MoodleLogin.DEFAULT_SCHEME
    private var siteUrls = emptyList<String>()
    private var passport = ""
    private var serviceIndex = 0
    /** 이번 로그인에서 학교 SSO 화면을 지나갔다(그 뒤 사이트 화면으로 가면 로그인을 마친 것으로 본다). */
    private var sawSso = false
    private var launching = false
    private var wiped = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        site = School.current.moodle ?: run {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        enableEdgeToEdge()
        val view = createWebView()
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

    private fun createWebView(): WebView {
        val w = schoolWebView(this)
        w.webViewClient = Client()
        w.setDownloadListener { _, _, _, _, _ -> toast("이 화면에서는 파일을 받을 수 없어요") }
        return w
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url?.toString() ?: return true
            val nav = MoodleLogin.navigation(url, site)
            if (nav == MoodleLogin.Nav.TOKEN) {
                onToken(url)
                return true
            }
            if (!request.isForMainFrame) {
                return when {
                    nav == MoodleLogin.Nav.LOAD || url.startsWith("about:") -> false
                    nav == MoodleLogin.Nav.EXTERNAL_APP && request.hasGesture() -> { openExternalApp(url); true }
                    else -> true
                }
            }
            when (nav) {
                MoodleLogin.Nav.LOAD -> {
                    if (site.isSso(request.url.host)) sawSso = true
                    return maybeLaunch(url)
                }
                MoodleLogin.Nav.EXTERNAL_APP -> openExternalApp(url)
                else -> {
                    log("blocked: ${MoodleLogin.logUrl(url, hostOnly = true)}")
                    toast("이 화면에서는 열 수 없는 주소예요")
                }
            }
            return true
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            // POST 이동은 shouldOverrideUrlLoading을 거치지 않아 여기서도 본다.
            if (url != null && url.startsWith("https:") && site.isSso(Uri.parse(url).host)) sawSso = true
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if (wiped || phase !is Phase.Browsing || url == null || url.startsWith("about:")) return
            if (MoodleLogin.navigation(url, site) == MoodleLogin.Nav.TOKEN) return onToken(url)
            log("page: ${MoodleLogin.logUrl(url)}")
            // launch.php는 성공하면 스킴 주소로 넘어가 페이지가 끝나지 않는다. 여기 오면 오류 화면이다.
            if (launching && MoodleLogin.isLaunchPage(url, site)) {
                if (serviceIndex + 1 < MoodleLogin.SERVICES.size) {
                    serviceIndex++
                    launch()
                } else {
                    log("launch: failed")
                    fail("${School.current.lmsName}가 앱 로그인을 받아 주지 않았어요. 잠시 뒤 다시 시도해 주세요")
                }
            } else {
                maybeLaunch(url) // 이동을 못 막고(POST 뒤 등) 사이트 화면이 떴으면 그래도 연다
            }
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

    // ---- 연결 ----------------------------------------------------------------

    private fun startFresh() {
        val w = webView ?: return
        phase = Phase.Browsing
        passport = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        serviceIndex = 0
        sawSso = false
        launching = false
        wiped = false
        EtlLoginActivity.markDirty(this)
        w.clearCache(true)
        w.clearHistory()
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            if (isDestroyed || webView !== w) return@removeAllCookies
            lifecycleScope.launch {
                val cfg = MoodleLogin.publicConfig(withContext(Dispatchers.IO) { publicConfigBody() }.orEmpty(), site)
                scheme = cfg.scheme
                siteUrls = cfg.siteUrls
                if (isDestroyed || webView !== w || wiped) return@launch
                log("start")
                w.loadUrl(site.loginUrl)
            }
        }
    }

    /** 공개 설정(토큰 스킴·서명 확인용 사이트 주소). 실패하면 null(기본값을 쓴다). 쿠키·토큰 없음. */
    private fun publicConfigBody(): String? = runCatching {
        val c = URL(site.publicConfigUrl).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 8_000
            c.readTimeout = 10_000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(MoodleLogin.PUBLIC_CONFIG_BODY.toByteArray()) }
            if (c.responseCode != 200) null else c.inputStream.use { String(it.readNBytesCompat(256 * 1024), Charsets.UTF_8) }
        } finally {
            c.disconnect()
        }
    }.getOrNull()

    /** 학교 SSO를 지나 사이트 화면으로 왔으면 launch.php를 연다. 열었으면 true(원래 이동은 막는다). */
    private fun maybeLaunch(url: String): Boolean {
        if (launching || phase !is Phase.Browsing || !sawSso || !MoodleLogin.isLanding(url, site)) return false
        log("landing: ${MoodleLogin.logUrl(url)} -> launch.php")
        launching = true
        launch()
        return true
    }

    private fun launch() {
        log("launch service=${MoodleLogin.SERVICES[serviceIndex]}")
        webView?.loadUrl(MoodleLogin.launchUrl(site, MoodleLogin.SERVICES[serviceIndex], passport, scheme))
    }

    private fun onToken(url: String) {
        if (phase !is Phase.Browsing || wiped) return
        val r = MoodleLogin.parseLaunch(url, passport, siteUrls.ifEmpty { listOf(site.base) })
        // 공지 게시판은 웹 화면뿐이라(REST에 없음) 그 사이트의 웹 세션 쿠키만 지우기 전에 메모리로 잡아 두고, 토큰 확인이 끝나면 암호화해 저장한다.
        val webCookie = if (r is MoodleLogin.Launch.Ok) runCatching { CookieManager.getInstance().getCookie(site.base) }.getOrNull() else null
        wipe() // WebView의 웹 세션은 더 쓰지 않는다
        if (r !is MoodleLogin.Launch.Ok) {
            log("token: ${(r as MoodleLogin.Launch.Bad).reason}")
            return fail("로그인 확인에 실패했어요. 다시 로그인해 주세요")
        }
        log("token: ok, $r")
        phase = Phase.Connecting
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                EtlTokenCheck.verifyAndSave(applicationContext, r.token).also {
                    if (it is EtlTokenCheck.Result.Saved) MoodleNotices.saveSession(applicationContext, site, webCookie)
                }
            }
            when (saved) {
                is EtlTokenCheck.Result.Saved -> {
                    log("token check: ok, web session ${if (webCookie.isNullOrBlank()) "없음" else "저장"}")
                    setResult(RESULT_OK, Intent().apply { saved.name?.let { putExtra(EtlLoginActivity.EXTRA_NAME, it) } })
                    finish()
                }
                is EtlTokenCheck.Result.Error -> {
                    log("token check: error")
                    fail(saved.message)
                }
            }
        }
    }

    private fun fail(message: String) {
        wipe()
        phase = Phase.Error(message)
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

    private fun openExternalApp(url: String) {
        log("external app: ${url.substringBefore(':').take(30)}")
        openAuthApp(this, url)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun log(msg: String) {
        Log.i(TAG, msg)
        CodexRunner.log.line("[LMS 로그인] $msg")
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
                    Text("${site.label} 로그인", style = t.headline1Bold, color = c.foregroundNeutralPrimary)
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
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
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
        private const val TAG = "YoungminMoodleLogin"
    }
}

/**
 * 학교 사이트용 WebView(로그인 화면과 앱 안 학교 화면이 같이 쓴다): JS·DOM 저장소만 켜고 파일·콘텐츠 접근·혼합 콘텐츠·양식/비밀번호 저장·위치·
 * 새 창·캐시 없음, 제3자 쿠키 없음. JS 인터페이스는 붙이지 않는다.
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun schoolWebView(context: Context): WebView {
    val w = WebView(context)
    w.settings.apply {
        javaScriptEnabled = true // 학교 SSO가 스크립트로 동작한다
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        @Suppress("DEPRECATION")
        allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        allowUniversalAccessFromFileURLs = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        @Suppress("DEPRECATION")
        saveFormData = false
        @Suppress("DEPRECATION")
        savePassword = false
        setGeolocationEnabled(false)
        setSupportMultipleWindows(false)
        javaScriptCanOpenWindowsAutomatically = true
        cacheMode = WebSettings.LOAD_NO_CACHE
    }
    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)
    return w
}

/** 인증 앱으로 넘긴다. 다른 앱의 내부 화면을 직접 지정하지 못하게 컴포넌트·셀렉터를 지운다. */
internal fun openAuthApp(context: Context, url: String) {
    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    val intent = runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }.getOrNull() ?: return toast("열 수 없는 주소예요")
    intent.addCategory(Intent.CATEGORY_BROWSABLE)
    intent.component = null
    intent.selector = null
    intent.flags = 0
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        toast("인증 앱을 열지 못했어요")
    } catch (_: SecurityException) {
        toast("인증 앱을 열지 못했어요")
    }
}

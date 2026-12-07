package kr.snu.etlassistant.notify

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.wanted.android.wanted.design.navigations.progressindicator.WantedLinearProgressIndicator
import com.wanted.android.wanted.design.theme.DesignSystemTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kr.snu.etlassistant.etl.EtlLogic
import kr.snu.etlassistant.etl.EtlTools
import kr.snu.etlassistant.etl.MoodleBrowse
import kr.snu.etlassistant.etl.MoodleLogin
import kr.snu.etlassistant.etl.MoodleNotices
import kr.snu.etlassistant.onboarding.EtlLoginActivity
import kr.snu.etlassistant.onboarding.openAuthApp
import kr.snu.etlassistant.onboarding.schoolWebView
import kr.snu.etlassistant.phase0.CodexRunner
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * 앱 안 학교 화면(2026-12-06, Moodle 학교): 앱이 여는 연세대 LearnUs·KAIST KLMS 사이트 링크([LearningXOpenActivity.intent]가 보냄)를
 * 외부 브라우저 대신 여기서 연다. 외부 브라우저는 다시 로그인해야 하고 LearnUs는 로그인 뒤 글 대신 홈으로 보낸다(공식 LearnUs 앱도 웹 껍데기이고 글 딥링크가 없다).
 *
 * - 저장된 웹 세션 쿠키([MoodleNotices.sessionStore])를 그 사이트 호스트(https)에만 넣고 연다.
 * - 로그인 화면으로 가면 그 자리에서 로그인하고(학교 SSO·인증 앱, [kr.snu.etlassistant.onboarding.MoodleLoginActivity]와 같은 규칙),
 *   사이트 화면으로 돌아오면 그 사이트 쿠키만 [MoodleNotices.saveSession](백그라운드 공지 읽기 세션도 새로, 다시 로그인 알림 상태도 지움) 뒤 원래 주소로 한 번 간다.
 *   모바일 토큰은 건드리지 않는다.
 * - 이동 규칙은 [MoodleBrowse.go]. 첨부는 사이트 호스트 https만, 그 사이트 쿠키로 받아 `Download/etl/`에 저장(사이트 밖으로 넘어가면 멈춤).
 * - 닫으면 쿠키·웹 저장소·캐시·기록을 지우고, 강제 종료로 못 지우면 다음 앱 시작 때 지운다([EtlLoginActivity.wipeIfInterrupted]).
 * - 로그에는 호스트·경로·분류만(쿠키·쿼리 없음).
 */
class MoodleBrowserActivity : AppCompatActivity() {

    private lateinit var site: MoodleLogin.Site
    private lateinit var target: String
    private var webView: WebView? = null
    private var pageTitle by mutableStateOf("")
    private var pageProgress by mutableIntStateOf(0)
    private var appIntent: Intent? = null
    /** 로그인 화면을 지나갔다(그 뒤 사이트 화면이면 다시 로그인한 것). */
    private var sawLogin = false
    /** 다시 로그인한 뒤 원래 주소로 돌아갔다(한 번만). */
    private var returned = false
    private var wiped = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = MoodleNotices.site()
        val url = intent.dataString
        if (s == null || url == null || !MoodleBrowse.opens(url, s)) {
            finish()
            return
        }
        site = s
        target = url
        pageTitle = s.lmsName
        appIntent = s.appPackage?.let { packageManager.getLaunchIntentForPackage(it) }
        enableEdgeToEdge()
        val view = schoolWebView(this).apply {
            webViewClient = Client()
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) { pageProgress = newProgress }
                override fun onReceivedTitle(view: WebView?, t: String?) { if (!t.isNullOrBlank()) pageTitle = t }
            }
            setDownloadListener { u, _, disposition, mime, _ -> download(u, disposition, mime) }
        }
        webView = view
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val w = webView
                if (w != null && w.canGoBack()) w.goBack() else finish()
            }
        })
        setContent { Screen(view) }
        start(view)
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

    /** 이전 흔적을 지우고 저장된 세션 쿠키를 넣은 뒤 원래 주소를 연다. */
    private fun start(w: WebView) {
        EtlLoginActivity.markDirty(this)
        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies {
            if (isDestroyed || webView !== w) return@removeAllCookies
            lifecycleScope.launch {
                val saved = withContext(Dispatchers.IO) { runCatching { MoodleNotices.sessionStore(applicationContext, site).load() }.getOrNull() }
                if (isDestroyed || webView !== w || wiped) return@launch
                MoodleBrowse.seedCookies(saved).forEach { cookies.setCookie(site.base, it) }
                cookies.flush()
                log("open ${MoodleLogin.logUrl(target)}, session ${if (saved == null) "없음" else "있음"}")
                w.loadUrl(target)
            }
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url?.toString() ?: return true
            val go = MoodleBrowse.go(url, site)
            if (!request.isForMainFrame) {
                return when {
                    go == MoodleBrowse.Go.IN_APP || go == MoodleBrowse.Go.BROWSER || url.startsWith("about:") -> false
                    go == MoodleBrowse.Go.EXTERNAL_APP && request.hasGesture() -> { openAuthApp(this@MoodleBrowserActivity, url); true }
                    else -> true
                }
            }
            when (go) {
                MoodleBrowse.Go.IN_APP -> return false
                MoodleBrowse.Go.BROWSER -> openBrowser(url)
                MoodleBrowse.Go.EXTERNAL_APP -> {
                    log("external app: ${url.substringBefore(':').take(30)}")
                    openAuthApp(this@MoodleBrowserActivity, url)
                }
                MoodleBrowse.Go.BLOCK -> {
                    log("blocked: ${MoodleLogin.logUrl(url, hostOnly = true)}")
                    toast("이 화면에서는 열 수 없는 주소예요")
                }
            }
            return true
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            // POST 이동은 shouldOverrideUrlLoading을 거치지 않아 여기서도 본다.
            if (MoodleBrowse.isLoginPage(url, site)) sawLogin = true
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if (wiped || url == null || url.startsWith("about:")) return
            when (MoodleBrowse.after(url, sawLogin, returned, target, site)) {
                MoodleBrowse.After.NONE -> Unit
                MoodleBrowse.After.LOGIN -> sawLogin = true
                MoodleBrowse.After.SAVE -> saveSession()
                MoodleBrowse.After.SAVE_AND_RETURN -> {
                    saveSession()
                    returned = true
                    log("login done -> ${MoodleLogin.logUrl(target)}")
                    view.loadUrl(target)
                }
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
            log("renderer gone")
            webView = null
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
            finish()
            return true
        }
    }

    /** 다시 로그인을 마쳤다: 그 사이트 쿠키만 저장한다(백그라운드 공지 읽기도 이 세션을 쓴다). */
    private fun saveSession() {
        sawLogin = false
        val cookie = MoodleBrowse.latestPerName(runCatching { CookieManager.getInstance().getCookie(site.base) }.getOrNull()) ?: return
        val app = applicationContext
        val s = site
        Thread { MoodleNotices.saveSession(app, s, cookie) }.start()
        log("web session saved")
    }

    // ---- 파일 받기 -----------------------------------------------------------------------

    private fun download(url: String, disposition: String?, mime: String?) {
        if (site.uri(url) == null) return toast("이 화면에서는 학교 사이트의 파일만 받을 수 있어요")
        val cookie = runCatching { CookieManager.getInstance().getCookie(site.base) }.getOrNull()
        toast("파일을 받는 중이에요")
        val app = applicationContext
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { fetch(app, url, cookie, disposition, mime) } }
            r.onSuccess { toast("$it 에 저장했어요") }
                .onFailure { log("download failed: ${it.javaClass.simpleName}"); toast(it.message?.takeIf { m -> it is DownloadError && m.isNotEmpty() } ?: "파일을 받지 못했어요") }
        }
    }

    private class DownloadError(message: String) : IOException(message)

    /** 사이트 호스트 안에서만 리다이렉트를 따라가며 받는다(쿠키를 사이트 밖으로 보내지 않는다). 저장한 경로를 돌려준다. */
    private fun fetch(app: android.content.Context, start: String, cookie: String?, disposition: String?, mime: String?): String {
        var url = start
        repeat(MAX_REDIRECTS + 1) {
            if (MoodleBrowse.isLoginPage(url, site)) throw DownloadError("로그인이 끝났어요. 다시 로그인한 뒤 받아 주세요")
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.useCaches = false
                c.connectTimeout = 8_000
                c.readTimeout = 30_000
                if (!cookie.isNullOrEmpty()) c.setRequestProperty("Cookie", cookie)
                val code = c.responseCode
                if (code in 300..399) {
                    val next = c.getHeaderField("Location")?.let { runCatching { URI(url).resolve(it.trim()).toString() }.getOrNull() }
                    url = next?.takeIf { site.uri(it) != null } ?: throw DownloadError("학교 사이트 밖으로 넘어가는 파일은 받을 수 없어요")
                    return@repeat
                }
                if (code !in 200..299) throw IOException("http $code")
                val name = EtlLogic.safeName(MoodleBrowse.fileName(c.getHeaderField("Content-Disposition") ?: disposition, url), "file")
                val type = c.contentType?.substringBefore(';')?.trim()?.takeIf { '/' in it }
                    ?: mime?.takeIf { '/' in it }
                    ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                    ?: "application/octet-stream"
                val sink = EtlTools.DownloadSink.open(app, name, type)
                try {
                    sink.stream.use { out ->
                        c.inputStream.use { input ->
                            val buf = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > MAX_BYTES) throw DownloadError("300MB가 넘는 파일은 받을 수 없어요")
                                out.write(buf, 0, n)
                            }
                        }
                    }
                    sink.finish()
                } catch (e: Exception) {
                    sink.abort()
                    throw e
                }
                return sink.shownPath
            } finally {
                c.disconnect()
            }
        }
        throw DownloadError("파일 주소가 너무 여러 번 넘어갔어요")
    }

    // ---- 그 밖 ---------------------------------------------------------------------------

    private fun openBrowser(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            toast("링크를 열 수 있는 앱이 없어요")
        }
    }

    /** 끝날 때 흔적을 지운다. 여러 번 불러도 된다. */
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
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun log(msg: String) {
        Log.i(TAG, msg)
        CodexRunner.log.line("[LMS 화면] $msg")
    }

    @Composable
    private fun Screen(view: WebView) {
        DesignSystemTheme {
            val c = DesignSystemTheme.colors
            val t = DesignSystemTheme.typography
            var menu by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxSize().background(c.backgroundNeutralPrimary).systemBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { finish() }) {
                        Icon(Icons.Outlined.Close, contentDescription = "닫기", tint = c.foregroundNeutralPrimary)
                    }
                    Text(pageTitle, style = t.headline2Bold, color = c.foregroundNeutralPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = { webView?.reload() }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "새로 고침", tint = c.foregroundNeutralPrimary)
                    }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "더 보기", tint = c.foregroundNeutralPrimary)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.backgroundNeutralPrimary) {
                            appIntent?.let { app ->
                                DropdownMenuItem(
                                    text = { Text("${site.lmsName} 앱으로 열기", style = t.body1Regular, color = c.foregroundNeutralPrimary) },
                                    onClick = {
                                        menu = false
                                        if (runCatching { startActivity(app) }.isFailure) toast("${site.lmsName} 앱을 열지 못했어요")
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("브라우저로 열기", style = t.body1Regular, color = c.foregroundNeutralPrimary) },
                                onClick = {
                                    menu = false
                                    openBrowser(webView?.url?.takeIf { site.uri(it) != null } ?: target)
                                },
                            )
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
                    if (pageProgress in 0..99) {
                        WantedLinearProgressIndicator(currentProgress = pageProgress.coerceIn(5, 100) / 100f, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "YoungminMoodleBrowser"
        private const val MAX_REDIRECTS = 3
        private const val MAX_BYTES = 300L * 1024 * 1024
    }
}

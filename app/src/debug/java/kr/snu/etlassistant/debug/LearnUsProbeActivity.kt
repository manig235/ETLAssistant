package kr.snu.etlassistant.debug

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewDatabase
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.wanted.android.wanted.design.theme.DesignSystemTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kr.snu.etlassistant.debug.LearnUsProbeLogic as L
import kr.snu.etlassistant.etl.MoodleCanvas
import kr.snu.etlassistant.etl.MoodleLogin as M
import kr.snu.etlassistant.etl.SecretStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.CookiePolicy
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.SecureRandom
import java.time.LocalDate
import java.time.ZoneId

/**
 * 디버그 빌드 전용: 학교 Moodle(연세대 LearnUs = 유비온, KAIST KLMS)에서 SSO 로그인으로 Moodle 모바일 토큰이 나오는지, 핵심 웹서비스 함수를 쓸 수 있는지 본다.
 *
 *   adb shell am start -n kr.snu.etlassistant.phase0/kr.snu.etlassistant.debug.LearnUsProbeActivity [--es site yonsei|kaist]
 *   adb logcat -s LearnUsProbe
 *
 * 학교는 `site` 엑스트라(없으면 yonsei, [kr.snu.etlassistant.etl.MoodleLogin.Site]). 주소·허용 호스트·저장 자리가 모두 학교별이다.
 *
 * 1. 열면 로그인 없이 `tool_mobile_get_public_config`(사이트 설정만).
 * 2. "LearnUs 로그인 시작": 웹 데이터를 지운 WebView로 로그인 화면 → 포털 SSO. 로그인을 마치고 LearnUs 화면으로 가려는 순간 그 이동을 막고
 *    launch.php를 연다(typeoflogin=1이라 "방금 로그인함" 세션에서만 토큰이 나온다). `<스킴>://token=`을 가로채 서명을 확인한다.
 * 3. 토큰이 나오면 REST로 함수를 한 번씩, 안 나오면 같은 세션의 AJAX(`lib/ajax/service.php`)로 같은 함수를 한 번씩 불러 본다(모두 읽기).
 *    2차: 모든 과목의 내용(modname별 개수, 추가 모듈 키 구조), 과목 학정번호·기간 꼴, 과제 하나의 submission_status.
 * 4. 토큰 + privatetoken이면 `tool_mobile_get_autologin_key`로 WebView 없는 메모리 쿠키 세션을, 안 되면 로그인 WebView 쿠키(메모리 문자열)로
 *    이번 학기 게시판(연세대 ubboard, KAIST courseboard)마다 목록 구조, 공지 게시판 첫 글의 구조·읽음 처리 단서, 글 GET 전후 조회수 칸 변화를 본다
 *    ([boardsProbe], [BoardHtml]). GET만 보내고 읽음 처리 POST는 없다. privatetoken은 그 한 번만 쓰고 버린다.
 *    연세대면 이어서 같은 로그인의 yonsei.ac.kr 쿠키로 연세포털 "내 시간표" 링크·화면 구조를 GET만으로 본다([portalProbe], [PortalTimetable]).
 * 5. "만료 시험용으로 토큰 저장"을 누르면 wstoken만 Keystore AES-GCM으로 저장(학교별 prefs·별칭, 연세대는 `learnus_probe`). "끝내기"는 저장한 토큰을 지우지 않는다.
 *    "저장한 토큰으로 다시 확인"은 로그인 없이 site_info → 오늘부터의 action events(modulename·eventtype별 개수) → 과목 `연도_학기`별 개수 →
 *    최신 학기 과목의 첫 ubfile을 웹서비스 방식(`token=`)으로 캐시에 받아 형식·크기만 보고 곧바로 지움 → 같은 과목 vod 모듈의 기한 필드 유무.
 *
 * 토큰·privatetoken·세션 쿠키·sesskey는 메모리에만. 로그·화면에는 함수 이름, HTTP 상태, errorcode, 응답의 키 구조·배열 개수만([LearnUsProbeLogic.summarize]).
 * WebView는 https의 그 학교 도메인만 열고(그 밖 https는 호스트만 로그), JS 인터페이스·파일 접근·양식 저장·제3자 쿠키 없음.
 * 웹 방화벽 등으로 막히면 HTTP 상태와 HTML 제목만 남긴다(User-Agent는 건드리지 않는다).
 * "끝내기"·onDestroy에서 메모리 토큰을 버리고 쿠키·웹 저장소·캐시·기록을 지운다.
 */
class LearnUsProbeActivity : AppCompatActivity() {

    private enum class Phase { IDLE, LOGIN, LAUNCH, CALLS }

    private val lines = mutableStateListOf<String>()
    private var showWeb by mutableStateOf(false)
    private var phase by mutableStateOf(Phase.IDLE)

    private var webView: WebView? = null
    /** 인텐트 `site`로 onCreate에서 정한다. */
    private var site = L.YONSEI
    private var scheme = M.DEFAULT_SCHEME
    private var siteUrls = listOf(site.base)
    private var passport = ""
    private var serviceIndex = 0
    /** 이번 로그인에서 학교 SSO 화면을 지나갔다(그 뒤 사이트 화면으로 가면 로그인을 마친 것으로 본다). */
    private var sawSso = false
    /** 지금 페이지의 주 문서가 HTTP 오류였다(끝날 때 제목을 남긴다). */
    private var httpErrorPage = false
    /** 메모리에만. 로그·화면에 넣지 않는다(사용자가 저장 버튼을 누를 때만 암호화해 저장). */
    private var token: String? = null
    /** 메모리에만. 자동 로그인 키를 받는 데 한 번 쓰고 버린다. 저장하지 않는다. */
    private var privateToken: String? = null
    /** 만료 시험용 wstoken(사용자가 누를 때만). 끝내기로 지우지 않는다. */
    private val store by lazy { SecretStore(this, site.keyAlias, "wstoken", site.prefs) }
    /** 저장한 시각(ms), 없으면 null. */
    private var storedAt by mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val asked = intent.getStringExtra("site")
        site = L.site(asked) ?: L.YONSEI.also { log("site=${asked?.filter { it.isLetterOrDigit() }?.take(20)} 모름 → ${it.id}") }
        siteUrls = listOf(site.base)
        log("학교: ${site.label} (${site.host})")
        storedAt = if (store.has()) probePrefs().getLong("saved_at", 0L) else null
        setContent { Screen() }
        lifecycleScope.launch { publicConfig() }
    }

    override fun onDestroy() {
        wipe()
        webView?.let { w ->
            (w.parent as? ViewGroup)?.removeView(w)
            w.destroy()
        }
        webView = null
        super.onDestroy()
    }

    // ---- 1. public config ----------------------------------------------------------------

    private suspend fun publicConfig() {
        log("public config 요청")
        val r = withContext(Dispatchers.IO) { http(site.publicConfigUrl, M.PUBLIC_CONFIG_BODY, "application/json") }
        if (r == null) return
        log("public config: HTTP ${r.code}")
        val cfg = L.publicConfig(r.body, site)
        cfg.lines.forEach { log(it) }
        scheme = cfg.scheme
        siteUrls = cfg.siteUrls
    }

    // ---- 2. 로그인 ----------------------------------------------------------------------

    private fun startLogin() {
        if (phase != Phase.IDLE) return
        phase = Phase.LOGIN
        token = null
        privateToken = null
        passport = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        serviceIndex = 0
        sawSso = false
        // 강제 종료로 못 지웠으면 다음 앱 시작 때 지운다(EtlLoginActivity.wipeIfInterrupted와 같은 표시).
        loginPrefs().edit().putBoolean("dirty", true).apply()
        val w = webView ?: createWebView().also { webView = it }
        clearWebData(w)
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            if (isDestroyed || webView !== w) return@removeAllCookies
            log("로그인 시작 (scheme=$scheme)")
            showWeb = true
            w.loadUrl(site.loginUrl)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val w = WebView(this)
        w.settings.apply {
            javaScriptEnabled = true // 연세 포털 SSO가 스크립트로 동작한다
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
        w.webViewClient = Client()
        w.setDownloadListener { _, _, _, _, _ -> toast("이 화면에서는 파일을 받을 수 없어요") }
        return w
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url?.toString() ?: return true
            val nav = M.navigation(url, site)
            if (nav == M.Nav.TOKEN) {
                onToken(url)
                return true
            }
            if (!request.isForMainFrame) {
                return when {
                    nav == M.Nav.LOAD || url.startsWith("about:") -> false
                    nav == M.Nav.EXTERNAL_APP && request.hasGesture() -> { openExternalApp(url); true }
                    else -> true
                }
            }
            when (nav) {
                M.Nav.LOAD -> {
                    if (site.isSso(request.url.host)) sawSso = true
                    return maybeLaunch(url, "이동")
                }
                M.Nav.EXTERNAL_APP -> openExternalApp(url)
                else -> {
                    log("막음: ${M.logUrl(url, hostOnly = true)}")
                    toast("이 화면에서는 열 수 없는 주소예요")
                }
            }
            return true
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            // POST 이동은 shouldOverrideUrlLoading을 거치지 않아 여기서도 본다.
            if (url != null && url.startsWith("https:") && site.isSso(android.net.Uri.parse(url).host)) sawSso = true
        }

        /** 웹 방화벽("Request Blocked" 등)·오류 화면: 상태와 주소 꼴만, 제목은 그 페이지가 끝날 때. */
        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: android.webkit.WebResourceResponse) {
            if (!request.isForMainFrame) return
            log("HTTP ${response.statusCode}: ${M.logUrl(request.url?.toString())}")
            httpErrorPage = true
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if ((phase != Phase.LOGIN && phase != Phase.LAUNCH) || url == null || url.startsWith("about:")) return
            // 스킴 이동을 가로채지 못해 오류 화면이 된 경우의 대비.
            if (M.navigation(url, site) == M.Nav.TOKEN) return onToken(url)
            log("page: ${M.logUrl(url)}" + if (httpErrorPage) ", title='${view.title?.filter { !it.isISOControl() }?.take(60)}'" else "")
            httpErrorPage = false
            // launch.php는 성공하면 스킴 주소로 넘어가 페이지가 끝나지 않는다. 여기 오면 오류 화면이다.
            if (phase == Phase.LAUNCH && M.isLaunchPage(url, site)) view.evaluateJavascript(ERROR_JS) { onLaunchError(it) }
            // 이동을 못 막고(POST 뒤 등) 대시보드가 떴으면 그래도 한 번 열어 본다.
            else maybeLaunch(url, "페이지")
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
            log("renderer gone")
            webView = null
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
            finishProbe()
            return true
        }
    }

    /** 연세 SSO를 지나 LearnUs 화면으로 왔으면 launch.php를 연다. 열었으면 true(원래 이동은 막는다). */
    private fun maybeLaunch(url: String, how: String): Boolean {
        if (phase != Phase.LOGIN || !sawSso || !M.isLanding(url, site)) return false
        log("로그인 끝으로 보임($how): ${M.logUrl(url)} → launch.php")
        phase = Phase.LAUNCH
        launch()
        return true
    }

    private fun launch() {
        val service = M.SERVICES[serviceIndex]
        log("launch.php service=$service")
        webView?.loadUrl(M.launchUrl(site, service, passport, scheme))
    }

    /** launch.php 오류 화면: Moodle 오류 문구(언어 문자열)와 문서 링크의 errorcode만. */
    private fun onLaunchError(jsResult: String?) {
        if (phase != Phase.LAUNCH) return
        val info = runCatching { JSONObject(JSONArray("[$jsResult]").getString(0)) }.getOrNull()
        log(
            "launch 실패 service=${M.SERVICES[serviceIndex]}: title='${info?.optString("t")?.take(60)}' " +
                "message='${info?.optString("m")?.take(160)}' code=${info?.optString("c")?.takeIf { it.isNotEmpty() } ?: "?"}"
        )
        if (serviceIndex + 1 < M.SERVICES.size) {
            serviceIndex++
            launch()
        } else {
            sessionProbe()
        }
    }

    private fun onToken(url: String) {
        if (phase != Phase.LOGIN && phase != Phase.LAUNCH) return
        phase = Phase.CALLS
        when (val r = L.parseLaunch(url, passport, siteUrls)) {
            is L.Launch.Bad -> {
                log("토큰 주소 받음, 하지만 ${r.reason}")
                sessionProbe()
            }
            is L.Launch.Ok -> {
                log("토큰 받음: 서명 확인됨, $r, service=${M.SERVICES[serviceIndex]}")
                token = r.token
                privateToken = r.privateToken
                showWeb = false
                // 자동 로그인이 안 될 때 게시판 화면 하나를 볼 대비로만 쿠키 문자열을 메모리에 잡아 두고 WebView 세션은 지운다.
                val webCookie = CookieManager.getInstance().getCookie(site.base)
                val portal = portalCookies()
                wipeWeb()
                lifecycleScope.launch {
                    val (userId, boards) = runCalls { fn, args, quiet -> rest(fn, args, quiet) }
                    boardProbe(userId, boards, webCookie)
                    portalProbe(portal)
                    done()
                }
            }
        }
    }

    /** 토큰이 없을 때: 같은 로그인 세션으로 웹 화면이 쓰는 AJAX를 불러 본다. */
    private fun sessionProbe() {
        phase = Phase.CALLS
        showWeb = false
        val cookie = CookieManager.getInstance().getCookie(site.base)
        val portal = portalCookies()
        wipeWeb()
        if (cookie == null) {
            log("세션 쿠키 없음 → AJAX 확인 못 함")
            return done()
        }
        lifecycleScope.launch {
            log("AJAX(세션) 확인 시작")
            // 대시보드가 같은 사이트의 다른 주소로 넘기면 세 번까지 따라간다(그 밖으로는 안 감).
            val page = withContext(Dispatchers.IO) {
                var url = "${site.base}/my/"
                var r: Resp? = null
                for (i in 0 until 3) {
                    r = http(url, null, null, cookie) ?: break
                    url = r.location?.takeIf { r.code in 300..399 && it.startsWith(site.base + "/") } ?: break
                }
                r
            }
            val sesskey = page?.let { L.sesskey(it.body) }
            log("세션 페이지: HTTP ${page?.code}, sesskey ${if (sesskey != null) "있음" else "없음"}")
            if (sesskey != null) {
                val (_, boards) = runCalls { fn, args, quiet ->
                    val r = withContext(Dispatchers.IO) { http(L.ajaxUrl(site, sesskey, fn), L.ajaxBody(fn, args), "application/json", cookie) }
                    r?.let { out(fn, it.code, L.summarizeAjax(it.body), quiet) }
                }
                boardsProbe(boards, null, cookie, "로그인 세션 쿠키")
            }
            portalProbe(portal)
            done()
        }
    }

    private fun done() {
        privateToken = null
        phase = Phase.IDLE
        if (token != null) log("토큰은 메모리에 있어요. 만료 시험을 하려면 \"만료 시험용으로 토큰 저장(암호화)\"")
        log("끝. 다시 하려면 \"로그인 시작\", 마치려면 \"끝내기\"")
    }

    // ---- 3. 함수 호출(모두 읽기) ----------------------------------------------------------

    private fun restBody(t: String, fn: String, args: JSONObject) =
        "wstoken=${enc(t)}&wsfunction=${enc(fn)}" + L.form(args).let { if (it.isEmpty()) "" else "&$it" }

    /** [t]는 기본으로 메모리 토큰, 저장한 토큰으로 다시 확인할 때는 그 토큰. */
    private suspend fun rest(fn: String, args: JSONObject, quiet: Boolean = false, userAgent: String? = null, t: String? = token): Any? {
        t ?: return null
        val r = withContext(Dispatchers.IO) { http(site.restUrl, restBody(t, fn, args), FORM, userAgent = userAgent) } ?: return null
        return out(fn, r.code, L.summarizeRest(r.body), quiet)
    }

    /** [quiet]면 성공한 응답은 로그하지 않는다(오류는 남긴다). */
    private fun out(fn: String, code: Int, o: L.Outcome, quiet: Boolean = false): Any? {
        if (!quiet || o.data == null) log("$fn: HTTP $code ${o.summary}")
        return o.data
    }

    /** 돌려주는 값: site_info의 userid, 이번 학기 과목들의 게시판 모듈 (이름, 주소)(모두 메모리에만). */
    private suspend fun runCalls(call: suspend (String, JSONObject, Boolean) -> Any?): Pair<Long?, List<Pair<String, String>>> {
        suspend fun c(fn: String, args: JSONObject) = call(fn, args, false)
        val info = c("core_webservice_get_site_info", JSONObject()) as? JSONObject
        if (info != null) {
            val names = L.functionNames(info)
            log("release=${L.release(info)}, 활성 함수 ${names.size}개: ${names.joinToString(",")}")
            log("유비온 함수(ubion/ubboard/ubonline/vod): ${L.ubionNames(names).joinToString(",").ifEmpty { "(없음)" }}")
        }
        val userId = info?.optLong("userid", 0L)?.takeIf { it > 0 }
        var courses = userId?.let { c("core_enrol_get_users_courses", JSONObject().put("userid", it)) as? JSONArray }
        if (courses == null || courses.length() == 0) {
            val r = c("core_course_get_enrolled_courses_by_timeline_classification", JSONObject().put("classification", "all")) as? JSONObject
            courses = r?.optJSONArray("courses")
        }
        val courseIds = L.ids(courses)
        log("과목 ${courseIds.size}개")
        courses?.let { L.courseFacts(it, System.currentTimeMillis() / 1000).forEach(::log) }
        val idsArg = JSONObject().put("courseids", JSONArray(courseIds))
        val assignId = L.assignmentWithDue(c("mod_assign_get_assignments", idsArg))
        if (assignId != null) c("mod_assign_get_submission_status", JSONObject().put("assignid", assignId))
        else log("마감 있는 과제 없음 → submission_status 건너뜀")
        // 모든 과목: 첫 과목만 구조를 남기고 나머지는 오류만.
        val byCourse = courseIds.mapIndexedNotNull { i, id -> (call("core_course_get_contents", JSONObject().put("courseid", id), i > 0) as? JSONArray)?.let { id to it } }
        val contents = byCourse.map { it.second }
        log("course_get_contents ${contents.size}/${courseIds.size}과목, modname별: " + L.modCounts(contents).joinToString(", ") { "${it.first}=${it.second}" })
        L.nonStandardSamples(contents).forEach { (name, m) -> log("모듈 $name 키 구조: ${L.summarize(m)}") }
        val forums = c("mod_forum_get_forums_by_courses", idsArg)
        log("news 포럼 ${L.newsForumCount(forums)}개")
        val today = LocalDate.now(KST).atStartOfDay(KST).toEpochSecond()
        c("core_calendar_get_action_events_by_timesort", JSONObject().put("timesortfrom", today))
        c("gradereport_overview_get_course_grades", JSONObject().apply { userId?.let { put("userid", it) } })
        courseIds.firstOrNull()?.let { cid ->
            c("gradereport_user_get_grade_items", JSONObject().put("courseid", cid).apply { userId?.let { put("userid", it) } })
        }
        // 이번 학기 = idnumber `연도_학기`가 가장 최신인 과목들(꼴이 없으면 전부).
        val term = courses?.let { L.coursesByTerm(it).firstOrNull { t -> t.first != null } }
        val termContents = byCourse.filter { term == null || it.first in term.second }.map { it.second }
        log("게시판 찾기: ${term?.first ?: "(학기 꼴 없음 → 모든 과목)"} 과목 ${termContents.size}개")
        return userId to L.moduleLinks(termContents, L.boardMod(site), site)
    }

    // ---- 4. 유비온 게시판(자동 로그인 키 → 메모리 쿠키 세션) ------------------------------------

    /**
     * 자동 로그인 세션이 열리면 그것으로, 아니면(사이트 enablemobilewebservice=0이면 거절될 수 있다) 로그인 WebView 쿠키로 게시판을 본다.
     * 어느 세션이었는지 로그에 남긴다.
     */
    private suspend fun boardProbe(userId: Long?, boards: List<Pair<String, String>>, webCookie: String?) {
        val jar = autologin(userId)
        when {
            jar != null -> boardsProbe(boards, jar, null, "자동 로그인 세션")
            webCookie != null -> boardsProbe(boards, null, webCookie, "자동 로그인 대신 로그인 WebView 쿠키")
            else -> log("세션 없음 → 게시판 화면 확인 못 함")
        }
    }

    /**
     * 게시판 구조 확인(GET만, 읽음 처리 POST 없음):
     * 1. 게시판마다 view.php → 이름이 공지인지(값 없이), 글 행·열 꼴·조회수 칸·쪽 넘김([BoardHtml.list]).
     * 2. 공지 게시판(없으면 첫 게시판)의 첫 글 article.php → 요소 구조·첨부 주소 꼴·읽음 처리 단서([BoardHtml.article], [BoardHtml.readSignals]).
     * 3. 같은 목록을 다시 GET해 그 글의 조회수 칸이 바뀌었는지만([BoardHtml.viewChange]).
     */
    private suspend fun boardsProbe(boards: List<Pair<String, String>>, jar: java.net.CookieManager?, cookie: String?, how: String) {
        val mod = L.boardMod(site)
        if (boards.isEmpty()) return log("이번 학기 $mod 모듈 없음 → 게시판 확인 건너뜀")
        log("게시판 확인($how): $mod ${boards.size}개" + if (boards.size > MAX_BOARDS) ", 앞 ${MAX_BOARDS}개만" else "")
        val shown = boards.take(MAX_BOARDS)
        val pages = shown.mapIndexed { i, (name, url) ->
            val got = withContext(Dispatchers.IO) { getFollow(url, jar, cookie) }
            if (got == null) {
                log("게시판 ${i + 1}: 받지 못함")
                return@mapIndexed null
            }
            val (finalUrl, r) = got
            log("게시판 ${i + 1}: 이름 ${if (BoardHtml.isNotice(name)) "공지 포함" else "공지 없음"}, HTTP ${r.code}, 최종 ${M.logUrl(finalUrl)}" + (L.htmlErrorCode(r.body)?.let { ", 오류 $it" } ?: ""))
            Triple(finalUrl, r.body, BoardHtml.list(r.body, finalUrl)).also { it.third.lines.forEach(::log) }
        }
        val pick = BoardHtml.noticeIndex(shown.map { it.first })
        val (listUrl, listHtml, before) = pages[pick] ?: return log("고른 게시판(${pick + 1}번) 목록을 받지 못함")
        log("고른 게시판: ${pick + 1}번(${if (BoardHtml.isNotice(shown[pick].first)) "이름에 공지" else "공지 이름 없음 → 첫 게시판"}), 예전 요약:")
        L.htmlSummary(listHtml, listUrl).forEach(::log)
        val art = before.articleUrls.firstOrNull { it.startsWith(site.base + "/") } ?: return log("고른 게시판에 글 링크 없음 → 글 확인 건너뜀")
        val (artUrl, a) = withContext(Dispatchers.IO) { getFollow(art, jar, cookie) } ?: return log("첫 글을 받지 못함")
        log("첫 글: HTTP ${a.code}, 최종 ${M.logUrl(artUrl)}" + (L.htmlErrorCode(a.body)?.let { ", 오류 $it" } ?: ""))
        BoardHtml.article(a.body, artUrl).forEach(::log)
        BoardHtml.readSignals(a.body, artUrl).forEach(::log)
        val again = withContext(Dispatchers.IO) { getFollow(shown[pick].second, jar, cookie) } ?: return log("목록 다시 받기 실패 → 조회수 비교 못 함")
        log("조회수 기록(글 GET 전후 목록): ${BoardHtml.viewChange(before, BoardHtml.list(again.second.body, again.first), art)}")
    }

    // ---- 4-2. 연세포털 "내 시간표"(로그인 WebView 세션 쿠키, GET만) ----------------------------------

    /** 로그인 WebView에 남은 yonsei.ac.kr 쪽 쿠키(호스트별 문자열, 메모리에만). wipeWeb 전에 부른다. 연세대만. */
    private fun portalCookies(): Map<String, String> =
        if (site.id != "yonsei") emptyMap()
        else PORTAL_HOSTS.mapNotNull { h -> CookieManager.getInstance().getCookie("https://$h/")?.takeIf { it.isNotBlank() }?.let { h to it } }.toMap()

    /** 잡아 둔 쿠키로 이 확인에서만 쓰는 메모리 쿠키 저장소. 두 호스트 이상에 같은 쿠키가 있으면 `.yonsei.ac.kr` 쿠키로 본다. */
    private fun portalJar(cookies: Map<String, String>): java.net.CookieManager {
        val jar = java.net.CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER)
        val pairs = cookies.mapValues { (_, v) -> v.split(';').map { it.trim() }.filter { '=' in it } }
        for ((host, list) in pairs) for (pair in list) {
            val shared = pairs.values.count { pair in it } > 1
            val c = java.net.HttpCookie(pair.substringBefore('='), pair.substringAfter('='))
            c.version = 0
            c.path = "/"
            c.domain = if (shared) ".yonsei.ac.kr" else host
            c.secure = true
            jar.cookieStore.add(URI("https://$host/"), c)
        }
        return jar
    }

    /**
     * 포털 첫 화면(과 그 frame)에서 글에 "시간표"가 든 링크의 꼴을 남기고, GET으로 열 수 있는 첫 링크를 열어 구조만 요약한다([PortalTimetable]).
     * 로그인을 다시 요구하거나 스스로 제출하는 POST 폼(SSO 중계)이 나오면 그 꼴만 남기고 멈춘다(폼을 제출하지 않는다).
     */
    private suspend fun portalProbe(cookies: Map<String, String>) {
        if (site.id != "yonsei") return
        log("---- 연세포털 시간표(GET만, 로그인 폼 제출 없음)")
        if (cookies.isEmpty()) return log("yonsei.ac.kr 쪽 쿠키 없음 → 포털 확인 못 함")
        log("잡아 둔 쿠키 이름: " + cookies.entries.joinToString(" · ") { (h, v) -> "$h ${L.cookieNames(v.split(';').map { it.trim().substringBefore('=') })}" })
        val jar = portalJar(cookies)
        withContext(Dispatchers.IO) {
            val start = portalWalk(PortalTimetable.START, jar) ?: return@withContext
            val frames = PortalTimetable.frames(start.second, start.first).filter(PortalTimetable::allowed).distinct().take(4)
            if (frames.isNotEmpty()) log("포털 첫 화면 frame ${frames.size}개 → 각각 GET")
            val pages = listOf(start) + frames.mapNotNull { portalWalk(it, jar) }
            val links = pages.flatMap { (u, h) -> PortalTimetable.timetableLinks(h, u) }.distinctBy { it.shape }
            log("\"시간표\" 링크 ${links.size}개: ${links.take(6).joinToString(" | ").ifEmpty { "(없음)" }}")
            val target = links.firstNotNullOfOrNull { it.url } ?: return@withContext log("GET으로 열 수 있는 시간표 링크 없음 → 멈춤")
            val tt = portalWalk(target, jar) ?: return@withContext
            PortalTimetable.summary(tt.second, tt.first).forEach(::log)
            for (f in PortalTimetable.frames(tt.second, tt.first).filter(PortalTimetable::allowed).distinct().take(3)) {
                log("시간표 화면 안 frame ${PortalTimetable.at(f)}")
                portalWalk(f, jar)?.let { (u, h) -> PortalTimetable.summary(h, u).forEach(::log) }
            }
        }
    }

    /** yonsei.ac.kr 하위 https만, GET, 리다이렉트·메타 새로고침을 여덟 번까지. 보통 화면에 닿으면 (주소, HTML), 멈추면 null. */
    private fun portalWalk(start: String, jar: java.net.CookieManager): Pair<String, String>? {
        var url = start
        repeat(8) {
            if (!PortalTimetable.allowed(url)) return null.also { log("  허용 밖 ${PortalTimetable.at(url)} → 멈춤") }
            val r = http(url, null, null, jar = jar, portal = true) ?: return null
            log("  GET ${PortalTimetable.at(url)}: HTTP ${r.code}")
            if (r.code in 300..399) {
                url = r.location?.let { runCatching { URI(url).resolve(it.trim()).toString() }.getOrNull() } ?: return null.also { log("  Location 없음") }
                return@repeat
            }
            PortalTimetable.loginWall(r.body, url)?.let { return null.also { _ -> log("  로그인 요구($it) → 멈춤") } }
            PortalTimetable.autoPost(r.body, url)?.let { return null.also { _ -> log("  스스로 제출하는 POST 폼 → $it: 보내지 않고 멈춤") } }
            // 작은 껍데기 화면의 location.href·메타 새로고침만 따라간다(큰 화면의 버튼 스크립트는 아님).
            val soft = if (r.body.length < 5000) PortalTimetable.softRedirect(r.body, url) else null
            if (soft == null) return url to r.body
            url = soft
        }
        log("  이동이 너무 많음")
        return null
    }

    /** privatetoken → 자동 로그인 키 → autologin.php. 세션이 열렸으면 그 메모리 쿠키 저장소. privatetoken은 여기서 한 번만 쓰고 버린다. */
    private suspend fun autologin(userId: Long?): java.net.CookieManager? {
        val pt = privateToken
        privateToken = null
        if (pt == null || userId == null) {
            log("자동 로그인 건너뜀: privatetoken ${if (pt != null) "있음" else "없음"}, userid ${if (userId != null) "있음" else "없음"}")
            return null
        }
        // Moodle은 앱(User-Agent에 MoodleMobile)에서 온 요청에만, 같은 사용자에게 6분에 한 번만 키를 준다.
        val res = rest("tool_mobile_get_autologin_key", JSONObject().put("privatetoken", pt), userAgent = MOODLE_APP_UA) as? JSONObject
            ?: return null
        val key = res.optString("key").takeIf { KEY_RE.matches(it) } ?: return null.also { log("자동 로그인 키 모양 다름") }
        val loginUrl = res.optString("autologinurl").takeIf { it.startsWith(site.base + "/") } ?: return null.also { log("autologinurl이 없거나 사이트 밖") }
        val jar = java.net.CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER)
        val body = "userid=$userId&key=${enc(key)}&urltogo=${enc(site.base + "/my/")}"
        val r = withContext(Dispatchers.IO) { http(loginUrl, body, FORM, jar = jar) } ?: return null
        log(
            "autologin.php: HTTP ${r.code} → ${M.logUrl(r.location)}, 쿠키 이름 ${L.cookieNames(jar.cookieStore.cookies.map { it.name })}" +
                (L.htmlErrorCode(r.body)?.let { ", 오류 $it" } ?: "")
        )
        val ok = r.code in 300..399 && r.location?.contains("/login/") == false && jar.cookieStore.cookies.isNotEmpty()
        return jar.takeIf { ok }
    }

    /** GET, 사이트 안 리다이렉트만 네 번까지 따라간다. (최종 주소, 응답). */
    private fun getFollow(start: String, jar: java.net.CookieManager?, cookie: String?): Pair<String, Resp>? {
        var url = start
        repeat(4) {
            val r = http(url, null, null, cookie, jar) ?: return null
            val next = r.location?.let { runCatching { URI(url).resolve(it).toString() }.getOrNull() }
            if (r.code !in 300..399 || next == null || !next.startsWith(site.base + "/")) return url to r
            url = next
        }
        log("리다이렉트가 너무 많음")
        return null
    }

    // ---- 5. 만료 시험용 저장(사용자가 누를 때만) ---------------------------------------------------

    private fun saveToken() {
        val t = token ?: return toast("메모리에 토큰이 없어요. 먼저 로그인하세요")
        lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val ok = withContext(Dispatchers.IO) {
                runCatching { store.save(t); probePrefs().edit().putLong("saved_at", now).commit() }.getOrDefault(false)
            }
            if (ok) storedAt = now
            log(if (ok) "만료 시험용 토큰 저장함(wstoken만, 암호화)" else "토큰 저장 실패")
        }
    }

    private fun recheckStored() {
        val at = storedAt ?: return
        if (phase != Phase.IDLE) return
        phase = Phase.CALLS
        lifecycleScope.launch {
            try {
                val t = withContext(Dispatchers.IO) { store.load() } ?: return@launch log("저장한 토큰을 읽지 못함")
                storedProbe(t, at)
            } finally {
                phase = Phase.IDLE
            }
        }
    }

    /** 저장한 토큰만으로(로그인 없이): site_info → action events → 학기별 과목 → 첫 ubfile 받고 지우기 → 같은 과목 vod. */
    private suspend fun storedProbe(t: String, at: Long) {
        val r = withContext(Dispatchers.IO) { http(site.restUrl, restBody(t, "core_webservice_get_site_info", JSONObject()), FORM) } ?: return
        val o = L.summarizeRest(r.body)
        log("저장한 토큰 site_info: HTTP ${r.code} ${if (o.data != null) "ok" else o.summary}, 저장 후 ${(System.currentTimeMillis() - at) / 60_000}분")
        val userId = (o.data as? JSONObject ?: return log("site_info 실패 → 멈춤")).optLong("userid", 0L).takeIf { it > 0 }

        val today = LocalDate.now(KST).atStartOfDay(KST).toEpochSecond()
        val events = (rest("core_calendar_get_action_events_by_timesort", JSONObject().put("timesortfrom", today).put("limitnum", 50), quiet = true, t = t) as? JSONObject)
            ?.optJSONArray("events")
        if (events != null) log("action events(오늘부터) ${events.length()}개 · modulename별: ${L.countBy(events, "modulename")} · eventtype별: ${L.countBy(events, "eventtype")}")

        userId ?: return log("site_info에 userid 없음 → 과목 확인 못 함")
        val courses = rest("core_enrol_get_users_courses", JSONObject().put("userid", userId), quiet = true, t = t) as? JSONArray ?: return
        val byTerm = L.coursesByTerm(courses)
        log("과목 ${courses.length()}개, 연도_학기별: " + byTerm.joinToString(", ") { "${it.first ?: "(그 밖)"}=${it.second.size}" }.ifEmpty { "(없음)" })
        val (latest, ids) = byTerm.firstOrNull { it.first != null } ?: return log("연도_학기 꼴 과목 없음 → 멈춤")
        val contents = ids.mapNotNull { rest("core_course_get_contents", JSONObject().put("courseid", it), quiet = true, t = t) as? JSONArray }
        log(
            "$latest 과목 ${ids.size}개 중 contents ${contents.size}개, ubfile 파일 있는 과목 ${contents.count { L.firstFile(it, "ubfile") != null }}개, " +
                "vod 있는 과목 ${contents.count { L.firstModule(it, "vod") != null }}개"
        )
        val fileCourse = contents.firstOrNull { L.firstFile(it, "ubfile") != null }
        val file = fileCourse?.let { L.firstFile(it, "ubfile") }
        if (file == null) {
            log("ubfile 파일 없음 → 받기 건너뜀")
        } else {
            log("ubfile fileurl: ${L.fileUrlShape(file.url, site)}")
            withContext(Dispatchers.IO) {
                cacheDir.listFiles { f -> f.name.startsWith(TMP_PREFIX) }?.forEach { it.delete() } // 강제 종료로 남은 것
                fetchFile("원래 주소", file.url, t, file.size)
                MoodleCanvas.webserviceUrl(file.url, site)?.let { fetchFile("webservice 경로로 바꾼 주소", it, t, file.size) }
            }
        }

        val sameVod = fileCourse?.let { L.firstModule(it, "vod") }
        val vod = sameVod ?: contents.firstNotNullOfOrNull { L.firstModule(it, "vod") }
        if (vod == null) return log("vod 모듈 없음")
        if (sameVod == null) log("파일 과목에 vod 없음 → $latest 다른 과목의 vod")
        L.vodFacts(vod).forEach(::log)
    }

    /**
     * [start]에 `token=`을 붙여 GET → 캐시 임시 파일 → 곧바로 지움. 사이트 안 리다이렉트만 따라가고(매번 토큰을 붙임),
     * 밖으로 가면 호스트만 남기고 멈춘다(토큰을 붙이지 않는다). 예외는 종류만(메시지에 주소가 섞일 수 있다).
     */
    private fun fetchFile(label: String, start: String, t: String, filesize: Long?) {
        var target = start
        repeat(MAX_HOPS) {
            val url = MoodleCanvas.withToken(target, t, site) ?: return log("  $label: 사이트 밖 ${M.logUrl(target, hostOnly = true)} → 멈춤")
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.instanceFollowRedirects = false
                c.connectTimeout = 10_000
                c.readTimeout = 30_000
                try {
                    val code = c.responseCode
                    if (code in 300..399) {
                        target = c.getHeaderField("Location")?.let { runCatching { URI(target).resolve(it.trim()).toString() }.getOrNull() }
                            ?: return log("  $label: HTTP $code, Location 없음")
                        log("  $label: HTTP $code → ${L.fileUrlShape(target, site)}")
                        return@repeat
                    }
                    val type = L.mediaType(c.contentType)
                    val body = (if (code >= 400) c.errorStream else c.inputStream) ?: return log("  $label: HTTP $code, $type, 본문 없음")
                    body.use { saveAndDelete(label, code, type, it, filesize) }
                } finally {
                    c.disconnect()
                }
            } catch (e: Exception) {
                log("  $label: network error ${e.javaClass.simpleName}")
            }
            return
        }
        log("  $label: 리다이렉트가 너무 많음")
    }

    private fun saveAndDelete(label: String, code: Int, type: String, input: InputStream, filesize: Long?) {
        val tmp = File.createTempFile(TMP_PREFIX, ".bin", cacheDir)
        try {
            val head = ByteArray(4)
            var n = 0L
            tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (n <= MAX_FILE) {
                    val r = input.read(buf)
                    if (r < 0) break
                    if (n < 4) System.arraycopy(buf, 0, head, n.toInt(), minOf(r.toLong(), 4 - n).toInt())
                    out.write(buf, 0, r)
                    n += r
                }
            }
            val size = when {
                n > MAX_FILE -> "30MB 넘어 멈춤"
                filesize == null -> "filesize 없음"
                n == filesize -> "filesize 일치"
                else -> "filesize 불일치"
            }
            log("  $label: HTTP $code, $type, ${n}바이트, $size, 형식 ${L.sniff(head.copyOf(minOf(n, 4L).toInt()))}")
        } finally {
            log("  임시 파일 ${if (tmp.delete() || !tmp.exists()) "지움" else "지우지 못함"}")
        }
    }

    private fun clearStored() {
        runCatching { store.clear() }
        probePrefs().edit().remove("saved_at").commit()
        storedAt = if (store.has()) storedAt else null
        log(if (storedAt == null) "저장한 토큰 지움" else "저장한 토큰을 지우지 못함")
    }

    private fun probePrefs() = applicationContext.getSharedPreferences(site.prefs, Context.MODE_PRIVATE)

    // ---- 네트워크 -----------------------------------------------------------------------

    private class Resp(val code: Int, val body: String, val location: String?)

    /**
     * 사이트 주소에만. 리다이렉트는 따라가지 않는다. 실패하면 예외 종류만 로그(메시지엔 주소가 섞일 수 있다).
     * [jar]는 이 확인에서만 쓰는 메모리 쿠키 저장소(프로세스 기본 CookieHandler는 건드리지 않는다).
     */
    private fun http(
        url: String, body: String?, contentType: String?, cookie: String? = null,
        jar: java.net.CookieManager? = null, userAgent: String? = null, portal: Boolean = false,
    ): Resp? {
        // portal: 연세포털 시간표 확인(GET만, yonsei.ac.kr 하위 https만).
        require(if (portal) body == null && PortalTimetable.allowed(url) else url.startsWith(site.base + "/")) { "사이트 밖 주소" }
        return try {
            val uri = URI(url)
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 10_000
            c.readTimeout = 30_000
            c.setRequestProperty("Accept", "application/json, text/html")
            cookie?.let { c.setRequestProperty("Cookie", it) }
            jar?.get(uri, emptyMap())?.get("Cookie")?.takeIf { it.isNotEmpty() }?.let { c.setRequestProperty("Cookie", it.joinToString("; ")) }
            userAgent?.let { c.setRequestProperty("User-Agent", it) }
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", contentType)
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            jar?.put(uri, c.headerFields)
            val text = (if (code >= 400) c.errorStream else c.inputStream)?.use { readCapped(it) } ?: ""
            val location = c.getHeaderField("Location")
            c.disconnect()
            Resp(code, text, location)
        } catch (e: Exception) {
            log("network error: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun readCapped(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < MAX_BODY) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toString("UTF-8")
    }

    // ---- 정리 ---------------------------------------------------------------------------

    private fun finishProbe() {
        if (storedAt != null) toast("만료 시험용으로 저장한 토큰은 남겨 둬요")
        wipe()
        finish()
    }

    /** 메모리 토큰을 버리고 웹 흔적을 지운다(만료 시험용으로 저장한 토큰은 그대로). 여러 번 불러도 된다. */
    private fun wipe() {
        token = null
        privateToken = null
        wipeWeb()
    }

    private fun wipeWeb() {
        webView?.let { w ->
            w.stopLoading()
            w.loadUrl("about:blank")
            clearWebData(w)
        }
        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies(null)
        cookies.flush()
        WebStorage.getInstance().deleteAllData()
        WebViewDatabase.getInstance(this).clearHttpAuthUsernamePassword()
        @Suppress("DEPRECATION")
        WebViewDatabase.getInstance(this).clearFormData()
        loginPrefs().edit().putBoolean("dirty", false).apply()
    }

    private fun clearWebData(w: WebView) {
        w.clearCache(true)
        w.clearHistory()
        w.clearFormData()
        w.clearSslPreferences()
    }

    private fun loginPrefs() = applicationContext.getSharedPreferences("etl_login", Context.MODE_PRIVATE)

    // ---- 다른 앱(2단계 인증 앱 등) ----------------------------------------------------------

    private fun openExternalApp(url: String) {
        log("external app: ${url.substringBefore(':').take(30)}")
        val intent = runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }.getOrNull() ?: return toast("열 수 없는 주소예요")
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        intent.flags = 0
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            toast("인증 앱을 열지 못했어요")
        } catch (_: SecurityException) {
            toast("인증 앱을 열지 못했어요")
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun log(msg: String) {
        msg.chunked(3000).forEach { Log.i(TAG, it) }
        runOnUiThread { lines += msg }
    }

    // ---- 화면 ---------------------------------------------------------------------------

    @Composable
    private fun Screen() {
        DesignSystemTheme {
            val c = DesignSystemTheme.colors
            Column(Modifier.fillMaxSize().background(c.backgroundNeutralPrimary).systemBarsPadding().padding(12.dp)) {
                Text("${site.label} · ${site.host}", color = c.foregroundNeutralPrimary, fontSize = 18.sp)
                Text("LMS 로그인 확인 (디버그) · --es site yonsei|kaist", color = c.foregroundNeutralSecondary, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { startLogin() }, enabled = phase == Phase.IDLE) { Text("로그인 시작") }
                    OutlinedButton(onClick = { finishProbe() }) { Text("끝내기") }
                }
                if (!showWeb) {
                    OutlinedButton(onClick = { saveToken() }, enabled = phase == Phase.IDLE) { Text("만료 시험용으로 토큰 저장(암호화)") }
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { recheckStored() }, enabled = storedAt != null && phase == Phase.IDLE) { Text("저장한 토큰으로 다시 확인", fontSize = 12.sp) }
                        OutlinedButton(onClick = { clearStored() }, enabled = storedAt != null) { Text("저장한 토큰 지우기", fontSize = 12.sp) }
                    }
                    Text(if (storedAt != null) "저장된 토큰 있음" else "저장된 토큰 없음", color = c.foregroundNeutralPrimary, fontSize = 13.sp)
                }
                val web = webView
                if (showWeb && web != null) {
                    Box(Modifier.weight(1f).fillMaxWidth()) { AndroidView(factory = { (web.parent as? ViewGroup)?.removeView(web); web }, modifier = Modifier.fillMaxSize()) }
                }
                val state = rememberLazyListState()
                LaunchedEffect(lines.size) { if (lines.isNotEmpty()) state.scrollToItem(lines.size - 1) }
                LazyColumn(Modifier.fillMaxWidth().then(if (showWeb) Modifier.height(120.dp) else Modifier.weight(1f)), state) {
                    items(lines) { Text(it, color = c.foregroundNeutralSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                }
            }
        }
    }

    companion object {
        private const val TAG = "LearnUsProbe"
        private const val MAX_BODY = 8 * 1024 * 1024
        private const val MAX_FILE = 30L * 1024 * 1024
        private const val MAX_HOPS = 5
        private const val MAX_BOARDS = 20
        private val PORTAL_HOSTS = listOf("portal.yonsei.ac.kr", "infra.yonsei.ac.kr", "yonsei.ac.kr", "www.yonsei.ac.kr")
        private const val TMP_PREFIX = "lms-probe-"
        private const val FORM = "application/x-www-form-urlencoded"
        private const val MOODLE_APP_UA = "Mozilla/5.0 (Linux; Android) MoodleMobile"
        private val KEY_RE = Regex("[A-Za-z0-9_-]{8,128}")
        private val KST: ZoneId = ZoneId.of("Asia/Seoul")

        /** 오류 화면의 제목, 오류 상자 문구, "더 알아보기" 링크의 `error/<component>/<code>`. */
        private const val ERROR_JS = """(function(){
            var e=document.querySelector('.errorbox .errormessage')||document.querySelector('.errorbox')||document.querySelector('.alert-danger');
            var a=document.querySelector('a[href*="/error/"]');var m=a?a.getAttribute('href').match(/\/error\/([\w]+\/[\w]+)/):null;
            return JSON.stringify({t:document.title,m:e?e.textContent.replace(/\s+/g,' ').trim():'',c:m?m[1]:''});})()"""

        private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
    }
}

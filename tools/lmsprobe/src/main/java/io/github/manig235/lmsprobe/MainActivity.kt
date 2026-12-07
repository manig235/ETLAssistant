package io.github.manig235.lmsprobe

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewDatabase
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.manig235.lmsprobe.ProbeLogic as P
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.CookiePolicy
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.SecureRandom
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors

/**
 * 학교 Moodle(KAIST KLMS, 연세대 LearnUs)에 SSO로 로그인해 모바일 토큰이 나오는지, 핵심 API가 되는지 요약하고 공유한다.
 * 토큰·쿠키는 메모리·WebView에만 두고 저장하지 않는다. 결과에는 개수·함수 이름·꼴만([ProbeLogic]). Log 출력 없음.
 *
 * v2 "게시판" 절: launch 결과의 privatetoken(메모리에만)으로 `tool_mobile_get_autologin_key` → `autologin.php` POST(로그인 세션 만들기,
 * 앱 전용 메모리 쿠키 저장소)를 해 보고, 안 되면 로그인 WebView 쿠키(메모리 문자열)로 courseboard 하나의 목록·첫 글 구조를 본다([BoardHtml]).
 * 그 밖의 POST는 없다(게시판에는 GET만, 읽음 처리 POST 없음). User-Agent는 건드리지 않는다.
 */
class MainActivity : Activity() {

    private enum class Phase { CONFIG, IDLE, LOGIN, LAUNCH, CALLS }

    private var phase = Phase.IDLE
    private var site = P.KAIST
    private var scheme = P.DEFAULT_SCHEME
    private var siteUrls = listOf(site.base)
    private var passport = ""
    private var serviceIndex = 0
    private var sawSso = false
    private var httpErrorPage = false
    private var pageLines = 0
    /** 메모리에만. 결과·화면에 넣지 않는다. */
    private var token: String? = null
    private var tokenStatus = "로그인 안 함"
    private var boardStatus = "확인 안 함"
    private var apiOk = 0
    private var apiTotal = 0
    private val lines = mutableListOf<String>()

    private val io = Executors.newSingleThreadExecutor()
    private var webView: WebView? = null
    private lateinit var schools: RadioGroup
    private lateinit var startBtn: Button
    private lateinit var sendBtn: Button
    private lateinit var webBox: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var result: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        selectSite(P.KAIST)
    }

    override fun onDestroy() {
        wipe()
        webView?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        webView = null
        io.shutdownNow()
        super.onDestroy()
    }

    // ---- 화면 ---------------------------------------------------------------------------

    private fun buildUi() {
        val pad = (12 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(pad + b.left, pad + b.top, pad + b.right, pad + b.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(pad + insets.systemWindowInsetLeft, pad + insets.systemWindowInsetTop, pad + insets.systemWindowInsetRight, pad + insets.systemWindowInsetBottom)
            }
            insets
        }
        root.addView(TextView(this).apply { text = "LMS 로그인 확인"; textSize = 20f; setTypeface(typeface, Typeface.BOLD) })
        schools = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        for ((s, label) in listOf(P.KAIST to "KAIST", P.YONSEI to "연세대")) {
            schools.addView(RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                tag = s
                isChecked = s === P.KAIST
            })
        }
        schools.setOnCheckedChangeListener { g, id -> (g.findViewById<View>(id)?.tag as? P.Site)?.let { if (it !== site) selectSite(it) } }
        root.addView(schools)
        root.addView(TextView(this).apply {
            text = "로그인 정보와 토큰은 이 폰 밖으로 나가지 않아요. 결과에는 개수와 항목 이름만 담겨요."
            textSize = 13f
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startBtn = Button(this).apply { text = "로그인 시작"; setOnClickListener { if (phase == Phase.LOGIN || phase == Phase.LAUNCH) stopLogin() else startLogin() } }
        sendBtn = Button(this).apply { text = "결과 보내기"; setOnClickListener { share() } }
        val endBtn = Button(this).apply { text = "끝내기"; setOnClickListener { wipe(); finishAndRemoveTask() } }
        for (b in listOf(startBtn, sendBtn, endBtn)) row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(row)
        webBox = FrameLayout(this).apply { visibility = View.GONE }
        root.addView(webBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        result = TextView(this).apply { textSize = 12f; typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        scroll = ScrollView(this).apply { addView(result) }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun refresh() {
        val busy = phase == Phase.CONFIG || phase == Phase.CALLS
        val inLogin = phase == Phase.LOGIN || phase == Phase.LAUNCH
        startBtn.text = if (inLogin) "로그인 중단" else "로그인 시작"
        startBtn.isEnabled = !busy
        sendBtn.isEnabled = !busy
        for (i in 0 until schools.childCount) schools.getChildAt(i).isEnabled = phase == Phase.IDLE
        webBox.visibility = if (inLogin) View.VISIBLE else View.GONE
        scroll.visibility = if (inLogin) View.GONE else View.VISIBLE
        result.text = report()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun report(): String = (listOf(
        "LMS 로그인 확인 v2",
        "학교: ${site.label} (${site.host})",
        "날짜: ${LocalDate.now(KST)} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
        "토큰: $tokenStatus",
        "API: ${if (apiTotal == 0) "확인 안 함" else "$apiOk/$apiTotal 성공"}",
        "게시판: $boardStatus",
        "----",
    ) + lines).joinToString("\n")

    private fun log(msg: String) = runOnUiThread { lines += msg; refresh() }

    private fun setPhase(p: Phase) = runOnUiThread { phase = p; refresh() }

    private fun share() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report())
        startActivity(Intent.createChooser(send, "결과 보내기"))
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---- 1. public config ----------------------------------------------------------------

    private fun selectSite(s: P.Site) {
        site = s
        scheme = P.DEFAULT_SCHEME
        siteUrls = listOf(s.base)
        token = null
        tokenStatus = "로그인 안 함"
        boardStatus = "확인 안 함"
        apiOk = 0
        apiTotal = 0
        lines.clear()
        phase = Phase.CONFIG
        refresh()
        io.execute {
            val r = http(s.publicConfigUrl, P.PUBLIC_CONFIG_BODY, "application/json")
            if (r != null) {
                val cfg = P.publicConfig(r.code, r.body, s)
                runOnUiThread { scheme = cfg.scheme; siteUrls = cfg.siteUrls }
                cfg.lines.forEach(::log)
            }
            setPhase(Phase.IDLE)
        }
    }

    // ---- 2. 로그인 ----------------------------------------------------------------------

    private fun startLogin() {
        if (phase != Phase.IDLE) return
        token = null
        passport = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        serviceIndex = 0
        sawSso = false
        pageLines = 0
        tokenStatus = "로그인 중"
        val w = webView ?: createWebView().also { webView = it; webBox.addView(it) }
        clearWebData(w)
        WebStorage.getInstance().deleteAllData()
        lines += "로그인 시작 (스킴 $scheme)"
        phase = Phase.LOGIN
        refresh()
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            if (!isDestroyed && webView === w && phase == Phase.LOGIN) w.loadUrl(site.loginUrl)
        }
    }

    private fun stopLogin() {
        tokenStatus = "못 받음(사용자가 중단)"
        lines += "로그인 중단함"
        wipeWeb()
        phase = Phase.IDLE
        refresh()
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    private fun createWebView(): WebView {
        val w = WebView(this)
        w.settings.apply {
            javaScriptEnabled = true // 학교 SSO가 스크립트로 동작한다
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            saveFormData = false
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
            val nav = P.navigation(url, site)
            if (nav == P.Nav.TOKEN) {
                onToken(url)
                return true
            }
            if (!request.isForMainFrame) {
                return when {
                    nav == P.Nav.LOAD || url.startsWith("about:") -> false
                    nav == P.Nav.EXTERNAL_APP && request.hasGesture() -> { openExternalApp(url); true }
                    else -> true
                }
            }
            when (nav) {
                P.Nav.LOAD -> {
                    if (site.isSso(request.url.host)) sawSso = true
                    return maybeLaunch(url, "이동")
                }
                P.Nav.EXTERNAL_APP -> openExternalApp(url)
                else -> {
                    log("막음(허용 밖): ${P.hostOnly(url)}")
                    toast("이 화면에서는 열 수 없는 주소예요")
                }
            }
            return true
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            // POST 이동은 shouldOverrideUrlLoading을 거치지 않는다.
            if (url != null && url.startsWith("https:") && site.isSso(android.net.Uri.parse(url).host)) sawSso = true
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (!request.isForMainFrame) return
            log("HTTP ${response.statusCode}: ${P.pathShape(request.url?.toString())}")
            httpErrorPage = true
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if ((phase != Phase.LOGIN && phase != Phase.LAUNCH) || url == null || url.startsWith("about:")) return
            if (P.navigation(url, site) == P.Nav.TOKEN) return onToken(url)
            // 로그인이 어디서 멈췄는지 볼 수 있게 경로 꼴만 몇 줄.
            if (pageLines++ < 20) log("페이지: ${P.pathShape(url)}" + if (httpErrorPage) P.title(view.title)?.let { ", 제목 '$it'" }.orEmpty() else "")
            httpErrorPage = false
            // launch.php는 성공하면 스킴 주소로 넘어가 페이지가 끝나지 않는다. 여기 오면 오류 화면이다.
            if (phase == Phase.LAUNCH && P.isLaunchPage(url, site)) view.evaluateJavascript(ERROR_JS) { onLaunchError(it) }
            else maybeLaunch(url, "페이지")
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
            webView = null
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
            tokenStatus = "못 받음(WebView 멈춤)"
            log("WebView 렌더러가 멈춤")
            setPhase(Phase.IDLE)
            return true
        }
    }

    private fun maybeLaunch(url: String, how: String): Boolean {
        if (phase != Phase.LOGIN || !sawSso || !P.isLanding(url, site)) return false
        log("로그인 끝으로 보임($how): ${P.pathShape(url)} → launch.php")
        phase = Phase.LAUNCH
        launch()
        return true
    }

    private fun launch() {
        val service = P.SERVICES[serviceIndex]
        log("launch.php service=$service")
        webView?.loadUrl(P.launchUrl(site, service, passport, scheme))
    }

    private fun onLaunchError(jsResult: String?) {
        if (phase != Phase.LAUNCH) return
        val info = runCatching { JSONObject(JSONArray("[$jsResult]").getString(0)) }.getOrNull()
        val code = info?.optString("c")?.takeIf { Regex("[A-Za-z0-9_]{1,60}/[A-Za-z0-9_]{1,60}").matches(it) } ?: "?"
        log("launch 실패 service=${P.SERVICES[serviceIndex]}: 제목 '${P.title(info?.optString("t")) ?: ""}', errorcode=$code")
        if (serviceIndex + 1 < P.SERVICES.size) {
            serviceIndex++
            launch()
        } else {
            tokenStatus = "못 받음(launch.php 오류)"
            wipeWeb()
            setPhase(Phase.IDLE)
        }
    }

    private fun onToken(url: String) {
        if (phase != Phase.LOGIN && phase != Phase.LAUNCH) return
        val r = P.parseLaunch(url, passport, siteUrls)
        // 자동 로그인이 안 될 때 게시판을 볼 대비로만 쿠키 문자열을 메모리에 잡아 두고 WebView 세션은 지운다.
        val webCookie = if (r is P.Launch.Ok) CookieManager.getInstance().getCookie(site.base) else null
        wipeWeb()
        when (r) {
            is P.Launch.Bad -> {
                tokenStatus = "못 받음(${r.reason})"
                log("토큰 주소 받음, 하지만 ${r.reason}")
                setPhase(Phase.IDLE)
            }
            is P.Launch.Ok -> {
                tokenStatus = "받음(서명 확인, service=${P.SERVICES[serviceIndex]}, 스킴 ${r.scheme})"
                token = r.token
                phase = Phase.CALLS
                refresh()
                val t = r.token
                val pt = r.privateToken
                io.execute {
                    try {
                        runCalls(t, pt, webCookie)
                    } finally {
                        runOnUiThread { token = null } // 확인이 끝나면 바로 버린다
                        log("끝. \"결과 보내기\"로 이 글을 보내 주세요.")
                        setPhase(Phase.IDLE)
                    }
                }
            }
        }
    }

    // ---- 3. API(모두 읽기) -------------------------------------------------------------

    /** [count]가 아니면 맨 위 "API n/m"에 세지 않는다(게시판 절의 호출). */
    private fun rest(t: String, fn: String, args: JSONObject = JSONObject(), count: Boolean = true): Any? {
        val r = http(site.restUrl, P.restBody(t, fn, args), FORM)
        val o = r?.let { P.rest(it.code, it.body) }
        if (count) runOnUiThread { apiTotal++; if (o?.data != null) apiOk++ }
        log("$fn: ${o?.summary ?: "연결 실패"}")
        return o?.data
    }

    private fun runCalls(t: String, pt: String?, webCookie: String?) {
        val info = rest(t, "core_webservice_get_site_info") as? JSONObject
        info?.let { P.siteInfoLines(it).forEach(::log) }
        val userId = info?.optLong("userid", 0L)?.takeIf { it > 0 } ?: return log("userid 없음 → 과목 확인 못 함")
        val courses = rest(t, "core_enrol_get_users_courses", JSONObject().put("userid", userId)) as? JSONArray
        courses?.let { P.courseLines(it).forEach(::log) }
        val ids = P.ids(courses)
        var contents: JSONArray? = null
        if (ids.isNotEmpty()) {
            log(P.assignmentLine(rest(t, "mod_assign_get_assignments", JSONObject().put("courseids", JSONArray(ids)))))
            P.latestCourse(courses!!)?.let { contents = rest(t, "core_course_get_contents", JSONObject().put("courseid", it)) as? JSONArray; log(P.contentsLine(contents)) }
        } else {
            log("과목 없음 → 과제·과목 내용 건너뜀")
        }
        log(P.gradesLine(rest(t, "gradereport_overview_get_course_grades", JSONObject().put("userid", userId))))
        boardSection(t, userId, pt, webCookie, courses, contents)
    }

    // ---- 4. 게시판(v2) ------------------------------------------------------------------

    private fun board(status: String) = runOnUiThread { boardStatus = status; refresh() }

    /**
     * 1. 자동 로그인 세션(안 되면 로그인 WebView 쿠키). 2. 최신 과목부터(최대 5과목) courseboard 모듈을 찾아 공지 이름인 것(없으면 첫 것) 하나.
     * 3. 목록 view.php → 첫 글 article → 목록 다시: 구조·읽음 처리 단서·조회수 칸 변화만. 모두 GET.
     */
    private fun boardSection(t: String, userId: Long, pt: String?, webCookie: String?, courses: JSONArray?, first: JSONArray?) {
        log("---- 게시판")
        val jar = autologin(t, userId, pt)
        val (how, cookie) = when {
            jar != null -> "자동 로그인 세션" to null
            webCookie != null -> "자동 로그인 대신 로그인 WebView 쿠키" to webCookie
            else -> return log("세션 없음 → 게시판 확인 못 함").also { board("못 함(세션 없음)") }
        }
        val mod = P.boardMod(site)
        var boards = first?.let { P.boards(it, site, mod) }.orEmpty()
        if (boards.isEmpty() && courses != null) {
            for (cid in P.coursesLatestFirst(courses).drop(1).take(4)) {
                val c = rest(t, "core_course_get_contents", JSONObject().put("courseid", cid), count = false) as? JSONArray ?: continue
                boards = P.boards(c, site, mod)
                if (boards.isNotEmpty()) break
            }
        }
        if (boards.isEmpty()) return log("$mod 모듈 없음(최신 과목 5개까지 봄)").also { board("못 함($mod 없음)") }
        val i = BoardHtml.noticeIndex(boards.map { it.first })
        log("$mod ${boards.size}개, ${i + 1}번을 봄(${if (BoardHtml.isNotice(boards[i].first)) "이름에 공지" else "공지 이름 없음 → 첫 게시판"}), 세션: $how")
        val (listUrl, list) = getFollow(boards[i].second, jar, cookie) ?: return board("못 함(목록 연결 실패)")
        log("목록: HTTP ${list.code}, 최종 ${P.pathShape(listUrl)}" + (P.htmlErrorCode(list.body)?.let { ", 오류 $it" } ?: ""))
        val before = BoardHtml.list(list.body, listUrl)
        before.lines.forEach(::log)
        val art = before.articleUrls.firstOrNull { it.startsWith(site.base + "/") } ?: return log("글 링크 없음 → 글 확인 건너뜀").also { board("목록만($how)") }
        val (artUrl, a) = getFollow(art, jar, cookie) ?: return board("목록만(글 연결 실패)")
        log("첫 글: HTTP ${a.code}, 최종 ${P.pathShape(artUrl)}" + (P.htmlErrorCode(a.body)?.let { ", 오류 $it" } ?: ""))
        BoardHtml.article(a.body, artUrl).forEach(::log)
        BoardHtml.readSignals(a.body, artUrl).forEach(::log)
        val again = getFollow(boards[i].second, jar, cookie)
        log("조회수 기록(글 GET 전후 목록): ${again?.let { BoardHtml.viewChange(before, BoardHtml.list(it.second.body, it.first), art) } ?: "목록 다시 받기 실패"}")
        board("확인함($how)")
    }

    /** privatetoken → 자동 로그인 키 → autologin.php POST. 세션이 열렸으면 그 메모리 쿠키 저장소. 실패면 errorcode만 남는다. */
    private fun autologin(t: String, userId: Long, pt: String?): java.net.CookieManager? {
        if (pt == null) return null.also { log("자동 로그인: privatetoken 없음 → 건너뜀") }
        // 결과 줄은 rest()가 남긴다(HTTP·errorcode만). privatetoken은 이 한 번만 보낸다.
        val res = rest(t, "tool_mobile_get_autologin_key", JSONObject().put("privatetoken", pt), count = false) as? JSONObject ?: return null
        val key = res.optString("key").takeIf { KEY_RE.matches(it) } ?: return null.also { log("자동 로그인 키 모양 다름") }
        val loginUrl = res.optString("autologinurl").takeIf { it.startsWith(site.base + "/") } ?: return null.also { log("autologinurl이 없거나 사이트 밖") }
        val jar = java.net.CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER)
        val r = http(loginUrl, "userid=$userId&key=${P.enc(key)}&urltogo=${P.enc(site.base + "/my/")}", FORM, jar = jar) ?: return null
        val ok = r.code in 300..399 && r.location?.contains("/login/") == false && jar.cookieStore.cookies.isNotEmpty()
        val names = jar.cookieStore.cookies.map { c -> c.name.takeIf { Regex("[A-Za-z0-9_]{1,40}").matches(it) } ?: "#" }.distinct().sorted()
        log("autologin.php: HTTP ${r.code} → ${P.pathShape(r.location?.let { l -> runCatching { URI(loginUrl).resolve(l).toString() }.getOrNull() })}, 쿠키 이름 ${names.joinToString(",").ifEmpty { "(없음)" }}, 세션 ${if (ok) "얻음" else "못 얻음"}" +
            (P.htmlErrorCode(r.body)?.let { ", 오류 $it" } ?: ""))
        return jar.takeIf { ok }
    }

    /** GET, 사이트 안 리다이렉트만 네 번까지 따라간다. (최종 주소, 응답). */
    private fun getFollow(start: String, jar: java.net.CookieManager?, cookie: String?): Pair<String, Resp>? {
        var url = start
        repeat(4) {
            val r = http(url, null, null, jar, cookie) ?: return null
            val next = r.location?.let { runCatching { URI(url).resolve(it.trim()).toString() }.getOrNull() }
            if (r.code !in 300..399 || next == null || !next.startsWith(site.base + "/")) return url to r
            url = next
        }
        log("리다이렉트가 너무 많음")
        return null
    }

    // ---- 네트워크 -----------------------------------------------------------------------

    private class Resp(val code: Int, val body: String, val location: String?)

    /**
     * 사이트 주소에만, 리다이렉트는 따라가지 않는다. [body]가 없으면 GET. 실패하면 예외 종류만 남긴다(메시지엔 주소가 섞일 수 있다).
     * [jar]는 이 앱에서만 쓰는 메모리 쿠키 저장소(프로세스 기본 CookieHandler는 건드리지 않는다), [cookie]는 WebView에서 잡아 둔 쿠키 문자열.
     */
    private fun http(url: String, body: String?, contentType: String?, jar: java.net.CookieManager? = null, cookie: String? = null): Resp? {
        if (!url.startsWith(site.base + "/")) return null.also { log("사이트 밖 주소라 안 보냄: ${P.hostOnly(url)}") }
        return try {
            val uri = URI(url)
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 10_000
                c.readTimeout = 30_000
                c.setRequestProperty("Accept", "application/json, text/html")
                cookie?.let { c.setRequestProperty("Cookie", it) }
                jar?.get(uri, emptyMap())?.get("Cookie")?.takeIf { it.isNotEmpty() }?.let { c.setRequestProperty("Cookie", it.joinToString("; ")) }
                if (body != null) {
                    c.requestMethod = "POST"
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", contentType)
                    c.outputStream.use { it.write(body.toByteArray()) }
                }
                val code = c.responseCode
                jar?.put(uri, c.headerFields)
                Resp(code, (if (code >= 400) c.errorStream else c.inputStream)?.use { readCapped(it) } ?: "", c.getHeaderField("Location"))
            } finally {
                c.disconnect()
            }
        } catch (e: Exception) {
            log("연결 오류: ${e.javaClass.simpleName}")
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

    private fun wipe() {
        token = null
        wipeWeb()
    }

    private fun wipeWeb() {
        webView?.let { w ->
            w.stopLoading()
            w.loadUrl("about:blank")
            clearWebData(w)
        }
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        WebViewDatabase.getInstance(this).clearHttpAuthUsernamePassword()
        @Suppress("DEPRECATION") WebViewDatabase.getInstance(this).clearFormData()
    }

    private fun clearWebData(w: WebView) {
        w.clearCache(true)
        w.clearHistory()
        w.clearFormData()
        w.clearSslPreferences()
    }

    // ---- 다른 앱(2단계 인증 앱 등) ----------------------------------------------------------

    private fun openExternalApp(url: String) {
        log("다른 앱 열기: ${url.substringBefore(':').filter { it.isLetterOrDigit() || it in "+.-" }.take(30)}:")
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

    companion object {
        private const val MAX_BODY = 8 * 1024 * 1024
        private const val FORM = "application/x-www-form-urlencoded"
        private val KST: ZoneId = ZoneId.of("Asia/Seoul")
        private val KEY_RE = Regex("[A-Za-z0-9_-]{8,128}")

        /** 오류 화면의 제목과 "더 알아보기" 링크의 `error/<component>/<code>`(오류 문구는 값이 섞일 수 있어 뺀다). */
        private const val ERROR_JS = """(function(){
            var a=document.querySelector('a[href*="/error/"]');var m=a?a.getAttribute('href').match(/\/error\/([\w]+\/[\w]+)/):null;
            return JSON.stringify({t:document.title,c:m?m[1]:''});})()"""
    }
}

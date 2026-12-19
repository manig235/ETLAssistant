package kr.snu.etlassistant.schoolnotice

import kr.snu.etlassistant.meal.MealClient
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

class SchoolNoticeException(message: String) : IOException(message)

/**
 * 외부 접속 예외 넷(2026-12-08, 사용자 결정): 사용자가 고른 학교 공개 게시판의 첫 쪽 목록에 GET만 보낸다(학식 메뉴 예외 셋과 같은 규칙).
 *
 * - 주소는 [SchoolNoticeBoards.ALL]의 고정 주소뿐(호스트도 그 표에 있어야 한다). 보내는 것은 그 주소뿐이다.
 * - HTTPS만, 리다이렉트는 따라가지 않는다(3xx는 오류). 이름이 사설망·루프백 주소로 풀리면 보내지 않는다.
 * - 쿠키·토큰·인증 헤더 없음, User-Agent는 앱·기기·계정 정보 없는 일반 값.
 * - 응답 1MB 상한, 연결 8초·읽기 15초, 앱 전체 동시 1개.
 *
 * 안드로이드 API에 의존하지 않는다(Windows 백엔드도 같은 코드를 쓴다).
 */
object SchoolNoticeClient {
    const val MAX_BYTES = 1 shl 20
    const val CONNECT_TIMEOUT_MS = 8_000
    const val READ_TIMEOUT_MS = 15_000
    const val USER_AGENT = "Mozilla/5.0 (compatible; NoticeListFetcher/1.0)"

    private val gate = Semaphore(1, true)

    /** 게시판 첫 쪽을 받아 읽는다. 실패는 [SchoolNoticeException]. */
    fun fetch(board: NoticeBoard): List<BoardPost> = board.parse(fetchHtml(board), board)

    fun fetchHtml(board: NoticeBoard): String {
        val uri = URI(board.url)
        if (uri.scheme != "https" || uri.host !in SchoolNoticeBoards.HOSTS || SchoolNoticeBoards.byId(board.id)?.url != board.url) {
            throw SchoolNoticeException("허용 목록에 없는 주소예요")
        }
        if (!gate.tryAcquire(20, TimeUnit.SECONDS)) throw SchoolNoticeException("다른 학교 공지 요청이 끝나지 않았어요")
        try {
            val addrs = try { InetAddress.getAllByName(uri.host).toList() } catch (_: IOException) { throw SchoolNoticeException("${board.name} 주소를 찾지 못했어요") }
            if (addrs.isEmpty() || addrs.any { !MealClient.isPublic(it) }) throw SchoolNoticeException("사설망 주소로 풀리는 곳에는 요청하지 않아요")
            val c = (URL(board.url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "text/html")
                setRequestProperty("Accept-Encoding", "identity")
            }
            try {
                val code = c.responseCode
                if (code !in 200..299) throw SchoolNoticeException("${board.name} 응답 오류($code)")
                if (c.contentLengthLong > MAX_BYTES) throw SchoolNoticeException("${board.name} 페이지가 너무 커요")
                val out = ByteArrayOutputStream()
                c.inputStream.use { input ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (out.size() + n > MAX_BYTES) throw SchoolNoticeException("${board.name} 페이지가 너무 커요")
                        out.write(buf, 0, n)
                    }
                }
                return String(out.toByteArray(), Charsets.UTF_8)
            } finally {
                c.disconnect()
            }
        } catch (e: SchoolNoticeException) {
            throw e
        } catch (_: java.net.SocketTimeoutException) {
            throw SchoolNoticeException("${board.name} 응답 시간 초과")
        } catch (e: IOException) {
            throw SchoolNoticeException("${board.name} 연결 실패(${e.javaClass.simpleName})")
        } finally {
            gate.release()
        }
    }
}

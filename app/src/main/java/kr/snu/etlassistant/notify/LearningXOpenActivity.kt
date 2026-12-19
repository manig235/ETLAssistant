package kr.snu.etlassistant.notify

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast

/** eTL 외부 링크 공통 진입점. 누른 시점에 LearningX가 없으면 같은 웹 원문을 연다. */
class LearningXOpenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            // 가상 eTL의 과제·공지 주소는 실제 eTL에 없는 것이다. 열지 않고 알려만 준다.
            if (kr.snu.etlassistant.etl.DemoMode.active && isSchoolUrl(intent.dataString)) {
                Toast.makeText(this, kr.snu.etlassistant.etl.DemoMode.NO_LINK, Toast.LENGTH_LONG).show()
                return
            }
            val url = LearningXLink.webUrl(intent.dataString) ?: return
            val appUrl = LearningXLink.fromWebUrl(url) ?: return
            val opened = open(Intent(Intent.ACTION_VIEW, Uri.parse(appUrl)).setPackage(LearningXLink.PACKAGE))
            if (opened && LearningXLink.opensBoardList(url)) {
                Toast.makeText(this, "LearningX에서 게시판을 열어요. 해당 글은 목록에서 선택해 주세요.", Toast.LENGTH_LONG).show()
            }
            if (!opened) open(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } finally {
            finish()
        }
    }

    private fun open(target: Intent): Boolean = try {
        startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    companion object {
        /** 앱 안의 모든 외부 링크가 공유한다. eTL은 LearningX로, Moodle 학교 사이트는 앱 안 학교 화면으로, 나머지는 원래 주소로 연다. */
        fun intent(context: Context, url: String): Intent {
            if (kr.snu.etlassistant.etl.MoodleBrowse.opens(url, kr.snu.etlassistant.etl.MoodleNotices.site())) {
                return Intent(context, MoodleBrowserActivity::class.java).setData(Uri.parse(url))
            }
            val etlUrl = LearningXLink.webUrl(url)
            return if (etlUrl != null) Intent(context, LearningXOpenActivity::class.java).setData(Uri.parse(etlUrl))
            // 가상 eTL: LearningX로 못 바꾸는 학교 주소도 브라우저로 보내지 않고 이 화면에서 막는다.
            else if (kr.snu.etlassistant.etl.DemoMode.active && isSchoolUrl(url)) Intent(context, LearningXOpenActivity::class.java).setData(Uri.parse(url))
            else Intent(Intent.ACTION_VIEW, Uri.parse(url))
        }

        /** 서울대 사이트(eTL·LearningX·수강편람 등) 주소인가. 읽을 수 없는 주소는 false. */
        fun isSchoolUrl(url: String?): Boolean = LearningXLink.isSchoolHost(runCatching { java.net.URI(url ?: "").host }.getOrNull())
    }
}

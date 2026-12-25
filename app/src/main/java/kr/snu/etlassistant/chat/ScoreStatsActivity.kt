package kr.snu.etlassistant.chat

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.wanted.android.wanted.design.actions.chip.WantedChip
import kr.snu.etlassistant.etl.GradeFilePending
import kr.snu.etlassistant.etl.GradeSheet
import kr.snu.etlassistant.etl.GradeUpload
import kr.snu.etlassistant.etl.ScoreSummary
import kr.snu.etlassistant.etl.TimetableStore
import kr.snu.etlassistant.notify.CourseFilterLogic
import kr.snu.etlassistant.notify.GradeFileStore
import kr.snu.etlassistant.notify.GradeFileSync
import kr.snu.etlassistant.notify.StudentIdStore
import androidx.compose.ui.unit.dp
import com.wanted.android.wanted.design.actions.button.WantedButton
import com.wanted.android.wanted.design.actions.button.textbutton.WantedTextButton
import com.wanted.android.wanted.design.util.ButtonSize
import com.wanted.android.wanted.design.util.ButtonType
import com.wanted.android.wanted.design.util.ButtonVariant
import com.wanted.android.wanted.design.input.textinput.textfield.WantedTextField
import com.wanted.android.wanted.design.loading.loading.WantedCircularProgressIndicator
import com.wanted.android.wanted.design.theme.DesignSystemTheme
import kr.snu.etlassistant.etl.EtlAuthException
import kr.snu.etlassistant.etl.BoardClient
import kr.snu.etlassistant.etl.BoardSession
import kr.snu.etlassistant.etl.EtlClient
import kr.snu.etlassistant.etl.EtlException
import kr.snu.etlassistant.etl.EtlService
import kr.snu.etlassistant.etl.ScorePosition
import kr.snu.etlassistant.etl.ScoreRow
import kr.snu.etlassistant.etl.ScoreSource
import kr.snu.etlassistant.etl.ScoreStats
import kr.snu.etlassistant.etl.ScoreStatsStore
import kr.snu.etlassistant.notify.CourseFilterStore
import kr.snu.etlassistant.notify.BoardScoreStats
import kr.snu.etlassistant.notify.SnapshotCache
import kr.snu.etlassistant.notify.SnapshotFetcher
import java.time.Instant

/**
 * 성적 통계(2026-11-28, 서랍 → 성적 통계). 과목별로 저장된 점수 분포와 내 점수 위치 어림을 보이고 지울 수 있게 한다.
 * eTL 분포는 알림 확인·이 화면의 새로 고침(과제 목록 GET) 때 모이고, 공지에서 읽은 분포는 비서가 저장한다.
 * 숨긴 과목(과목별 알림 → 숨기기)은 빼고 보인다. 이 폰에만 저장된다.
 */
class ScoreStatsActivity : AppCompatActivity() {
    private val store by lazy { ScoreStatsStore(this) }
    private var rows by mutableStateOf<List<ScoreRow>>(emptyList())
    private var hiddenCount by mutableStateOf(0)
    private var loading by mutableStateOf(false)
    private var autoRefreshed = false
    /** 과목 칩 선택(마지막 선택을 기억, 그 과목이 사라지면 전체). */
    private var course by mutableStateOf(ScoreSummary.ALL)
    /** 내 점수를 못 찾은 성적 파일(출처만). */
    private var pending by mutableStateOf<List<GradeFilePending>>(emptyList())
    private var needsId by mutableStateOf(false)
    private var resolving by mutableStateOf<GradeFilePending?>(null)
    private var resolveState by mutableStateOf<ResolveState>(ResolveState.Idle)
    /** 폰에 받아 여는 중인 성적 파일(보류 키). */
    private var opening by mutableStateOf(emptySet<String>())
    private val uiPrefs by lazy { getSharedPreferences("score_stats_ui", MODE_PRIVATE) }
    /** 칩에 보일 과목: 통계가 있는 과목 + 이번 학기 eTL 과목·시간표에 직접 추가한 수업(숨긴 과목 제외). */
    private var courses by mutableStateOf<List<ScoreSummary.Course>>(emptyList())
    /** "파일 올려 분석"을 "전체"에서 눌렀을 때 먼저 과목을 고르는 창. */
    private var choosingCourse by mutableStateOf(false)
    /** 파일 선택 창을 연 과목(돌아올 때 쓴다. 화면 회전에 대비해 저장). */
    private var pickCourse: ScoreSummary.Course? = null
    private var upload by mutableStateOf<UploadUi?>(null)
    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val c = pickCourse
        if (uri != null && c != null) analyze(c, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        course = uiPrefs.getString("course", null) ?: ScoreSummary.ALL
        savedInstanceState?.getStringArray(STATE_PICK)?.takeIf { it.size == 2 }?.let { pickCourse = ScoreSummary.Course(it[0], it[1]) }
        setContent {
            ScoreStatsScreen(
                rows = rows, hiddenCount = hiddenCount, loading = loading,
                onBack = { finish() }, onRefresh = { refresh() },
                onDelete = { r -> store.delete(r.ids); reload() },
                onSetScore = { r, my, pts -> store.setMyScore(r.ids.first(), my, pts); reload() },
                courses = courses, course = course, onCourse = { k -> course = k; uiPrefs.edit().putString("course", k).apply() },
                pending = pending, needsId = needsId,
                onSaveId = ::saveId, onResolve = { p -> resolveState = ResolveState.Idle; resolving = p },
                opening = opening, onOpenFile = ::openFile, onUpload = ::startUpload,
            )
            // 화면(ScoreStatsScreen)의 테마 밖이라 따로 감싼다. 없으면 창 바탕·글자가 투명해 회색 막만 보였다.
            resolving?.let { p ->
                DesignSystemTheme {
                    GradeResolveDialog(p.key, "${NoticeCourse.short(p.source.courseName)} · ${p.file.name}",
                        "학번을 넣으면 파일을 다시 받아 내 행을 찾아요. 학번은 이 폰에만 저장돼 다음 파일부터 자동으로 써요.",
                        resolveState, StudentIdStore(this).manualId.orEmpty(),
                        onFind = { id, name -> resolve(p.key) { GradeFileSync.resolve(this, p.key, id, name) } },
                        onChoose = { cand -> resolve(p.key) { GradeFileSync.choose(this, p.key, cand) } },
                        onNone = { GradeFileSync.dismiss(this, p.key); resolving = null; reload() },
                        onDismiss = { resolving = null })
                }
            }
            if (choosingCourse) DesignSystemTheme {
                CoursePickDialog(courses, onPick = { co -> choosingCourse = false; pick(co) }, onDismiss = { choosingCourse = false })
            }
            upload?.let { ui ->
                DesignSystemTheme {
                    val u = ui.u
                    if (ui.resolveHint != null && u != null) {
                        // 직접 올린 파일: 다시 받을 곳이 없어 메모리의 표로 맞춰 본다. 닫으면 표는 버린다(분포는 이미 저장됨).
                        GradeResolveDialog(ui.uri.toString(), "${NoticeCourse.short(ui.course.name)} · ${u.name}", ui.resolveHint,
                            resolveState, StudentIdStore(this).manualId.orEmpty(),
                            onFind = { id, name -> resolve(null) { GradeFileSync.resolveUpload(this, u, id, name) } },
                            onChoose = { cand -> resolve(null) { GradeFileSync.chooseUpload(this, u, cand) } },
                            onNone = { upload = null }, onDismiss = { upload = null })
                    } else UploadDialog(ui, onAi = { askAi(ui) }, onDismiss = { upload = null })
                }
            }
        }
        intent?.getStringExtra(EXTRA_RESOLVE)?.let { key ->
            intent.removeExtra(EXTRA_RESOLVE)
            reload()
            resolving = pending.firstOrNull { it.key == key } ?: pending.firstOrNull()
        }
    }

    /** "학번을 넣으면 …" 줄에서 저장: 다음 파일부터 자동으로 쓰고, 남은 보류 항목도 조용히 다시 맞춰 본다. */
    private fun saveId(id: String) {
        StudentIdStore(this).setManual(id, StudentIdStore(this).manualName)
        toast("학번을 저장했어요. 내 점수를 다시 찾아요")
        Thread { runCatching { GradeFileSync.retryAll(this) }; runOnUiThread { reload() } }.start()
    }

    /** 보류 항목([key]) 또는 직접 올린 파일(null)에서 내 점수 찾기. 찾으면 남은 보류 항목도 같은 학번으로 다시 맞춘다. */
    private fun resolve(key: String?, block: () -> GradeFileSync.Resolve) {
        resolveState = ResolveState.Working
        Thread {
            val r = runCatching(block).getOrElse { GradeFileSync.Resolve.Failed("확인하지 못했어요(${it.javaClass.simpleName})") }
            if (r is GradeFileSync.Resolve.Found) runCatching { GradeFileSync.retryAll(this, except = key) }
            runOnUiThread {
                when (r) {
                    is GradeFileSync.Resolve.Found -> { resolving = null; upload = null; toast("내 점수를 찾아 넣었어요") }
                    is GradeFileSync.Resolve.Choose -> resolveState = ResolveState.Choose(r.candidates)
                    GradeFileSync.Resolve.NotFound -> resolveState = ResolveState.Message("이 파일에서 찾지 못했어요. 학번(과 이름)을 확인해 주세요")
                    is GradeFileSync.Resolve.Failed -> resolveState = ResolveState.Message(r.message)
                }
                reload()
            }
        }.start()
    }

    /** 성적 파일 이름을 누르면: etl_download처럼 폰 Download/etl/에 받아 폰의 앱(엑셀·시트 등)으로 연다. */
    private fun openFile(p: GradeFilePending) {
        if (p.key in opening) return
        opening = opening + p.key
        Thread {
            val r = runCatching { GradeFileSync.saveToPhone(this, p) }
            runOnUiThread {
                opening = opening - p.key
                r.onSuccess { (uri, mime) -> openWithApp(uri, mime) }.onFailure { e ->
                    toast(when {
                        e is EtlAuthException -> kr.snu.etlassistant.etl.School.current.authRejected("eTL이 토큰을 거부했어요. 설정에서 다시 연결해 주세요")
                        e is EtlException && e.kind in setOf("timeout", "network") -> kr.snu.etlassistant.etl.School.current.lms("eTL에 연결하지 못했어요. 잠시 뒤 다시 해 주세요")
                        e is EtlException && "잠겨" in e.message.orEmpty() -> kr.snu.etlassistant.etl.School.current.lms("eTL에서 잠긴 파일이라 받을 수 없어요")
                        e is EtlException -> "파일을 받지 못했어요: ${e.message}"
                        else -> "파일을 받지 못했어요(${e.javaClass.simpleName})"
                    })
                }
            }
        }.start()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pickCourse?.let { outState.putStringArray(STATE_PICK, arrayOf(it.key, it.name)) }
    }

    // ---- 파일 올려 분석(2026-12-02) -------------------------------------------------------------
    // 엑셀·CSV는 폰에서 GradeSheet로 읽어 저장하고(파일·다른 학생 점수는 남기지 않음), 사진·PDF 등은 사용자가 고르면 새 대화에 첨부해
    // 입력창만 채운다(보내지 않음). 과목 칩을 골랐으면 그 과목, "전체"면 먼저 과목을 묻는다.

    private fun startUpload() {
        val selected = courses.firstOrNull { it.key == course }
        if (selected != null) pick(selected) else choosingCourse = true
    }

    private fun pick(c: ScoreSummary.Course) {
        pickCourse = c
        runCatching { pickFile.launch(GradeUpload.PICKER_TYPES) }.onFailure { toast("파일을 고를 수 있는 앱이 없어요") }
    }

    private fun analyze(c: ScoreSummary.Course, uri: Uri) {
        upload = UploadUi(c, uri, reading = true)
        resolveState = ResolveState.Idle
        Thread {
            var choose: List<GradeSheet.Candidate>? = null
            val next = try {
                val u = GradeFileSync.readUpload(this, uri, ScoreSummary.courseId(c.key), c.name)
                when {
                    !u.kind.onDevice -> UploadUi(c, uri, u, ai = true)
                    u.tables == null -> UploadUi(c, uri, u, "${u.error ?: "파일을 읽지 못했어요"}. AI로 분석해 볼 수 있어요.", ai = true)
                    else -> {
                        val r = GradeFileSync.analyzeUpload(this, u)
                        val saved = "통계 ${r.columns.size}개를 저장했어요."
                        when {
                            !r.confident -> UploadUi(c, uri, u, "점수 표를 찾지 못했어요. 제목 행과 5명 이상의 점수 열이 있어야 폰에서 읽을 수 있어요. AI로 분석해 볼 수 있어요.", ai = true)
                            r.match == GradeSheet.MatchKind.FOUND -> UploadUi(c, uri, u, "$saved 내 점수도 찾았어요.")
                            !r.identifiable -> UploadUi(c, uri, u, "$saved 학번·이름 열이 없어 내 점수는 카드의 ‘내 점수 넣기’로 넣어 주세요.")
                            else -> {
                                if (r.match == GradeSheet.MatchKind.AMBIGUOUS) choose = r.candidates
                                UploadUi(c, uri, u, resolveHint = "$saved 학번을 넣으면 이 파일에서 내 행을 찾아요. 학번은 이 폰에만 저장돼 다음 파일부터 자동으로 써요.")
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                UploadUi(c, uri, message = "파일을 열지 못했어요(${e.javaClass.simpleName})")
            }
            runOnUiThread {
                if (upload?.uri == uri) {
                    upload = next
                    resolveState = choose?.let { ResolveState.Choose(it) } ?: ResolveState.Idle
                }
                reload()
            }
        }.start()
    }

    /** 사진·PDF·못 읽은 파일: 새 대화에 첨부하고 입력창만 채운다. 사용자가 보내야 OpenAI로 간다. */
    private fun askAi(ui: UploadUi) {
        upload = ui.copy(reading = true)
        Thread {
            val r = runCatching { AttachmentImporter.import(this, ui.uri) }
            runOnUiThread {
                r.onSuccess { att ->
                    if (upload?.uri != ui.uri) { att.path?.let { java.io.File(it).delete() }; return@runOnUiThread } // 그 사이 취소
                    upload = null
                    val text = GradeUpload.prefill(NoticeCourse.short(ui.course.name), ScoreSummary.courseId(ui.course.key))
                    val key = ShareInbox.put(ShareInbox.Shared(listOf(att), text, emptyList(), 0))
                    startActivity(Intent(this, ChatActivity::class.java).putExtra(ChatActivity.EXTRA_SHARE_KEY, key)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }.onFailure { e ->
                    if (upload?.uri == ui.uri) upload = ui
                    toast((e as? AttachmentImporter.ImportException)?.message ?: "첨부하지 못했어요")
                }
            }
        }.start()
    }

    override fun onStart() {
        super.onStart()
        reload()
        // 과제 캐시가 새 것이어도 공지(120일)·게시판 성적 공지는 아직 읽지 않았을 수 있다. 게시판은 요청이 많아 6시간에 한 번만 자동으로.
        val cachedAt = runCatching { SnapshotCache(this).load()?.takenAt }.getOrNull()
        if (!autoRefreshed && BoardScoreStats.shouldAutoRefresh(cachedAt, store.scannedAt(), System.currentTimeMillis())) {
            autoRefreshed = true
            refresh(quiet = true)
        }
    }

    private fun reload() {
        val filter = CourseFilterStore(this).load()
        val all = store.rows()
        rows = all.filter { !filter.hidden(it.entry.courseId) }
        hiddenCount = all.size - rows.size
        val known = knownCourses().filter { !filter.hidden(it.first) }.map { (id, name) -> ScoreSummary.Course(ScoreSummary.idKey(id), name) }
        courses = ScoreSummary.courses(rows, known)
        course = ScoreSummary.selected(course, courses)
        pending = runCatching { GradeFileStore(this).pending() }.getOrDefault(emptyList()).filter { !filter.hidden(it.source.courseId) }
        needsId = pending.isNotEmpty() && runCatching { StudentIdStore(this).needsManual }.getOrDefault(false)
    }

    /**
     * 인식한 과목(네트워크 없음): 받아 둔 과제·수강편람 시간표의 이번 학기 eTL 과목(없으면 과목별 알림 화면이 받아 둔 목록)과
     * 시간표에 직접 추가한 수업(음수 ID). eTL 점수가 없는 과목도 칩으로 골라 파일을 올릴 수 있게 한다.
     */
    private fun knownCourses(): List<Pair<Long, String>> {
        val tt = TimetableStore(this)
        val etl = CourseFilterLogic.fallbackCourses(
            runCatching { SnapshotCache(this).load()?.assignments }.getOrNull().orEmpty(),
            runCatching { tt.loadCatalog()?.courses }.getOrNull().orEmpty(),
        ).ifEmpty { runCatching { CourseFilterStore(this).loadAll().known }.getOrDefault(emptyList()) }
        val custom = runCatching { tt.customCourses() }.getOrDefault(emptyList()).map { it.courseId to it.name }
        return etl.filter { it.id > 0 }.map { it.id to it.name } + custom
    }

    private fun refresh(quiet: Boolean = false) {
        if (loading) return
        val token = EtlService.tokens(this).load()
        if (token.isNullOrEmpty()) { if (!quiet) toast(kr.snu.etlassistant.etl.School.current.lms("eTL에 연결하면 eTL 점수 분포를 받아 와요")); return }
        loading = true
        Thread {
            val msg = try {
                val client = EtlClient(token)
                val snapshot = SnapshotFetcher.fetch(client, Instant.now(), announcementDays = 120)
                SnapshotCache(this).save(snapshot)
                // LearningX 게시판이 없는 학교(Moodle 학교·고려대)는 게시판을 읽지 않는다(과목마다 "게시판을 읽지 못했어요"가 쌓이지 않게).
                val boards = if ("etl_board_post" in kr.snu.etlassistant.etl.School.current.hiddenTools) BoardScoreStats.Result(emptyList(), emptyList())
                else BoardScoreStats.fetch(BoardClient(client, BoardSession.ownerOf(token)),
                    snapshot.courses, snapshot.assignments, snapshot.takenAt)
                store.addNew(boards.entries)
                // 성적 글에 붙은 엑셀·CSV 성적 파일도 조용히 받아 읽고 지운다(집계·내 점수만 저장).
                runCatching { GradeFileSync.fromAnnouncements(this, token, snapshot, snapshot.takenAt) }.onFailure { if (it is EtlAuthException) throw it }
                runCatching { GradeFileSync.process(this, token, boards.files, snapshot.assignments, snapshot.takenAt) }.onFailure { if (it is EtlAuthException) throw it }
                store.markScanned(snapshot.takenAt.toEpochMilli())
                val errors = snapshot.errors + boards.errors
                if (errors.isEmpty()) null else "일부 통계를 받지 못했어요: ${errors.first()}"
            } catch (_: EtlAuthException) {
                kr.snu.etlassistant.etl.School.current.authRejected("eTL이 토큰을 거부했어요. 설정에서 다시 연결해 주세요")
            } catch (e: EtlException) {
                "새로 받지 못했어요: ${e.message}"
            } catch (e: Exception) {
                "새로 받지 못했어요(${e.javaClass.simpleName})"
            }
            runOnUiThread {
                loading = false
                reload()
                if (msg != null) toast(msg)
            }
        }.start()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    companion object {
        /** 채팅 상단 칩 "내 점수 확인할 성적 파일 N개": 열면 그 항목(없으면 첫 항목) 확인 창을 띄운다. */
        const val EXTRA_RESOLVE = "kr.snu.etlassistant.extra.GRADE_RESOLVE"
        private const val STATE_PICK = "pick_course"
    }
}

/**
 * "파일 올려 분석" 창. [reading]이면 읽는 중, [ai]면 AI 안내와 "AI로 분석하기", [resolveHint]가 있으면 내 점수 찾기 창.
 * [u]의 표는 메모리에만 있고 창을 닫으면 버린다.
 */
private data class UploadUi(
    val course: ScoreSummary.Course, val uri: Uri, val u: GradeFileSync.Upload? = null, val message: String? = null,
    val ai: Boolean = false, val resolveHint: String? = null, val reading: Boolean = false,
)

sealed class ResolveState {
    object Idle : ResolveState()
    object Working : ResolveState()
    data class Choose(val candidates: List<GradeSheet.Candidate>) : ResolveState()
    data class Message(val text: String) : ResolveState()
}

/** internal: 디버그 미리보기(debug.ScoreStatsPreviewActivity)가 가상 자료로 그린다. */
@Composable
internal fun ScoreStatsScreen(
    rows: List<ScoreRow>, hiddenCount: Int, loading: Boolean,
    onBack: () -> Unit, onRefresh: () -> Unit, onDelete: (ScoreRow) -> Unit,
    onSetScore: (ScoreRow, Double?, Double?) -> Unit,
    courses: List<ScoreSummary.Course>, course: String, onCourse: (String) -> Unit,
    pending: List<GradeFilePending>, needsId: Boolean,
    onSaveId: (String) -> Unit, onResolve: (GradeFilePending) -> Unit,
    opening: Set<String>, onOpenFile: (GradeFilePending) -> Unit, onUpload: () -> Unit,
) {
    DesignSystemTheme {
        val c = DesignSystemTheme.colors
        val t = DesignSystemTheme.typography
        var deleting by remember { mutableStateOf<ScoreRow?>(null) }
        var editing by remember { mutableStateOf<ScoreRow?>(null) }
        Column(Modifier.fillMaxSize().background(c.backgroundNeutralPrimary).systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "뒤로", tint = c.foregroundNeutralPrimary) }
                Text("성적 통계", style = t.title2Bold, color = c.foregroundNeutralPrimary, modifier = Modifier.padding(start = 4.dp).weight(1f))
                IconButton(onClick = onUpload) { Icon(Icons.Outlined.Add, contentDescription = "파일 올려 분석", tint = c.foregroundNeutralSecondary) }
                if (loading) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { WantedCircularProgressIndicator(modifier = Modifier.size(20.dp)) }
                else IconButton(onClick = onRefresh) { Icon(Icons.Outlined.Refresh, contentDescription = "새로 받기", tint = c.foregroundNeutralSecondary) }
            }
            Text("성적은 이 기기에만 저장돼요.",
                style = t.caption1Regular, color = c.foregroundNeutralSecondary, modifier = Modifier.padding(horizontal = 24.dp))
            Spacer(Modifier.height(12.dp))
            CourseChips(courses, course, onCourse)
            if (needsId) StudentIdLine(onSaveId)
            if (rows.isEmpty() && pending.isEmpty() && course == ScoreSummary.ALL) {
                Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text("아직 성적 통계가 없어요", style = t.body1Medium, color = c.foregroundNeutralSecondary)
                    Spacer(Modifier.height(8.dp))
                    Text(kr.snu.etlassistant.etl.School.current.lms("eTL과 공지·게시판에서 통계를 모아요. 사진은 직접 올려 주세요."),
                        style = t.body2Regular, color = c.foregroundNeutralTertiary)
                    Spacer(Modifier.height(16.dp))
                    UploadAction(onUpload, center = true)
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.Top) {
                    fun pendingOf(r: ScoreRow) = pending.firstOrNull { p -> r.ids.any { it.removePrefix("xlsx:").startsWith(p.key + ":") } }
                    if (course == ScoreSummary.ALL) {
                        val groups = rows.groupBy { it.entry.courseName.ifBlank { "과목 정보 없음" } }
                        for ((name, list) in groups) {
                            item(key = "h-$name") {
                                Text(NoticeCourse.short(name), style = t.body2Medium, color = c.foregroundNeutralSecondary,
                                    modifier = Modifier.padding(start = 8.dp, top = 16.dp, bottom = 8.dp).semantics { heading() })
                            }
                            groupedRows(list, key = { it.ids.joinToString() }) { r -> ScoreCard(r, onDelete = { deleting = r }, onEdit = { editing = r }, pending = pendingOf(r), onResolve = onResolve) }
                        }
                        val orphan = pending.filter { p -> rows.none { r -> r.ids.any { it.removePrefix("xlsx:").startsWith(p.key + ":") } } }
                        if (orphan.isNotEmpty()) item(key = "pending-all") { PendingList(orphan, onResolve, onOpenFile, opening) }
                    } else {
                        val list = ScoreSummary.rowsOf(rows, course)
                        val coursePending = pending.filter { "id:${it.source.courseId}" == course }
                        item(key = "summary-$course") {
                            if (list.isEmpty() && coursePending.isEmpty()) EmptyCourseCard(onUpload)
                            else SummaryCard(ScoreSummary.of(list, coursePending.size), coursePending, onResolve, onOpenFile, opening, onUpload)
                        }
                        groupedRows(list, key = { it.ids.joinToString() }) { r -> ScoreCard(r, onDelete = { deleting = r }, onEdit = { editing = r }, pending = pendingOf(r), onResolve = onResolve) }
                    }
                    if (hiddenCount > 0) item(key = "hidden") {
                        Text("숨긴 과목의 통계 ${hiddenCount}개는 빼고 보여요", style = t.caption1Regular, color = c.foregroundNeutralTertiary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
        editing?.let { r -> MyScoreDialog(r, onDismiss = { editing = null }, onSave = { my, pts -> onSetScore(r, my, pts); editing = null }) }
        deleting?.let { r ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                containerColor = c.backgroundNeutralPrimary,
                title = { Text("이 통계를 지울까요?", style = t.headline2Bold, color = c.foregroundNeutralPrimary) },
                text = {
                    Text("${r.entry.title} 통계를 이 폰에서 지워요." + if (ScoreSource.ETL in r.sources) kr.snu.etlassistant.etl.School.current.lms(" eTL에서 온 통계는 다시 받아 오지 않아요.") else "",
                        style = t.body2Regular, color = c.foregroundNeutralSecondary)
                },
                confirmButton = { WantedTextButton(text = "지우기", onClick = { onDelete(r); deleting = null }) },
                dismissButton = { WantedTextButton(text = "취소", onClick = { deleting = null }) },
            )
        }
    }
}

/** 과목명 앞의 "2026-2 "와 뒤의 분반 "(001)"을 떼어 짧게. */
private object NoticeCourse {
    fun short(name: String): String = name.replace(Regex("^\\d{4}-\\d\\s+"), "").replace(Regex("\\s*\\(\\d{3}\\)$"), "")
}

@Composable
private fun ScoreCard(r: ScoreRow, onDelete: () -> Unit, onEdit: () -> Unit, pending: GradeFilePending? = null, onResolve: (GradeFilePending) -> Unit = {}) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    val e = r.entry
    val pos = ScoreStats.position(e.stats, e.myScore)
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 12.dp, end = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(e.title, style = t.body1Medium, color = c.foregroundNeutralPrimary)
                Text("${kr.snu.etlassistant.etl.School.current.lms(r.sourceLabel)} · ${myDeadlineLabel(Instant.ofEpochMilli(e.fetchedAt))}", style = t.caption1Regular, color = c.foregroundNeutralTertiary)
            }
            IconButton(onClick = onDelete) { Icon(Icons.Outlined.DeleteOutline, contentDescription = "${e.title} 통계 지우기", tint = c.foregroundNeutralSecondary) }
        }
        Column(Modifier.padding(end = 12.dp)) {
            var expanded by rememberSaveable(r.ids) { mutableStateOf(false) }
            val basic = e.stats.copy(q1 = null, median = null, q3 = null, stddev = null, count = null)
            val bar = ScoreStats.bar(e.stats, e.myScore, e.pointsPossible)
            val keyStats = ScoreStats.statsText(basic)
            val details = ScoreStats.statsText(e.stats.copy(min = null, max = null, mean = null))
            val legendText = bar?.let(::legend).orEmpty()
            val hasDetails = details.isNotEmpty() || legendText.isNotEmpty() || pos != null
            Column(Modifier.fillMaxWidth().clickable(
                enabled = hasDetails, role = Role.Button,
                onClickLabel = if (expanded) "통계 접기" else "통계 펼치기",
            ) { expanded = !expanded }.padding(vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(keyStats.ifEmpty { "점수 분포" }, style = t.body2Regular,
                        color = c.foregroundNeutralSecondary, modifier = Modifier.weight(1f))
                    if (hasDetails) Icon(
                        if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                        contentDescription = null, tint = c.foregroundNeutralSecondary)
                }
                bar?.let { b ->
                    Spacer(Modifier.height(6.dp))
                    ScoreBar(b, track = c.foregroundNeutralTertiary.copy(alpha = 0.35f),
                        box = c.foregroundNeutralTertiary.copy(alpha = 0.6f),
                        mean = c.foregroundNeutralSecondary, mine = c.foregroundBrandPrimary)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${ScoreStats.num(b.low)}점", style = t.caption1Regular, color = c.foregroundNeutralTertiary)
                        Text("${ScoreStats.num(b.high)}점", style = t.caption1Regular, color = c.foregroundNeutralTertiary)
                    }
                }
                e.myScore?.let { my ->
                    Spacer(Modifier.height(4.dp))
                    Text("내 점수 ${ScoreStats.num(my)}" + (e.pointsPossible?.let { " / ${ScoreStats.num(it)}" } ?: ""),
                        style = t.body2Medium, color = c.foregroundNeutralPrimary)
                }
                pos?.let { Text(it.label, style = t.body1Bold, color = c.foregroundBrandPrimary) }
                if (expanded) {
                    if (details.isNotEmpty()) Note(details)
                    if (legendText.isNotEmpty()) Note(legendText)
                    when (pos?.kind) {
                        ScorePosition.Kind.EXACT -> Note("성적 파일 기준 등수예요.")
                        ScorePosition.Kind.QUARTILES -> Note("사분위 구간별로 점수가 고르다고 가정했어요.")
                        ScorePosition.Kind.NORMAL -> Note("정규분포를 가정한 추정치예요.")
                        ScorePosition.Kind.MEAN -> Note("평균과의 차이만 알 수 있어요.")
                        null -> Unit
                    }
                }
            }
            // 공지·직접 항목은 내 점수를 넣거나 고칠 수 있다(eTL에서 온 점수는 eTL 값 그대로).
            if (r.entry.source != ScoreSource.ETL) {
                val label = if (e.myScore == null) "내 점수 넣기" else "내 점수 고치기"
                WantedTextButton(text = label, onClick = onEdit, modifier = Modifier.semantics { contentDescription = "${e.title} $label" })
            }
            if (pending != null && e.myScore == null) {
                Spacer(Modifier.height(6.dp))
                Text("내 점수를 못 찾았어요", style = t.body2Medium, color = c.foregroundNeutralPrimary)
                WantedTextButton(text = "학번으로 찾기", onClick = { onResolve(pending) },
                    modifier = Modifier.semantics { contentDescription = "${e.title} 성적 파일에서 내 점수 찾기" })
            }
        }
    }
}

/** 내 점수·만점 넣기. 숫자만, 분포와 같은 기준이어야 한다. */
@Composable
private fun MyScoreDialog(r: ScoreRow, onDismiss: () -> Unit, onSave: (Double?, Double?) -> Unit) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    val e = r.entry
    var my by remember { mutableStateOf(e.myScore?.let(ScoreStats::num).orEmpty()) }
    var pts by remember { mutableStateOf(e.pointsPossible?.let(ScoreStats::num).orEmpty()) }
    val myV = my.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
    val ptsV = pts.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
    val badNumber = (my.isNotBlank() && myV == null) || (pts.isNotBlank() && ptsV == null)
    val error = if (badNumber) "숫자만 넣어 주세요" else ScoreStats.validate(e.stats, myV, ptsV)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.backgroundNeutralPrimary,
        title = { Text("${e.title} 내 점수", style = t.headline2Bold, color = c.foregroundNeutralPrimary) },
        text = {
            Column {
                Text("통계와 같은 기준(배점)으로 넣어 주세요. 이 폰에만 저장돼요.", style = t.body2Regular, color = c.foregroundNeutralSecondary)
                Spacer(Modifier.height(12.dp))
                WantedTextField(text = my, placeholder = "내 점수", background = c.surfaceNeutralSecondary,
                    onValueChange = { my = it.filter { ch -> ch.isDigit() || ch == '.' }.take(7) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                WantedTextField(text = pts, placeholder = "만점(모르면 비워 두기)", background = c.surfaceNeutralSecondary,
                    onValueChange = { pts = it.filter { ch -> ch.isDigit() || ch == '.' }.take(7) }, modifier = Modifier.fillMaxWidth())
                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = t.caption1Regular, color = c.foregroundNegativePrimary)
                }
            }
        },
        confirmButton = { WantedTextButton(text = "저장", onClick = { if (error == null) onSave(myV, ptsV) }) },
        dismissButton = { WantedTextButton(text = "취소", onClick = onDismiss) },
    )
}

private fun legend(b: ScoreStats.Bar): String = listOfNotNull(
    "● 내 점수".takeIf { b.my != null }, "긴 선 평균".takeIf { b.mean != null }, "짧은 선 중앙값".takeIf { b.median != null },
    "상자 중간 50%".takeIf { b.q1 != null && b.q3 != null }, "짙은 선 최저~최고".takeIf { b.hasMin && b.hasMax },
).joinToString("  ")

@Composable
private fun Note(text: String) {
    Spacer(Modifier.height(6.dp))
    Text(text, style = DesignSystemTheme.typography.caption1Regular, color = DesignSystemTheme.colors.foregroundNeutralTertiary)
}

/** 배점 기준 축 위에 실제 최저~최고 구간, 사분위 상자, 중앙값·평균 눈금, 내 점수 점. */
@Composable
private fun ScoreBar(b: ScoreStats.Bar, track: Color, box: Color, mean: Color, mine: Color) {
    Canvas(Modifier.fillMaxWidth().height(22.dp)) {
        val y = size.height / 2
        val pad = 8.dp.toPx()
        val w = size.width - pad * 2
        fun x(f: Float) = pad + w * f
        drawLine(track, Offset(pad, y), Offset(pad + w, y), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
        if (b.min != null && b.max != null) {
            drawLine(box, Offset(x(b.min), y), Offset(x(b.max), y), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            for (f in listOf(b.min, b.max)) drawLine(box, Offset(x(f), y - 5.dp.toPx()), Offset(x(f), y + 5.dp.toPx()), strokeWidth = 1.dp.toPx())
        }
        if (b.q1 != null && b.q3 != null) {
            val h = 12.dp.toPx()
            drawRoundRect(box, topLeft = Offset(x(b.q1), y - h / 2), size = Size((x(b.q3) - x(b.q1)).coerceAtLeast(2f), h), cornerRadius = CornerRadius(3.dp.toPx()))
        }
        b.median?.let { drawLine(mean, Offset(x(it), y - 6.dp.toPx()), Offset(x(it), y + 6.dp.toPx()), strokeWidth = 1.dp.toPx()) }
        b.mean?.let { drawLine(mean, Offset(x(it), y - 9.dp.toPx()), Offset(x(it), y + 9.dp.toPx()), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round) }
        b.my?.let { drawCircle(mine, radius = 6.dp.toPx(), center = Offset(x(it), y)) }
    }
}


/** 과목 칩: "전체" + 통계가 있거나 인식한 과목(숨긴 과목 제외). 하나만 고르는 칩이라 접근성에 선택 상태를 알린다. */
@Composable
private fun CourseChips(courses: List<ScoreSummary.Course>, selected: String, onSelect: (String) -> Unit) {
    if (courses.isEmpty()) return
    LazyRow(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp)) {
        val all = listOf(ScoreSummary.Course(ScoreSummary.ALL, "전체")) + courses
        items(all, key = { it.key }) { co ->
            val on = co.key == selected
            WantedChip(text = if (co.key == ScoreSummary.ALL) co.name else NoticeCourse.short(co.name), isActive = on,
                onClick = { if (!on) onSelect(co.key) },
                modifier = Modifier.semantics {
                    role = Role.RadioButton
                    this.selected = on
                    stateDescription = if (on) "선택됨" else "선택 안 됨"
                })
        }
    }
}

/** eTL이 학번을 주지 않아 성적 파일에서 내 행을 못 찾을 때만 보이는 한 줄. */
@Composable
private fun StudentIdLine(onSave: (String) -> Unit) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    var id by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp).clip(RoundedCornerShape(16.dp))
        .background(c.surfaceNeutralSecondary).padding(12.dp)) {
        Text("학번으로 내 점수를 찾아요", style = t.body2Medium, color = c.foregroundNeutralPrimary)
        Text(kr.snu.etlassistant.etl.School.current.lms("이 폰에만 저장되고 eTL 연결을 해제하면 지워져요."), style = t.caption1Regular, color = c.foregroundNeutralTertiary)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            WantedTextField(text = id, placeholder = "학번(예: 2023-12345)", background = c.backgroundNeutralPrimary,
                onValueChange = { id = it.filter { ch -> ch.isDigit() || ch == '-' }.take(14) }, modifier = Modifier.weight(1f))
            WantedTextButton(text = "저장", onClick = { if (id.count(Char::isDigit) >= 4) onSave(id) })
        }
    }
}

/** 과목을 골랐을 때 맨 위 요약: 항목 수, 평균 대비, 위치 추이, 내 점수 확인할 성적 파일. 모르는 칸은 뺀다. */
@Composable
private fun SummaryCard(s: ScoreSummary.Summary, pending: List<GradeFilePending>, onResolve: (GradeFilePending) -> Unit,
                        onOpen: (GradeFilePending) -> Unit, opening: Set<String>, onUpload: () -> Unit) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = !expanded }
            .padding(horizontal = 12.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("과목 요약 · ${s.count}개", style = t.body1Medium, color = c.foregroundNeutralPrimary, modifier = Modifier.weight(1f))
            Icon(if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                contentDescription = if (expanded) "요약 접기" else "요약 펼치기", tint = c.foregroundNeutralSecondary)
        }
        if (expanded && s.diffs.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("평균 대비", style = t.caption1Regular, color = c.foregroundNeutralTertiary)
            Text(s.diffs.joinToString(" · ") { "${it.title} ${it.label}" }, style = t.body2Regular, color = c.foregroundNeutralPrimary)
        }
        if (expanded && s.trend.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("위치 추이", style = t.caption1Regular, color = c.foregroundNeutralTertiary)
            Text(s.trend.joinToString(" → ") { "${it.title} ${it.label}" }, style = t.body2Regular, color = c.foregroundNeutralPrimary)
            if (s.trend.any { !it.exact }) Text("‘약’이 붙은 값은 분포로 어림한 범위예요.", style = t.caption1Regular, color = c.foregroundNeutralTertiary)
        }
        if (pending.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            PendingList(pending, onResolve, onOpen, opening, inCard = true)
        }
        if (expanded) {
            Spacer(Modifier.height(12.dp))
            UploadAction(onUpload)
        }
    }
}

/** 고른 과목에 아직 통계가 없을 때(eTL에 점수가 없는 과목 등). */
@Composable
private fun EmptyCourseCard(onUpload: () -> Unit) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceNeutralSecondary).padding(16.dp)) {
        Text("아직 통계가 없어요", style = t.body1Bold, color = c.foregroundNeutralPrimary, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(4.dp))
        Text("성적 파일이나 사진을 올려 점수 분포를 확인하세요.", style = t.body2Regular, color = c.foregroundNeutralSecondary)
        Spacer(Modifier.height(12.dp))
        UploadAction(onUpload)
    }
}

/** "파일 올려 분석" 버튼과 한 줄 안내. */
@Composable
private fun UploadAction(onUpload: () -> Unit, center: Boolean = false) {
    Column(horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start) {
        WantedButton(text = "파일 올려 분석", type = ButtonType.ASSISTIVE, size = ButtonSize.MEDIUM, variant = ButtonVariant.OUTLINED, onClick = onUpload)
        Spacer(Modifier.height(4.dp))
        Text(GradeUpload.HINT, style = DesignSystemTheme.typography.caption1Regular, color = DesignSystemTheme.colors.foregroundNeutralTertiary)
    }
}

/** "전체"에서 파일을 올릴 때 먼저 묻는 과목(칩과 같은 목록). */
@Composable
private fun CoursePickDialog(courses: List<ScoreSummary.Course>, onPick: (ScoreSummary.Course) -> Unit, onDismiss: () -> Unit) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.backgroundNeutralPrimary,
        title = { Text("어느 과목 성적인가요?", style = t.headline2Bold, color = c.foregroundNeutralPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (courses.isEmpty()) Text(kr.snu.etlassistant.etl.School.current.lms("아는 과목이 없어요. eTL에 연결하거나 시간표에 수업을 추가하면 고를 수 있어요."),
                    style = t.body2Regular, color = c.foregroundNeutralSecondary)
                for (co in courses) {
                    Text(NoticeCourse.short(co.name), style = t.body1Medium, color = c.foregroundBrandPrimary,
                        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(co) }.padding(vertical = 10.dp))
                }
            }
        },
        confirmButton = {},
        dismissButton = { WantedTextButton(text = "취소", onClick = onDismiss) },
    )
}

/** 고른 파일의 종류와 처리 경로를 보인다. 사진·PDF·못 읽은 파일은 OpenAI 전달 안내와 "AI로 분석하기"(새 대화에 첨부만, 보내지 않음). */
@Composable
private fun UploadDialog(ui: UploadUi, onAi: () -> Unit, onDismiss: () -> Unit) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.backgroundNeutralPrimary,
        title = { Text("파일 올려 분석", style = t.headline2Bold, color = c.foregroundNeutralPrimary) },
        text = {
            Column {
                Text(listOfNotNull(NoticeCourse.short(ui.course.name), ui.u?.name).joinToString(" · "), style = t.body2Medium, color = c.foregroundNeutralPrimary)
                Spacer(Modifier.height(8.dp))
                ui.u?.let { Text(it.kind.label, style = t.body1Bold, color = c.foregroundBrandPrimary) }
                if (ui.reading) {
                    Spacer(Modifier.height(8.dp))
                    WantedCircularProgressIndicator(modifier = Modifier.size(20.dp).semantics { contentDescription = "확인하는 중" })
                }
                ui.message?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, style = t.body2Regular, color = c.foregroundNeutralSecondary)
                }
                if (ui.ai) {
                    Spacer(Modifier.height(8.dp))
                    Text(GradeUpload.AI_NOTICE, style = t.caption1Regular, color = c.foregroundNeutralTertiary)
                }
            }
        },
        confirmButton = {
            when {
                ui.reading -> {}
                ui.ai -> WantedTextButton(text = "AI로 분석하기", onClick = onAi)
                else -> WantedTextButton(text = "확인", onClick = onDismiss)
            }
        },
        dismissButton = { if (ui.reading || ui.ai) WantedTextButton(text = if (ui.reading) "취소" else "닫기", onClick = onDismiss) },
    )
}

/** 파일 이름을 누르면 폰에 받아 열고, 오른쪽 "내 점수 찾기"는 학번으로 찾는 창을 연다. */
@Composable
private fun PendingList(pending: List<GradeFilePending>, onResolve: (GradeFilePending) -> Unit,
                        onOpen: (GradeFilePending) -> Unit, opening: Set<String>, inCard: Boolean = false) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    val mod = if (inCard) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceNeutralSecondary).padding(16.dp)
    Column(mod) {
        Text("내 점수 확인할 성적 파일 ${pending.size}개", style = t.caption1Regular, color = c.foregroundNeutralTertiary)
        for (p in pending) {
            val busy = p.key in opening
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${if (inCard) "" else NoticeCourse.short(p.source.courseName) + " · "}${p.file.name}", style = t.body2Medium, color = c.foregroundBrandPrimary,
                    modifier = Modifier.weight(1f).clickable(enabled = !busy, role = Role.Button) { onOpen(p) }.padding(vertical = 6.dp)
                        .semantics {
                            contentDescription = "${p.file.name} 파일 열기"
                            if (busy) stateDescription = "받는 중"
                        })
                if (busy) WantedCircularProgressIndicator(modifier = Modifier.padding(horizontal = 8.dp).size(16.dp))
                WantedTextButton(text = "내 점수 찾기", onClick = { onResolve(p) },
                    modifier = Modifier.semantics { contentDescription = "${p.file.name}에서 내 점수 찾기" })
            }
        }
    }
}

/**
 * 성적 파일에서 내 점수 찾기: 학번(+이름) → 맞춰 보기(eTL 파일은 다시 받고, 직접 올린 파일은 메모리의 표로). 후보가 여럿이면
 * 식별 칸(가려진 학번·이름)만 보여 고르게 한다. [subtitle]은 과목 · 파일 이름, [hint]는 입력 칸 위 안내.
 */
@Composable
private fun GradeResolveDialog(key: String, subtitle: String, hint: String, state: ResolveState, savedId: String,
                               onFind: (String?, String?) -> Unit, onChoose: (GradeSheet.Candidate) -> Unit,
                               onNone: () -> Unit, onDismiss: () -> Unit) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    var id by remember(key) { mutableStateOf(savedId) }
    var name by remember(key) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.backgroundNeutralPrimary,
        title = { Text("내 점수 찾기", style = t.headline2Bold, color = c.foregroundNeutralPrimary) },
        text = {
            Column {
                Text(subtitle, style = t.body2Medium, color = c.foregroundNeutralPrimary)
                Spacer(Modifier.height(4.dp))
                when (state) {
                    is ResolveState.Choose -> {
                        Text("비슷한 행이 여러 개예요. 내 행을 골라 주세요. 다른 학생의 점수는 보이지 않아요.", style = t.body2Regular, color = c.foregroundNeutralSecondary)
                        for (cand in state.candidates) {
                            Text(cand.display, style = t.body1Medium, color = c.foregroundBrandPrimary,
                                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { onChoose(cand) }.padding(vertical = 8.dp))
                        }
                    }
                    else -> {
                        Text(hint, style = t.body2Regular, color = c.foregroundNeutralSecondary)
                        Spacer(Modifier.height(8.dp))
                        WantedTextField(text = id, placeholder = "학번", background = c.surfaceNeutralSecondary,
                            onValueChange = { id = it.filter { ch -> ch.isDigit() || ch == '-' }.take(14) }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        WantedTextField(text = name, placeholder = "이름(선택)", background = c.surfaceNeutralSecondary,
                            onValueChange = { name = it.take(20) }, modifier = Modifier.fillMaxWidth())
                        if (state is ResolveState.Message) {
                            Spacer(Modifier.height(8.dp))
                            Text(state.text, style = t.caption1Regular, color = c.foregroundNegativePrimary)
                        }
                        if (state is ResolveState.Working) {
                            Spacer(Modifier.height(8.dp))
                            WantedCircularProgressIndicator(modifier = Modifier.size(20.dp))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                WantedTextButton(text = "이 파일에 내 점수 없음", onClick = onNone)
            }
        },
        confirmButton = {
            if (state !is ResolveState.Choose) WantedTextButton(text = "찾기", onClick = {
                if (state !is ResolveState.Working && (id.count(Char::isDigit) >= 4 || name.isNotBlank())) onFind(id.takeIf { it.isNotBlank() }, name.takeIf { it.isNotBlank() })
            })
        },
        dismissButton = { WantedTextButton(text = "닫기", onClick = onDismiss) },
    )
}

package kr.snu.etlassistant.notify

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kr.snu.etlassistant.etl.BoardClient
import kr.snu.etlassistant.etl.BoardSession
import kr.snu.etlassistant.etl.DemoMode
import kr.snu.etlassistant.etl.EtlAuthException
import kr.snu.etlassistant.etl.EtlClient
import kr.snu.etlassistant.etl.EtlException
import kr.snu.etlassistant.etl.EtlLogic
import kr.snu.etlassistant.etl.EtlLogic.str
import kr.snu.etlassistant.etl.EtlService
import kr.snu.etlassistant.etl.EtlTools
import kr.snu.etlassistant.etl.FileDownloadResolver
import kr.snu.etlassistant.etl.GradeFilePending
import kr.snu.etlassistant.etl.GradeFileRef
import kr.snu.etlassistant.etl.GradeFileSource
import kr.snu.etlassistant.etl.GradeFiles
import kr.snu.etlassistant.etl.GradeSheet
import kr.snu.etlassistant.etl.GradeUpload
import kr.snu.etlassistant.etl.ScoreSource
import kr.snu.etlassistant.etl.ScoreStatEntry
import kr.snu.etlassistant.etl.ScoreStatsStore
import kr.snu.etlassistant.etl.XlsxText
import kr.snu.etlassistant.etl.readNBytesCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

/**
 * 학번·이름(내 행 찾기용, 2026-11-30). eTL `users/self`·`users/self/profile`의 `sis_user_id`·`login_id`·이름을 먼저 쓰고,
 * 그걸로 못 찾을 때 사용자가 성적 통계 화면에서 넣은 학번(+이름)을 쓴다. 앱 내부 저장소(백업 제외 규칙 적용)에만 두고
 * eTL 연결 해제([kr.snu.etlassistant.etl.EtlDisconnect]) 때 지운다. 로그·도구 결과에 넣지 않는다.
 */
class StudentIdStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val manualId: String? get() = prefs.getString("manual_id", null)?.takeIf { it.isNotBlank() }
    val manualName: String? get() = prefs.getString("manual_name", null)?.takeIf { it.isNotBlank() }
    private val autoIds: List<String> get() = runCatching { JSONArray(prefs.getString("auto_ids", "[]")) }.getOrNull()
        ?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
    private val autoName: String? get() = prefs.getString("auto_name", null)?.takeIf { it.isNotBlank() }
    private val autoAt: Long get() = prefs.getLong("auto_at", 0)

    fun identity(): GradeSheet.Identity = GradeSheet.Identity(listOfNotNull(manualId) + autoIds, manualName ?: autoName)

    /** eTL에서 받은 값이 없거나 7일 지났으면 다시 받는다(실패는 조용히 넘긴다). */
    fun refreshAuto(client: EtlClient, nowMs: Long = System.currentTimeMillis()) {
        if (nowMs - autoAt < 7 * 86_400_000L && autoAt <= nowMs) return
        val ids = mutableListOf<String>()
        var name: String? = null
        for (path in listOf("/api/v1/users/self", "/api/v1/users/self/profile")) {
            val o = try { client.getObject(path) } catch (e: EtlAuthException) { throw e } catch (_: Exception) { null } ?: continue
            for (k in listOf("sis_user_id", "login_id")) o.optString(k).takeIf { it.isNotBlank() && it != "null" && it.count(Char::isDigit) >= 4 }?.let(ids::add)
            if (name == null) name = o.optString("name").takeIf { it.isNotBlank() && it != "null" }
        }
        prefs.edit().putString("auto_ids", JSONArray(ids.distinct()).toString()).putString("auto_name", name).putLong("auto_at", nowMs).apply()
    }

    /** eTL이 학번을 주지 않았는가(화면에 "학번을 넣으면 …" 줄을 보일지). */
    val needsManual: Boolean get() = manualId == null && autoIds.none { it.count(Char::isDigit) >= 8 }

    fun setManual(id: String?, name: String?) {
        prefs.edit().putString("manual_id", id?.trim()?.take(20)).putString("manual_name", name?.trim()?.take(20)).apply()
    }

    fun clear() { prefs.edit().clear().apply() }

    companion object { const val PREFS = "student_id" }
}

/** 처리한 성적 파일, 내 점수 보류 목록, 다시 묻지 않을 파일. eTL 연결 해제 때 지운다. */
class GradeFileStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun set(k: String): Set<String> = runCatching { JSONArray(prefs.getString(k, "[]")) }.getOrNull()
        ?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }.orEmpty()
    private fun putSet(k: String, v: Collection<String>) { prefs.edit().putString(k, JSONArray(v.toList().takeLast(500)).toString()).apply() }

    fun processed(key: String) = key in set("processed")
    @Synchronized fun markProcessed(key: String) = putSet("processed", set("processed") + key)

    @Synchronized fun pending(nowMs: Long = System.currentTimeMillis()): List<GradeFilePending> =
        GradeFiles.prune(GradeFiles.pendingFromJson(prefs.getString("pending", null)), nowMs)

    @Synchronized fun addPending(p: GradeFilePending) {
        if (p.key in set("done")) return
        val list = pending(p.createdAt).filter { it.key != p.key } + p
        prefs.edit().putString("pending", GradeFiles.pendingToJson(list)).apply()
    }

    /** 끝냄(내 점수를 붙였거나 "이 파일에 내 점수 없음"): 목록에서 빼고 다시 묻지 않는다. */
    @Synchronized fun finish(key: String) {
        prefs.edit().putString("pending", GradeFiles.pendingToJson(pending().filter { it.key != key })).apply()
        putSet("done", set("done") + key)
    }

    fun clear() { prefs.edit().clear().apply() }

    companion object { const val PREFS = "grade_files" }
}

/**
 * 성적 파일(xlsx·csv) 자동 처리(2026-11-30, "백그라운드로 할 수 있는 건 최대한 조용히"). 알림 확인 작업과 성적 통계 화면 새로 고침에서
 * 성적 공지·게시판 성적 글의 첨부를 앱 비공개 폴더에 받아 [GradeSheet]로 읽고 바로 지운다(폰 다운로드 사본·채팅 카드 없음).
 * 집계와 내 점수만 [ScoreStatsStore]에 저장한다. 내 행을 못 찾으면(또는 후보가 여럿) 출처만 [GradeFileStore] 보류 목록에 남겨
 * 채팅 상단 칩·성적 통계 화면에서 한 번 묻는다. 확인 창·알림은 없다.
 */
object GradeFileSync {
    const val MAX_FILES_PER_RUN = 3
    private const val DIR = "grade-files"

    data class Outcome(val result: GradeSheet.Result?, val saved: List<ScoreStatEntry>, val error: String? = null)

    /** 확인 작업: 공지의 성적 파일을 처리하고, 새로 저장한 항목을 공지에 붙여 돌려준다(알림 줄용). */
    fun fromAnnouncements(context: Context, token: String, snapshot: Snapshot, now: Instant): Snapshot {
        val items = snapshot.announcements.filter { it.gradeFiles.isNotEmpty() }
        if (items.isEmpty()) return snapshot
        val files = items.flatMap { a -> a.gradeFiles.map { GradeFileSource(a.courseId, a.courseName, "ann", a.id, null, a.title) to it } }
        val saved = process(context, token, files, snapshot.assignments, now)
        if (saved.isEmpty()) return snapshot
        return snapshot.copy(announcements = snapshot.announcements.map { a ->
            val mine = saved.filter { it.sourceAnnouncementId == a.id }
            if (mine.isEmpty()) a else a.copy(fileStats = mine)
        })
    }

    /** 아직 처리하지 않은 파일을 [limit]개까지 처리한다. 새로 저장한 항목을 돌려준다. */
    fun process(context: Context, token: String, files: List<Pair<GradeFileSource, GradeFileRef>>, assignments: List<AssignmentItem>,
                now: Instant, limit: Int = MAX_FILES_PER_RUN, force: Boolean = false,
                onResult: ((GradeFileSource, GradeSheet.Result) -> Unit)? = null): List<ScoreStatEntry> {
        val store = GradeFileStore(context)
        val todo = files.distinctBy { (s, f) -> GradeFiles.processedKey(s, f) }.filter { (s, f) -> force || !store.processed(GradeFiles.processedKey(s, f)) }.take(limit)
        if (todo.isEmpty()) return emptyList()
        val client = EtlClient(token)
        val ids = StudentIdStore(context)
        runCatching { ids.refreshAuto(client) }.onFailure { if (it is EtlAuthException) throw it }
        val me = ids.identity()
        val board = BoardClient(client, BoardSession.ownerOf(token))
        val out = mutableListOf<ScoreStatEntry>()
        for ((src, f) in todo) {
            val o = try { run(context, client, board, src, f, me, assignments, now.toEpochMilli()) }
            catch (e: EtlAuthException) { throw e }
            catch (e: Exception) {
                // 다시 받아도 같은 실패(너무 큼·형식)만 처리 표시를 한다. 연결 실패 등은 다음 확인 때 다시 시도.
                if (GradeFiles.permanentFailure(e)) store.markProcessed(GradeFiles.processedKey(src, f))
                null
            } ?: continue
            store.markProcessed(GradeFiles.processedKey(src, f))
            out += o.saved
            val r = o.result ?: continue
            onResult?.invoke(src, r)
            if (r.confident && r.identifiable && r.match != GradeSheet.MatchKind.FOUND) {
                store.addPending(GradeFilePending(GradeFiles.pendingKey(src, f), src, f, r.columns.map { it.key }.distinct(), now.toEpochMilli()))
            }
        }
        return out
    }

    /**
     * 파일 하나: 받기 → 읽기 → 저장 → 지우기. [choose]가 있으면 그 후보 행을 내 행으로 본다. 해석이 애매하면 저장하지 않는다.
     * [update]면 이미 있는 항목도 내 점수를 고친다(사용자가 학번을 넣었거나 후보를 고름). 지운 항목은 다시 넣지 않는다.
     */
    private fun run(context: Context, client: EtlClient, board: BoardClient, src: GradeFileSource, f: GradeFileRef, me: GradeSheet.Identity,
                    assignments: List<AssignmentItem>, nowMs: Long, choose: GradeSheet.Candidate? = null, update: Boolean = false): Outcome {
        val tables = download(context, client, board, src, f)
        val r = if (choose != null) GradeSheet.choose(tables, choose) else GradeSheet.analyze(tables, me)
        val course = assignments.filter { it.courseId == src.courseId }.map { Triple(it.assignmentId, it.name, it.points) }
        val entries = GradeFiles.entries(r, src, f, course, nowMs)
        val store = ScoreStatsStore(context)
        val before = store.state()
        // 다시 맞춰 볼 때는 내 행을 찾았을 때만 고친다(못 찾았으면 사용자가 직접 넣은 점수를 지우지 않게 그대로 둔다).
        val found = r.match == GradeSheet.MatchKind.FOUND
        if (update) { if (found) entries.filter { it.id !in before.hidden }.forEach(store::upsert) } else store.addNew(entries)
        val saved = entries.filter { e -> e.id !in before.hidden && (if (update) found else before.items.none { it.id == e.id }) }
        return Outcome(r, saved)
    }

    /** 앱 비공개 폴더에 받아 표로 읽고 파일은 곧바로 지운다. */
    private fun download(context: Context, client: EtlClient, board: BoardClient, src: GradeFileSource, f: GradeFileRef): List<GradeSheet.Table> {
        if ((f.size ?: 0) > GradeFiles.MAX_BYTES) throw EtlException("성적 파일이 너무 커요", "too-big")
        val dir = File(context.noBackupFilesDir, DIR).apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000L }?.forEach { it.delete() }
        val tmp = File(dir, UUID.randomUUID().toString() + ".part")
        try {
            val name = retrieve(client, board, src, f) { meta ->
                if (meta.optLong("size", 0) > GradeFiles.MAX_BYTES) throw EtlException("성적 파일이 너무 커요", "too-big")
                FileOutputStream(tmp).use { client.download(meta.optString("url"), it, GradeFiles.MAX_BYTES) }
                meta.optString("display_name").ifBlank { f.name }
            }
            return when {
                // 받은 내용 그대로를 읽다 난 실패라 다시 받아도 같다(메시지는 그대로, 종류만 "format").
                XlsxText.hasWorkbook(tmp) -> GradeSheet.fromXlsx(try { XlsxText.sheets(tmp) } catch (e: EtlException) { throw EtlException(e.message ?: "엑셀 문서를 읽지 못했어요", "format") })
                name.endsWith(".csv", true) || f.name.endsWith(".csv", true) -> listOf(GradeSheet.csv(tmp.readBytes(), name))
                else -> throw EtlException("성적 파일 형식이 아니에요", "format")
            }
        } finally {
            tmp.delete()
        }
    }

    /** 공지 첨부는 공지 경로, 게시글 첨부는 게시판 경로까지 찾아 파일 정보를 [receive]에 넘긴다. */
    private fun <T : Any> retrieve(client: EtlClient, board: BoardClient, src: GradeFileSource, f: GradeFileRef, receive: (JSONObject) -> T): T {
        val resolver = FileDownloadResolver(client::getObject, client::getAll) { cid, bid, pid, fid -> board.attachmentMetadata(cid, bid, pid, fid) }
        val ctx = if (src.type == "board") FileDownloadResolver.Context(src.courseId, boardId = src.boardId, postId = src.sourceId)
            else FileDownloadResolver.Context(src.courseId, "announcement", src.sourceId)
        return resolver.retrieve(f.fileId, ctx, receive)
    }

    /**
     * 사용자가 성적 통계 화면에서 파일 이름을 눌렀을 때: etl_download처럼 폰 Download/etl/에 받아 두고 열 주소와 MIME을 돌려준다.
     * 위의 자동 처리(비공개 폴더에 받아 읽고 지움)와 별개다. 실패는 예외([EtlAuthException], [EtlException] 등).
     */
    fun saveToPhone(context: Context, p: GradeFilePending): Pair<Uri, String> {
        val token = EtlService.tokens(context).load() ?: throw EtlException(kr.snu.etlassistant.etl.School.current.lms("eTL에 연결해 주세요"))
        val client = EtlClient(token)
        return retrieve(client, BoardClient(client, BoardSession.ownerOf(token)), p.source, p.file) { meta ->
            val name = EtlLogic.safeName(meta.str("display_name") ?: meta.str("filename") ?: p.file.name, "file-${p.file.fileId}")
            val mime = meta.str("content-type") ?: MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
            val sink = EtlTools.DownloadSink.open(context, name, mime)
            try {
                sink.stream.use { client.download(meta.optString("url"), it) }
                sink.finish()
            } catch (e: Exception) {
                sink.abort()
                throw e
            }
            DemoMode.recordSaved(context, sink.uri) // 가상 eTL에서 받은 파일은 끝낼 때 같이 지운다
            val uri = sink.uri?.let(Uri::parse) ?: FileProvider.getUriForFile(context, "${context.packageName}.files", File(sink.shownPath))
            uri to mime
        }
    }

    // ---- 보류 항목 확인(성적 통계 화면·채팅 칩) ----------------------------------------------------------

    sealed class Resolve {
        data class Found(val saved: Int) : Resolve()
        data class Choose(val candidates: List<GradeSheet.Candidate>) : Resolve()
        object NotFound : Resolve()
        data class Failed(val message: String) : Resolve()
    }

    /** 학번(+이름)을 넣고 그 파일로 다시 맞춰 본다. 학번은 저장해 다음 파일부터 자동으로 쓴다. */
    fun resolve(context: Context, key: String, studentId: String?, name: String?): Resolve {
        val ids = StudentIdStore(context)
        if (!studentId.isNullOrBlank() || !name.isNullOrBlank()) ids.setManual(studentId ?: ids.manualId, name ?: ids.manualName)
        return attempt(context, key, ids.identity(), null)
    }

    fun choose(context: Context, key: String, candidate: GradeSheet.Candidate): Resolve = attempt(context, key, GradeSheet.Identity(), candidate)

    fun dismiss(context: Context, key: String) = GradeFileStore(context).finish(key)

    /** 학번을 새로 넣었을 때 다른 보류 항목도 조용히 다시 맞춰 본다(찾은 것만 끝낸다). */
    fun retryAll(context: Context, except: String? = null) {
        val me = StudentIdStore(context).identity()
        if (me.isEmpty) return
        for (p in GradeFileStore(context).pending().filter { it.key != except }) {
            runCatching { attempt(context, p.key, me, null, quiet = true) }
        }
    }

    private fun attempt(context: Context, key: String, me: GradeSheet.Identity, candidate: GradeSheet.Candidate?, quiet: Boolean = false): Resolve {
        val store = GradeFileStore(context)
        val p = store.pending().firstOrNull { it.key == key } ?: return Resolve.Failed("이미 정리된 항목이에요")
        val token = kr.snu.etlassistant.etl.EtlService.tokens(context).load() ?: return Resolve.Failed(kr.snu.etlassistant.etl.School.current.lms("eTL에 연결해 주세요"))
        val client = EtlClient(token)
        val board = BoardClient(client, BoardSession.ownerOf(token))
        val assignments = runCatching { SnapshotCache(context).load()?.assignments }.getOrNull().orEmpty()
        val o = try { run(context, client, board, p.source, p.file, me, assignments, System.currentTimeMillis(), candidate, update = true) }
        catch (_: EtlAuthException) { return Resolve.Failed(kr.snu.etlassistant.etl.School.current.authRejected("eTL이 토큰을 거부했어요. 설정에서 다시 연결해 주세요")) }
        catch (e: EtlException) { return Resolve.Failed("파일을 다시 받지 못했어요: ${e.message}") }
        catch (e: Exception) { return Resolve.Failed("파일을 읽지 못했어요(${e.javaClass.simpleName})") }
        val r = o.result ?: return Resolve.Failed("파일을 읽지 못했어요")
        return when (r.match) {
            GradeSheet.MatchKind.FOUND -> { store.finish(key); Resolve.Found(o.saved.count { it.myScore != null }) }
            GradeSheet.MatchKind.AMBIGUOUS -> if (quiet) Resolve.NotFound else Resolve.Choose(r.candidates)
            else -> Resolve.NotFound
        }
    }

    // ---- 직접 올린 파일(2026-12-02, 성적 통계 화면 "파일 올려 분석") ------------------------------------------

    /**
     * 사용자가 고른 파일 하나. 메모리에만 두고 화면 창을 닫으면 버린다(다른 학생 점수가 든 [tables]를 저장하지 않는다).
     * [tables]는 엑셀·CSV를 읽은 표, 못 읽었으면 null과 [error]. 사진·PDF 등([GradeUpload.Kind.onDevice]가 아님)은 읽지 않는다.
     */
    class Upload(val courseId: Long?, val courseName: String, val name: String, val kind: GradeUpload.Kind,
                 val hash: String = "", val tables: List<GradeSheet.Table>? = null, val error: String? = null)

    /** 앞 몇 바이트로 종류를 보고, 엑셀·CSV면 5MB까지 메모리로 읽어 표로 만든다(xlsx는 비공개 폴더에 잠깐 쓰고 곧바로 지운다). */
    fun readUpload(context: Context, uri: Uri, courseId: Long?, courseName: String): Upload {
        val resolver = context.contentResolver
        var name: String? = null
        var size: Long? = null
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) { name = c.getString(0); if (!c.isNull(1)) size = c.getLong(1) }
            }
        }
        val shown = EtlLogic.safeName(name, "파일")
        val head = resolver.openInputStream(uri)?.use { it.readNBytesCompat(GradeUpload.HEAD_BYTES) } ?: throw IOException("파일을 열지 못했어요")
        val kind = GradeUpload.detect(resolver.getType(uri), shown, head)
        fun up(hash: String = "", tables: List<GradeSheet.Table>? = null, error: String? = null) = Upload(courseId, courseName, shown, kind, hash, tables, error)
        if (!kind.onDevice) return up()
        val tooBig = "폰에서는 5MB까지 읽어요"
        if ((size ?: 0) > GradeFiles.MAX_BYTES) return up(error = tooBig)
        val bytes = resolver.openInputStream(uri)?.use { it.readNBytesCompat(GradeFiles.MAX_BYTES.toInt() + 1) } ?: throw IOException("파일을 열지 못했어요")
        if (bytes.size > GradeFiles.MAX_BYTES) return up(error = tooBig)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        if (kind == GradeUpload.Kind.CSV) return up(hash, listOf(GradeSheet.csv(bytes, shown)))
        val tmp = File(File(context.noBackupFilesDir, DIR).apply { mkdirs() }, UUID.randomUUID().toString() + ".part")
        return try {
            tmp.writeBytes(bytes)
            if (!XlsxText.hasWorkbook(tmp)) up(hash, error = "엑셀 문서를 열지 못했어요")
            else up(hash, GradeSheet.fromXlsx(XlsxText.sheets(tmp)))
        } catch (e: EtlException) {
            up(hash, error = e.message ?: "엑셀 문서를 읽지 못했어요")
        } catch (e: Exception) {
            up(hash, error = "엑셀 문서를 읽지 못했어요")
        } finally {
            tmp.delete()
        }
    }

    /** 처음 분석: 학번·이름(eTL에 연결돼 있으면 7일에 한 번 새로 받음)으로 내 행을 찾아 저장한다. 결과의 [GradeSheet.Result.confident]가 false면 저장 안 함. */
    fun analyzeUpload(context: Context, u: Upload): GradeSheet.Result {
        val ids = StudentIdStore(context)
        EtlService.tokens(context).load()?.takeIf { it.isNotEmpty() }?.let { token -> runCatching { ids.refreshAuto(EtlClient(token)) } }
        return saveUpload(context, u, ids.identity())
    }

    /** 학번(+이름)을 넣고 메모리의 표로 다시 맞춰 본다(다시 받을 곳이 없다). 학번은 저장해 다음 파일부터 쓴다. */
    fun resolveUpload(context: Context, u: Upload, studentId: String?, name: String?): Resolve {
        val ids = StudentIdStore(context)
        if (!studentId.isNullOrBlank() || !name.isNullOrBlank()) ids.setManual(studentId ?: ids.manualId, name ?: ids.manualName)
        return uploadResolve(saveUpload(context, u, ids.identity()))
    }

    fun chooseUpload(context: Context, u: Upload, candidate: GradeSheet.Candidate): Resolve =
        uploadResolve(saveUpload(context, u, GradeSheet.Identity(), candidate))

    private fun uploadResolve(r: GradeSheet.Result): Resolve = when {
        !r.confident -> Resolve.Failed("파일을 읽지 못했어요")
        r.match == GradeSheet.MatchKind.FOUND -> Resolve.Found(r.columns.size)
        r.match == GradeSheet.MatchKind.AMBIGUOUS -> Resolve.Choose(r.candidates)
        else -> Resolve.NotFound
    }

    /** 표 → 저장. 같은 파일을 다시 올리면 같은 id라 바꾸고, 이번에 내 행을 못 찾았으면 전의 내 점수는 둔다. 지운 적 있어도 직접 올리면 다시 넣는다. */
    private fun saveUpload(context: Context, u: Upload, me: GradeSheet.Identity, choose: GradeSheet.Candidate? = null): GradeSheet.Result {
        val tables = u.tables ?: return GradeSheet.Result(false, reason = "no-table")
        val r = if (choose != null) GradeSheet.choose(tables, choose) else GradeSheet.analyze(tables, me)
        val assignments = if (u.courseId == null) emptyList() else runCatching { SnapshotCache(context).load()?.assignments }.getOrNull().orEmpty()
            .filter { it.courseId == u.courseId }.map { Triple(it.assignmentId, it.name, it.points) }
        val fresh = GradeFiles.entries(r, GradeFileSource(u.courseId ?: 0, u.courseName, "upload", 0), GradeFileRef(0, u.name), assignments,
            System.currentTimeMillis(), ScoreSource.UPLOAD) { sheet, key -> GradeUpload.entryId(u.courseId, u.hash, sheet, key) }
            .map { it.copy(courseId = u.courseId) }
        val store = ScoreStatsStore(context)
        GradeUpload.keepMine(fresh, store.load()).forEach(store::upsert)
        return r
    }

    /** 디버그 집계(개인 정보·점수 없음): 열 이름 수, 인원 등은 로그에 남기지 않고 개수만. */
    fun probe(r: GradeSheet.Result): JSONObject = JSONObject().put("confident", r.confident).put("sheets", r.sheets.size)
        .put("columns", JSONArray(r.columns.map { it.key })).put("match", r.match.name).put("candidates", r.candidates.size)
        .put("reason", r.reason ?: JSONObject.NULL)
}

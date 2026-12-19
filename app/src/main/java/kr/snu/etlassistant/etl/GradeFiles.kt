package kr.snu.etlassistant.etl

import org.json.JSONArray
import org.json.JSONObject

/*
 * 성적 파일 처리의 순수 부분(2026-11-30): 첨부 고르기, 저장 항목 id·제목, 내 점수 보류 목록 모양.
 * 내려받기·저장은 안드로이드 쪽 `notify/GradeFileSync`. 안드로이드 API 없음.
 */

/** 공지·게시글에 붙은 성적 파일 후보. [updatedAt]·[size]는 같은 파일을 두 번 처리하지 않는 데 쓴다. */
data class GradeFileRef(val fileId: Long, val name: String, val size: Long? = null, val updatedAt: String? = null)

/** 파일이 붙은 곳. [type]은 "ann"(Canvas 공지) 또는 "board"(LearningX 게시글, [boardId] 필요). */
data class GradeFileSource(val courseId: Long, val courseName: String, val type: String, val sourceId: Long, val boardId: Long? = null, val title: String = "") {
    val tag: String get() = if (type == "board") "board$boardId-$sourceId" else "ann$sourceId"
}

/** 내 점수를 아직 못 붙인 성적 파일(출처만 기록, 파일 내용·다른 학생 데이터 없음). */
data class GradeFilePending(
    val key: String,
    val source: GradeFileSource,
    val file: GradeFileRef,
    val examKeys: List<String>,
    val createdAt: Long,
)

object GradeFiles {
    const val MAX_BYTES = 5L shl 20
    const val PENDING_DAYS = 30L
    private val SCORE_WORDS = Regex("성적|점수|채점|결과|분포|통계|grade|score|result", RegexOption.IGNORE_CASE)

    fun isGradeFileName(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in setOf("xlsx", "csv")

    /** 성적 글로 볼 만한가(제목·본문에 성적 말이 있거나 시험 이름이 있음). */
    fun looksLikeGrades(title: String?, text: String?): Boolean =
        SCORE_WORDS.containsMatchIn(title.orEmpty()) || ScoreStatsParser.examKey(title) != null || SCORE_WORDS.containsMatchIn(text.orEmpty().take(2000))

    /** Canvas 공지 JSON의 `attachments`에서 xlsx·csv만. */
    fun fromCanvas(attachments: JSONArray?): List<GradeFileRef> {
        if (attachments == null) return emptyList()
        return (0 until attachments.length()).mapNotNull { i ->
            val a = attachments.optJSONObject(i) ?: return@mapNotNull null
            val name = a.optString("display_name").ifBlank { a.optString("filename") }
            val id = a.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null
            if (!isGradeFileName(name) || a.optBoolean("locked_for_user")) return@mapNotNull null
            GradeFileRef(id, name, if (a.has("size") && !a.isNull("size")) a.optLong("size") else null,
                a.optString("updated_at").takeIf { it.isNotBlank() && it != "null" })
        }
    }

    /** 게시글 결과(`BoardLogic.postResult`)의 `attachments`(name·size·file_id)에서 xlsx·csv만. */
    fun fromBoard(attachments: JSONArray?): List<GradeFileRef> {
        if (attachments == null) return emptyList()
        return (0 until attachments.length()).mapNotNull { i ->
            val a = attachments.optJSONObject(i) ?: return@mapNotNull null
            val id = a.optLong("file_id").takeIf { it > 0 } ?: return@mapNotNull null
            val name = a.optString("name")
            if (!isGradeFileName(name)) return@mapNotNull null
            GradeFileRef(id, name, if (a.has("size") && !a.isNull("size")) a.optLong("size") else null)
        }
    }

    /**
     * 같은 파일을 다시 받아도 결과가 같은 실패인가(처리 표시를 해 다시 받지 않는다). 너무 큼(파일 정보의 크기)과
     * 성적 파일로 읽을 수 없음(xlsx·csv가 아님, 암호 걸린 파일, 엑셀 해석 실패)만. 연결·시간 초과·HTTP 오류·잠금·권한·
     * 찾지 못함 등은 나중에 달라질 수 있어 다음 확인 때 다시 시도한다. 파일이 바뀌면 [processedKey]가 달라져 다시 읽는다.
     */
    fun permanentFailure(e: Throwable): Boolean = e is EtlException && e.kind in setOf("too-big", "format")

    /** 같은 파일 판정 키(내용이 바뀌면 다시 처리). */
    fun processedKey(src: GradeFileSource, f: GradeFileRef) = "${src.courseId}:${src.tag}:${f.fileId}:${f.updatedAt ?: f.size ?: 0}"

    /** 보류 항목 키(한 파일은 한 번만 묻는다). */
    fun pendingKey(src: GradeFileSource, f: GradeFileRef) = "${src.courseId}:${src.tag}:${f.fileId}"

    fun entryId(src: GradeFileSource, f: GradeFileRef, sheet: Int, key: String) =
        "xlsx:${src.courseId}:${src.tag}:${f.fileId}:${if (sheet > 0) "s$sheet:" else ""}$key"

    /**
     * 결과 → 저장 항목. 내 행을 찾았으면 내 점수(와 파일로 센 등수)를 붙인다. 같은 과목 eTL 과제와 시험 이름이 하나만 맞고 배점이 같으면
     * 과제 ID를 붙여 eTL 통계와 한 줄로 합친다([ScoreStats.rows]). 직접 올린 파일은 [source]·[id]만 다르다([GradeUpload]).
     */
    fun entries(r: GradeSheet.Result, src: GradeFileSource, f: GradeFileRef, assignments: List<Triple<Long, String, Double?>>, nowMs: Long,
                source: ScoreSource = ScoreSource.FILE, id: (Int, String) -> String = { sheet, key -> entryId(src, f, sheet, key) }): List<ScoreStatEntry> {
        if (!r.confident) return emptyList()
        // 여러 시트 파일에서 내 행을 찾으면 sheets는 하나뿐이다. 찾기 전후로 id가 같아야 다시 맞춰 볼 때 항목이 늘지 않는다.
        val many = r.sheetCount > 1
        return r.sheets.flatMap { sheet ->
            sheet.columns.map { c ->
                val match = assignments.filter { (_, name, _) -> ScoreStatsParser.examKey(name)?.first == c.key }.singleOrNull()
                    ?.takeIf { (_, _, pts) -> pts == null || c.points == null || kotlin.math.abs(pts - c.points) < 1e-6 }
                ScoreStatEntry(
                    id = id(if (many) sheet.index else 0, c.key), source = source,
                    courseId = src.courseId, courseName = src.courseName, assignmentId = match?.first,
                    title = (c.label + if (many) " (${sheet.name.take(20)})" else "").take(ScoreStats.MAX_TITLE),
                    stats = c.stats, myScore = sheet.mine[c.key], pointsPossible = c.points ?: match?.third,
                    fetchedAt = nowMs,
                    sourceAnnouncementId = src.sourceId.takeIf { src.type == "ann" },
                    sourceBoardId = src.boardId.takeIf { src.type == "board" }, sourcePostId = src.sourceId.takeIf { src.type == "board" },
                )
            }
        }
    }

    // ---- 보류 목록 저장 형식 ----------------------------------------------------------------------

    fun pendingToJson(list: List<GradeFilePending>): String = JSONArray(list.map { p ->
        JSONObject().put("key", p.key).put("cid", p.source.courseId).put("course", p.source.courseName).put("type", p.source.type)
            .put("sid", p.source.sourceId).put("bid", p.source.boardId ?: JSONObject.NULL).put("title", p.source.title)
            .put("fid", p.file.fileId).put("name", p.file.name).put("size", p.file.size ?: JSONObject.NULL)
            .put("upd", p.file.updatedAt ?: JSONObject.NULL).put("exams", JSONArray(p.examKeys)).put("at", p.createdAt)
    }).toString()

    fun pendingFromJson(raw: String?): List<GradeFilePending> = try {
        val a = JSONArray(raw ?: "[]")
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            GradeFilePending(
                o.optString("key").takeIf { it.isNotEmpty() } ?: return@mapNotNull null,
                GradeFileSource(o.optLong("cid"), o.optString("course"), o.optString("type"), o.optLong("sid"),
                    if (o.isNull("bid")) null else o.optLong("bid"), o.optString("title")),
                GradeFileRef(o.optLong("fid"), o.optString("name"), if (o.isNull("size")) null else o.optLong("size"),
                    if (o.isNull("upd")) null else o.optString("upd")),
                o.optJSONArray("exams")?.let { e -> (0 until e.length()).map { e.optString(it) } }.orEmpty(),
                o.optLong("at"),
            )
        }
    } catch (_: Exception) { emptyList() }

    /** 30일 지난 항목은 정리한다. */
    fun prune(list: List<GradeFilePending>, nowMs: Long): List<GradeFilePending> =
        list.filter { nowMs - it.createdAt < PENDING_DAYS * 86_400_000L }.takeLast(50)
}

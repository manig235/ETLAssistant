package kr.snu.etlassistant.etl

/*
 * 성적 파일 직접 올리기(2026-12-02, 사용자 요청: eTL에 점수가 없고 교수가 따로 주는 과목). 성적 통계 화면의 "파일 올려 분석".
 * 순수 부분: 파일 종류 판정, 저장 id, 다시 올릴 때 내 점수 지키기, 비서에게 맡길 때 입력창 글. 안드로이드 API 없음.
 * 엑셀·CSV는 폰에서 [GradeSheet]로 읽고(파일은 남기지 않음), 사진·PDF·그 밖은 사용자가 보낼 때만 비서(OpenAI)로 간다.
 */
object GradeUpload {
    enum class Kind(val label: String, val onDevice: Boolean) {
        XLSX("엑셀 파일이에요 · 폰에서 분석해요", true),
        CSV("CSV 파일이에요 · 폰에서 분석해요", true),
        IMAGE("사진이에요 · AI로 분석해요", false),
        PDF("PDF예요 · AI로 분석해요", false),
        OTHER("파일이에요 · AI로 분석해요", false),
    }

    const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    /** 시스템 파일 선택 창에 줄 형식. 마지막 "모든 형식"으로 그 밖의 파일도 고를 수 있다. */
    val PICKER_TYPES = arrayOf(XLSX_MIME, "text/csv", "text/comma-separated-values", "text/plain", "image/*", "application/pdf", "*/*")
    const val HEAD_BYTES = 8
    const val HINT = "엑셀·CSV는 폰에서 바로, 사진·PDF는 AI로 분석해요"
    const val AI_NOTICE = "파일 내용이 내 ChatGPT 계정으로 OpenAI에 전달돼요"

    private val CSV_MIMES = setOf("text/csv", "text/comma-separated-values", "application/csv", "text/tab-separated-values", "text/plain")
    private val CSV_EXT = setOf("csv", "tsv", "txt")
    private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "bmp")

    /**
     * MIME·확장자·앞 바이트([head])로 판정한다. 앞 바이트가 먼저다: zip(`PK`)은 xlsx 이름이나 MIME일 때만 엑셀(docx 등은 AI로),
     * `%PDF`는 PDF. 이름만 .xlsx·.pdf이고 내용이 다르면 폰에서 읽지 않는다. 사진은 MIME으로(MIME이 없을 때만 확장자).
     */
    fun detect(mime: String?, name: String, head: ByteArray): Kind {
        val m = mime.orEmpty().lowercase().substringBefore(';').trim()
        val ext = name.substringAfterLast('.', "").lowercase()
        fun starts(magic: String) = head.size >= magic.length && magic.indices.all { head[it] == magic[it].code.toByte() }
        val unknownMime = m.isEmpty() || m == "application/octet-stream"
        return when {
            starts("PK\u0003\u0004") -> if (ext == "xlsx" || m == XLSX_MIME) Kind.XLSX else Kind.OTHER
            starts("%PDF") -> Kind.PDF
            m.startsWith("image/") || (unknownMime && ext in IMAGE_EXT) -> Kind.IMAGE
            (m in CSV_MIMES || ext in CSV_EXT) && head.none { it == 0.toByte() } && head.isNotEmpty() -> Kind.CSV
            else -> Kind.OTHER
        }
    }

    /** 저장 id. 같은 과목에 같은 파일(내용 해시)을 다시 올리면 같은 id라 늘지 않고 바뀐다. [sheet]는 여러 시트일 때만 붙인다. */
    fun entryId(courseId: Long?, hash: String, sheet: Int, key: String): String =
        "upload:${courseId ?: "x"}:${hash.take(16)}:${if (sheet > 0) "s$sheet:" else ""}$key"

    /** 다시 올렸는데 이번에는 내 행을 못 찾았으면, 전에 찾았거나 직접 넣은 내 점수(와 그때 센 등수)를 지우지 않는다. */
    fun keepMine(fresh: List<ScoreStatEntry>, existing: List<ScoreStatEntry>): List<ScoreStatEntry> = fresh.map { e ->
        val old = existing.firstOrNull { it.id == e.id }
        if (e.myScore != null || old?.myScore == null) e
        else e.copy(myScore = old.myScore, pointsPossible = e.pointsPossible ?: old.pointsPossible, stats = e.stats.copy(exact = old.stats.exact))
    }

    /** 비서에게 맡길 때 새 대화 입력창 글(보내지 않음). 과목 ID를 붙여 `score_stats_save`가 그 과목(칩)에 저장하게 한다. */
    fun prefill(courseName: String, courseId: Long?): String =
        "이 파일은 $courseName 성적이에요. 점수 분포(평균·최고·최저·사분위·인원)와 내 점수를 읽어서 성적 통계에 저장해 줘." +
            (courseId?.let { " (과목 ID $it)" } ?: "")
}

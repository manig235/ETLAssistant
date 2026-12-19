package kr.snu.etlassistant.etl

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import kotlin.math.abs
import kotlin.math.sqrt

/*
 * 성적 파일(엑셀 xlsx·CSV) 자동 읽기(2026-11-30 사용자 요청). 교수가 학생별 점수를 파일로 올린 성적 공지·게시판 글의 첨부를
 * 기기 안에서 AI 없이 읽는다. 순수 로직(안드로이드 API 없음, Windows 백엔드도 컴파일).
 *
 * - 제목 행을 찾고, 점수 열(숫자 칸이 대부분인 열 중 학번·이름·순위·번호 같은 열이 아닌 것)을 고른다.
 * - 열마다 인원·최저·Q1·중앙값·Q3·최고·평균·표준편차를 센다. 빈칸·결시 표시는 뺀다.
 * - 내 행은 학번(가려진 학번은 보이는 자리만)·이름으로 찾고, 후보가 정확히 하나일 때만 내 행으로 본다.
 * - 애매하면(점수 열을 못 고름, 인원이 [MIN_COUNT] 미만, 숫자가 아닌 값이 많음, 점수 열이 너무 많음) 아무것도 만들지 않는다.
 *
 * 다른 학생의 점수·학번은 이 객체 밖으로 내보내지 않는다. 결과는 집계([ScoreStatistics])와 내 점수·등수,
 * 그리고 후보가 여럿일 때 고르기용 식별 칸(파일에 적힌 가려진 학번·이름 칸 그대로)뿐이다.
 */
object GradeSheet {
    const val MIN_COUNT = 5
    const val MAX_COLUMNS = 8
    const val MAX_ROWS = 5000
    private const val EPS = 1e-9
    private const val HEADER_SCAN = 20

    /** 시트 하나를 행·열 문자열 격자로(빈 칸은 ""). xlsx는 [XlsxText.sheets], CSV는 [csv]. */
    data class Table(val name: String, val rows: List<List<String>>)

    /** 내 신원. [ids]는 eTL `sis_user_id`·`login_id`, 사용자가 넣은 학번. [name]은 eTL 이름(선택). */
    data class Identity(val ids: List<String> = emptyList(), val name: String? = null) {
        val isEmpty: Boolean get() = ids.none { normalizeId(it).length >= 4 } && name.isNullOrBlank()
    }

    /** 점수 열 하나의 집계. [key]는 [ScoreStatsParser.examKey]와 같은 체계(mid/final/quizN…, 합계는 total, 그 밖은 col:제목). */
    data class Column(val header: String, val key: String, val label: String, val points: Double?, val stats: ScoreStatistics)

    /** 후보 행 고르기용 식별 칸(가려진 학번·이름 칸 그대로). 점수는 담지 않는다. [row]는 시트 안 행 위치. */
    data class Candidate(val sheet: Int, val row: Int, val display: String)

    enum class MatchKind { FOUND, NOT_FOUND, AMBIGUOUS, NO_IDENTITY }

    /**
     * 한 파일의 결과. [columns]는 시트별 점수 열 집계(내 점수·등수가 있으면 [mine]에), [match]는 내 행 찾기 결과.
     * [confident]가 false면 저장하지 않는다([reason]은 디버그 로그용, 개인 정보 없음).
     */
    data class Result(
        val confident: Boolean,
        val sheets: List<SheetResult> = emptyList(),
        val match: MatchKind = MatchKind.NO_IDENTITY,
        val candidates: List<Candidate> = emptyList(),
        val reason: String? = null,
        /** 학번·이름 열이 있어 내 행을 찾아볼 수 있는 파일인가(없으면 물어봐도 소용없다). */
        val identifiable: Boolean = false,
        /** 파일에서 점수 표로 읽힌 시트 수(내 행을 찾으면 [sheets]는 내 시트 하나뿐이라, 저장 id가 찾기 전후로 같도록 따로 센다). */
        val sheetCount: Int = sheets.size,
    ) {
        val columns: List<Column> get() = sheets.flatMap { it.columns }
    }

    /** [mine]: 열 key → 내 점수(내 행이 이 시트에 있을 때만). */
    data class SheetResult(val index: Int, val name: String, val columns: List<Column>, val mine: Map<String, Double> = emptyMap())

    // ---- 입력 ------------------------------------------------------------------------------

    fun fromXlsx(sheets: List<XlsxText.Sheet>): List<Table> = sheets.map { s ->
        val width = (s.rows.flatMap { r -> r.cells.map { it.col } }.maxOrNull() ?: -1) + 1
        Table(s.name, s.rows.take(MAX_ROWS).map { r ->
            val line = MutableList(width.coerceAtMost(200)) { "" }
            r.cells.forEach { c -> if (c.col in line.indices) line[c.col] = c.text.trim() }
            line
        })
    }

    /** CSV 바이트 → 표 하나. UTF-8(BOM 포함)을 먼저, 안 되면 한국어 엑셀 기본(CP949/EUC-KR). 따옴표·쉼표·줄바꿈을 처리한다. */
    fun csv(bytes: ByteArray, name: String = "CSV"): Table {
        val text = decode(bytes).removePrefix("\uFEFF")
        val sep = if (text.lineSequence().take(5).sumOf { l -> l.count { it == '\t' } } > text.lineSequence().take(5).sumOf { l -> l.count { it == ',' } }) '\t' else ','
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length && rows.size < MAX_ROWS) {
            val ch = text[i]
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { cell.append('"'); i++ } else quoted = false
                } else cell.append(ch)
            } else when (ch) {
                '"' -> quoted = true
                sep -> { row += cell.toString().trim(); cell.clear() }
                '\r' -> {}
                '\n' -> { row += cell.toString().trim(); cell.clear(); rows += row; row = mutableListOf() }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString().trim(); rows += row }
        return Table(name, rows.filter { r -> r.any { it.isNotBlank() } })
    }

    private fun decode(bytes: ByteArray): String {
        val utf8 = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        runCatching { return utf8.decode(ByteBuffer.wrap(bytes)).toString() }
        for (name in listOf("x-windows-949", "MS949", "EUC-KR")) {
            val cs = runCatching { Charset.forName(name) }.getOrNull() ?: continue
            return String(bytes, cs)
        }
        return String(bytes, Charsets.ISO_8859_1)
    }

    // ---- 해석 ------------------------------------------------------------------------------

    private val ID_HEADER = Regex("학번|student\\s*(?:id|no|number)|\\bsid\\b|^id$|^\\s*학\\s*번", RegexOption.IGNORE_CASE)
    private val NAME_HEADER = Regex("^(?:이름|성명|name|student\\s*name|학생\\s*이름|성\\s*명)$", RegexOption.IGNORE_CASE)
    private val SKIP_HEADER = Regex(
        "순위|등수|석차|백분위|percentile|\\brank|번호|^no\\.?$|^#$|연번|순번|학년|분반|section|전화|학과|전공|소속|학점|등급|\\bgpa\\b|letter|비고|note|comment|코멘트|결시|출석|attendance|email|메일|이메일",
        RegexOption.IGNORE_CASE)
    private val TOTAL_HEADER = Regex("합계|총점|총\\s*합|^total|total\\s*score|^sum$|최종\\s*점수|final\\s*score|환산\\s*점수|^점수$|^score$", RegexOption.IGNORE_CASE)
    private val SCORE_WORD = Regex("점수|score|합계|총점|total|중간|기말|퀴즈|quiz|midterm|final|exam|시험|과제|hw|homework|assignment|lab|실습|project|프로젝트|report|레포트|보고서", RegexOption.IGNORE_CASE)
    private val ABSENT = Regex("^(?:결시|결석|미응시|미제출|불참|absent|abs|n/?a|na|-+|—|–|x|ㅡ|미채점|없음|0?\\s*\\(결시\\))$", RegexOption.IGNORE_CASE)
    private val SUMMARY_ROW = Regex("^(?:평균|최고|최저|최대|최소|표준\\s*편차|중앙값|합계|인원|average|avg|mean|max|min|maximum|minimum|std\\.?|stdev|median|total|count)\\b", RegexOption.IGNORE_CASE)
    private val POINTS = listOf(Regex("/\\s*(\\d+(?:\\.\\d+)?)\\s*(?:점)?\\s*\\)?\\s*$"), Regex("\\(\\s*(\\d+(?:\\.\\d+)?)\\s*점\\s*(?:만점)?\\s*\\)"),
        Regex("(\\d+(?:\\.\\d+)?)\\s*점\\s*만점"), Regex("out\\s+of\\s+(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE))
    private val NUMBER = Regex("^[+-]?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?\\s*(?:점)?$")
    private val MASK = setOf('*', '●', '○', '■', '□', '#', '?', 'x', 'X', '×', '_')

    internal fun normalizeId(s: String): String = s.filter { it.isDigit() || it in MASK }
    private fun number(s: String): Double? = s.trim().takeIf { NUMBER.matches(it) }?.replace(",", "")?.removeSuffix("점")?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }

    /** 파일 전체를 읽는다. [me]가 비어 있으면 분포만(내 행 찾기 없이) 만든다. */
    fun analyze(tables: List<Table>, me: Identity): Result {
        val parsed = tables.take(20).mapIndexedNotNull { i, t -> sheet(i, t) }
        if (parsed.isEmpty()) return Result(false, reason = "no-score-columns")
        if (parsed.sumOf { it.columns.size } == 0) return Result(false, reason = "no-score-columns")

        // 내 행: 모든 시트에서 후보를 모은다. 정확히 하나일 때만 내 행.
        val identifiable = parsed.any { it.idCol != null || it.nameCol != null }
        if (me.isEmpty) return Result(true, parsed.map { it.result(null) }, MatchKind.NO_IDENTITY, identifiable = identifiable)
        val hits = parsed.flatMap { p -> p.find(me).map { p to it } }
        return when (hits.size) {
            1 -> {
                val (sheet, row) = hits.single()
                // 분반별 시트라면 내가 있는 시트만 저장한다.
                Result(true, listOf(sheet.result(row)), MatchKind.FOUND, identifiable = true, sheetCount = parsed.size)
            }
            0 -> Result(true, parsed.map { it.result(null) }, if (identifiable) MatchKind.NOT_FOUND else MatchKind.NO_IDENTITY, identifiable = identifiable)
            else -> Result(true, parsed.map { it.result(null) }, MatchKind.AMBIGUOUS,
                hits.take(20).map { (p, r) -> Candidate(p.index, r, p.display(r)) }, identifiable = true)
        }
    }

    /** 사용자가 후보 중 하나([candidate])를 골랐을 때: 그 행의 점수로 내 점수·등수를 붙인다. */
    fun choose(tables: List<Table>, candidate: Candidate): Result {
        val parsed = tables.take(20).mapIndexedNotNull { i, t -> sheet(i, t) }
        val sheet = parsed.firstOrNull { it.index == candidate.sheet } ?: return Result(false, reason = "sheet-missing")
        if (candidate.row !in sheet.dataRows) return Result(false, reason = "row-missing")
        return Result(true, listOf(sheet.result(candidate.row)), MatchKind.FOUND, identifiable = true, sheetCount = parsed.size)
    }

    private class Parsed(
        val index: Int, val name: String, val rows: List<List<String>>, val dataRows: List<Int>,
        val idCol: Int?, val nameCol: Int?, val columns: List<Pair<Int, Column>>,
    ) {
        fun cell(r: Int, c: Int?) = if (c == null) "" else rows[r].getOrElse(c) { "" }

        fun find(me: Identity): List<Int> {
            val ids = me.ids.map(::normalizeId).filter { it.count(Char::isDigit) >= 4 }.distinct()
            val name = me.name?.filterNot(Char::isWhitespace)?.takeIf { it.length >= 2 }
            var cands = dataRows
            var used = false
            if (idCol != null && ids.isNotEmpty()) {
                cands = cands.filter { r -> ids.any { idMatches(cell(r, idCol), it) } }
                used = true
            }
            if (nameCol != null && name != null && (cands.size > 1 || !used)) {
                val byName = cands.filter { r -> nameMatches(cell(r, nameCol), name) }
                if (!used || byName.isNotEmpty()) cands = byName
                used = true
            }
            return if (used) cands else emptyList()
        }

        fun display(r: Int): String = listOf(cell(r, idCol), cell(r, nameCol)).filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { "${r + 1}번째 줄" }

        fun result(myRow: Int?): SheetResult {
            val mine = mutableMapOf<String, Double>()
            val cols = columns.map { (c, col) ->
                val my = myRow?.let { number(cell(it, c)) }
                if (my == null) col else {
                    mine[col.key] = my
                    val values = dataRows.mapNotNull { number(cell(it, c)) }
                    val above = values.count { it > my + EPS }
                    val ties = values.count { abs(it - my) <= EPS }
                    col.copy(stats = col.stats.copy(exact = ExactRank(my, above, ties)))
                }
            }
            return SheetResult(index, name, cols, mine)
        }
    }

    private fun sheet(index: Int, t: Table): Parsed? {
        val rows = t.rows
        if (rows.size < 2) return null
        val headerRow = (0 until minOf(HEADER_SCAN, rows.size)).firstOrNull { r -> isHeader(rows[r]) } ?: return null
        val header = rows[headerRow]
        val width = rows.maxOf { it.size }
        val idCol = header.indexOfFirst { ID_HEADER.containsMatchIn(it) }.takeIf { it >= 0 }
        val nameCol = header.indexOfFirst { NAME_HEADER.matches(it.trim()) }.takeIf { it >= 0 }
        val data = (headerRow + 1 until rows.size).filter { r ->
            val row = rows[r]
            val first = row.firstOrNull { it.isNotBlank() }.orEmpty()
            row.any { it.isNotBlank() } && !(SUMMARY_ROW.containsMatchIn(first) && (idCol == null || row.getOrElse(idCol) { "" }.count(Char::isDigit) < 4))
        }
        if (data.size < MIN_COUNT) return null
        val columns = mutableListOf<Pair<Int, Column>>()
        val used = mutableSetOf<String>()
        for (c in 0 until width) {
            if (c == idCol || c == nameCol) continue
            val h = header.getOrElse(c) { "" }.replace(Regex("\\s+"), " ").trim()
            if (h.isEmpty() || SKIP_HEADER.containsMatchIn(h)) continue
            val cells = data.map { rows[it].getOrElse(c) { "" }.trim() }.filter { it.isNotEmpty() }
            val values = cells.mapNotNull(::number)
            val other = cells.count { number(it) == null && !ABSENT.matches(it) }
            if (values.size < MIN_COUNT || other > cells.size * 0.1) continue
            // 학번처럼 보이는 열(8자리 이상 정수)은 점수가 아니다.
            if (values.count { it >= 1e7 } > values.size / 2) continue
            if (values.any { it < 0 }) continue
            val keyLabel = ScoreStatsParser.examKey(h)
            val key = keyLabel?.first ?: if (TOTAL_HEADER.containsMatchIn(h)) "total" else "col:" + h.lowercase().take(30)
            if (!used.add(key)) continue
            val label = keyLabel?.second ?: h.replace(Regex("\\s*[(/].*$"), "").trim().ifEmpty { h }.take(30)
            val points = POINTS.firstNotNullOfOrNull { it.find(h)?.groupValues?.get(1)?.toDoubleOrNull() }?.takeIf { p -> p > 0 && values.all { it <= p + EPS } }
            columns += c to Column(h, key, label, points, stats(values))
        }
        if (columns.isEmpty()) return null
        // 문항별 점수처럼 열이 많으면 이름이 분명한 열(시험 이름·합계)만 남기고, 그래도 많으면 포기한다.
        val kept = if (columns.size <= MAX_COLUMNS) columns else columns.filter { !it.second.key.startsWith("col:") }
        if (kept.isEmpty() || kept.size > MAX_COLUMNS) return null
        return Parsed(index, t.name, rows, data, idCol, nameCol, kept)
    }

    private fun isHeader(row: List<String>): Boolean {
        val texts = row.filter { it.isNotBlank() && number(it) == null }
        if (texts.size < 2) return false
        val idOrName = texts.any { ID_HEADER.containsMatchIn(it) || NAME_HEADER.matches(it.trim()) }
        val scores = texts.count { SCORE_WORD.containsMatchIn(it) || ScoreStatsParser.examKey(it) != null }
        return (idOrName && scores >= 1) || scores >= 2
    }

    /** 사분위는 엑셀 QUARTILE.INC(선형 보간)와 같은 방식. 표준편차는 모집단(n). */
    internal fun stats(values: List<Double>): ScoreStatistics {
        val v = values.sorted()
        val n = v.size
        fun q(p: Double): Double {
            val h = (n - 1) * p
            val lo = kotlin.math.floor(h).toInt()
            val hi = kotlin.math.ceil(h).toInt()
            return v[lo] + (h - lo) * (v[hi] - v[lo])
        }
        val mean = v.sum() / n
        val sd = sqrt(v.sumOf { (it - mean) * (it - mean) } / n)
        return ScoreStatistics(min = v.first(), max = v.last(), mean = round(mean), q1 = round(q(0.25)), median = round(q(0.5)),
            q3 = round(q(0.75)), stddev = round(sd).takeIf { it > 0 }, count = n)
    }

    private fun round(d: Double) = Math.round(d * 100) / 100.0

    /**
     * 파일 칸의 학번(가려졌을 수 있음)과 내 학번(숫자만)이 맞는가: 길이가 같고 보이는 숫자가 모두 같으며 보이는 숫자가 4개 이상.
     * 가림 없이 짧은 칸("학번 뒷자리" 열의 14748)은 내 학번 끝자리와 같으면 맞다(우연히 겹치지 않게 5자리 이상만).
     */
    internal fun idMatches(cellRaw: String, mine: String): Boolean {
        val cell = normalizeId(cellRaw)
        val me = mine.filter(Char::isDigit)
        if (cell.isEmpty() || me.isEmpty()) return false
        if (cell.count(Char::isDigit) < 4) return false
        if (cell.length < me.length && cell.none { it in MASK }) return cell.length >= 5 && me.endsWith(cell)
        if (cell.length != me.length) return false
        return cell.indices.all { i -> cell[i] in MASK || cell[i] == me[i] }
    }

    /** 이름 칸("홍*동" 같은 가림 포함)과 내 이름. 공백은 무시하고 길이가 같으며 보이는 글자가 모두 같고 2글자 이상 보일 때. */
    internal fun nameMatches(cellRaw: String, mine: String): Boolean {
        val cell = cellRaw.filterNot(Char::isWhitespace)
        if (cell.length != mine.length) return false
        val visible = cell.count { it !in MASK && it != 'O' && it != 'o' && it != '○' }
        if (visible < 2) return false
        return cell.indices.all { i -> cell[i] in MASK || cell[i] == 'O' || cell[i] == '○' || cell[i].equals(mine[i], ignoreCase = true) }
    }
}

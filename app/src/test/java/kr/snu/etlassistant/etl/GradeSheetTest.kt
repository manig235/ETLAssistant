package kr.snu.etlassistant.etl

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 모두 테스트에서 만든 가짜 데이터다(실제 성적 파일 아님). */
class GradeSheetTest {
    private val header = listOf("번호", "학번", "이름", "중간고사(/100)", "기말고사", "합계", "순위")
    private fun row(no: Int, id: String, name: String, mid: String, fin: String, total: String, rank: String) =
        listOf(no.toString(), id, name, mid, fin, total, rank)

    private fun table(): GradeSheet.Table = GradeSheet.Table("성적", listOf(
        listOf("2026-2 선형대수 성적"),
        header,
        row(1, "2023-1****", "김*수", "80", "70", "150", "3"),
        row(2, "2023-2****", "이*희", "90", "95", "185", "1"),
        row(3, "2024-1****", "박*준", "결시", "60", "60", "8"),
        row(4, "2023-1****", "최*아", "55", "65", "120", "6"),
        row(5, "2022-3****", "정*호", "70", "", "70", "7"),
        row(6, "2025-1****", "한*리", "85", "88", "173", "2"),
        row(7, "2024-3****", "오*민", "60", "72", "132", "5"),
        row(8, "2023-4****", "윤*서", "75", "68", "143", "4"),
        listOf("", "평균", "", "73.6", "74", "", ""),
    ))

    @Test fun findsHeaderAndScoreColumnsAndSkipsIdsRanksSummaries() {
        val r = GradeSheet.analyze(listOf(table()), GradeSheet.Identity())
        assertTrue(r.confident)
        assertEquals(GradeSheet.MatchKind.NO_IDENTITY, r.match)
        val cols = r.columns.associateBy { it.key }
        assertEquals(setOf("mid", "final", "total"), cols.keys)
        val mid = cols.getValue("mid")
        assertEquals(100.0, mid.points!!, 0.0)
        // 결시·빈칸은 빼고 7명. 요약 행(평균)은 들어가지 않는다.
        assertEquals(7, mid.stats.count)
        assertEquals(55.0, mid.stats.min!!, 0.0)
        assertEquals(90.0, mid.stats.max!!, 0.0)
        assertEquals(75.0, mid.stats.median!!, 0.0)
        assertEquals(65.0, mid.stats.q1!!, 0.0) // QUARTILE.INC
        assertEquals(82.5, mid.stats.q3!!, 0.0)
        assertEquals(7, cols.getValue("final").stats.count)
        assertEquals(8, cols.getValue("total").stats.count)
        assertNull(mid.stats.exact)
    }

    @Test fun maskedIdMatchesOnlyWhenUniqueAndNameBreaksTies() {
        // 2023-2****로 시작하는 사람은 한 명뿐.
        val one = GradeSheet.analyze(listOf(table()), GradeSheet.Identity(listOf("2023-21234")))
        assertEquals(GradeSheet.MatchKind.FOUND, one.match)
        val total = one.columns.single { it.key == "total" }
        assertEquals(ExactRank(185.0, 0, 1), total.stats.exact)
        assertEquals("8명 중 1등 · 상위 13%", ScoreStats.position(total.stats, 185.0)!!.label)
        assertEquals(mapOf("mid" to 90.0, "final" to 95.0, "total" to 185.0), one.sheets.single().mine)

        // 2023-1****는 둘(김*수, 최*아): 이름이 없으면 후보 둘, 식별 칸만 보인다.
        val two = GradeSheet.analyze(listOf(table()), GradeSheet.Identity(listOf("2023-15555")))
        assertEquals(GradeSheet.MatchKind.AMBIGUOUS, two.match)
        assertEquals(listOf("2023-1**** · 김*수", "2023-1**** · 최*아"), two.candidates.map { it.display })
        assertTrue(two.columns.all { it.stats.exact == null })
        assertFalse(two.candidates.any { c -> c.display.contains("80") || c.display.contains("150") })
        // 이름이 있으면 하나로 좁혀진다.
        val named = GradeSheet.analyze(listOf(table()), GradeSheet.Identity(listOf("2023-15555"), "최지아"))
        assertEquals(GradeSheet.MatchKind.FOUND, named.match)
        assertEquals(55.0, named.sheets.single().mine["mid"]!!, 0.0)
        // 고르기: 후보 행을 고르면 그 행으로 붙는다.
        val chosen = GradeSheet.choose(listOf(table()), two.candidates[0])
        assertEquals(150.0, chosen.sheets.single().mine["total"]!!, 0.0)
        assertEquals("8명 중 3등 · 상위 38%", ScoreStats.position(chosen.columns.single { it.key == "total" }.stats, 150.0)!!.label)
    }

    @Test fun notFoundKeepsDistributionOnly() {
        val r = GradeSheet.analyze(listOf(table()), GradeSheet.Identity(listOf("2019-99999")))
        assertTrue(r.confident)
        assertEquals(GradeSheet.MatchKind.NOT_FOUND, r.match)
        assertTrue(r.sheets.single().mine.isEmpty())
    }

    @Test fun tiesSayJointRank() {
        val t = GradeSheet.Table("s", listOf(listOf("학번", "점수"),
            listOf("20231", "50"), listOf("20232", "70"), listOf("20233", "70"), listOf("20234", "90"), listOf("20235", "30")))
        val r = GradeSheet.analyze(listOf(t), GradeSheet.Identity(listOf("20233")))
        val c = r.columns.single()
        assertEquals("total", c.key)
        assertEquals("5명 중 공동 2등 · 상위 40%", ScoreStats.position(c.stats, 70.0)!!.label)
        // 내 점수를 직접 고치면 정확한 등수 대신 어림으로 돌아간다.
        assertNotEquals(ScorePosition.Kind.EXACT, ScoreStats.position(c.stats, 71.0)!!.kind)
    }

    @Test fun rejectsAmbiguousFiles() {
        // 인원이 너무 적다.
        val few = GradeSheet.Table("s", listOf(listOf("학번", "점수"), listOf("1111", "1"), listOf("2222", "2")))
        assertFalse(GradeSheet.analyze(listOf(few), GradeSheet.Identity()).confident)
        // 숫자가 아닌 값이 많다.
        val text = GradeSheet.Table("s", listOf(listOf("학번", "점수")) + (1..8).map { listOf("2023$it", if (it % 2 == 0) "A+" else "B0") })
        assertFalse(GradeSheet.analyze(listOf(text), GradeSheet.Identity()).confident)
        // 제목 행이 없다.
        val noHeader = GradeSheet.Table("s", (1..8).map { listOf("2023$it", "$it") })
        assertFalse(GradeSheet.analyze(listOf(noHeader), GradeSheet.Identity()).confident)
        // 이름 없는 문항 열이 너무 많다.
        val items = GradeSheet.Table("s", listOf(listOf("학번") + (1..12).map { "${it}번 점수" }) + (1..8).map { r -> listOf("2023$r") + (1..12).map { "$r" } })
        assertFalse(GradeSheet.analyze(listOf(items), GradeSheet.Identity()).confident)
    }

    @Test fun csvWithQuotesAndCp949() {
        val text = "학번,이름,\"총점 (/50)\"\r\n" + (1..6).joinToString("\r\n") { "2023-0000$it,\"학생$it\",${it * 7}" } + "\r\n"
        val utf = GradeSheet.csv(("﻿" + text).toByteArray(Charsets.UTF_8))
        val r = GradeSheet.analyze(listOf(utf), GradeSheet.Identity(listOf("2023-00003")))
        assertEquals(GradeSheet.MatchKind.FOUND, r.match)
        val c = r.columns.single()
        assertEquals(50.0, c.points!!, 0.0)
        assertEquals(21.0, r.sheets.single().mine["total"]!!, 0.0)
        val cp949 = runCatching { charset("x-windows-949") }.getOrElse { charset("EUC-KR") }
        assertEquals(utf.rows, GradeSheet.csv(text.toByteArray(cp949)).rows)
    }

    @Test fun xlsxCellsKeepColumnsAcrossBlankCells() {
        val f = File.createTempFile("grades", ".xlsx")
        try {
            writeXlsx(f, listOf(
                listOf("A1" to "학번", "B1" to "이름", "D1" to "Midterm"),
                listOf("A2" to "20230001", "B2" to "가", "D2" to "10"),
                listOf("A3" to "20230002", "B3" to "나", "D3" to "20"),
                listOf("A4" to "20230003", "B4" to "다", "D4" to "30"),
                listOf("A5" to "20230004", "B5" to "라", "D5" to "40"),
                listOf("A6" to "20230005", "B6" to "마", "D6" to "50"),
            ))
            val sheets = XlsxText.sheets(f)
            assertEquals(3, sheets.single().rows[0].cells[2].col)
            val r = GradeSheet.analyze(GradeSheet.fromXlsx(sheets), GradeSheet.Identity(listOf("20230004")))
            assertEquals(GradeSheet.MatchKind.FOUND, r.match)
            assertEquals("mid", r.columns.single().key)
            assertEquals("5명 중 2등 · 상위 40%", ScoreStats.position(r.columns.single().stats, 40.0)!!.label)
        } finally { f.delete() }
    }

    @Test fun idAndNameMatching() {
        assertTrue(GradeSheet.idMatches("2023-1****", "2023-12345"))
        assertTrue(GradeSheet.idMatches("2023-12345", "202312345"))
        assertFalse(GradeSheet.idMatches("2023-1****", "2023-22345"))
        assertFalse(GradeSheet.idMatches("****-*****", "2023-12345")) // 보이는 숫자가 너무 적다
        assertFalse(GradeSheet.idMatches("2023-1***", "2023-12345")) // 길이가 다르다
        assertTrue(GradeSheet.idMatches("12345", "2023-12345")) // "학번 뒷자리" 열
        assertFalse(GradeSheet.idMatches("12346", "2023-12345"))
        assertFalse(GradeSheet.idMatches("2345", "2023-12345")) // 끝 4자리만으로는 우연히 겹칠 수 있다
        assertFalse(GradeSheet.idMatches("20231", "2023-12345")) // 앞자리는 끝자리가 아니다
        assertTrue(GradeSheet.nameMatches("홍*동", "홍길동"))
        assertTrue(GradeSheet.nameMatches("홍 길 동", "홍길동"))
        assertFalse(GradeSheet.nameMatches("**동", "홍길동"))
        assertFalse(GradeSheet.nameMatches("홍*", "홍길동"))
    }

    @Test fun storedExactRankRoundTrips() {
        val s = ScoreStatistics(min = 1.0, max = 9.0, count = 9, exact = ExactRank(5.0, 4, 1))
        val e = ScoreStatEntry("xlsx:1:ann:2:3:mid", ScoreSource.FILE, 1, "과목", null, "중간고사", s, 5.0, null, 0)
        val back = ScoreStats.fromJson(ScoreStats.toJson(ScoreStats.State(listOf(e)))).items.single()
        assertEquals(e, back)
        assertEquals("9명 중 5등 · 상위 56%", ScoreStats.position(back.stats, 5.0)!!.label)
    }

    @Test fun onlyRepeatableFailuresAreRetried() {
        assertTrue(GradeFiles.permanentFailure(EtlException("성적 파일이 너무 커요", "too-big")))
        assertTrue(GradeFiles.permanentFailure(EtlException("성적 파일 형식이 아니에요", "format")))
        // 연결·시간 초과·HTTP·권한·잠금·찾지 못함(종류 없음)·인증·그 밖의 예외는 다음 확인 때 다시 시도한다.
        for (kind in listOf("network", "timeout", "http-404", "http-429", "http-503", "forbidden", "error", "parse", "board-launch")) {
            assertFalse(kind, GradeFiles.permanentFailure(EtlException("실패", kind)))
        }
        assertFalse(GradeFiles.permanentFailure(EtlAuthException("토큰")))
        assertFalse(GradeFiles.permanentFailure(java.io.IOException("디스크")))
    }

    private fun writeXlsx(f: File, rows: List<List<Pair<String, String>>>) {
        val strings = rows.flatten().map { it.second }.filter { it.toDoubleOrNull() == null }.distinct()
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")
        val sheet = buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
            rows.forEachIndexed { i, r ->
                append("<row r=\"${i + 1}\">")
                r.forEach { (ref, v) ->
                    if (v.toDoubleOrNull() != null) append("<c r=\"$ref\"><v>$v</v></c>")
                    else append("<c r=\"$ref\" t=\"s\"><v>${strings.indexOf(v)}</v></c>")
                }
                append("</row>")
            }
            append("</sheetData></worksheet>")
        }
        ZipOutputStream(f.outputStream()).use { z ->
            fun put(name: String, body: String) { z.putNextEntry(ZipEntry(name)); z.write(body.toByteArray()); z.closeEntry() }
            put("xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="성적" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            put("xl/_rels/workbook.xml.rels", """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            put("xl/sharedStrings.xml", """<?xml version="1.0" encoding="UTF-8"?><sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""" + strings.joinToString("") { "<si><t>${esc(it)}</t></si>" } + "</sst>")
            put("xl/worksheets/sheet1.xml", sheet)
        }
    }
}

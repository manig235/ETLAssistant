package kr.snu.etlassistant.etl

import org.junit.Assert.*
import org.junit.Test
import kr.snu.etlassistant.etl.GradeUpload.Kind as K

/** 성적 파일 직접 올리기의 순수 부분. 모두 테스트에서 만든 가짜 데이터다. */
class GradeUploadTest {
    private val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0, 0, 0)
    private val pdf = "%PDF-1.7".toByteArray()
    private val text = "학번,점수".toByteArray()
    private val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

    @Test fun detectsByMagicThenMimeThenExtension() {
        assertEquals(K.XLSX, GradeUpload.detect(GradeUpload.XLSX_MIME, "성적.xlsx", zip))
        assertEquals(K.XLSX, GradeUpload.detect("application/octet-stream", "성적.XLSX", zip))
        assertEquals(K.XLSX, GradeUpload.detect(GradeUpload.XLSX_MIME, "성적", zip)) // 이름에 확장자가 없어도 MIME으로
        // 다른 zip(docx 등)은 폰에서 읽지 않는다.
        assertEquals(K.OTHER, GradeUpload.detect("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "성적.docx", zip))
        // 이름만 xlsx(옛 xls·HTML 등)는 엑셀로 보지 않는다.
        assertEquals(K.OTHER, GradeUpload.detect(GradeUpload.XLSX_MIME, "성적.xlsx", byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte())))
        assertEquals(K.PDF, GradeUpload.detect("application/pdf", "성적.pdf", pdf))
        assertEquals(K.PDF, GradeUpload.detect(null, "scan", pdf))
        assertEquals(K.OTHER, GradeUpload.detect("application/pdf", "가짜.pdf", text))
        assertEquals(K.IMAGE, GradeUpload.detect("image/jpeg", "IMG_0001.jpg", jpg))
        assertEquals(K.IMAGE, GradeUpload.detect("image/png", "캡처", jpg))
        assertEquals(K.IMAGE, GradeUpload.detect(null, "photo.HEIC", jpg))
        assertEquals(K.CSV, GradeUpload.detect("text/csv", "성적.csv", text))
        assertEquals(K.CSV, GradeUpload.detect("text/comma-separated-values", "성적.csv", text))
        // 일부 파일 앱은 CSV를 엑셀 MIME으로 준다: 확장자로.
        assertEquals(K.CSV, GradeUpload.detect("application/vnd.ms-excel", "성적.csv", text))
        assertEquals(K.CSV, GradeUpload.detect("text/plain; charset=utf-8", "성적.txt", text))
        // 확장자가 csv여도 바이너리(NUL)거나 비었으면 읽지 않는다.
        assertEquals(K.OTHER, GradeUpload.detect("text/csv", "성적.csv", byteArrayOf(1, 0, 2)))
        assertEquals(K.OTHER, GradeUpload.detect("text/csv", "빈.csv", ByteArray(0)))
        assertEquals(K.OTHER, GradeUpload.detect("application/vnd.ms-excel", "성적.xls", byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte())))
        assertTrue(K.XLSX.onDevice && K.CSV.onDevice)
        assertFalse(K.IMAGE.onDevice || K.PDF.onDevice || K.OTHER.onDevice)
        assertEquals("엑셀 파일이에요 · 폰에서 분석해요", K.XLSX.label)
        assertEquals("사진이에요 · AI로 분석해요", K.IMAGE.label)
        assertEquals("PDF예요 · AI로 분석해요", K.PDF.label)
    }

    @Test fun sameFileSameCourseSameId() {
        val h = "0123456789abcdef0123456789abcdef"
        assertEquals("upload:42:0123456789abcdef:mid", GradeUpload.entryId(42, h, 0, "mid"))
        assertEquals("upload:-3:0123456789abcdef:s1:total", GradeUpload.entryId(-3, h, 1, "total"))
        assertEquals("upload:x:0123456789abcdef:col:문항1", GradeUpload.entryId(null, h, 0, "col:문항1"))
        assertNotEquals(GradeUpload.entryId(42, h, 0, "mid"), GradeUpload.entryId(7, h, 0, "mid"))
    }

    @Test fun reuploadReplacesAndKeepsMyScoreWhenNotFoundThisTime() {
        val stats = ScoreStatistics(min = 10.0, max = 90.0, mean = 50.0, count = 8)
        fun e(id: String, my: Double?, exact: ExactRank? = null, pts: Double? = null) =
            ScoreStatEntry(id, ScoreSource.UPLOAD, 42, "기계공학개론", null, "중간고사", stats.copy(exact = exact), my, pts, 1L)
        val old = listOf(e("upload:42:aa:mid", 70.0, ExactRank(70.0, 2, 1), 100.0), e("upload:42:aa:final", null))
        val fresh = listOf(e("upload:42:aa:mid", null), e("upload:42:aa:final", null), e("upload:42:aa:total", 150.0))
        val out = GradeUpload.keepMine(fresh, old).associateBy { it.id }
        assertEquals(70.0, out.getValue("upload:42:aa:mid").myScore!!, 0.0)
        assertEquals(ExactRank(70.0, 2, 1), out.getValue("upload:42:aa:mid").stats.exact)
        assertEquals(100.0, out.getValue("upload:42:aa:mid").pointsPossible!!, 0.0)
        assertNull(out.getValue("upload:42:aa:final").myScore)
        assertEquals(150.0, out.getValue("upload:42:aa:total").myScore!!, 0.0)
        // 이번에 찾았으면 새 값이 이긴다.
        assertEquals(80.0, GradeUpload.keepMine(listOf(e("upload:42:aa:mid", 80.0)), old).single().myScore!!, 0.0)
    }

    @Test fun prefillNamesCourseAndId() {
        assertEquals("이 파일은 기계공학개론 성적이에요. 점수 분포(평균·최고·최저·사분위·인원)와 내 점수를 읽어서 성적 통계에 저장해 줘. (과목 ID -2)",
            GradeUpload.prefill("기계공학개론", -2))
        assertFalse(GradeUpload.prefill("물리", null).contains("과목 ID"))
    }

    @Test fun uploadSourceRoundTripsAndOldAppsFallBack() {
        assertEquals(ScoreSource.UPLOAD, ScoreSource.parse("upload"))
        assertEquals("직접 올린 파일", ScoreSource.UPLOAD.label)
        val e = ScoreStatEntry("upload:1:aa:mid", ScoreSource.UPLOAD, 1, "c", null, "중간고사", ScoreStatistics(mean = 1.0), null, null, 5L)
        assertEquals(listOf(e), ScoreStats.fromJson(ScoreStats.toJson(ScoreStats.State(listOf(e), emptySet()))).items)
    }

    /** 직접 올린 표 → 저장 항목: 과목·출처·id가 업로드 규칙을 따르고, 여러 시트에서 내 행을 찾아도 id가 찾기 전과 같다. */
    @Test fun entriesFromUploadedSheetKeepIdsAcrossResolve() {
        fun sheet(name: String, prefix: String) = GradeSheet.Table(name, listOf(listOf("학번", "중간고사")) +
            (1..6).map { listOf("$prefix$it", (40 + it * 5).toString()) })
        val tables = listOf(sheet("001반", "2026100"), sheet("002반", "2026200"))
        val src = GradeFileSource(-2, "기계공학개론", "upload", 0)
        val ref = GradeFileRef(0, "성적.xlsx")
        fun ids(r: GradeSheet.Result) = GradeFiles.entries(r, src, ref, emptyList(), 1L, ScoreSource.UPLOAD) { s, k -> GradeUpload.entryId(-2, "ab", s, k) }
        val before = ids(GradeSheet.analyze(tables, GradeSheet.Identity()))
        assertEquals(listOf("upload:-2:ab:mid", "upload:-2:ab:s1:mid"), before.map { it.id })
        assertTrue(before.all { it.source == ScoreSource.UPLOAD && it.courseId == -2L && it.sourceAnnouncementId == null })
        val found = GradeSheet.analyze(tables, GradeSheet.Identity(listOf("20262003")))
        assertEquals(GradeSheet.MatchKind.FOUND, found.match)
        assertEquals(2, found.sheetCount)
        val after = ids(found).single()
        assertEquals("upload:-2:ab:s1:mid", after.id)
        assertEquals(55.0, after.myScore!!, 0.0)
        assertEquals(after.title, before[1].title)
    }
}

package kr.snu.etlassistant.update

import kr.snu.etlassistant.update.UpdateLogic.ApkVerdict
import kr.snu.etlassistant.update.UpdateLogic.AutoBlocker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 앱 안 다운로드·설치(update/UpdateInstaller)의 판정 로직. */
class UpdateInstallLogicTest {

    private val apk = "https://github.com/manig235/ETLAssistant/releases/download/v0.4.5/youngmin-v0.4.5.apk"
    private val hex = "9a165a9a7cb8e0e967ab5c28b318cdc8e33e57af117adf19e59c5d869d474309"

    @Test fun checksumUrl() {
        assertEquals("$apk.sha256", UpdateLogic.checksumUrl(apk))
        assertTrue(UpdateLogic.isAllowedChecksumUrl("$apk.sha256"))
        assertNull(UpdateLogic.checksumUrl("https://example.com/youngmin-v0.4.5.apk"))
        assertNull(UpdateLogic.checksumUrl(null))
        assertFalse(UpdateLogic.isAllowedChecksumUrl("https://github.com/someone/else/releases/download/v0.4.5/youngmin-v0.4.5.apk.sha256"))
        assertFalse(UpdateLogic.isAllowedChecksumUrl(apk))
    }

    @Test fun assetRedirects() {
        assertTrue(UpdateLogic.isAllowedAssetRedirect(apk))
        assertTrue(UpdateLogic.isAllowedAssetRedirect(
            "https://release-assets.githubusercontent.com/github-production-release-asset/1464246579/a219ced6?sp=r&sig=abc%3D",
        ))
        assertTrue(UpdateLogic.isAllowedAssetRedirect("https://objects.githubusercontent.com/github-production-release-asset-2e65be/1/2?X=1"))
        assertFalse(UpdateLogic.isAllowedAssetRedirect("http://release-assets.githubusercontent.com/x")) // https만
        assertFalse(UpdateLogic.isAllowedAssetRedirect("https://release-assets.githubusercontent.com.evil.com/x"))
        assertFalse(UpdateLogic.isAllowedAssetRedirect("https://user@release-assets.githubusercontent.com/x"))
        assertFalse(UpdateLogic.isAllowedAssetRedirect("https://release-assets.githubusercontent.com:8443/x"))
        assertFalse(UpdateLogic.isAllowedAssetRedirect("https://example.com/youngmin-v0.4.5.apk"))
        assertFalse(UpdateLogic.isAllowedAssetRedirect("https://github.com/manig235/ETLAssistant/archive/main.zip"))
        assertFalse(UpdateLogic.isAllowedAssetRedirect("https://release-assets.githubusercontent.com/x\n"))
        assertFalse(UpdateLogic.isAllowedAssetRedirect(null))
    }

    @Test fun parseSha256() {
        assertEquals(hex, UpdateLogic.parseSha256("$hex  youngmin-v0.4.4.apk\n", "youngmin-v0.4.4.apk"))
        assertEquals(hex, UpdateLogic.parseSha256("${hex.uppercase()} *youngmin-v0.4.4.apk", "youngmin-v0.4.4.apk"))
        assertEquals(hex, UpdateLogic.parseSha256("\r\n$hex\r\n", "youngmin-v0.4.4.apk"))
        assertNull(UpdateLogic.parseSha256("$hex  youngmin.apk", "youngmin-v0.4.4.apk")) // 다른 파일의 체크섬
        assertNull(UpdateLogic.parseSha256(hex.dropLast(1), "youngmin-v0.4.4.apk"))
        assertNull(UpdateLogic.parseSha256(hex.dropLast(1) + "g", "youngmin-v0.4.4.apk"))
        assertNull(UpdateLogic.parseSha256("", "youngmin-v0.4.4.apk"))
        assertNull(UpdateLogic.parseSha256(null, "youngmin-v0.4.4.apk"))
        assertNull(UpdateLogic.parseSha256("<html>Not Found</html>", "youngmin-v0.4.4.apk"))
    }

    private fun verify(
        pkg: String? = "kr.snu.etlassistant.phase0",
        name: String? = "0.4.5",
        code: Long? = 34,
        lineage: Set<String>? = setOf("aa"),
        current: Set<String> = setOf("aa"),
        expectedVersion: String = "0.4.5",
    ) = UpdateLogic.verifyApk(
        expectedPackage = "kr.snu.etlassistant.phase0", expectedVersion = expectedVersion, currentVersionCode = 33,
        currentSigners = current, apkPackage = pkg, apkVersionName = name, apkVersionCode = code, apkSignerLineage = lineage,
    )

    @Test fun verifyApk() {
        assertEquals(ApkVerdict.OK, verify())
        assertEquals(ApkVerdict.OK, verify(expectedVersion = "v0.4.5"))
        assertEquals(ApkVerdict.OK, verify(lineage = setOf("old", "aa"))) // 키 순환: 이력에 지금 서명이 있으면 된다
        assertEquals(ApkVerdict.UNREADABLE, verify(pkg = null))
        assertEquals(ApkVerdict.UNREADABLE, verify(code = null))
        assertEquals(ApkVerdict.UNREADABLE, verify(lineage = null))
        assertEquals(ApkVerdict.WRONG_PACKAGE, verify(pkg = "io.github.manig235.youngmini"))
        assertEquals(ApkVerdict.NOT_NEWER, verify(code = 33))
        assertEquals(ApkVerdict.NOT_NEWER, verify(code = 20))
        assertEquals(ApkVerdict.WRONG_VERSION, verify(name = "0.4.6"))
        assertEquals(ApkVerdict.WRONG_VERSION, verify(name = null))
        assertEquals(ApkVerdict.WRONG_SIGNER, verify(lineage = setOf("bb")))
        assertEquals(ApkVerdict.WRONG_SIGNER, verify(lineage = emptySet()))
        assertEquals(ApkVerdict.WRONG_SIGNER, verify(current = emptySet()))
        assertEquals(ApkVerdict.WRONG_SIGNER, verify(current = setOf("aa", "cc"), lineage = setOf("aa")))
    }

    private fun gate(
        canInstall: Boolean = true,
        metered: Boolean = false,
        pct: Int? = 80,
        charging: Boolean = false,
        fg: Boolean = false,
        busy: Boolean = false,
    ) = UpdateLogic.autoBlocker(canInstall, metered, pct, charging, fg, busy)

    @Test fun autoBlocker() {
        assertNull(gate())
        assertNull(gate(pct = null))
        assertNull(gate(pct = 5, charging = true))
        assertEquals(AutoBlocker.NO_INSTALL_PERMISSION, gate(canInstall = false, metered = true))
        assertEquals(AutoBlocker.METERED, gate(metered = true, fg = true))
        assertEquals(AutoBlocker.BATTERY_LOW, gate(pct = 19))
        assertNull(gate(pct = 20))
        assertEquals(AutoBlocker.APP_IN_USE, gate(fg = true, busy = true))
        assertEquals(AutoBlocker.ASSISTANT_BUSY, gate(busy = true))
        assertEquals(AutoBlocker.QUIET_HOURS, UpdateLogic.autoBlocker(true, false, 80, false, false, false, quietNeedsConfirm = true))
        assertEquals(AutoBlocker.APP_IN_USE, UpdateLogic.autoBlocker(true, false, 80, false, true, false, quietNeedsConfirm = true))
    }

    @Test fun autoStopReason() {
        assertNull(UpdateLogic.autoStopReason(workStopped = false, checksEnabled = true, autoEnabled = true, metered = false))
        assertEquals("자동 업데이트 작업이 멈췄어요", UpdateLogic.autoStopReason(true, true, true, false))
        assertEquals("자동 업데이트를 껐어요", UpdateLogic.autoStopReason(false, true, false, false))
        assertEquals("자동 업데이트를 껐어요", UpdateLogic.autoStopReason(false, false, true, true))
        assertEquals(AutoBlocker.METERED.message, UpdateLogic.autoStopReason(false, true, true, true))
    }

    @Test fun progressText() {
        assertEquals("받는 중 45% (58MB / 130MB)", UpdateLogic.progressText(58_700_000, 130_432_021))
        assertEquals("받는 중 0% (0MB / 130MB)", UpdateLogic.progressText(0, 130_432_021))
        assertEquals("받는 중 100% (130MB / 130MB)", UpdateLogic.progressText(200_000_000, 130_432_021))
        assertEquals("받는 중 (12MB)", UpdateLogic.progressText(12_000_000, null))
    }
}

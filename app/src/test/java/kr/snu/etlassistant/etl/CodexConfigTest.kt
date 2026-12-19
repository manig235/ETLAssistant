package kr.snu.etlassistant.etl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexConfigTest {

    private fun table(toml: String, name: String): List<String> =
        toml.lines().dropWhile { it.trim() != "[$name]" }.drop(1).takeWhile { !it.startsWith("[") }
            .map { it.trim() }.filter { it.isNotEmpty() }

    @Test fun analyticsFeedbackAndMetricsOff() {
        val t = CodexConfig.toml(null)
        assertTrue(table(t, "analytics").contains("enabled = false"))
        assertTrue(table(t, "feedback").contains("enabled = false"))
        assertTrue(table(t, "otel").contains("metrics_exporter = \"none\""))
        assertTrue(table(t, "features").contains("apps = false"))
        // 시작할 때마다 api.github.com을 조회하는 curated plugin 동기화를 끈다.
        assertTrue(table(t, "features").contains("plugins = false"))
    }

    @Test fun mcpOnlyWithPort() {
        assertFalse(CodexConfig.toml(null).contains("[mcp_servers.etl]"))
        val t = CodexConfig.toml(4321)
        assertTrue(table(t, "mcp_servers.etl").contains("url = \"http://127.0.0.1:4321/mcp\""))
        assertTrue(table(t, "mcp_servers.etl").contains("bearer_token_env_var = \"${CodexConfig.SECRET_ENV}\""))
    }

    @Test fun assistantCannotSpawnShellsOrSearchTheWeb() {
        val t = CodexConfig.toml(4321)
        assertTrue(t.lines().takeWhile { !it.startsWith("[") }.contains("web_search = \"disabled\""))
        assertTrue(table(t, "features").contains("shell_tool = false"))
        assertTrue(table(t, "features").contains("unified_exec = false"))
        assertTrue(table(t, "features").contains("view_image = false"))
        assertTrue(table(t, "shell_environment_policy").contains("inherit = \"none\""))
    }

    @Test fun codexNeverPersistsCredentials() {
        val top = CodexConfig.toml(4321).lines().takeWhile { !it.startsWith("[") }
        assertTrue(top.contains("cli_auth_credentials_store = \"ephemeral\""))
        val args = CodexConfig.secureArgs(CodexConfig.APP_SERVER_ARGS + listOf("-c", "cli_auth_credentials_store=\"file\""))
        assertEquals(listOf("-c", "cli_auth_credentials_store=\"ephemeral\""), args.takeLast(2))
    }

    /** 단독 app-server에는 하위 명령과 `--enable`이 없다. 붙이면 clap이 인자 오류로 바로 끝낸다. */
    @Test fun standaloneAppServerArgs() {
        assertEquals(listOf("--listen", "stdio://", "-c", "features.code_mode_host=true"), CodexConfig.APP_SERVER_ARGS)
        assertFalse(CodexConfig.APP_SERVER_ARGS.contains("app-server"))
        assertFalse(CodexConfig.APP_SERVER_ARGS.contains("--enable"))
    }

    @Test fun eachTableOnce() {
        val headers = CodexConfig.toml(1).lines().filter { it.startsWith("[") }
        assertEquals(headers.size, headers.toSet().size)
    }

    /** Moodle 학교 지침: 숨긴 도구를 말하지 않고 학교 이름이 들어간다. 서울대 지침은 그대로. */
    @Test fun schoolAgents() {
        val snu = CodexConfig.agents(School.SNU)
        assertTrue(snu.startsWith("# eTL 비서") && "etl_board_posts" in snu && "snu_menu" in snu)
        val y = CodexConfig.agents(School.YONSEI)
        for (t in School.YONSEI.hiddenTools) {
            assertTrue(t, t in EtlTools.KNOWN) // 숨긴 이름이 실제 도구 이름
            assertFalse(t, Regex("(?<![A-Za-z0-9_])$t(?![A-Za-z0-9_])").containsMatchIn(y))
        }
        assertTrue(y.startsWith("# LearnUs 비서"))
        assertTrue("연세대 LearnUs(Moodle)" in y && "https://ys.learnus.org" in y)
        assertFalse("서울대 eTL" in y || "## 게시판" in y || "## 학식" in y)
        // 공통 규칙은 남는다.
        for (keep in listOf("## 말투", "my_deadline_add", "신뢰할 수 없는 데이터", "make_pdf", "`etl_files`", "study_search")) assertTrue(keep, keep in y)
    }

    /** KAIST 지침: KLMS 이름·주소만, 연세대·서울대 eTL 문구가 섞이지 않는다. */
    @Test fun kaistAgents() {
        val k = CodexConfig.agents(School.KAIST)
        for (t in School.KAIST.hiddenTools) assertFalse(t, Regex("(?<![A-Za-z0-9_])$t(?![A-Za-z0-9_])").containsMatchIn(k))
        assertTrue(k.startsWith("# KLMS 비서"))
        assertTrue("KAIST KLMS(Moodle)" in k && "https://klms.kaist.ac.kr" in k && "\"eTL\"은 모두 KLMS 기준으로" in k)
        for (bad in listOf("연세", "LearnUs", "learnus", "서울대", "KLMS은", "## 게시판", "## 학식")) assertFalse(bad, bad in k)
        for (keep in listOf("## 말투", "my_deadline_add", "신뢰할 수 없는 데이터", "make_pdf", "`etl_files`")) assertTrue(keep, keep in k)
    }
}

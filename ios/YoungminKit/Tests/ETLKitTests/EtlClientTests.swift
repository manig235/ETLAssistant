import Foundation
import Testing
@testable import ETLKit

struct EtlClientTests {

    @Test func xssiPrefixIsStripped() throws {
        let obj = try EtlClient.parseBody("while(1);{\"id\":1}", "/api/v1/x")
        #expect(try (obj as! JSONObject).getInt("id") == 1)
        let arr = try EtlClient.parseBody("  while(1);\n[{\"id\":1},{\"id\":2}]", "/api/v1/x")
        #expect((arr as! JSONArray).length() == 2)
        #expect(try (EtlClient.parseBody("{\"id\":3}", "/api/v1/x") as! JSONObject).getInt("id") == 3)
    }

    @Test func garbageBodyThrowsWithoutEchoingBody() {
        do {
            _ = try EtlClient.parseBody("<html>SECRET-ish</html>", "/api/v1/x")
            Issue.record("예외가 나야 한다")
        } catch let e as EtlException {
            #expect(e.message.contains("/api/v1/x"))
            #expect(!e.message.contains("SECRET"))
            #expect(e.kind == "parse")
        } catch {
            Issue.record("EtlException이 아님: \(error)")
        }
    }

    @Test func nextLinkParsing() {
        let h = "<https://myetl.snu.ac.kr/api/v1/courses?page=1&per_page=100>; rel=\"current\"," +
            "<https://myetl.snu.ac.kr/api/v1/courses?page=2&per_page=100>; rel=\"next\"," +
            "<https://myetl.snu.ac.kr/api/v1/courses?page=9&per_page=100>; rel=\"last\""
        #expect(EtlClient.nextLink(h) == "https://myetl.snu.ac.kr/api/v1/courses?page=2&per_page=100")
        #expect(EtlClient.nextLink("<https://x/y?page=1>; rel=\"current\", <https://x/y?page=3>; rel=\"last\"") == nil)
        #expect(EtlClient.nextLink(nil) == nil)
        #expect(EtlClient.nextLink("") == nil)
    }

    @Test func malformedTokenRejectedAndNotEchoed() throws {
        for bad in ["", "has space", "탈취", "a\nb"] {
            do {
                _ = try EtlClient(bad)
                Issue.record("accepted: \(bad)")
            } catch let e as EtlException {
                #expect(!e.message.contains(bad) || bad.isEmpty)
            }
        }
        _ = try EtlClient("abc~123-OK") // 정상 형식
    }

    @Test func onlyApiPathsAreRequested() async throws {
        let c = try EtlClient("tok-123")
        for bad in ["https://evil.example/api/v1/x", "/login", "api/v1/x", "/api/v2/x"] {
            do {
                _ = try await c.get(bad)
                Issue.record("accepted: \(bad)")
            } catch let e as EtlException {
                #expect(!e.message.contains("tok-123"))
            }
        }
    }

    @Test func permissionVersusTokenFor401() {
        // 권한 없음(토큰은 유효): 영어와 한국어 모두
        #expect(EtlClient.isPermissionDenied(#"{"status":"unauthorized","errors":[{"message":"user not authorized to perform that action"}]}"#))
        #expect(EtlClient.isPermissionDenied(#"{"errors":[{"message":"사용자에게 이 동작을 수행할 권한이 없음"}]}"#))
        // 토큰 문제
        #expect(!EtlClient.isPermissionDenied(#"{"errors":[{"message":"invalid access token."}]}"#))
        #expect(!EtlClient.isPermissionDenied(#"{"errors":[{"message":"유효하지 않은 액세스 토큰입니다"}]}"#))
        #expect(!EtlClient.isPermissionDenied(""))
        #expect(!EtlClient.isPermissionDenied("unauthorized"))
    }

    @Test func errorHintExtractsMessageOnly() {
        #expect(EtlClient.errorHint(#"{"errors":[{"message":"사용자에게 이 동작을 수행할 권한이 없음"}]}"#) ==
            " — 서버 메시지: 사용자에게 이 동작을 수행할 권한이 없음")
        #expect(EtlClient.errorHint("<html>x</html>") == "")
        #expect(EtlClient.errorHint("") == "")
    }

    @Test func errorHintsNeverReflectTokensOrSignedUrls() {
        for body in [
            #"{"message":"invalid token Bearer SECRET-ETL-TOKEN"}"#,
            #"{"message":"not authorized https://myetl.snu.ac.kr/files/1?verifier=SECRET"}"#,
            "SECRET-ETL-TOKEN https://storage.example/file?session_token=SECRET",
        ] {
            let hint = EtlClient.errorHint(body.lowercased())
            #expect(!hint.lowercased().contains("secret"))
            #expect(!hint.contains("https://"))
            #expect(!hint.contains("verifier="))
        }
    }

    @Test func originCheckUsesSchemeHostAndPortAndRejectsUserInfo() {
        #expect(EtlClient.sameOrigin("https://myetl.snu.ac.kr/api/v1/courses"))
        #expect(EtlClient.sameOrigin("https://MYETL.SNU.AC.KR:443/files/1"))
        for url in [
            "http://myetl.snu.ac.kr/api/v1/courses", "https://myetl.snu.ac.kr:8443/files/1",
            "https://myetl.snu.ac.kr.evil.example/files/1", "https://myetl.snu.ac.kr@evil.example/files/1",
            "https://attacker@myetl.snu.ac.kr/files/1", "https://evil.example/myetl.snu.ac.kr/files/1", "bad url",
        ] {
            #expect(!EtlClient.sameOrigin(url), "\(url)")
        }
    }

    @Test func pathOnlyDropsQuery() {
        #expect(EtlClient.pathOnly("https://myetl.snu.ac.kr/files/1/download?verifier=SECRET") == "/files/1/download")
        #expect(EtlClient.pathOnly("/api/v1/x?a=b") == "/api/v1/x")
    }

    // ---- 파일 이름(EtlFiles.fitName / storedName) -----------------------------

    @Test func fitNameKeepsExtensionWithinBytes() {
        let n = EtlDownloads.fitName("syllabus-" + String(repeating: "가", count: 100) + ".docx", maxBytes: 200)
        #expect(n.utf8.count <= 200)
        #expect(n.hasSuffix(".docx"))
        #expect(EtlDownloads.storedName(7, "a.pdf") == "7-a.pdf")
    }

    @Test func lockedFileIsNotDownloaded() async throws {
        let c = try EtlClient("tok-123")
        let meta = JSONObject().put("id", 5).put("locked_for_user", true).put("lock_explanation", "11/30에 열림").put("url", "https://myetl.snu.ac.kr/files/5/download")
        do {
            _ = try await EtlDownloads.saveAttachment(c, meta: meta, saveToUser: false, workspace: FileManager.default.temporaryDirectory)
            Issue.record("잠긴 파일을 받으면 안 된다")
        } catch let e as EtlException {
            #expect(e.message.contains("잠겨"))
        }
    }

    @Test func downloadRejectsNonEtlUrlsBeforeNetwork() async throws {
        let c = try EtlClient("tok-123")
        let dest = FileManager.default.temporaryDirectory.appendingPathComponent("etl-test-\(UUID().uuidString)")
        await #expect(throws: EtlException.self) { _ = try await c.download("https://evil.example/files/1", to: dest) }
        await #expect(throws: EtlException.self) { _ = try await c.download("http://myetl.snu.ac.kr/files/1", to: dest) }
    }

    // ---- 다운로드 401: 권한 없음과 토큰 문제를 본문으로 나눈다(JSON 조회와 같은 규칙, Android `rejectUnauthorized`) ----

    @Test func download401SplitsPermissionFromToken() async throws {
        let padding = String(repeating: "x", count: 70 * 1024) // MAX_ERROR_BODY(64KB)보다 길게
        let cases: [(body: String, forbidden: Bool)] = [
            (#"{"errors":[{"message":"사용자에게 이 동작을 수행할 권한이 없음"}]}"#, true),
            (#"{"status":"unauthorized","errors":[{"message":"user not authorized to perform that action"}]}"#, true),
            // 상한 뒤의 "token"은 보지 않는다(본문을 끝까지 받지 않고 앞부분으로 판정)
            (#"{"message":"not authorized"} "# + padding + " token", true),
            (#"{"errors":[{"message":"Invalid access token."}]}"#, false),
            (#"{"errors":[{"message":"유효하지 않은 액세스 토큰입니다"}]}"#, false),
            ("", false),
            ("<html>unauthorized</html>", false),
        ]
        for (body, forbidden) in cases {
            let host = "dl-\(UUID().uuidString.lowercased()).test"
            DownloadStubProtocol.register(host) { _ in (401, body) }
            let c = try EtlClient("tok-SECRET-123", origin: "https://\(host)")
            c.downloadProtocolClasses = [DownloadStubProtocol.self]
            let dest = FileManager.default.temporaryDirectory.appendingPathComponent("etl-401-\(UUID().uuidString)")
            var thrown: EtlException?
            do {
                _ = try await c.download("/files/7/download?verifier=SECRET-VERIFIER", to: dest)
                Issue.record("401인데 받아졌다: \(body.prefix(40))")
            } catch let e as EtlException {
                thrown = e
            }
            guard let e = thrown else { continue }
            let label = String(body.prefix(60))
            if forbidden {
                #expect(!(e is EtlAuthException), "\(label)")
                #expect(e.kind == "forbidden", "\(label)")
                #expect(e.message.contains("권한 없음(401)"), "\(label)")
            } else {
                #expect(e is EtlAuthException, "\(label)")
                #expect(e.kind == "auth", "\(label)")
                #expect(e.message.hasPrefix(EtlClient.AUTH_REJECTED), "\(label)")
            }
            #expect(e.message.contains("/files/7/download"))
            #expect(!e.message.contains("SECRET"))
            #expect(!FileManager.default.fileExists(atPath: dest.path))
        }
    }
}

/// 다운로드 시험용 URLProtocol(호스트별 처리기). 다운로드는 따로 세션을 만들어 `EtlClient.downloadProtocolClasses`로 끼운다.
final class DownloadStubProtocol: URLProtocol, @unchecked Sendable {
    typealias Handler = @Sendable (URLRequest) -> (Int, String)
    private static let lock = NSLock()
    nonisolated(unsafe) private static var handlers: [String: Handler] = [:]

    static func register(_ host: String, _ h: @escaping Handler) { lock.withLock { handlers[host] = h } }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        guard let h = DownloadStubProtocol.lock.withLock({ DownloadStubProtocol.handlers[request.url?.host ?? ""] }) else {
            client?.urlProtocol(self, didFailWithError: URLError(.notConnectedToInternet))
            return
        }
        let (code, body) = h(request)
        let resp = HTTPURLResponse(url: request.url!, statusCode: code, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: resp, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}

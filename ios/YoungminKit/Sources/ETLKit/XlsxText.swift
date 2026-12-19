import Foundation
#if canImport(FoundationXML)
import FoundationXML
#endif

/// xlsx의 저장된 셀 값만 읽는다(Kotlin `etl/XlsxText.kt`의 `sheets`). 수식·매크로·외부 링크는 실행하지 않는다.
/// 받은 파일은 신뢰할 수 없으므로 부분 하나(8MB)·전체(32MB)의 압축 해제 크기, 시트 수, 문자열 수에 상한을 두고
/// DTD·엔티티 선언이 있는 XML과 외부 참조는 거부한다. ZIP은 [ZipArchive]로 직접 읽는다.
public enum XlsxText {
    static let MAX_PART = 8 << 20
    static let MAX_TOTAL = 32 << 20
    static let MAX_SHEETS = 100
    static let MAX_STRINGS = 100_000

    /// 셀 하나. [col]은 0부터(A=0), [formula]는 수식 저장값인지.
    public struct Cell: Hashable, Sendable {
        public var ref: String
        public var col: Int
        public var text: String
        public var formula: Bool
    }
    /// 보이는 시트의 한 행(빈 셀 제외). [index]는 0부터.
    public struct Row: Hashable, Sendable {
        public var index: Int
        public var cells: [Cell]
    }
    public struct Sheet: Hashable, Sendable {
        public var name: String
        public var rows: [Row]
    }

    public static func isXlsx(_ name: String) -> Bool { name.substringAfterLast(".", "").lowercased() == "xlsx" }

    /// 파일 이름이 없어도 실제 xlsx 내용인지 본다.
    public static func hasWorkbook(_ data: Data) -> Bool { (try? ZipArchive(data: data))?.entry("xl/workbook.xml") != nil }
    public static func hasWorkbook(_ file: URL) -> Bool { (try? ZipArchive(contentsOf: file))?.entry("xl/workbook.xml") != nil }

    public static func sheets(_ file: URL) throws -> [Sheet] {
        let zip: ZipArchive
        do { zip = try ZipArchive(contentsOf: file) } catch { throw EtlException("엑셀 문서가 손상되었거나 지원하지 않는 형식입니다") }
        return try sheets(zip)
    }

    public static func sheets(_ data: Data) throws -> [Sheet] {
        let zip: ZipArchive
        do { zip = try ZipArchive(data: data) } catch { throw EtlException("엑셀 문서가 손상되었거나 지원하지 않는 형식입니다") }
        return try sheets(zip)
    }

    private static let UNSAFE = KRegex("<!DOCTYPE|<!ENTITY", .ignoreCase)
    private static let XML_DECL = KRegex(#"^\s*<\?xml[^>]*\?>"#)
    private static let COLUMN = KRegex("^([A-Za-z]{1,3})\\d*$")

    static func sheets(_ zip: ZipArchive) throws -> [Sheet] {
        var total = 0
        func xml(_ path: String) throws -> XNode {
            guard let entry = zip.entry(path) else { throw EtlException("엑셀 문서의 필수 부분이 없습니다") }
            if entry.uncompressedSize > MAX_PART { throw EtlException("엑셀 문서가 너무 큽니다") }
            let bytes: Data
            do {
                bytes = try zip.read(entry, maxBytes: MAX_PART)
            } catch ZipArchive.Failure.tooLarge {
                throw EtlException("엑셀 문서가 너무 큽니다")
            } catch {
                throw EtlException("엑셀 문서가 손상되었거나 지원하지 않는 형식입니다")
            }
            total += bytes.count
            if bytes.count > MAX_PART || total > MAX_TOTAL { throw EtlException("엑셀 문서가 너무 큽니다") }
            // 글로 바꿔 검사한 뒤 같은 글을 해석한다. UTF-16 문서도 DTD 검사를 피하지 못한다.
            var text: String
            if bytes.count >= 2 && ((bytes[bytes.startIndex] == 0xFF && bytes[bytes.startIndex + 1] == 0xFE) ||
                                    (bytes[bytes.startIndex] == 0xFE && bytes[bytes.startIndex + 1] == 0xFF)) {
                text = String(data: bytes, encoding: .utf16) ?? ""
            } else {
                text = String(decoding: bytes, as: UTF8.self)
            }
            if text.unicodeScalars.first == "\u{FEFF}" { text.unicodeScalars.removeFirst() }
            if text.unicodeScalars.contains("\u{0}") || UNSAFE.containsMatchIn(text) {
                throw EtlException("안전하지 않은 엑셀 XML을 거부했습니다")
            }
            // 선언의 인코딩(UTF-16 등)은 무시하고 UTF-8로 다시 넘긴다(위에서 이미 글로 바꿨다).
            return try XNode.parse(Data(XML_DECL.replace(text, "").utf8))
        }

        var result: [Sheet] = []
        let workbook = try xml("xl/workbook.xml")
        var rels: [String: String] = [:]
        for r in try xml("xl/_rels/workbook.xml.rels").elements("Relationship")
        where r.attr("TargetMode") != "External" && (r.attr("Type") ?? "").hasSuffix("/worksheet") {
            if let id = r.attr("Id"), let target = r.attr("Target") { rels[id] = target }
        }
        var strings: [String] = []
        if zip.entry("xl/sharedStrings.xml") != nil {
            let items = try xml("xl/sharedStrings.xml").elements("si")
            if items.count > MAX_STRINGS { throw EtlException("엑셀의 문자열이 너무 많습니다") }
            strings = items.map(richText)
        }
        let sheets = workbook.elements("sheet").filter { !["hidden", "veryHidden"].contains($0.attr("state") ?? "") }
        if sheets.count > MAX_SHEETS { throw EtlException("엑셀의 시트가 너무 많습니다") }
        for sheet in sheets {
            guard let relationId = sheet.localAttr("id"), let target = rels[relationId] else {
                throw EtlException("엑셀 시트 경로를 읽을 수 없습니다")
            }
            guard let path = resolve(target) else { throw EtlException("엑셀 시트 경로가 올바르지 않습니다") }
            var rows: [Row] = []
            for (i, row) in try xml(path).elements("row").enumerated() {
                let rowIndex = row.attr("r").flatMap { Int($0) }.map { $0 - 1 } ?? i
                var next = 0
                var cells: [Cell] = []
                for cell in row.elements("c") {
                    let value = cell.elements("v").first?.textContent ?? ""
                    let text: String
                    switch cell.attr("t") {
                    case "s":
                        guard let k = Int(value), k >= 0, k < strings.count else { throw EtlException("엑셀의 문자열 참조가 올바르지 않습니다") }
                        text = strings[k]
                    case "inlineStr": text = cell.elements("is").first.map(richText) ?? ""
                    case "b": text = value == "1" ? "TRUE" : "FALSE"
                    default: text = value
                    }
                    let ref = cell.attr("r") ?? ""
                    let col = column(ref) ?? next
                    next = col + 1
                    if !text.isEmpty { cells.append(Cell(ref: ref, col: col, text: text, formula: !cell.elements("f").isEmpty)) }
                }
                if !cells.isEmpty { rows.append(Row(index: rowIndex, cells: cells)) }
            }
            result.append(Sheet(name: sheet.attr("name") ?? "", rows: rows))
        }
        return result
    }

    /// 관계의 대상 경로(`worksheets/sheet1.xml`, `/xl/worksheets/sheet1.xml`)를 패키지 안 경로로. `xl/` 밖·절대 주소·쿼리는 nil.
    static func resolve(_ target: String) -> String? {
        if target.isEmpty || target.contains(":") || target.contains("?") || target.contains("#") || target.hasPrefix("//") { return nil }
        let decoded = target.removingPercentEncoding ?? target
        let joined = decoded.hasPrefix("/") ? String(decoded.dropFirst()) : "xl/" + decoded
        var parts: [String] = []
        for p in joined.split(separator: "/", omittingEmptySubsequences: false).map(String.init) {
            if p == "." || p.isEmpty { continue }
            if p == ".." {
                if parts.isEmpty { return nil }
                parts.removeLast()
            } else {
                parts.append(p)
            }
        }
        let path = parts.joined(separator: "/")
        return path.hasPrefix("xl/") ? path : nil
    }

    /// "AB12" → 27(A=0). 주소가 없거나 이상하면 nil.
    static func column(_ ref: String) -> Int? {
        guard let letters = COLUMN.find(ref.kTrim)?.groupValues[1] else { return nil }
        var acc = 0
        for u in letters.uppercased().unicodeScalars { acc = acc * 26 + Int(u.value) - 64 }
        return acc - 1
    }

    /// 발음 안내(rPh)는 실제 셀 글이 아니다.
    private static func richText(_ e: XNode) -> String {
        e.elements("t").filter { $0.parent?.name != "rPh" }.map(\.textContent).joined()
    }
}

/// 아주 작은 XML 트리(XMLParser로 만든다). 이름은 네임스페이스를 뗀 이름이다.
final class XNode {
    let name: String
    let attrs: [String: String]
    weak var parent: XNode?
    var children: [XNode] = []
    var text = ""

    init(_ name: String, _ attrs: [String: String]) {
        self.name = name
        self.attrs = attrs
    }

    /// 속성(접두어가 붙은 이름도 찾는다).
    func attr(_ k: String) -> String? { attrs[k] }

    /// 접두어와 상관없이 이름이 [local]인 속성(`r:id` → `id`). Kotlin `localName == "id"`.
    func localAttr(_ local: String) -> String? {
        if let v = attrs[local] { return v }
        return attrs.first { $0.key.hasSuffix(":" + local) }?.value
    }

    /// 자손 중 이름이 [local]인 요소(문서 순서). Kotlin `getElementsByTagNameNS("*", local)`.
    func elements(_ local: String) -> [XNode] {
        var out: [XNode] = []
        func walk(_ n: XNode) {
            for c in n.children {
                if c.name == local { out.append(c) }
                walk(c)
            }
        }
        walk(self)
        return out
    }

    var textContent: String { text + children.map(\.textContent).joined() }

    static func parse(_ data: Data) throws -> XNode {
        let delegate = Builder()
        let parser = XMLParser(data: data)
        parser.shouldProcessNamespaces = true
        parser.shouldResolveExternalEntities = false
        parser.delegate = delegate
        guard parser.parse(), !delegate.failed, let root = delegate.root.children.first else {
            throw EtlException("엑셀 문서가 손상되었거나 지원하지 않는 형식입니다")
        }
        return root
    }

    private final class Builder: NSObject, XMLParserDelegate {
        let root = XNode("#document", [:])
        lazy var current: XNode = root
        var failed = false

        func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?, qualifiedName qName: String?,
                    attributes attributeDict: [String: String] = [:]) {
            let local = elementName.split(separator: ":").last.map(String.init) ?? elementName
            let n = XNode(local, attributeDict)
            n.parent = current
            current.children.append(n)
            current = n
        }

        func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?, qualifiedName qName: String?) {
            if let p = current.parent { current = p }
        }

        func parser(_ parser: XMLParser, foundCharacters string: String) { current.text += string }

        func parser(_ parser: XMLParser, foundCDATA CDATABlock: Data) { current.text += String(decoding: CDATABlock, as: UTF8.self) }

        func parser(_ parser: XMLParser, resolveExternalEntityName name: String, systemID: String?) -> Data? {
            failed = true
            return nil
        }

        func parser(_ parser: XMLParser, parseErrorOccurred parseError: Error) { failed = true }
    }
}

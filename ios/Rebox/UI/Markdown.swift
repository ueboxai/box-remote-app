import SwiftUI
import UIKit

/// Block-level Markdown for replies: headings, paragraphs, lists, quotes, fenced code, tables and rules.
/// Inline syntax (bold, italics, code, links) goes through Foundation's Markdown parser.
enum MdBlock: Equatable {
    case heading(Int, String)
    case paragraph(String)
    case code(String?, String)
    case list([MdItem])
    case quote(String)
    case table([[String]])
    case rule
}

struct MdItem: Equatable {
    var marker: String
    var depth: Int
    var text: String
}

enum MarkdownParser {
    static func parse(_ text: String) -> [MdBlock] {
        let lines = text.replacingOccurrences(of: "\r\n", with: "\n").components(separatedBy: "\n")
        var blocks: [MdBlock] = []
        var paragraph: [String] = []
        var i = 0

        func flush() {
            if !paragraph.isEmpty {
                blocks.append(.paragraph(paragraph.joined(separator: "\n")))
                paragraph = []
            }
        }

        while i < lines.count {
            let line = lines[i]
            let trimmed = line.trimmingCharacters(in: .whitespaces)

            if trimmed.hasPrefix("```") || trimmed.hasPrefix("~~~") {
                flush()
                let fence = String(trimmed.prefix(3))
                let lang = trimmed.dropFirst(3).trimmingCharacters(in: .whitespaces)
                var body: [String] = []
                i += 1
                while i < lines.count, !lines[i].trimmingCharacters(in: .whitespaces).hasPrefix(fence) {
                    body.append(lines[i])
                    i += 1
                }
                blocks.append(.code(lang.isEmpty ? nil : lang, body.joined(separator: "\n")))
                i += 1
                continue
            }
            if trimmed.isEmpty {
                flush()
                i += 1
                continue
            }
            if let level = headingLevel(trimmed) {
                flush()
                blocks.append(.heading(level, String(trimmed.dropFirst(level)).trimmingCharacters(in: .whitespaces)))
                i += 1
                continue
            }
            if ["---", "***", "___"].contains(trimmed.replacingOccurrences(of: " ", with: "")) && paragraph.isEmpty {
                blocks.append(.rule)
                i += 1
                continue
            }
            if trimmed.hasPrefix(">") {
                flush()
                var quote: [String] = []
                while i < lines.count, lines[i].trimmingCharacters(in: .whitespaces).hasPrefix(">") {
                    quote.append(String(lines[i].trimmingCharacters(in: .whitespaces).dropFirst()).trimmingCharacters(in: .whitespaces))
                    i += 1
                }
                blocks.append(.quote(quote.joined(separator: "\n")))
                continue
            }
            if trimmed.hasPrefix("|"), i + 1 < lines.count, isTableDivider(lines[i + 1]) {
                flush()
                var rows = [cells(trimmed)]
                i += 2
                while i < lines.count, lines[i].trimmingCharacters(in: .whitespaces).hasPrefix("|") {
                    rows.append(cells(lines[i].trimmingCharacters(in: .whitespaces)))
                    i += 1
                }
                blocks.append(.table(rows))
                continue
            }
            if listItem(line) != nil {
                flush()
                var items: [MdItem] = []
                while i < lines.count {
                    if let item = listItem(lines[i]) {
                        items.append(item)
                    } else if !lines[i].trimmingCharacters(in: .whitespaces).isEmpty, lines[i].hasPrefix("  "), !items.isEmpty {
                        items[items.count - 1].text += "\n" + lines[i].trimmingCharacters(in: .whitespaces)
                    } else {
                        break
                    }
                    i += 1
                }
                blocks.append(.list(items))
                continue
            }
            paragraph.append(line)
            i += 1
        }
        flush()
        return blocks
    }

    private static func headingLevel(_ line: String) -> Int? {
        let hashes = line.prefix { $0 == "#" }.count
        guard (1...6).contains(hashes), line.dropFirst(hashes).first == " " else { return nil }
        return hashes
    }

    private static func isTableDivider(_ line: String) -> Bool {
        let t = line.trimmingCharacters(in: .whitespaces)
        return t.hasPrefix("|") && t.contains("-") && t.allSatisfy { "|:- ".contains($0) }
    }

    private static func cells(_ line: String) -> [String] {
        var t = Substring(line)
        if t.hasPrefix("|") { t = t.dropFirst() }
        if t.hasSuffix("|") { t = t.dropLast() }
        return t.split(separator: "|", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespaces) }
    }

    private static func listItem(_ line: String) -> MdItem? {
        let indent = line.prefix { $0 == " " || $0 == "\t" }.count
        let rest = line.dropFirst(indent)
        if let first = rest.first, "-*+".contains(first), rest.dropFirst().first == " " {
            return MdItem(marker: "•", depth: indent / 2, text: String(rest.dropFirst(2)))
        }
        let digits = rest.prefix { $0.isNumber }
        if !digits.isEmpty, digits.count <= 3 {
            let after = rest.dropFirst(digits.count)
            if let dot = after.first, dot == "." || dot == ")", after.dropFirst().first == " " {
                return MdItem(marker: digits + ".", depth: indent / 2, text: String(after.dropFirst(2)))
            }
        }
        return nil
    }

    static func inline(_ text: String) -> AttributedString {
        var out = (try? AttributedString(
            markdown: text,
            options: AttributedString.MarkdownParsingOptions(
                allowsExtendedAttributes: false,
                interpretedSyntax: .inlineOnlyPreservingWhitespace,
                failurePolicy: .returnPartiallyParsedIfPossible
            )
        )) ?? AttributedString(text)
        for run in out.runs {
            if run.inlinePresentationIntent?.contains(.code) == true {
                out[run.range].font = .system(size: 14, design: .monospaced)
                out[run.range].backgroundColor = Rb.raised
            }
            if run.link != nil {
                out[run.range].underlineStyle = .single
            }
        }
        return out
    }
}

struct MarkdownView: View {
    let blocks: [MdBlock]

    init(_ text: String) {
        blocks = MarkdownParser.parse(text)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ForEach(Array(blocks.enumerated()), id: \.offset) { _, block in
                BlockView(block: block)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .tint(Rb.text)
    }
}

private struct BlockView: View {
    let block: MdBlock

    var body: some View {
        switch block {
        case .heading(let level, let text):
            Text(MarkdownParser.inline(text))
                .font(.system(size: level <= 1 ? 20 : level == 2 ? 18 : 16, weight: .semibold))
                .foregroundStyle(Rb.text)
                .padding(.top, 4)
        case .paragraph(let text):
            Text(MarkdownParser.inline(text))
                .font(.rbBodyLarge)
                .foregroundStyle(Rb.text)
                .lineSpacing(4)
                .textSelection(.enabled)
        case .code(let lang, let body):
            CodeBlock(lang: lang, code: body)
        case .list(let items):
            VStack(alignment: .leading, spacing: 4) {
                ForEach(Array(items.enumerated()), id: \.offset) { _, item in
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text(item.marker)
                            .font(.rbBodyLarge)
                            .foregroundStyle(Rb.textMuted)
                            .frame(minWidth: 14, alignment: .trailing)
                        Text(MarkdownParser.inline(item.text))
                            .font(.rbBodyLarge)
                            .foregroundStyle(Rb.text)
                            .lineSpacing(4)
                    }
                    .padding(.leading, CGFloat(item.depth) * 18)
                }
            }
        case .quote(let text):
            Text(MarkdownParser.inline(text))
                .font(.rbBodyLarge)
                .foregroundStyle(Rb.textSecondary)
                .padding(.leading, 12)
                .overlay(alignment: .leading) {
                    Rectangle().fill(Rb.border).frame(width: 3)
                }
        case .table(let rows):
            ScrollView(.horizontal, showsIndicators: false) {
                Grid(alignment: .leading, horizontalSpacing: 16, verticalSpacing: 8) {
                    ForEach(Array(rows.enumerated()), id: \.offset) { index, row in
                        GridRow {
                            ForEach(Array(row.enumerated()), id: \.offset) { _, cell in
                                Text(MarkdownParser.inline(cell))
                                    .font(index == 0 ? .rbLabel : .rbBody)
                                    .foregroundStyle(index == 0 ? Rb.textSecondary : Rb.text)
                            }
                        }
                        if index == 0 {
                            Divider().overlay(Rb.border)
                        }
                    }
                }
                .padding(12)
            }
            .background(Rb.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        case .rule:
            Rectangle().fill(Rb.separator).frame(height: 1).padding(.vertical, 4)
        }
    }
}

private struct CodeBlock: View {
    let lang: String?
    let code: String
    @State private var copied = false

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(lang ?? "").font(.rbLabelSmall).foregroundStyle(Rb.textMuted)
                Spacer()
                Button {
                    UIPasteboard.general.string = code
                    copied = true
                } label: {
                    Image(systemName: copied ? "checkmark" : "doc.on.doc")
                        .font(.system(size: 13))
                        .foregroundStyle(Rb.textMuted)
                        .frame(width: 28, height: 28)
                }
                .accessibilityLabel(Text("Copy"))
                .task(id: copied) {
                    if copied {
                        try? await Task.sleep(for: .seconds(1.5))
                        copied = false
                    }
                }
            }
            ScrollView(.horizontal, showsIndicators: false) {
                Text(code)
                    .font(.rbCode)
                    .foregroundStyle(Rb.text)
                    .lineSpacing(3)
                    .textSelection(.enabled)
                    .fixedSize(horizontal: true, vertical: false)
            }
        }
        .padding(.leading, 14)
        .padding(.trailing, 6)
        .padding(.top, 6)
        .padding(.bottom, 12)
        .background(Rb.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}

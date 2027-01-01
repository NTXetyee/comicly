import Foundation

/// Messages the core writes, in the app's language. The core's are English; `core_messages.json` of a language has them
/// with their values as {0}, the same table Windows and Android use.
struct CoreMessages: Sendable {
    /// The app's own language; English has no table and needs none.
    static let current = CoreMessages(table: Bundle.main.url(forResource: "core_messages", withExtension: "json")
        .flatMap { try? Data(contentsOf: $0) }
        .flatMap { try? JSONDecoder().decode([String: String].self, from: $0) } ?? [:])

    private struct Message: Sendable {
        /// What is between the values.
        let parts: [String]
        /// Which value each gap holds.
        let numbers: [Int]
        let own: String
    }

    private let whole: [String: String]
    private let patterns: [Message]

    init(table: [String: String]) {
        whole = table.filter { !$0.key.contains("{") }
        patterns = table.filter { $0.key.contains("{") }.map { english, own in
            let (parts, numbers) = Self.split(english)
            return Message(parts: parts, numbers: numbers, own: own)
        }
        // The one that says most first: "Page {0} is missing" before "{0}: {1}".
        .sorted { ($0.parts.joined().count, $0.own) > ($1.parts.joined().count, $1.own) }
    }

    /// "Page {0} of {1}" → ["Page ", " of ", ""], [0, 1]
    private static func split(_ text: String) -> (parts: [String], numbers: [Int]) {
        var parts = [""], numbers: [Int] = [], rest = text[...]
        while let open = rest.firstIndex(of: "{"), let close = rest[open...].firstIndex(of: "}") {
            guard let number = Int(rest[rest.index(after: open)..<close]) else {
                parts[parts.count - 1] += rest[...close]
                rest = rest[rest.index(after: close)...]
                continue
            }
            parts[parts.count - 1] += rest[..<open]
            parts.append("")
            numbers.append(number)
            rest = rest[rest.index(after: close)...]
        }
        parts[parts.count - 1] += rest
        return (parts, numbers)
    }

    /// The values in a message (names, reasons) can be such messages themselves.
    func translate(_ message: String) -> String {
        if whole.isEmpty, patterns.isEmpty { return message }
        let text = message.hasSuffix(".") ? String(message.dropLast()) : message
        if let own = whole[message] ?? whole[text] ?? whole[text + "."] { return own }
        for pattern in patterns {
            guard let values = values(of: pattern, in: message) ?? values(of: pattern, in: text) else { continue }
            let (parts, numbers) = Self.split(pattern.own)
            return zip(parts, numbers.map { values[$0].map(translate) ?? "" } + [""]).map { $0 + $1 }.joined()
        }
        return message
    }

    private func values(of message: Message, in text: String) -> [Int: String]? {
        guard text.hasPrefix(message.parts[0]) else { return nil }
        var values: [Int: String] = [:], rest = text.dropFirst(message.parts[0].count)
        for (index, number) in message.numbers.enumerated() {
            let next = message.parts[index + 1]
            let end: Substring.Index
            if index == message.numbers.count - 1 {
                // The last value reaches as far as the text allows.
                guard rest.hasSuffix(next) else { return nil }
                end = rest.index(rest.endIndex, offsetBy: -next.count)
            } else {
                guard let found = rest.range(of: next) else { return nil }
                end = found.lowerBound
            }
            guard end > rest.startIndex else { return nil }
            values[number] = String(rest[..<end])
            rest = rest[rest.index(end, offsetBy: next.count)...]
        }
        return values
    }

    /// "Vol. 1 Ch. 12", as the core keeps chapters in the history.
    static func chapter(_ label: String) -> String {
        label.split(separator: " ", omittingEmptySubsequences: false).map(String.init).reduce(into: [String]()) { words, word in
            guard let last = words.last, word.first?.isNumber == true, last == "Vol." || last == "Ch." else { return words.append(word) }
            words[words.count - 1] = last == "Vol." ? String(localized: "Vol. \(word)") : String(localized: "Ch. \(word)")
        }.joined(separator: " ")
    }
}

/// A message of the core, in the app's language.
func coreText(_ message: String) -> String { CoreMessages.current.translate(message) }

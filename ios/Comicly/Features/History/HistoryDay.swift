import Foundation

/// History entries of one calendar day.
struct HistoryDay: Identifiable {
    let day: Date
    let entries: [HistoryEntry]

    var id: Date { day }

    var title: String {
        let calendar = Calendar.current
        if calendar.isDateInToday(day) { return String(localized: "Today") }
        if calendar.isDateInYesterday(day) { return String(localized: "Yesterday") }
        return day.formatted(.dateTime.weekday(.wide).day().month(.wide))
    }

    /// Groups entries (already newest first) by the day they were read.
    static func group(_ entries: [HistoryEntry], calendar: Calendar = .current) -> [HistoryDay] {
        var days: [HistoryDay] = []
        for entry in entries {
            let day = calendar.startOfDay(for: Date(timeIntervalSince1970: TimeInterval(entry.lastReadAt)))
            if let last = days.last, last.day == day {
                days[days.count - 1] = HistoryDay(day: day, entries: last.entries + [entry])
            } else {
                days.append(HistoryDay(day: day, entries: [entry]))
            }
        }
        return days
    }
}

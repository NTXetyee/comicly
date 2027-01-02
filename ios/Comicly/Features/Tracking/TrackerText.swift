import Foundation

/// "87", "8.5": no trailing zeros.
func scoreText(_ score: Double) -> String { score.formatted(.number.precision(.fractionLength(0...2)).grouping(.never)) }

/// "just now", "5 min ago", "3 h ago", then the date.
func agoText(_ date: Date, now: Date = Date()) -> String {
    let minutes = Int(now.timeIntervalSince(date) / 60)
    return switch minutes {
    case ..<1: String(localized: "just now")
    case ..<60: String(localized: "\(minutes) min ago")
    case ..<(24 * 60): String(localized: "\(minutes / 60) h ago")
    default: date.formatted(.dateTime.day().month(.abbreviated))
    }
}

/// The status as the core writes it into the log and the queue (AniList's words, or a tracker folder's key).
private func statusWord(_ raw: String) -> String {
    switch raw {
    case "CURRENT", "reading": TrackerStatus.reading.label
    case "PLANNING", "planning": TrackerStatus.planning.label
    case "COMPLETED", "completed": TrackerStatus.completed.label
    case "PAUSED", "on_hold": TrackerStatus.onHold.label
    case "DROPPED", "dropped": TrackerStatus.dropped.label
    case "REPEATING", "rereading": TrackerStatus.rereading.label
    default: raw
    }
}

private func named(_ title: String) -> String { title.isEmpty ? String(localized: "A title") : title }

extension SyncLogItem: @retroactive Identifiable {
    var headline: String {
        let name = named(title), tracker = tracker.displayName
        return switch kind {
        case .progressSent, .progressPulled: String(localized: "\(name) → Ch. \(value)")
        case .statusSent, .statusPulled: "\(name) → \(statusWord(value))"
        case .scoreSent: String(localized: "\(name) → score \(value)")
        case .created: String(localized: "\(name) added to \(tracker)")
        case .removed: String(localized: "\(name) removed from \(tracker)")
        case .added: String(localized: "\(name) added")
        case .removedOnTracker: String(localized: "\(name) removed on \(tracker)")
        }
    }

    func detail(now: Date = Date()) -> String {
        let tracker = tracker.displayName
        let what: String
        switch kind {
        case .progressSent:
            if let previous {
                let lowered = (Int(previous) ?? 0) > (Int(value) ?? 0)
                what = lowered ? String(localized: "Sent to \(tracker) · lowered from \(previous)") : String(localized: "Sent to \(tracker) · \(tracker) had \(previous)")
            } else {
                what = String(localized: "Sent to \(tracker)")
            }
        case .statusSent, .scoreSent, .created, .removed:
            what = String(localized: "Sent to \(tracker)")
        case .progressPulled:
            what = previous.map { String(localized: "Changed on \(tracker) · you were at Ch. \($0)") } ?? String(localized: "Changed on \(tracker)")
        case .statusPulled:
            what = previous.map { String(localized: "Changed on \(tracker) · was \(statusWord($0))") } ?? String(localized: "Changed on \(tracker)")
        case .added:
            what = String(localized: "From \(tracker) · \(statusWord(value))")
        case .removedOnTracker:
            what = String(localized: "Kept in your library and flagged")
        }
        let when = agoText(Date(timeIntervalSince1970: TimeInterval(at)), now: now)
        return [what, when, undone ? String(localized: "undone") : nil].compactMap { $0 }.joined(separator: " · ")
    }

    /// A change that went out to the tracker.
    var wasSent: Bool {
        switch kind {
        case .progressSent, .statusSent, .scoreSent, .created, .removed: true
        default: false
        }
    }
}

extension SyncQueueItem: @retroactive Identifiable {
    /// What a waiting change will do.
    var headline: String {
        let name = named(title)
        return switch kind {
        case .progress: String(localized: "\(name) → Ch. \(value)")
        case .status: "\(name) → \(statusWord(value))"
        case .score: String(localized: "\(name) → score \(value)")
        case .remove: String(localized: "\(name): remove from \(tracker.displayName)")
        }
    }
}

extension TrackedTitle: @retroactive Identifiable {
    public var id: Int64 { mediaId }
}

extension SyncState {
    /// "Synced at 21:41: 2 new, 3 sent."
    func summary(_ tracker: Tracker) -> String? {
        guard let result, let finishedAt else { return nil }
        let time = finishedAt.formatted(date: .omitted, time: .shortened)
        let parts = [
            result.added > 0 ? String(localized: "\(result.added) new") : nil,
            result.updated > 0 ? String(localized: "\(result.updated) updated") : nil,
            result.sent > 0 ? String(localized: "\(result.sent) sent") : nil,
            result.flagged > 0 ? String(localized: "\(result.flagged) removed on \(tracker.displayName)") : nil,
            result.queued > 0 ? result.queueError.map { String(localized: "\(result.queued) waiting: \($0)") } ?? String(localized: "\(result.queued) waiting") : nil,
        ].compactMap { $0 }
        return parts.isEmpty ? String(localized: "Synced at \(time). Everything matches.") : String(localized: "Synced at \(time): \(parts.joined(separator: ", ")).")
    }
}

import Foundation

/// "12 titles, 3 folders": only what there is some of.
private func counts(titles: UInt32 = 0, folders: UInt32, read: UInt32) -> String {
    [
        titles > 0 ? plural(titles, String(localized: "1 title"), String(localized: "\(titles.formatted()) titles")) : nil,
        folders > 0 ? plural(folders, String(localized: "1 folder"), String(localized: "\(folders.formatted()) folders")) : nil,
        read > 0 ? plural(read, String(localized: "1 read chapter"), String(localized: "\(read.formatted()) read chapters")) : nil,
    ].compactMap { $0 }.joined(separator: ", ")
}

/// At most eight names, then how many more.
private func listed(_ names: [String]) -> String {
    names.count <= 8 ? names.joined(separator: ", ") : String(localized: "\(names.prefix(8).joined(separator: ", ")) and \((names.count - 8).formatted()) more")
}

extension BackupSummary {
    /// "Mihon or Tachiyomi backup from December 28, 2026".
    var title: String {
        let name = switch app {
        case .comicly: "Comicly"
        case .mihon: String(localized: "Mihon or Tachiyomi")
        case .aidoku: "Aidoku"
        case .paperback: "Paperback"
        }
        guard let createdAt else { return String(localized: "\(name) backup") }
        let day = Date(timeIntervalSince1970: TimeInterval(createdAt)).formatted(date: .long, time: .omitted)
        return String(localized: "\(name) backup from \(day)")
    }

    /// What importing the file would do, one line each.
    func lines(installedSources: Int) -> [String] {
        var lines: [String] = []
        if titles == 0 {
            lines.append(String(localized: "There are no library titles in it."))
        } else {
            lines.append("\(counts(titles: titles, folders: folders, read: readChapters)).")
            let known = titles - min(newTitles, titles)
            if known == titles {
                lines[0] += " " + String(localized: "All of them are in your library already: only their reading is added.")
            } else if known > 0 {
                lines[0] += " " + plural(known, String(localized: "1 of them is in your library already."), String(localized: "\(known.formatted()) of them are in your library already."))
            }
        }
        if !sourceListsAdded.isEmpty {
            let lists = sourceListsAdded.joined(separator: ", ")
            lines.append(sourceListsAdded.count == 1 ? String(localized: "Adds the source list \(lists)") : String(localized: "Adds these source lists: \(lists)"))
        }
        if !sourcesAdded.isEmpty { lines.append(String(localized: "Installs \(listed(sourcesAdded)).")) }
        if titlesToMatch > 0 {
            let (n, from) = (titlesToMatch.formatted(), listed(sourcesMissing))
            lines.append(installedSources == 0
                ? plural(titlesToMatch,
                         String(localized: "1 title is from a source you don’t have here: \(from). You have no sources yet, so it comes in marked “Needs a source”. Add sources first and Comicly looks there."),
                         String(localized: "\(n) titles are from sources you don’t have here: \(from). You have no sources yet, so they come in marked “Needs a source”. Add sources first and Comicly looks there."))
                : plural(titlesToMatch,
                         String(localized: "1 title is from a source you don’t have here: \(from). Comicly looks for it in the sources you have; if it isn’t there, it comes in marked “Needs a source”."),
                         String(localized: "\(n) titles are from sources you don’t have here: \(from). Comicly looks for them in the sources you have; the rest come in marked “Needs a source”.")))
        }
        return lines
    }
}

extension ImportResult {
    var title: String { cancelled ? String(localized: "Imported; the search for sources was stopped") : String(localized: "Imported") }

    /// What the import did, one line each; what didn't work is in `problems`.
    var lines: [String] {
        let new = added == 0 ? String(localized: "No new titles in your library") : plural(added, String(localized: "1 new title in your library"), String(localized: "\(added.formatted()) new titles in your library"))
        var lines = [
            added == 0 && alreadyThere == 0 ? String(localized: "There were no titles to add.")
                : alreadyThere == 0 ? "\(new)."
                : plural(alreadyThere, String(localized: "\(new), 1 was there already."), String(localized: "\(new), \(alreadyThere.formatted()) were there already.")),
        ]
        if foldersAdded > 0 || chaptersRead > 0 { lines.append(String(localized: "Added \(counts(folders: foldersAdded, read: chaptersRead)).")) }
        if !sourcesAdded.isEmpty { lines.append(String(localized: "Installed \(listed(sourcesAdded)).")) }
        if matched > 0 { lines.append(plural(matched, String(localized: "1 title found in your sources."), String(localized: "\(matched.formatted()) titles found in your sources."))) }
        if !needSource.isEmpty { lines.append(plural(needSource.count, String(localized: "1 title still needs a source."), String(localized: "\(needSource.count.formatted()) titles still need a source."))) }
        return lines
    }
}

/// After Send: how many went, and why the others are still listed.
func sentText(sent: Int, left: Int, tracker: String) -> String {
    [
        sent > 0 ? plural(sent, String(localized: "1 title sent."), String(localized: "\(sent.formatted()) titles sent.")) : nil,
        left > 0 ? plural(left,
                          String(localized: "Comicly isn’t sure which title on \(tracker) this one is: there may be several with its name, or none. Open it and choose under Tracking."),
                          String(localized: "Comicly isn’t sure which titles on \(tracker) these are: there may be several with the same name, or none. Open each and choose under Tracking.")) : nil,
    ].compactMap { $0 }.joined(separator: " ")
}

import Foundation
import Observation
import UserNotifications

/// Comicly's notifications: new chapters, and downloads that finished while the app was away.
@MainActor
@Observable
final class Notifications: NSObject, UNUserNotificationCenterDelegate {
    enum Kind: String {
        case newChapters, downloads
        var tab: AppTab { self == .newChapters ? .updates : .downloads }
    }

    /// A tapped notification, for the app to open its page.
    var opened: Kind?

    override init() {
        super.init()
        UNUserNotificationCenter.current().delegate = self
    }

    /// Asked for when there is a reason: the first download, or "New chapter notifications". The system asks once.
    @discardableResult
    func ask() async -> Bool {
        (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])) ?? false
    }

    func post(_ kind: Kind, title: String, text: String) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = text
        // One of each kind at most: a newer one takes the older one's place.
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: kind.rawValue, content: content, trigger: nil))
    }

    // The system calls both on the main thread and wants its answer there; the async versions would answer from another one.
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse, withCompletionHandler completionHandler: @escaping () -> Void) {
        let kind = Kind(rawValue: response.notification.request.identifier)
        MainActor.assumeIsolated { opened = kind }
        completionHandler()
    }

    /// In front, the app itself shows what happened.
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification, withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([])
    }
}

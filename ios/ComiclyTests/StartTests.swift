import Foundation
import Testing
import UIKit
@testable import Comicly

@MainActor
struct StartTests {
    /// Another app opens a PDF with Comicly while it isn't running: the file is there before `start()` is through.
    @Test func aPDFOpensBeforeTheAppHasStarted() async throws {
        let services = AppServices(client: try CoreClient.inMemory(), isTesting: true, trackers: FakeTrackerService())
        let file = temporaryFolder().appendingPathComponent("Early Tide v01.pdf")
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 100, height: 150)).pdfData { context in
            context.beginPage()
            context.beginPage()
        }.write(to: file)
        await services.ownFiles.add([file])
        #expect(services.ownFiles.problems.isEmpty && services.ownFiles.errorMessage == nil)
        #expect(try await services.client.library(folderID: nil).map(\.name) == ["Early Tide"])
    }
}

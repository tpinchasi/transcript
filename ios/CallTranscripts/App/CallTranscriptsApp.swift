import SwiftUI

@main
struct CallTranscriptsApp: App {
    @StateObject private var library = Library()

    var body: some Scene {
        WindowGroup {
            HomeView()
                .environmentObject(library)
                // A recording shared from Notes (Share → Call Transcripts) or
                // opened from Files arrives here.
                .onOpenURL { library.importFile($0) }
                #if DEBUG
                // Testing in the Simulator: `simctl launch … -import /path/to/call.m4a`.
                .task {
                    let args = ProcessInfo.processInfo.arguments
                    if let i = args.firstIndex(of: "-import"), i + 1 < args.count {
                        library.importFile(URL(fileURLWithPath: args[i + 1]))
                    }
                }
                #endif
        }
    }
}

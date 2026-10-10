import SwiftUI
import UniformTypeIdentifiers

struct HomeView: View {
    @EnvironmentObject var library: Library
    @State private var importing = false
    @State private var showSettings = false
    @State private var path: [UUID] = []

    var body: some View {
        NavigationStack(path: $path) {
            Group {
                if library.calls.isEmpty {
                    ContentUnavailableView {
                        Label("No calls yet", systemImage: "phone.badge.waveform")
                    } description: {
                        Text("Record a call (the record button during a call), then in Notes open the recording, " +
                             "tap Share and choose Call Transcripts. Or tap + to pick a recording from Files.")
                    }
                } else {
                    List {
                        ForEach(library.calls) { call in
                            NavigationLink(value: call.id) { CallRow(call: call) }
                        }
                        .onDelete { $0.map { library.calls[$0] }.forEach(library.delete) }
                    }
                }
            }
            .navigationTitle("Call transcripts")
            .navigationDestination(for: UUID.self) { id in
                if let call = library.calls.first(where: { $0.id == id }) { CallView(call: call) }
            }
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button { showSettings = true } label: { Image(systemName: "gearshape") }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button { importing = true } label: { Image(systemName: "plus") }
                }
            }
            .fileImporter(isPresented: $importing, allowedContentTypes: [.audio], allowsMultipleSelection: true) { result in
                if case let .success(urls) = result { urls.forEach(library.importFile) }
            }
            .sheet(isPresented: $showSettings) { SettingsView() }
            #if DEBUG
            // Testing in the Simulator: `simctl launch … -openNewest`.
            .onAppear {
                if ProcessInfo.processInfo.arguments.contains("-openNewest"), let first = library.calls.first {
                    path = [first.id]
                }
            }
            #endif
        }
    }
}

struct CallRow: View {
    @EnvironmentObject var library: Library
    let call: Call

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(call.title).font(.headline).lineLimit(1)
            HStack {
                Text(call.date, format: .dateTime.day().month().year().hour().minute())
                if let d = call.duration { Text("· " + formatTime(d)) }
            }
            .font(.caption).foregroundStyle(.secondary)
            if let p = library.progress[call.id] {
                ProgressView(value: p.fraction) { Text(p.stage).font(.caption) }
            } else if let error = call.error {
                Text(error).font(.caption).foregroundStyle(.red).lineLimit(2)
            }
        }
    }
}

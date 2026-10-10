import SwiftUI

struct SettingsView: View {
    @Environment(\.dismiss) private var dismiss
    @State private var settings = AppSettings.load()
    @StateObject private var downloader = ModelDownloader()
    @State private var haveModel = ModelFiles.summaryModel() != nil

    var body: some View {
        NavigationStack {
            Form {
                Section("Summaries") {
                    Toggle("Summarize each call", isOn: $settings.summaries)
                    if haveModel {
                        LabeledContent("Gemma 4 E4B", value: "Downloaded")
                        Button("Delete model (4.9GB)", role: .destructive) {
                            if let url = ModelFiles.summaryModel() { try? FileManager.default.removeItem(at: url) }
                            haveModel = false
                        }
                    } else if let f = downloader.fraction {
                        ProgressView(value: f) { Text("Downloading Gemma 4 E4B… \(Int(f * 100))%") }
                    } else {
                        Button("Download summary model (4.9GB)") { downloader.start() }
                        Text("Summaries are written on the phone; nothing is sent anywhere.").font(.caption).foregroundStyle(.secondary)
                    }
                    if let e = downloader.error { Text(e).foregroundStyle(.red).font(.caption) }
                }
                Section("Language") {
                    Picker("Language", selection: $settings.language) {
                        Text("Hebrew").tag(String?.some("he"))
                        Text("English").tag(String?.some("en"))
                        Text("Auto-detect").tag(String?.none)
                    }
                    .pickerStyle(.segmented)
                }
                Section("Speakers") {
                    Picker("Speakers", selection: $settings.speakers) {
                        Text("2").tag(2); Text("3").tag(3); Text("4").tag(4); Text("Auto").tag(-1); Text("Off").tag(0)
                    }
                    .pickerStyle(.segmented)
                }
            }
            .navigationTitle("Settings")
            .toolbar { Button("Done") { settings.save(); dismiss() } }
            .onChange(of: downloader.fraction) { _, f in if f == nil { haveModel = ModelFiles.summaryModel() != nil } }
        }
    }
}

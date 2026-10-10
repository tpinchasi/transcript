import AVFoundation
import SwiftUI

/// One call: the recording side by side with its speaker-labelled
/// transcript (tap a line to play from there), plus the summary.
struct CallView: View {
    @EnvironmentObject var library: Library
    let call: Call

    @StateObject private var player = Player()
    @State private var renaming: Int?
    @State private var newName = ""

    private var transcript: Transcript? { _ = library.revision; return library.transcript(call) }

    var body: some View {
        let t = transcript
        VStack(spacing: 0) {
            playerBar(duration: t?.duration ?? call.duration ?? 0)
            Divider()
            if let t {
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 14) {
                            summaryCard(t)
                            legend(t)
                            ForEach(Array(turns(t).enumerated()), id: \.offset) { _, turn in
                                TurnView(transcript: t, turn: turn, current: player.currentIndex(in: t)) { player.seek(to: $0) }
                                    .id(turn.first)
                            }
                        }
                        .padding()
                        .environment(\.layoutDirection, isHebrew(t.segments.map(\.text).joined(separator: " ")) ? .rightToLeft : .leftToRight)
                    }
                    .onChange(of: player.currentIndex(in: t)) { _, i in
                        if let i, player.playing, let turn = turns(t).last(where: { $0.first <= i }) {
                            withAnimation { proxy.scrollTo(turn.first, anchor: .center) }
                        }
                    }
                }
            } else if let p = library.progress[call.id] {
                Spacer()
                ProgressView(value: p.fraction) { Text(p.stage) }.padding()
                Spacer()
            } else {
                ContentUnavailableView {
                    Label("Not transcribed", systemImage: "waveform")
                } description: {
                    Text(call.error ?? "")
                } actions: {
                    Button("Transcribe") { library.enqueue(call) }.buttonStyle(.borderedProminent)
                }
            }
        }
        .navigationTitle(call.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let t {
                ShareLink(item: t.text) { Image(systemName: "square.and.arrow.up") }
            }
        }
        .onAppear { player.load(library.audioURL(call)) }
        .onDisappear { player.stop() }
        .alert("Rename speaker", isPresented: Binding(get: { renaming != nil }, set: { if !$0 { renaming = nil } })) {
            TextField("Name", text: $newName)
            Button("Save") {
                if let i = renaming, var t = transcript, !newName.trimmingCharacters(in: .whitespaces).isEmpty {
                    t.speakers[i] = newName.trimmingCharacters(in: .whitespaces)
                    library.save(t, for: call)
                }
                renaming = nil
            }
            Button("Cancel", role: .cancel) { renaming = nil }
        }
    }

    private func playerBar(duration: Double) -> some View {
        HStack {
            Button { player.toggle() } label: {
                Image(systemName: player.playing ? "pause.circle.fill" : "play.circle.fill").font(.system(size: 36))
            }
            Slider(value: Binding(get: { player.time }, set: { player.seek(to: $0, play: false) }), in: 0...max(duration, 1))
            Text("\(formatTime(player.time)) / \(formatTime(duration))").font(.caption.monospacedDigit())
        }
        .padding(.horizontal).padding(.vertical, 8)
    }

    @ViewBuilder private func summaryCard(_ t: Transcript) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text("Summary").font(.headline)
                Spacer()
                if library.progress[call.id] == nil, ModelFiles.summaryModel() != nil {
                    Button(t.summary == nil ? "Summarize" : "Summarize again") { library.enqueue(call, summaryOnly: true) }
                        .font(.subheadline)
                }
            }
            if let p = library.progress[call.id] {
                ProgressView(value: p.fraction) { Text(p.stage).font(.caption) }
            } else if let s = t.summary {
                Text(markdown(s.text)).font(.body)
                Text("Written on the phone by \(s.model) in \(s.ms / 1000)s — a small model: check important details against the transcript.")
                    .font(.caption).foregroundStyle(.secondary)
            } else if ModelFiles.summaryModel() == nil {
                Text("To get summaries, download the summary model in Settings.").font(.caption).foregroundStyle(.secondary)
            }
            if let tm = t.timings {
                Text("Transcribed in \(formatTime(Double(tm.totalMs) / 1000)) for \(formatTime(t.duration)) of audio · \(tm.device)")
                    .font(.caption2).foregroundStyle(.secondary)
            }
        }
        .padding()
        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 12))
    }

    @ViewBuilder private func legend(_ t: Transcript) -> some View {
        if !t.speakers.isEmpty {
            HStack(spacing: 14) {
                ForEach(t.speakers.indices, id: \.self) { i in
                    Button {
                        newName = t.speakers[i]
                        renaming = i
                    } label: {
                        HStack(spacing: 6) {
                            Circle().fill(speakerColor(i)).frame(width: 10, height: 10)
                            Text(t.speakers[i])
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
            Text("Tap a name to rename · tap a line to play from there").font(.caption).foregroundStyle(.secondary)
        }
    }

    /// The model's light markdown (**bold**, "* " bullets) as display text.
    private func markdown(_ text: String) -> AttributedString {
        let normalized = text.split(separator: "\n", omittingEmptySubsequences: true).map { line -> String in
            let l = line.trimmingCharacters(in: .whitespaces)
            return (l.hasPrefix("* ") || l.hasPrefix("- ")) ? "•  " + l.dropFirst(2) : l
        }.joined(separator: "\n")
        return (try? AttributedString(markdown: normalized, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace)))
            ?? AttributedString(normalized)
    }
}

/// Consecutive segments by one speaker; `first` indexes transcript.segments.
struct TurnGroup { var speaker: Int?; var first: Int; var segments: [Segment] }

func turns(_ t: Transcript) -> [TurnGroup] {
    var out: [TurnGroup] = []
    for (i, s) in t.segments.enumerated() {
        if var last = out.last, !t.speakers.isEmpty, last.speaker == s.speaker {
            last.segments.append(s)
            out[out.count - 1] = last
        } else {
            out.append(TurnGroup(speaker: s.speaker, first: i, segments: [s]))
        }
    }
    return out
}

func speakerColor(_ i: Int) -> Color {
    [Color(red: 0.15, green: 0.39, blue: 0.66), Color(red: 0.71, green: 0.34, blue: 0.12), Color(red: 0.48, green: 0.29, blue: 0.69),
     Color(red: 0.12, green: 0.50, blue: 0.53), Color(red: 0.70, green: 0.23, blue: 0.38), Color(red: 0.42, green: 0.48, blue: 0.12)][i % 6]
}

struct TurnView: View {
    let transcript: Transcript
    let turn: TurnGroup
    let current: Int?
    let onSeek: (Double) -> Void

    var body: some View {
        let color = turn.speaker.map(speakerColor) ?? .secondary
        HStack(alignment: .top, spacing: 10) {
            Rectangle().fill(color).frame(width: 3)
            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    if let s = turn.speaker {
                        Text(transcript.speakers[s]).font(.subheadline.weight(.semibold)).foregroundStyle(color)
                            .padding(.horizontal, 8).padding(.vertical, 2)
                            .background(color.opacity(0.14), in: Capsule())
                    }
                    Text(formatTime(turn.segments[0].start)).font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                }
                ForEach(Array(turn.segments.enumerated()), id: \.offset) { k, s in
                    Text(s.text)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 2)
                        .background(turn.first + k == current ? color.opacity(0.22) : .clear, in: RoundedRectangle(cornerRadius: 4))
                        .contentShape(Rectangle())
                        .onTapGesture { onSeek(s.start) }
                }
            }
        }
    }
}

/// AVAudioPlayer with a published playhead.
@MainActor
final class Player: ObservableObject {
    @Published var time: Double = 0
    @Published var playing = false
    private var player: AVAudioPlayer?
    private var timer: Timer?

    func load(_ url: URL) {
        try? AVAudioSession.sharedInstance().setCategory(.playback)
        player = try? AVAudioPlayer(contentsOf: url)
        player?.prepareToPlay()
    }

    func toggle() { playing ? pause() : play() }

    func play() {
        guard let player else { return }
        player.play()
        playing = true
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: 0.2, repeats: true) { [weak self] _ in
            Task { @MainActor in
                guard let self, let p = self.player else { return }
                self.time = p.currentTime
                if !p.isPlaying { self.playing = false; self.timer?.invalidate() }
            }
        }
    }

    func pause() { player?.pause(); playing = false; timer?.invalidate() }
    func stop() { pause(); player = nil }

    func seek(to t: Double, play shouldPlay: Bool = true) {
        player?.currentTime = t
        time = t
        if shouldPlay { play() }
    }

    func currentIndex(in t: Transcript) -> Int? {
        guard time > 0 else { return nil }
        return t.segments.lastIndex { $0.start <= time + 0.05 }
    }
}

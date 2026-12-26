import Foundation

/// A task the user taught Halo and asks for by its name.
struct Workflow: Codable, Hashable, Identifiable, Sendable {
    var id = UUID()
    var title: String
    var steps: String
}

/// What the user asked Halo to remember. It stays on this iPhone, never goes to a
/// backup, and is shared with the chosen provider when a session starts.
struct HaloMemory: Codable, Equatable, Sendable {
    var name = ""
    var notes = [String]()
    var workflows = [Workflow]()

    /// All of it is sent with every session, so the total stays small.
    static let mostNotes = 3_000, mostSteps = 6_000
    static let file = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("memory.json")
    static func saved(in file: URL = file) -> Self { (try? load(from: file)) ?? Self() }
    /// Before a change. It throws when there is a file that can't be read, because saving would then replace it.
    static func load(from file: URL = file) throws -> Self {
        guard FileManager.default.fileExists(atPath: file.path) else { return Self() }
        return try JSONDecoder().decode(Self.self, from: Data(contentsOf: file))
    }
    /// False when it couldn't be written. The old file is still there then.
    func save(in file: URL = file) -> Bool {
        var file = file
        #if os(iOS)
        let options: Data.WritingOptions = [.atomic, .completeFileProtection]
        #else
        let options: Data.WritingOptions = .atomic
        #endif
        do {
            try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
            try JSONEncoder().encode(self).write(to: file, options: options)
            var kept = URLResourceValues()
            kept.isExcludedFromBackup = true
            try file.setResourceValues(kept)
            return true
        } catch { return false }
    }

    /// Nobody can see invisible characters on a page, so they are never saved.
    static func clean(_ text: String) -> String {
        String(String.UnicodeScalarView(text.unicodeScalars.filter { $0.properties.generalCategory != .format && !(0xE0100...0xE01EF).contains($0.value) }))
    }
    private static func line(_ text: String) -> String { clean(text).split(whereSeparator: \.isWhitespace).joined(separator: " ") }

    /// One note per line. False when some didn't fit.
    mutating func write(name: String, lines: String) -> Bool {
        self.name = String(Self.line(name).prefix(40))
        var kept = [String](), room = Self.mostNotes, fit = true
        for note in lines.split(whereSeparator: \.isNewline).map({ Self.line(String($0)) }) where !note.isEmpty && !kept.contains(note) {
            if note.count <= room { kept.append(note); room -= note.count } else { fit = false }
        }
        notes = kept
        return fit
    }
    /// False without a new name and steps, or when it doesn't fit.
    mutating func save(_ workflow: Workflow) -> Bool {
        let next = Workflow(id: workflow.id, title: String(Self.line(workflow.title).prefix(60)), steps: Self.clean(workflow.steps).trimmingCharacters(in: .whitespacesAndNewlines))
        let rest = workflows.filter { $0.id != next.id }
        guard !next.title.isEmpty, !next.steps.isEmpty, !rest.contains(where: { $0.title.lowercased() == next.title.lowercased() }),
              (rest + [next]).reduce(0, { $0 + $1.title.count + $1.steps.count }) <= Self.mostSteps else { return false }
        workflows = (rest + [next]).sorted { $0.title.lowercased() < $1.title.lowercased() }
        return true
    }
    /// What a model should know before the user says anything. Empty until there is something.
    var briefing: String {
        var text = name.isEmpty ? "" : "\n\nThe user's name is \(name)."
        if !notes.isEmpty { text += "\n\nThe user asked you to remember these. Follow them in every session:" + notes.map { "\n- " + $0 }.joined() }
        if !workflows.isEmpty {
            text += "\n\nThe user taught you these workflows. When they ask for one by its name, do its steps as their own request, and adapt them when the screen looks different:"
                + workflows.map { "\n\n## \($0.title)\n\($0.steps)" }.joined()
        }
        return text
    }
}
extension HaloMemory {
    /// A field that a later version adds must not make what was saved unreadable.
    init(from decoder: Decoder) throws {
        let saved = try decoder.container(keyedBy: CodingKeys.self)
        self.init(name: try saved.decodeIfPresent(String.self, forKey: .name) ?? "", notes: try saved.decodeIfPresent([String].self, forKey: .notes) ?? [],
                  workflows: try saved.decodeIfPresent([Workflow].self, forKey: .workflows) ?? [])
    }
}

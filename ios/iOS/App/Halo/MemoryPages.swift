import SwiftUI

private let unreadable = "Halo can’t read what it saved before, so nothing was changed. If this stays, Reset Halo starts over."

/// What Halo remembers, with the texts of Halo for Android.
struct MemoryPage: View {
    let close: () -> Void
    @State private var name = HaloMemory.saved().name
    @State private var notes = HaloMemory.saved().notes.joined(separator: "\n")
    @State private var trouble: String?

    var body: some View {
        FlightPage(title: "Memory", id: "memory.done", close: close) {
            FlightSection(footer: "Halo shares this with your provider when a session starts.", inset: 18) {
                TextField("Your name", text: $name).textContentType(.givenName).padding(.horizontal, 18).frame(minHeight: 54).accessibilityIdentifier("memory.name")
                TextField("Things to remember, one per line", text: $notes, axis: .vertical).lineLimit(5...14)
                    .padding(.horizontal, 18).padding(.vertical, 14).accessibilityIdentifier("memory.notes")
            }
            if let trouble { Text(trouble).font(.subheadline).padding(.horizontal, 16).accessibilityIdentifier("memory.trouble") }
            Button("Save", action: save).buttonStyle(FlightButton()).accessibilityIdentifier("memory.save")
        }
    }
    private func save() {
        guard var next = try? HaloMemory.load() else { trouble = unreadable; return }
        let fit = next.write(name: name, lines: notes)
        guard next.save() else { trouble = "Halo couldn’t save this. Try again."; return }
        if fit { close() } else { trouble = "Some lines didn’t fit and weren’t saved." }
    }
}

struct WorkflowsPage: View {
    let close: () -> Void
    @State private var all = HaloMemory.saved().workflows
    @State private var editing: Workflow?

    var body: some View {
        FlightPage(title: "Workflows", id: "workflows.done", close: close) {
            if all.isEmpty {
                Text("Teach Halo a task once, then just ask for it by name. Write down the steps here.")
                    .font(.subheadline).foregroundStyle(FlightPalette.detail).padding(.horizontal, 6)
            } else {
                FlightSection {
                    ForEach(all) { one in
                        Button { editing = one } label: { FlightRow(title: "\(one.title)", icon: "list.bullet", hue: .sky) { RowArrow() } }.buttonStyle(RowButton())
                    }
                }
            }
            Button("Add") { editing = Workflow(title: "", steps: "") }.buttonStyle(FlightButton()).accessibilityIdentifier("workflows.add")
                .navigationDestination(item: $editing) { one in
                    WorkflowForm(old: one, known: all.contains(where: { $0.id == one.id })) {
                        all = HaloMemory.saved().workflows
                        editing = nil
                    }
                }
        }
    }
}

private struct WorkflowForm: View {
    let old: Workflow
    let known: Bool
    let done: () -> Void
    @State private var title: String
    @State private var steps: String
    @State private var trouble: String?
    @State private var deleting = false
    init(old: Workflow, known: Bool, done: @escaping () -> Void) {
        self.old = old
        self.known = known
        self.done = done
        _title = State(initialValue: old.title)
        _steps = State(initialValue: old.steps)
    }
    var body: some View {
        ChoicePage(title: "Workflow") {
            FlightSection(inset: 18) {
                TextField("Name, such as Order my usual", text: $title).padding(.horizontal, 18).frame(minHeight: 54).accessibilityIdentifier("workflow.title")
                TextField("What to do, step by step", text: $steps, axis: .vertical).lineLimit(6...18)
                    .padding(.horizontal, 18).padding(.vertical, 14).accessibilityIdentifier("workflow.steps")
            }
            if let trouble { Text(trouble).font(.subheadline).padding(.horizontal, 16) }
            VStack(spacing: 8) {
                Button("Save") {
                    guard var next = try? HaloMemory.load() else { trouble = unreadable; return }
                    guard next.save(Workflow(id: old.id, title: title, steps: steps)) else { trouble = "Enter a new name and the steps. Very long steps don’t fit."; return }
                    if next.save() { done() } else { trouble = "Halo couldn’t save this. Try again." }
                }
                .buttonStyle(FlightButton()).accessibilityIdentifier("workflow.save")
                if known {
                    Button("Delete") { deleting = true }.buttonStyle(FlightTextButton()).accessibilityIdentifier("workflow.delete")
                        .confirmationDialog("Delete “\(old.title)”?", isPresented: $deleting, titleVisibility: .visible) {
                            Button("Delete", role: .destructive) {
                                guard var next = try? HaloMemory.load() else { trouble = unreadable; return }
                                next.workflows.removeAll { $0.id == old.id }
                                if next.save() { done() } else { trouble = "I couldn’t delete that workflow." }
                            }
                        }
                }
            }
            .frame(maxWidth: .infinity)
        }
    }
}

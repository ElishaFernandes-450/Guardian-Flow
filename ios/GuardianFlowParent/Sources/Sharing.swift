import SwiftUI
import UIKit

/// Wraps iOS's own share sheet (`UIActivityViewController`) so it can be shown the same way
/// Android opens its share sheet after `FamilyExport.share` — right away, once the file is ready,
/// rather than needing a second tap on a `ShareLink`.
struct ActivityShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }
    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

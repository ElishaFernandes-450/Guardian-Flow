// swift-tools-version:5.9
import PackageDescription

/// Shared, pure logic for both iPhone apps (Parent and Child) — the Swift twin of the
/// Android "core" module. Keep this package free of UIKit/SwiftUI so it stays fast to
/// unit-test and easy to reuse from both app targets.
let package = Package(
    name: "GFCore",
    // `swift test` runs the test host natively on macOS (not the iOS Simulator), so this needs a
    // macOS minimum too, high enough for URLSession's async `data(for:)` API (macOS 12+) used by
    // SupabaseClient - otherwise the compiler rejects it even though the real apps only ever run
    // on iOS.
    platforms: [.iOS(.v16), .macOS(.v12)],
    products: [
        .library(name: "GFCore", targets: ["GFCore"]),
    ],
    targets: [
        .target(name: "GFCore"),
        .testTarget(name: "GFCoreTests", dependencies: ["GFCore"]),
    ]
)

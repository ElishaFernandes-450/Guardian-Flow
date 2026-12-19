// swift-tools-version:5.9
import PackageDescription

/// Shared, pure logic for both iPhone apps (Parent and Child) — the Swift twin of the
/// Android "core" module. Keep this package free of UIKit/SwiftUI so it stays fast to
/// unit-test and easy to reuse from both app targets.
let package = Package(
    name: "GFCore",
    platforms: [.iOS(.v16)],
    products: [
        .library(name: "GFCore", targets: ["GFCore"]),
    ],
    targets: [
        .target(name: "GFCore"),
        .testTarget(name: "GFCoreTests", dependencies: ["GFCore"]),
    ]
)

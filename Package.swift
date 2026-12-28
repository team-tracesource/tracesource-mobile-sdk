// swift-tools-version: 6.0
import PackageDescription

// The Kotlin side is one binary, built with scripts/build-apple.sh. Released versions will point at
// a downloaded copy instead of this folder.
let package = Package(
    name: "TraceSource",
    platforms: [
        .iOS(.v15),
        .macOS(.v13), // for tests and previews only; not a supported product
    ],
    products: [
        .library(name: "TraceSourceScheduling", targets: ["TraceSourceScheduling"]),
        .library(name: "TraceSourceSchedulingUI", targets: ["TraceSourceSchedulingUI"]),
    ],
    targets: [
        .binaryTarget(
            name: "TraceSourceKit",
            path: "apple/build/XCFrameworks/release/TraceSourceKit.xcframework"
        ),
        .target(
            name: "TraceSourceCore",
            dependencies: ["TraceSourceKit"],
            path: "swift/Sources/TraceSourceCore",
            resources: [.process("PrivacyInfo.xcprivacy")]
        ),
        .target(
            name: "TraceSourceScheduling",
            dependencies: ["TraceSourceCore", "TraceSourceKit"],
            path: "swift/Sources/TraceSourceScheduling"
        ),
        .target(
            name: "TraceSourceSchedulingUI",
            dependencies: ["TraceSourceScheduling"],
            path: "swift/Sources/TraceSourceSchedulingUI"
        ),
        .testTarget(
            name: "TraceSourceTests",
            dependencies: ["TraceSourceSchedulingUI"],
            path: "swift/Tests/TraceSourceTests"
        ),
    ]
)

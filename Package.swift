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
        .library(name: "TraceSight", targets: ["TraceSight"]),
        .library(name: "TraceSightUI", targets: ["TraceSightUI"]),
        .library(name: "TraceSourceHelp", targets: ["TraceSourceHelp"]),
        .library(name: "TraceSourceHelpUI", targets: ["TraceSourceHelpUI"]),
    ],
    targets: [
        .binaryTarget(
            name: "TraceSourceKit",
            url: "https://github.com/team-tracesource/tracesource-mobile-sdk/releases/download/v0.1.0/TraceSourceKit.xcframework.zip",
            checksum: "cb7df9263f3e37faea46b800ebca4f2c098b157ff36a1e76ce444a591ba67c4b"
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
            dependencies: ["TraceSourceScheduling", "TraceSourceUI"],
            path: "swift/Sources/TraceSourceSchedulingUI"
        ),
        // The one look that every ready screen takes.
        .target(name: "TraceSourceUI", path: "swift/Sources/TraceSourceUI"),
        // The only target with a camera in it: an app that leaves it out needs no camera text.
        .target(
            name: "TraceSight",
            dependencies: ["TraceSourceCore", "TraceSourceKit"],
            path: "swift/Sources/TraceSight",
            resources: [.process("PrivacyInfo.xcprivacy")]
        ),
        .target(
            name: "TraceSightUI",
            dependencies: ["TraceSight", "TraceSourceUI"],
            path: "swift/Sources/TraceSightUI"
        ),
        .target(
            name: "TraceSourceHelp",
            path: "swift/Sources/TraceSourceHelp",
            resources: [.process("PrivacyInfo.xcprivacy")]
        ),
        .target(
            name: "TraceSourceHelpUI",
            dependencies: ["TraceSourceHelp", "TraceSourceUI"],
            path: "swift/Sources/TraceSourceHelpUI"
        ),
        .testTarget(
            name: "TraceSourceTests",
            dependencies: ["TraceSourceSchedulingUI", "TraceSightUI", "TraceSourceHelpUI"],
            path: "swift/Tests/TraceSourceTests"
        ),
    ]
)

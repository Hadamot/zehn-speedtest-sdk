// swift-tools-version:5.9
import Foundation
import PackageDescription

// Local development: when `./gradlew :rmbt-sdk:assembleRmbtSdkReleaseXCFramework` has built the core next to
// this file (e.g. an app referencing this folder as a local package), that build is used instead of the
// released one. A clone from git has no `core/build`, so apps adding the package by URL get the release.
// RMBT_RELEASED_CORE=1 forces the release, RMBT_LOCAL_XCFRAMEWORK=1 the local build.
let localCorePath = "core/build/XCFrameworks/release/RmbtSdk.xcframework"
let environment = ProcessInfo.processInfo.environment
let localCore = environment["RMBT_LOCAL_XCFRAMEWORK"] != nil || (
    environment["RMBT_RELEASED_CORE"] == nil
        && FileManager.default.fileExists(atPath: Context.packageDirectory + "/" + localCorePath)
)

let core: Target = localCore
    ? .binaryTarget(name: "RmbtSdk", path: localCorePath)
    : .binaryTarget(
        name: "RmbtSdk",
        url: "https://github.com/Hadamot/zehn-speedtest-sdk/releases/download/v0.3.0/RmbtSdk.xcframework.zip",
        checksum: "ab0a326a71f59fbd7395e6a0b6b2307ac96d57adc6893bfd5f5e85332a68c4d6"
    )

let package = Package(
    name: "RmbtSdk",
    defaultLocalization: "en",
    platforms: [.iOS(.v16)],
    products: [
        .library(name: "RmbtSdk", targets: ["RmbtSdk"]),
        .library(name: "RmbtSdkUI", targets: ["RmbtSdkUI"]),
    ],
    targets: [
        core,
        .target(
            name: "RmbtSdkUI",
            dependencies: ["RmbtSdk"],
            path: "ui-ios/Sources/RmbtSdkUI",
            resources: [.process("Resources")]
        ),
        .testTarget(
            name: "RmbtSdkUITests",
            dependencies: ["RmbtSdkUI"],
            path: "ui-ios/Tests/RmbtSdkUITests"
        ),
    ]
)

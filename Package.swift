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
        url: "https://github.com/Hadamot/zehn-speedtest-sdk/releases/download/v0.2.0/RmbtSdk.xcframework.zip",
        checksum: "4da90daf214734d1fe433c7fd5dc7fe9227d0a624168c49e5c5bd6c90062fbc0"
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

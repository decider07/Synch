// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "CytvTvOsReceiver",
    platforms: [.tvOS(.v16)],
    products: [
        .executable(name: "CytvTvOsReceiver", targets: ["CytvTvOsReceiver"])
    ],
    targets: [
        .executableTarget(
            name: "CytvTvOsReceiver",
            path: "Sources"
        )
    ]
)

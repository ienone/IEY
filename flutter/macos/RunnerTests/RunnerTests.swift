import XCTest

final class RunnerTests: XCTestCase {
  func testComparisonAppIdentity() {
    XCTAssertEqual(Bundle.main.bundleIdentifier, "studio.iey.music")
    let version = Bundle.main.object(forInfoDictionaryKey: "IEYProductVersion") as? String
    XCTAssertFalse(version?.isEmpty ?? true)
  }
}

import XCTest

final class LaunchUITests: XCTestCase {
    func testLaunchShowsAnalyzeScreen() {
        let app = XCUIApplication()
        app.launch()

        XCTAssertTrue(app.navigationBars["RunForm"].waitForExistence(timeout: 10))
    }
}

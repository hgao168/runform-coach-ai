import Foundation
import XCTest
@testable import RunFormCoachAI

final class ProfileSyncTests: XCTestCase {
    func testSharedResponseHydratesProfileAndPartialSavePreservesUntouchedFields() throws {
        let response = Data("""
        {
            "ios_user_id": "shared-account",
            "first_name": "Android",
            "email": "qa@example.invalid",
            "weekly_mileage_km": 32.5,
            "running_days_per_week": 4,
            "shoe_size": "EU 42"
        }
        """.utf8)
        let remote = try JSONDecoder().decode(ProfileUpdate.self, from: response)
        let current = remote.applying(to: TesterProfile())
        XCTAssertEqual(current.firstName, "Android")
        XCTAssertEqual(current.weeklyMileageKm, 32.5)
        XCTAssertEqual(current.runningDaysPerWeek, 4)

        var edited = current
        edited.firstName = ""
        edited.nickname = "From iOS"
        let patch = ProfileUpdate.changes(for: "shared-account", from: current, to: edited)
        let encoded = try JSONEncoder().encode(patch)
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: encoded) as? [String: String])
        XCTAssertEqual(json, [
            "ios_user_id": "shared-account",
            "first_name": "",
            "nickname": "From iOS"
        ])

        let refreshed = patch.applying(to: current)
        XCTAssertEqual(refreshed.shoeSize, "EU 42")
        XCTAssertEqual(refreshed.runningDaysPerWeek, 4)
        XCTAssertEqual(refreshed.email, "qa@example.invalid")
    }
}

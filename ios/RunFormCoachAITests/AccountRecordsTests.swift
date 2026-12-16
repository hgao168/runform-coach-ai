import XCTest
@testable import RunFormCoachAI

final class AccountRecordsTests: XCTestCase {
    func testAndroidArchiveHydratesOnIOSWithOriginalPlanAndHistoryIDs() throws {
        let android = """
        {
          "records": [
            {
              "record_id": "93a4d75b-9aed-457b-b6a6-08683c08195c",
              "revision": 1,
              "created_at": 1767000000000,
              "fields": {
                "plan_type": "marathon",
                "plan": {
                  "summary": "Build endurance",
                  "planned_weekly_km": 22.0,
                  "running_days": 3,
                  "workouts": [],
                  "notes": [],
                  "connected_analysis_used": false,
                  "marathon_plan": {
                    "race": "Berlin",
                    "total_weeks": 1,
                    "plan_profile": "Beginner",
                    "weeks": [{"week": 1, "phase": "Base", "target_km": 22, "long_run_km": 10, "workouts": []}]
                  }
                }
              }
            }
          ]
        }
        """
        let plan = try XCTUnwrap(JSONDecoder().decode(AccountRecordPage.self, from: Data(android.utf8)).records.first)
        XCTAssertEqual(UUID(uuidString: plan.recordId)?.uuidString.lowercased(), plan.recordId)
        XCTAssertEqual(plan.fields?.plan?.marathonPlan?.weeks.first?.longRunKm, 10)
        XCTAssertEqual(plan.fields?.plan?.marathonPlan?.courseProfile, "")
        XCTAssertEqual(plan.date.timeIntervalSince1970, 1_767_000_000)

        let row = """
        {
          "record_id": "ccdfc17e-fb81-4a14-9ee5-c40b11fcc665",
          "revision": 2,
          "created_at": 1767000000000,
          "fields": {
            "video_filename": "clip.mp4",
            "result": {"summary": "Cadence report", "confidence": 0.9, "issues": [], "metrics": []}
          }
        }
        """
        let history = try JSONDecoder().decode(AccountRecordVersion.self, from: Data(row.utf8))
        XCTAssertEqual(history.fields?.result?.summary, "Cadence report")
        XCTAssertEqual(history.fields?.videoFilename, "clip.mp4")
    }

    func testDisjointEditsRebaseButSameFieldRequiresConfirmation() throws {
        let baseline = AccountRecordFields(target: "Marathon", weeklyKm: 30)
        let pending = PendingAccountRecord(
            id: UUID(), expectedRevision: 1, createdAt: 1_767_000_000_000,
            fields: AccountRecordFields(weeklyKm: 32), delete: false
        )
        var entry = AccountRecordCacheItem(revision: 1, pending: pending, baseline: baseline)
        let disjoint = AccountRecordVersion(
            recordId: UUID().uuidString, revision: 2, createdAt: pending.createdAt,
            fields: AccountRecordFields(target: "Half Marathon", weeklyKm: 30)
        )
        entry.receiveRemote(disjoint)
        XCTAssertEqual(entry.conflicted, false)
        XCTAssertEqual(entry.pending?.expectedRevision, 2)
        let overlapping = AccountRecordVersion(
            recordId: disjoint.recordId, revision: 3, createdAt: pending.createdAt,
            fields: AccountRecordFields(target: "Half Marathon", weeklyKm: 35)
        )
        entry.receiveRemote(overlapping)
        XCTAssertEqual(entry.conflicted, true)
        XCTAssertEqual(entry.pending?.expectedRevision, 2)
        entry.reapplyConflict()
        XCTAssertEqual(entry.conflicted, false)
        XCTAssertEqual(entry.pending?.expectedRevision, 3)
        XCTAssertEqual(entry.pending?.fields?.weeklyKm, 32)
    }

    func testPartialWorkoutUpdateLeavesPlanBodyOutOfRequest() throws {
        let operation = PendingAccountRecord(
            id: UUID(), expectedRevision: 3, createdAt: 1_767_000_000_000,
            fields: AccountRecordFields(workoutLogs: ["MondayEasy": .done]), delete: false
        )
        let data = try JSONEncoder().encode(operation)
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        let fields = try XCTUnwrap(json["fields"] as? [String: Any])
        XCTAssertEqual(Set(fields.keys), ["workout_logs"])
        XCTAssertEqual(json["expected_revision"] as? Int, 3)
        XCTAssertEqual((fields["workout_logs"] as? [String: String])?["MondayEasy"], "Done")
        XCTAssertEqual(operation.afterAcknowledging(revision: 4).expectedRevision, 4)
    }
}

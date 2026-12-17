import XCTest
@testable import RunFormCoachAI

final class RaceCalendarTests: XCTestCase {
    func testSchedulesDeployedRaceTemplateAndRoundTripsAccountFields() throws {
        let start = try XCTUnwrap(MarathonDay(iso: "2027-03-03"))
        let race = try XCTUnwrap(MarathonDay(iso: "2027-04-19"))
        XCTAssertEqual(RaceCalendar.planWeeks(start: start, race: race), 8)
        XCTAssertNil(RaceCalendar.planWeeks(start: race, race: start))
        XCTAssertEqual(["5K", "10K", "Half Marathon"].compactMap(RaceCalendar.distance), [5, 10, 21.0975])
        let fixture = """
        {"summary":"Plan","planned_weekly_km":30,"running_days":3,"workouts":[],"notes":[],
        "connected_analysis_used":false,"race_plan":{"target":"10K","total_weeks":1,"level":"Intermediate","weeks":[{
        "week":1,"phase":"BuildUp","target_km":30,"long_run_km":12,
        "key_workout":"10K pace reps: 3 × 10 min at goal 10K pace with 3 min easy recovery.",
        "workouts":[{"day":"Wed","title":"Marathon Pace Session","category":"Marathon","intensity":"Moderate",
        "details":"Marathon pace intervals","purpose":"Build marathon pace durability",
        "distance_km":8,"coaching_focus":"Advanced Marathoning progression"},
        {"day":"Sun","title":"Long Run","category":"Marathon","intensity":"Easy","details":"Marathon-pace finish",
        "purpose":"Marathon endurance","distance_km":12}]}]}}
        """
        let template = try JSONDecoder().decode(TrainingPlanResponse.self, from: Data(fixture.utf8))
        let scheduled = try RaceCalendar.schedule(template, start: start, race: race, name: "Spring Ten")
        let block = try XCTUnwrap(scheduled.racePlan)
        XCTAssertEqual(block.raceName, "Spring Ten")
        XCTAssertEqual(block.weeks[0].workouts[0].scheduledDate, "2027-03-03")
        XCTAssertTrue(block.weeks[0].workouts[0].details.contains("10K pace reps"))
        XCTAssertFalse(block.weeks[0].workouts[1].details.contains("Marathon"))
        XCTAssertEqual(block.weeks.last?.workouts.first?.distanceKm, 10)
        XCTAssertEqual(block.weeks.flatMap(\.workouts).filter { $0.category == "Race" }.map(\.scheduledDate), ["2027-04-19"])
        XCTAssertEqual(try JSONDecoder().decode(TrainingPlanResponse.self, from: JSONEncoder().encode(scheduled)), scheduled)
    }
}

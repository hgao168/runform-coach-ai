import XCTest
@testable import RunFormCoachAI

final class MarathonCalendarTests: XCTestCase {
    func testOfficialMajorPresetsAndCustomDate() {
        let dates = MarathonMajor.allCases.compactMap { $0.presetDate?.iso }.sorted()
        XCTAssertEqual(dates, [
            "2027-03-07", "2027-04-19", "2027-04-25", "2027-05-23",
            "2027-08-29", "2027-09-26", "2027-10-10", "2027-11-07"
        ])
        XCTAssertNil(MarathonMajor.custom.presetDate)
        XCTAssertEqual(MarathonMajor.london.rawValue, "London")
        XCTAssertFalse(MarathonMajor.capeTown.hasKnownCourse)
    }

    func testRangeIncludesBothFormattedCalendarDates() throws {
        let start = try XCTUnwrap(MarathonDay(iso: "2027-03-10"))
        let race = try XCTUnwrap(MarathonMajor.london.presetDate)
        XCTAssertEqual(MarathonCalendar.displayRange(start, race), start.display + " – " + race.display)
        XCTAssertNotEqual(start.display, race.display)
    }

    func testSchedulesMondayRaceAndRoundTripsDatedAccountPlan() throws {
        let start = try XCTUnwrap(MarathonDay(iso: "2027-04-07"))
        let race = try XCTUnwrap(MarathonMajor.boston.presetDate)
        let workout = PlannedWorkout(
            day: "Sun", title: "Long Run", category: "Marathon", intensity: "",
            details: "", purpose: "", distanceKm: 20, durationMinutes: nil, coachingFocus: nil
        )
        let week = MarathonPlanWeek(
            week: 1, phase: "BuildUp", targetKm: 20, longRunKm: 20,
            keyWorkout: "Run", terrainFocus: "Flat", workouts: [workout]
        )
        let block = MarathonPlanBlock(
            race: "Berlin", totalWeeks: 1, planProfile: "AM", courseProfile: "Flat",
            elevationNote: "Flat", weeks: [week]
        )
        let template = TrainingPlanResponse(
            summary: "", plannedWeeklyKm: 20, runningDays: 1, workouts: [], notes: [],
            connectedAnalysisUsed: false, marathonPlan: block, racePlan: nil
        )
        let legacy = try JSONDecoder().decode(TrainingPlanResponse.self, from: JSONEncoder().encode(template))
        XCTAssertNil(legacy.marathonPlan?.raceDate)

        let plan = try MarathonCalendar.scheduled(
            template, start: start, race: race, raceName: "Custom race", knownCourse: false
        )
        let scheduled = try XCTUnwrap(plan.marathonPlan)
        XCTAssertEqual(scheduled.startDate, "2027-04-07")
        XCTAssertEqual(scheduled.raceDate, "2027-04-19")
        XCTAssertEqual(scheduled.race, "Custom race")
        XCTAssertTrue(scheduled.courseProfile.isEmpty)
        XCTAssertTrue(scheduled.elevationNote.isEmpty)
        XCTAssertEqual(scheduled.weeks.map(\.startDate), ["2027-04-07", "2027-04-12", "2027-04-19"])
        XCTAssertTrue(scheduled.weeks[1].workouts.isEmpty)
        let raceWorkout = try XCTUnwrap(scheduled.weeks.last?.workouts.first)
        XCTAssertEqual(raceWorkout.day, "Mon")
        XCTAssertEqual(raceWorkout.scheduledDate, "2027-04-19")
        XCTAssertEqual(raceWorkout.distanceKm, 42.195)
        XCTAssertEqual(try JSONDecoder().decode(TrainingPlanResponse.self, from: JSONEncoder().encode(plan)), plan)
        XCTAssertEqual(MarathonDay(local: race.pickerDate), race)
        XCTAssertFalse(MarathonCalendar.valid(start: race, race: race))
    }
}

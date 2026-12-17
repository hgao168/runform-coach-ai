import Foundation

enum RaceCalendar {
    static func distance(_ target: String) -> Double? {
        switch target {
        case "5K": 5
        case "10K": 10
        case "Half Marathon": 21.0975
        default: nil
        }
    }

    static func planWeeks(start: MarathonDay, race: MarathonDay) -> Int? {
        guard start < race else { return nil }
        let count = start.monday.days(until: race.monday) / 7 + 1
        return count <= 24 ? max(4, count) : nil
    }

    static func schedule(
        _ template: TrainingPlanResponse, start: MarathonDay, race: MarathonDay, name: String
    ) throws -> TrainingPlanResponse {
        let raceName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard planWeeks(start: start, race: race) != nil, !raceName.isEmpty else {
            throw MarathonCalendarError.invalidDates
        }
        guard var block = template.racePlan, let distance = distance(block.target), !block.weeks.isEmpty else {
            throw MarathonCalendarError.emptyTemplate
        }
        let source = block.weeks.sorted { $0.week < $1.week }
        let count = start.monday.days(until: race.monday) / 7 + 1
        block.weeks = (0..<count).map { index in
            let progress = count == 1 ? 1 : Double(index) / Double(count - 1)
            var week = source[Int((progress * Double(source.count - 1)).rounded())]
            let monday = start.monday.adding(index * 7)
            let first = max(monday, start)
            let last = min(monday.adding(6), race)
            week.week = index + 1
            week.startDate = first.iso
            week.endDate = last.iso
            week.workouts = week.workouts.compactMap { original in
                guard let weekday = MarathonCalendar.weekdays.firstIndex(of: original.day) else { return nil }
                let day = monday.adding(weekday)
                let remaining = day.days(until: race)
                guard day >= first, day <= last, remaining >= 2 else { return nil }
                if remaining <= 5 && original.category.caseInsensitiveCompare("Easy") != .orderedSame { return nil }
                if original.category == "Race" { return nil }
                return workout(original, on: day, keyWorkout: week.keyWorkout, taper: remaining <= 5)
            }
            if last == race {
                week.phase = "Taper"
                week.workouts.append(PlannedWorkout(
                    day: race.weekday, title: raceName, category: "Race", intensity: "race",
                    details: "", purpose: "", distanceKm: distance,
                    durationMinutes: nil, coachingFocus: nil, scheduledDate: race.iso
                ))
            }
            if last.days(until: race) <= 5 { week.keyWorkout = "" }
            week.workouts.sort { ($0.scheduledDate ?? "") < ($1.scheduledDate ?? "") }
            week.targetKm = week.workouts.compactMap(\.distanceKm).reduce(0, +)
            week.longRunKm = week.workouts.filter { $0.category == "Long" }.compactMap(\.distanceKm).max() ?? 0
            return week
        }
        block.totalWeeks = count
        block.raceName = raceName
        block.startDate = start.iso
        block.raceDate = race.iso
        var result = template
        if let sourceWeeks = template.racePlan?.totalWeeks, sourceWeeks != count {
            result.notes.removeAll { $0.hasPrefix(String(sourceWeeks) + "-week ") }
        }
        result.racePlan = block
        return result
    }

    private static func workout(
        _ original: PlannedWorkout, on day: MarathonDay, keyWorkout: String, taper: Bool
    ) -> PlannedWorkout {
        let inherited = original.category == "Marathon"
        let long = ["Long Run", "Medium Long Run"].contains(original.title)
        let isQuality = inherited && !long
        return PlannedWorkout(
            day: original.day,
            title: isQuality ? "Race-pace session" : original.title,
            category: inherited ? (long ? "Long" : "Quality") : original.category,
            intensity: original.intensity,
            details: isQuality ? keyWorkout : (inherited ? "" : original.details),
            purpose: inherited ? "" : original.purpose,
            distanceKm: taper ? original.distanceKm.map { min($0, 5) } : original.distanceKm,
            durationMinutes: original.durationMinutes,
            coachingFocus: nil,
            scheduledDate: day.iso
        )
    }
}

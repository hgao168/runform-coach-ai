import Foundation

/// Gregorian date-only value. DatePicker values are converted through the device's local day.
struct MarathonDay: Comparable {
    private static let utcZone = TimeZone(secondsFromGMT: 0)!
    private let utcDate: Date

    private static var utcCalendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = utcZone
        return calendar
    }

    private static var localCalendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .current
        return calendar
    }

    private static func format(style: DateFormatter.Style? = nil) -> DateFormatter {
        let formatter = DateFormatter()
        formatter.calendar = utcCalendar
        formatter.timeZone = utcZone
        if let style {
            formatter.locale = .current
            formatter.dateStyle = style
        } else {
            formatter.locale = Locale(identifier: "en_US_POSIX")
            formatter.dateFormat = "yyyy-MM-dd"
            formatter.isLenient = false
        }
        return formatter
    }

    init?(iso: String) {
        let formatter = Self.format()
        guard let date = formatter.date(from: iso), formatter.string(from: date) == iso else { return nil }
        utcDate = date
    }

    init(local date: Date) {
        let components = Self.localCalendar.dateComponents([.year, .month, .day], from: date)
        utcDate = Self.utcCalendar.date(from: components)!
    }

    private init(utc: Date) {
        utcDate = utc
    }

    var iso: String { Self.format().string(from: utcDate) }
    var display: String { Self.format(style: .medium).string(from: utcDate) }

    var pickerDate: Date {
        let parts = Self.utcCalendar.dateComponents([.year, .month, .day], from: utcDate)
        return Self.localCalendar.date(from: parts)!
    }

    private var weekdayIndex: Int { (Self.utcCalendar.component(.weekday, from: utcDate) + 5) % 7 }
    var weekday: String { MarathonCalendar.weekdays[weekdayIndex] }
    var monday: Self { adding(-weekdayIndex) }

    func adding(_ days: Int) -> Self {
        Self(utc: Self.utcCalendar.date(byAdding: .day, value: days, to: utcDate)!)
    }

    func days(until end: Self) -> Int {
        Self.utcCalendar.dateComponents([.day], from: utcDate, to: end.utcDate).day!
    }

    static func < (lhs: Self, rhs: Self) -> Bool { lhs.utcDate < rhs.utcDate }
}

enum MarathonCalendarError: Error {
    case invalidDates
    case emptyTemplate
}

enum MarathonCalendar {
    static let weekdays = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
    static let raceDistanceKm = 42.195

    static func displayRange(_ start: MarathonDay, _ end: MarathonDay) -> String {
        start.display + " – " + end.display
    }

    static func suggestedStart(race: MarathonDay, weeks: Int) -> MarathonDay {
        race.monday.adding(-7 * (weeks - 1))
    }

    static func valid(start: MarathonDay, race: MarathonDay) -> Bool {
        (1...364).contains(start.days(until: race))
    }

    static func scheduled(
        _ template: TrainingPlanResponse,
        start: MarathonDay,
        race: MarathonDay,
        raceName: String,
        knownCourse: Bool
    ) throws -> TrainingPlanResponse {
        guard valid(start: start, race: race) else { throw MarathonCalendarError.invalidDates }
        guard var block = template.marathonPlan, !block.weeks.isEmpty else {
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
            if !knownCourse { week.terrainFocus = "" }
            week.workouts = week.workouts.compactMap { workout in
                guard let dayIndex = weekdays.firstIndex(of: workout.day) else { return nil }
                let scheduledDate = monday.adding(dayIndex)
                guard scheduledDate >= first, scheduledDate <= last, scheduledDate.days(until: race) >= 3 else {
                    return nil
                }
                var session = workout
                if scheduledDate.days(until: race) <= 6 {
                    guard workout.category.caseInsensitiveCompare("Easy") == .orderedSame else { return nil }
                    if let distance = workout.distanceKm { session.distanceKm = min(distance, 5) }
                }
                session.scheduledDate = scheduledDate.iso
                return session
            }
            if last == race {
                week.workouts.append(
                    PlannedWorkout(
                        day: race.weekday,
                        title: "Marathon Race",
                        category: "Race",
                        intensity: "race",
                        details: "",
                        purpose: "",
                        distanceKm: raceDistanceKm,
                        durationMinutes: nil,
                        coachingFocus: nil,
                        scheduledDate: race.iso
                    )
                )
                week.phase = "Taper"
            }
            if last.days(until: race) <= 6 { week.keyWorkout = "" }
            week.workouts.sort { ($0.scheduledDate ?? "") < ($1.scheduledDate ?? "") }
            week.targetKm = week.workouts.compactMap(\.distanceKm).reduce(0, +)
            week.longRunKm = week.workouts
                .filter { $0.title.caseInsensitiveCompare("Long Run") == .orderedSame }
                .compactMap(\.distanceKm).max() ?? 0
            return week
        }

        if !knownCourse {
            block.courseProfile = ""
            block.elevationNote = ""
        }
        block.race = raceName
        block.totalWeeks = count
        block.startDate = start.iso
        block.raceDate = race.iso
        var result = template
        result.marathonPlan = block
        return result
    }
}

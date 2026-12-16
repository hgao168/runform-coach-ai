import SwiftUI

struct MarathonPhaseLink: Identifiable {
    let id: String
    let label: String
    let startWeek: Int
    let endWeek: Int
    let startTargetKm: Double
    let endTargetKm: Double
    let startLongRunKm: Double
    let endLongRunKm: Double
    let weeks: [MarathonPlanWeek]
}

struct MarathonPlanDetailView: View {
    let planBlock: MarathonPlanBlock
    let onUseWeekKm: (Double) -> Void
    @Environment(\.dismiss) private var dismiss

    private var phaseGroups: [MarathonPhaseLink] {
        let sorted = planBlock.weeks.sorted { $0.week < $1.week }
        guard let first = sorted.first else { return [] }

        var groups: [[MarathonPlanWeek]] = [[first]]
        for week in sorted.dropFirst() {
            if groups[groups.count - 1][0].phase == week.phase {
                groups[groups.count - 1].append(week)
            } else {
                groups.append([week])
            }
        }

        return groups.compactMap { group in
            guard let start = group.first, let end = group.last else { return nil }
            return MarathonPhaseLink(
                id: "\(start.phase)-\(start.week)-\(end.week)",
                label: start.phase,
                startWeek: start.week,
                endWeek: end.week,
                startTargetKm: start.targetKm,
                endTargetKm: end.targetKm,
                startLongRunKm: start.longRunKm,
                endLongRunKm: end.longRunKm,
                weeks: group
            )
        }
    }

    var body: some View {
        NavigationStack {
            ZStack {
                AppBackground()
                ScrollView(showsIndicators: false) {
                    VStack(alignment: .leading, spacing: 12) {
                        DarkCard {
                            VStack(alignment: .leading, spacing: 8) {
                                Text("\(MarathonMajor.displayName(planBlock.race)) Marathon Block")
                                    .font(.headline)
                                    .foregroundStyle(.white)
                                Text("\(planBlock.planProfile.normalizedPlanText) • \(planBlock.totalWeeks) weeks")
                                    .font(.caption.bold())
                                    .foregroundStyle(AppTheme.mint)
                                if let start = planBlock.startDate.flatMap(MarathonDay.init(iso:)),
                                   let race = planBlock.raceDate.flatMap(MarathonDay.init(iso:)) {
                                    Text(MarathonCalendar.displayRange(start, race))
                                        .font(.subheadline)
                                        .foregroundStyle(.white)
                                }
                                if !planBlock.courseProfile.isEmpty {
                                    Text(planBlock.courseProfile.normalizedPlanText)
                                        .font(.caption)
                                        .foregroundStyle(.white.opacity(0.72))
                                }
                                if !planBlock.elevationNote.isEmpty {
                                    Text(planBlock.elevationNote.normalizedPlanText)
                                        .font(.caption)
                                        .foregroundStyle(.white.opacity(0.72))
                                }
                            }
                        }

                        ForEach(phaseGroups) { group in
                            DarkCard {
                                VStack(alignment: .leading, spacing: 8) {
                                    Text("\(group.label.normalizedPlanText) W\(group.startWeek)-W\(group.endWeek)")
                                        .font(.headline)
                                        .foregroundStyle(.white)
                                    Text("Target: \(group.startTargetKm, specifier: "%.1f") -> \(group.endTargetKm, specifier: "%.1f") km/week")
                                        .font(.caption)
                                        .foregroundStyle(.white.opacity(0.72))

                                    ForEach(group.weeks) { week in
                                        VStack(alignment: .leading, spacing: 6) {
                                            let isRaceWeek = isLastWeek(week)
                                            let displayTargetKm = isRaceWeek && week.startDate == nil ? 42.2 : week.targetKm
                                            
                                            HStack {
                                                Text("Week \(week.week)")
                                                    .font(.subheadline.bold())
                                                    .foregroundStyle(.white)
                                                Spacer()
                                                VStack(alignment: .trailing, spacing: 2) {
                                                    Text("\(displayTargetKm, specifier: "%.1f") km")
                                                        .font(.caption.bold())
                                                        .foregroundStyle(AppTheme.mint)
                                                    if isRaceWeek {
                                                        Text("(Race week)")
                                                            .font(.caption2)
                                                            .foregroundStyle(AppTheme.orange)
                                                    }
                                                }
                                            }
                                            if let first = week.startDate.flatMap(MarathonDay.init(iso:)),
                                               let last = week.endDate.flatMap(MarathonDay.init(iso:)) {
                                                Text(MarathonCalendar.displayRange(first, last))
                                                    .font(.caption)
                                                    .foregroundStyle(.white.opacity(0.72))
                                            }
                                            if !isRaceWeek && week.longRunKm > 0 {
                                                Text("Long run: \(week.longRunKm, specifier: "%.1f") km")
                                                    .font(.caption)
                                                    .foregroundStyle(.white.opacity(0.66))
                                            }
                                            if !week.keyWorkout.isEmpty {
                                                Text(week.keyWorkout.normalizedPlanText)
                                                    .font(.caption)
                                                    .foregroundStyle(.white.opacity(0.78))
                                            }

                                            if !week.workouts.isEmpty {
                                                VStack(alignment: .leading, spacing: 4) {
                                                    Text("Weekly activities")
                                                        .font(.caption.bold())
                                                        .foregroundStyle(AppTheme.mint)
                                                    ForEach(buildDisplayWorkouts(for: week), id: \.id) { workout in
                                                        HStack(alignment: .top, spacing: 6) {
                                                            Text(workout.scheduledDate.flatMap(MarathonDay.init(iso:))?.display ?? workout.day)
                                                                .font(.caption2.bold())
                                                                .foregroundStyle(.white)
                                                                .frame(width: workout.scheduledDate == nil ? 28 : 90, alignment: .leading)
                                                            VStack(alignment: .leading, spacing: 2) {
                                                                let title = workout.category == "Race" ? String(localized: "Marathon Race") : workout.title.normalizedPlanText
                                                                Text("\(title) • \(workout.distanceKm ?? 0, specifier: "%.1f") km")
                                                                    .font(.caption2.bold())
                                                                    .foregroundStyle(.white.opacity(0.88))
                                                                Text(workout.details.normalizedPlanText)
                                                                    .font(.caption2)
                                                                    .foregroundStyle(.white.opacity(0.68))
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        .padding(8)
                                        .background(.white.opacity(0.05))
                                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                    }
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 18)
                    .padding(.top, 12)
                    .padding(.bottom, 24)
                }
            }
            .navigationTitle("Marathon Plan Details")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                        .foregroundStyle(AppTheme.mint)
                }
            }
            .toolbarColorScheme(.dark, for: .navigationBar)
        }
    }

    private func buildDisplayWorkouts(for week: MarathonPlanWeek) -> [PlannedWorkout] {
        guard week.startDate == nil, isLastWeek(week) else { return week.workouts }
        // On race week, only override Sunday to show the marathon race entry.
        // Saturday (and any other planner-generated day) is left untouched so the
        // taper logic in the backend planner stays in control.
        return week.workouts.map { workout in
            guard workout.day.lowercased().contains("sun") else { return workout }
            return PlannedWorkout(
                day: workout.day,
                title: "Marathon Race",
                category: workout.category,
                intensity: "race",
                details: "Race day - 42.2 km marathon",
                purpose: workout.purpose,
                distanceKm: 42.2,
                durationMinutes: workout.durationMinutes,
                coachingFocus: workout.coachingFocus
            )
        }
    }

    private func isLastWeek(_ week: MarathonPlanWeek) -> Bool {
        let allWeeks = planBlock.weeks.sorted { $0.week < $1.week }
        return week.week == allWeeks.last?.week
    }
}

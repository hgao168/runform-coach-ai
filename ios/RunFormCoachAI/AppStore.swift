import Foundation

@MainActor
final class AppStore: ObservableObject {
    @Published var profile: TesterProfile {
        didSet { saveProfile() }
    }

    @Published private(set) var appUserID: String
    @Published private(set) var accessToken: String?
    @Published private(set) var currentUser: UserResponse?
    @Published private(set) var stravaStatus: StravaStatusResponse?

    @Published private(set) var history: [AnalysisHistoryItem] = []
    @Published private(set) var savedPlans: [SavedPlan] = []
    @Published private(set) var nextWeekPlan: SavedPlan?
    @Published private(set) var manualNextWeekPlan: ManualNextWeekPlan?

    @Published private(set) var challenges: [ChallengeInfo] = []
    @Published private(set) var selectedChallenge: ChallengeInfo?
    @Published private(set) var leaderboard: [ChallengeLeaderboardEntry] = []
    @Published private(set) var isFetchingChallenges = false
    @Published private(set) var isJoiningChallenge = false
    @Published private(set) var challengeError: String?

    
    var latestCoachingIssues: [FormIssueContext] {
        guard let latest = history.first else { return [] }
        return latest.result.issues.map { issue in
            FormIssueContext(
                title: issue.title,
                severity: issue.severity,
                explanation: issue.explanation,
                exerciseNames: issue.recommendedExercises.map(\.name)
            )
        }
    }

    var latestAnalysisSummary: String? {
        history.first?.result.summary
    }

    var latestAnalysisConfidence: Double? {
        history.first?.result.confidence
    }

    private var profileRequestRevision = 0
    @Published private(set) var isSavingProfile = false

    private let profileKey = "tester.profile.v1"
    private let appUserIDKey = "app.user.id.v1"
    private let accessTokenKey = "auth.access.token.v1"
    private let currentUserKey = "auth.current.user.v1"
    private let stravaStatusKey = "strava.status.v1"
    private let historyKey = "analysis.history.v1"
    private let savedPlansKey = "saved.plans.v1"
    private let nextWeekPlanKey = "next.week.plan.v1"
    private let manualNextWeekPlanKey = "manual.next.week.plan.v1"
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()

    private func accountKey(_ base: String) -> String {
        "\(base).account.\(appUserID)"
    }

    init() {
        encoder.dateEncodingStrategy = .iso8601
        decoder.dateDecodingStrategy = .iso8601

        if let storedAppUserID = UserDefaults.standard.string(forKey: appUserIDKey), !storedAppUserID.isEmpty {
            appUserID = storedAppUserID
        } else {
            let newAppUserID = UUID().uuidString
            appUserID = newAppUserID
            UserDefaults.standard.set(newAppUserID, forKey: appUserIDKey)
        }
        profile = TesterProfile()

        let storedToken = UserDefaults.standard.string(forKey: accessTokenKey)
        let storedUser = UserDefaults.standard.data(forKey: currentUserKey)
            .flatMap { try? decoder.decode(UserResponse.self, from: $0) }
        if let storedToken, storedToken.hasPrefix("rf1."),
           let storedUser, storedUser.id == appUserID {
            accessToken = storedToken
            currentUser = storedUser
        } else {
            // Old deterministic tokens and global data keys cannot establish
            // ownership. Keep old records untouched but do not attribute them
            // to a new guest or account.
            accessToken = nil
            currentUser = nil
            if storedToken != nil || storedUser != nil {
                appUserID = UUID().uuidString
                UserDefaults.standard.set(appUserID, forKey: appUserIDKey)
                UserDefaults.standard.removeObject(forKey: accessTokenKey)
                UserDefaults.standard.removeObject(forKey: currentUserKey)
            }
        }

        if let data = UserDefaults.standard.data(forKey: accountKey(profileKey)),
           let savedProfile = try? decoder.decode(TesterProfile.self, from: data) {
            profile = savedProfile
        }
        if let user = currentUser {
            alignProfileWithAuthenticatedUser(user)
        }

        if let data = UserDefaults.standard.data(forKey: accountKey(stravaStatusKey)),
           let savedStatus = try? decoder.decode(StravaStatusResponse.self, from: data) {
            stravaStatus = savedStatus
        } else {
            stravaStatus = nil
        }

        loadHistory()
        loadSavedPlans()
        loadNextWeekPlan()
        loadManualNextWeekPlan()
    }

    func buildDefaultManualNextWeekPlan(referenceDate: Date = Date()) -> ManualNextWeekPlan {
        let calendar = Calendar.current
        let startOfToday = calendar.startOfDay(for: referenceDate)
        let weekday = calendar.component(.weekday, from: startOfToday)
        let untilMonday = (9 - weekday) % 7
        let daysToAdd = untilMonday == 0 ? 7 : untilMonday
        let monday = calendar.date(byAdding: .day, value: daysToAdd, to: startOfToday) ?? startOfToday

        let dayNames = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
        let days = dayNames.enumerated().map { index, dayName in
            ManualWeekDayPlan(
                date: calendar.date(byAdding: .day, value: index, to: monday) ?? monday,
                dayName: dayName,
                planText: ""
            )
        }

        let sunday = calendar.date(byAdding: .day, value: 6, to: monday) ?? monday
        return ManualNextWeekPlan(
            id: UUID(),
            weekStartMonday: monday,
            weekEndSunday: sunday,
            createdAt: Date(),
            updatedAt: Date(),
            days: days
        )
    }

    func saveManualNextWeekPlan(days: [ManualWeekDayPlan]) {
        guard let monday = days.first?.date, let sunday = days.last?.date else { return }

        let now = Date()
        let currentID = manualNextWeekPlan?.id ?? UUID()
        let createdAt = manualNextWeekPlan?.createdAt ?? now

        manualNextWeekPlan = ManualNextWeekPlan(
            id: currentID,
            weekStartMonday: monday,
            weekEndSunday: sunday,
            createdAt: createdAt,
            updatedAt: now,
            days: days
        )
        saveManualNextWeekPlanToStorage()
    }

    func addHistory(result: AnalysisResponse, videoURL: URL?) {
        let item = AnalysisHistoryItem(
            id: UUID(),
            createdAt: Date(),
            videoFilename: videoURL?.lastPathComponent ?? "running-video.mov",
            result: result,
            feedback: nil
        )
        history.insert(item, at: 0)
        saveHistory()
    }

    func updateFeedback(for itemID: UUID, feedback: AnalysisFeedback) {
        guard let index = history.firstIndex(where: { $0.id == itemID }) else { return }
        history[index].feedback = feedback
        saveHistory()
    }

    func clearHistory() {
        history.removeAll()
        saveHistory()
    }

    func savePlan(_ plan: TrainingPlanResponse, target: String, weeklyKm: Double) {
        let item = SavedPlan(
            id: UUID(),
            createdAt: Date(),
            target: target,
            weeklyKm: weeklyKm,
            plan: plan
        )
        savedPlans.insert(item, at: 0)
        saveSavedPlans()
    }

    /// Auto-called after plan generation. Sets nextWeekPlan AND adds to history.
    func setNextWeekPlan(_ plan: TrainingPlanResponse, target: String, weeklyKm: Double) {
        let item = SavedPlan(
            id: UUID(),
            createdAt: Date(),
            target: target,
            weeklyKm: weeklyKm,
            plan: plan
        )
        nextWeekPlan = item
        saveNextWeekPlan()
        // Also insert into saved plans history (deduplicate by replacing same target on same day)
        savedPlans.removeAll {
            $0.target == target &&
            Calendar.current.isDate($0.createdAt, inSameDayAs: item.createdAt)
        }
        savedPlans.insert(item, at: 0)
        saveSavedPlans()
    }

    func deleteSavedPlan(id: UUID) {
        savedPlans.removeAll { $0.id == id }
        saveSavedPlans()
    }

    // MARK: - Workout logging

    func logWorkout(planID: UUID, workoutID: String, status: WorkoutStatus) {
        if nextWeekPlan?.id == planID {
            nextWeekPlan?.workoutLogs[workoutID] = status
            saveNextWeekPlan()
        }
        if let idx = savedPlans.firstIndex(where: { $0.id == planID }) {
            savedPlans[idx].workoutLogs[workoutID] = status
            saveSavedPlans()
        }
    }

    func workoutStatus(planID: UUID, workoutID: String) -> WorkoutStatus? {
        if nextWeekPlan?.id == planID {
            return nextWeekPlan?.workoutLogs[workoutID]
        }
        return savedPlans.first(where: { $0.id == planID })?.workoutLogs[workoutID]
    }

    func clearWorkoutLog(planID: UUID, workoutID: String) {
        if nextWeekPlan?.id == planID {
            nextWeekPlan?.workoutLogs.removeValue(forKey: workoutID)
            saveNextWeekPlan()
        }
        if let idx = savedPlans.firstIndex(where: { $0.id == planID }) {
            savedPlans[idx].workoutLogs.removeValue(forKey: workoutID)
            saveSavedPlans()
        }
    }

    // MARK: - Challenges

    func fetchChallenges() async {
        isFetchingChallenges = true
        challengeError = nil
        do {
            challenges = try await APIClient.shared.fetchChallenges(iosUserID: appUserID)
            if let firstActive = challenges.first(where: { $0.status == "active" }) {
                selectedChallenge = firstActive
            }
        } catch {
            challengeError = error.localizedDescription
        }
        isFetchingChallenges = false
    }

    func joinChallenge(challengeID: String) async {
        isJoiningChallenge = true
        challengeError = nil
        do {
            let response = try await APIClient.shared.joinChallenge(challengeID: challengeID, iosUserID: appUserID)
            // Refresh challenge list to pick up joined state
            challenges = try await APIClient.shared.fetchChallenges(iosUserID: appUserID)
            if let updated = challenges.first(where: { $0.id == challengeID }) {
                selectedChallenge = updated
            }
        } catch {
            challengeError = error.localizedDescription
        }
        isJoiningChallenge = false
    }

    func fetchLeaderboard(for challengeID: String) async {
        challengeError = nil
        do {
            leaderboard = try await APIClient.shared.fetchLeaderboard(challengeID: challengeID, iosUserID: appUserID)
        } catch {
            challengeError = error.localizedDescription
        }
    }

    func checkIn(for challengeID: String) async {
        challengeError = nil
        do {
            let response = try await APIClient.shared.checkIn(challengeID: challengeID, userID: appUserID)
            // Refresh challenge list to update completed_days / today_completed
            challenges = try await APIClient.shared.fetchChallenges(iosUserID: appUserID)
            if let updated = challenges.first(where: { $0.id == challengeID }) {
                selectedChallenge = updated
            }
        } catch {
            challengeError = error.localizedDescription
        }
    }

    private func saveProfile() {
        guard let data = try? encoder.encode(profile) else { return }
        UserDefaults.standard.set(data, forKey: accountKey(profileKey))
    }

    func updateStravaStatus(_ status: StravaStatusResponse?) {
        stravaStatus = status
        saveStravaStatus()
    }

    func signIn(_ response: AuthResponse) {
        let guestDraft = currentUser == nil ? profile : nil
        accessToken = response.accessToken
        currentUser = response.user
        appUserID = response.user.id
        if let data = UserDefaults.standard.data(forKey: accountKey(profileKey)),
           let storedProfile = try? decoder.decode(TesterProfile.self, from: data) {
            profile = storedProfile
        } else {
            profile = guestDraft ?? TesterProfile()
        }
        loadHistory()
        loadSavedPlans()
        loadNextWeekPlan()
        loadManualNextWeekPlan()
        if let data = UserDefaults.standard.data(forKey: accountKey(stravaStatusKey)),
           let storedStatus = try? decoder.decode(StravaStatusResponse.self, from: data) {
            stravaStatus = storedStatus
        } else {
            stravaStatus = nil
        }

        // Keep local profile aligned with the authenticated backend user.
        alignProfileWithAuthenticatedUser(response.user)
        if let backendName = response.user.name?.trimmingCharacters(in: .whitespacesAndNewlines), !backendName.isEmpty {
            let nicknameEmpty = profile.nickname.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            let firstNameEmpty = profile.firstName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            let lastNameEmpty = profile.lastName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            if nicknameEmpty || (firstNameEmpty && lastNameEmpty) {
                profile.nickname = backendName
            }
        }

        UserDefaults.standard.set(response.accessToken, forKey: accessTokenKey)
        UserDefaults.standard.set(response.user.id, forKey: appUserIDKey)
        if let userData = try? encoder.encode(response.user) {
            UserDefaults.standard.set(userData, forKey: currentUserKey)
        }
        saveProfile()
        profileRequestRevision += 1
        isSavingProfile = false
        Task { await refreshRemoteProfile() }
    }

    func refreshRemoteProfile() async {
        guard let user = currentUser, let token = accessToken, user.id == appUserID, !isSavingProfile else { return }
        profileRequestRevision += 1
        let revision = profileRequestRevision
        guard let remote = try? await APIClient.shared.fetchProfile(userID: user.id),
              remote.iosUserId == user.id,
              profileRequestRevision == revision, currentUser?.id == user.id, accessToken == token else { return }
        profile = remote.applying(to: profile)
        alignProfileWithAuthenticatedUser(user)
    }

    func saveRemoteProfile(edited: TesterProfile, baseline: TesterProfile) async throws {
        guard let user = currentUser, let token = accessToken, user.id == appUserID, !isSavingProfile else {
            throw APIError.configuration("Sign in to sync account data.")
        }
        profileRequestRevision += 1
        let revision = profileRequestRevision
        isSavingProfile = true
        defer {
            if profileRequestRevision == revision {
                isSavingProfile = false
            }
        }
        let changes = ProfileUpdate.changes(for: user.id, from: baseline, to: edited)
        let result = try await APIClient.shared.saveProfile(changes)
        guard result.saved, result.iosUserId == user.id,
              profileRequestRevision == revision, currentUser?.id == user.id, accessToken == token else {
            throw APIError.configuration("Could not confirm the profile save.")
        }
        profile = changes.applying(to: profile)
        alignProfileWithAuthenticatedUser(user)
    }

    private func alignProfileWithAuthenticatedUser(_ user: UserResponse) {
        let authenticatedEmail = user.email.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !authenticatedEmail.isEmpty else { return }

        if profile.email != authenticatedEmail {
            profile.email = authenticatedEmail
            saveProfile()
        }
    }

    func signOut() {
        accessToken = nil
        currentUser = nil
        stravaStatus = nil
        let newAppUserID = UUID().uuidString
        appUserID = newAppUserID
        profile = TesterProfile()
        history = []
        savedPlans = []
        nextWeekPlan = nil
        manualNextWeekPlan = nil
        challenges = []
        selectedChallenge = nil
        leaderboard = []

        UserDefaults.standard.removeObject(forKey: accessTokenKey)
        UserDefaults.standard.removeObject(forKey: currentUserKey)
        UserDefaults.standard.set(newAppUserID, forKey: appUserIDKey)
    }

    private func saveStravaStatus() {
        guard let stravaStatus,
              let data = try? encoder.encode(stravaStatus) else {
            UserDefaults.standard.removeObject(forKey: accountKey(stravaStatusKey))
            return
        }
        UserDefaults.standard.set(data, forKey: accountKey(stravaStatusKey))
    }

    private func loadHistory() {
        guard let data = UserDefaults.standard.data(forKey: accountKey(historyKey)),
              let savedHistory = try? decoder.decode([AnalysisHistoryItem].self, from: data) else {
            history = []
            return
        }
        history = savedHistory.sorted { $0.createdAt > $1.createdAt }
    }

    private func saveHistory() {
        guard let data = try? encoder.encode(history) else { return }
        UserDefaults.standard.set(data, forKey: accountKey(historyKey))
    }

    private func loadSavedPlans() {
        guard let data = UserDefaults.standard.data(forKey: accountKey(savedPlansKey)),
              let plans = try? decoder.decode([SavedPlan].self, from: data) else {
            savedPlans = []
            return
        }
        savedPlans = plans.sorted { $0.createdAt > $1.createdAt }
    }

    private func saveSavedPlans() {
        guard let data = try? encoder.encode(savedPlans) else { return }
        UserDefaults.standard.set(data, forKey: accountKey(savedPlansKey))
    }

    private func loadNextWeekPlan() {
        guard let data = UserDefaults.standard.data(forKey: accountKey(nextWeekPlanKey)),
              let item = try? decoder.decode(SavedPlan.self, from: data) else {
            nextWeekPlan = nil
            return
        }
        nextWeekPlan = item
    }

    private func saveNextWeekPlan() {
        guard let item = nextWeekPlan,
              let data = try? encoder.encode(item) else { return }
        UserDefaults.standard.set(data, forKey: accountKey(nextWeekPlanKey))
    }

    private func loadManualNextWeekPlan() {
        guard let data = UserDefaults.standard.data(forKey: accountKey(manualNextWeekPlanKey)),
              let item = try? decoder.decode(ManualNextWeekPlan.self, from: data) else {
            manualNextWeekPlan = nil
            return
        }
        manualNextWeekPlan = item
    }

    private func saveManualNextWeekPlanToStorage() {
        guard let item = manualNextWeekPlan,
              let data = try? encoder.encode(item) else { return }
        UserDefaults.standard.set(data, forKey: accountKey(manualNextWeekPlanKey))
    }
}

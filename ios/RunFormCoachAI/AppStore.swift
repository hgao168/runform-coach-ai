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

    @Published private(set) var savedDataSyncFailed = false
    @Published private(set) var savedDataSyncConflict = false
    private var recordSession = UUID()
    private var syncingRecords = false
    private var refreshRecordsAgain = false
    private var accountRecords: [String: AccountRecordCacheItem] = [:]
    private let recordCacheKey = "account.record.sync.v1"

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
        startAccountRecordSync()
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
        if let plan = manualNextWeekPlan {
            queueRecord(.manualPlan, "current", date: plan.updatedAt, fields: .init(manualPlan: plan))
        }
        saveManualNextWeekPlanToStorage()
        refreshAccountRecords()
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
        queueHistoryRecord(item)
        saveHistory()
        refreshAccountRecords()
    }

    func updateFeedback(for itemID: UUID, feedback: AnalysisFeedback) {
        guard let index = history.firstIndex(where: { $0.id == itemID }) else { return }
        history[index].feedback = feedback
        queueRecord(.history, itemID.uuidString.lowercased(), date: history[index].createdAt, fields: .init(feedback: feedback))
        saveHistory()
        refreshAccountRecords()
    }

    func clearHistory() {
        for item in history {
            queueRecord(.history, item.id.uuidString.lowercased(), date: item.createdAt, fields: nil)
        }
        history.removeAll()
        saveHistory()
        refreshAccountRecords()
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
        queuePlanRecord(item)
        saveSavedPlans()
        refreshAccountRecords()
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
        queuePlanRecord(item)
        queueRecord(.activePlan, "current", date: item.createdAt, fields: .init(planId: item.id.uuidString.lowercased()))
        saveNextWeekPlan()
        // Keep earlier records available across devices. The active selection identifies this generation.
        savedPlans.insert(item, at: 0)
        saveSavedPlans()
        refreshAccountRecords()
    }

    func deleteSavedPlan(id: UUID) {
        guard let item = savedPlans.first(where: { $0.id == id }) else { return }
        queueRecord(.plan, id.uuidString.lowercased(), date: item.createdAt, fields: nil)
        savedPlans.removeAll { $0.id == id }
        if nextWeekPlan?.id == id {
            nextWeekPlan = nil
            queueRecord(.activePlan, "current", date: .now, fields: nil)
            saveNextWeekPlan()
        }
        saveSavedPlans()
        refreshAccountRecords()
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
        queueWorkoutLogs(planId: planID)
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
        queueWorkoutLogs(planId: planID)
    }

    private func queueWorkoutLogs(planId: UUID) {
        let item = savedPlans.first { $0.id == planId } ?? nextWeekPlan.flatMap { $0.id == planId ? $0 : nil }
        guard let item else { return }
        let id = planId.uuidString.lowercased()
        if accountRecords[recordKey(.plan, id)] == nil {
            queuePlanRecord(item)
        } else {
            queueRecord(.plan, id, date: item.createdAt, fields: .init(workoutLogs: item.workoutLogs))
        }
        refreshAccountRecords()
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
        startAccountRecordSync()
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
        recordSession = UUID()
        syncingRecords = false
        refreshRecordsAgain = false
        savedDataSyncFailed = false
        savedDataSyncConflict = false
        accountRecords = [:]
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
        guard let item = nextWeekPlan, let data = try? encoder.encode(item) else {
            UserDefaults.standard.removeObject(forKey: accountKey(nextWeekPlanKey))
            return
        }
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
        guard let item = manualNextWeekPlan, let data = try? encoder.encode(item) else {
            UserDefaults.standard.removeObject(forKey: accountKey(manualNextWeekPlanKey))
            return
        }
        UserDefaults.standard.set(data, forKey: accountKey(manualNextWeekPlanKey))
    }
}

extension AppStore {
    func refreshAccountRecords() {
        guard let token = accessToken, currentUser?.id == appUserID else { return }
        if syncingRecords {
            refreshRecordsAgain = true
            return
        }

        let session = recordSession
        let account = appUserID
        syncingRecords = true
        Task {
            defer {
                if recordSession == session { syncingRecords = false }
            }
            do {
                repeat {
                    refreshRecordsAgain = false
                    prepareExistingRecords()
                    var conflict = false
                    for collection in RecordCollection.allCases {
                        if try await syncRecords(collection, token: token, account: account, session: session) {
                            conflict = true
                        }
                    }
                    guard session == recordSession else { return }
                    savedDataSyncConflict = accountRecords.values.contains { $0.conflicted == true }
                    savedDataSyncFailed = conflict || savedDataSyncConflict
                } while refreshRecordsAgain
            } catch {
                if session == recordSession && !(error is CancellationError) {
                    savedDataSyncFailed = true
                }
            }
        }
    }

    func reapplyAccountRecordConflicts() {
        for key in Array(accountRecords.keys) {
            accountRecords[key]?.reapplyConflict()
        }
        persistRecordCache()
        refreshAccountRecords()
    }

    private func startAccountRecordSync() {
        recordSession = UUID()
        syncingRecords = false
        refreshRecordsAgain = false
        savedDataSyncFailed = false
        savedDataSyncConflict = false
        let stored = UserDefaults.standard.data(forKey: accountKey(recordCacheKey))
        accountRecords = stored.flatMap { try? decoder.decode([String: AccountRecordCacheItem].self, from: $0) } ?? [:]
        refreshAccountRecords()
    }

    private func persistRecordCache() {
        guard let data = try? encoder.encode(accountRecords) else { return }
        UserDefaults.standard.set(data, forKey: accountKey(recordCacheKey))
    }

    private func recordKey(_ collection: RecordCollection, _ id: String) -> String {
        collection.rawValue + "/" + id
    }

    private func prepareExistingRecords() {
        for item in history where accountRecords[recordKey(.history, item.id.uuidString.lowercased())] == nil {
            queueHistoryRecord(item)
        }
        for item in savedPlans where accountRecords[recordKey(.plan, item.id.uuidString.lowercased())] == nil {
            queuePlanRecord(item)
        }
        if let plan = nextWeekPlan, accountRecords[recordKey(.activePlan, "current")] == nil {
            if accountRecords[recordKey(.plan, plan.id.uuidString.lowercased())] == nil {
                queuePlanRecord(plan)
            }
            queueRecord(.activePlan, "current", date: plan.createdAt, fields: .init(planId: plan.id.uuidString.lowercased()), legacyImport: true)
        }
        if let manual = manualNextWeekPlan, accountRecords[recordKey(.manualPlan, "current")] == nil {
            queueRecord(.manualPlan, "current", date: manual.updatedAt, fields: .init(manualPlan: manual), legacyImport: true)
        }
    }

    private func queueHistoryRecord(_ item: AnalysisHistoryItem) {
        queueRecord(.history, item.id.uuidString.lowercased(), date: item.createdAt, fields: .history(item))
    }

    private func queuePlanRecord(_ item: SavedPlan) {
        queueRecord(.plan, item.id.uuidString.lowercased(), date: item.createdAt, fields: .plan(item))
    }

    private func queueRecord(_ collection: RecordCollection, _ recordId: String, date: Date, fields: AccountRecordFields?, legacyImport: Bool = false) {
        guard accessToken != nil, currentUser?.id == appUserID else { return }
        let key = recordKey(collection, recordId)
        var item = accountRecords[key] ?? AccountRecordCacheItem()
        let combined = fields.map { item.pending?.fields?.merged(with: $0) ?? $0 }
        item.pending = PendingAccountRecord(
            id: UUID(),
            expectedRevision: item.pending?.expectedRevision ?? item.revision,
            createdAt: Int64((date.timeIntervalSince1970 * 1_000).rounded()),
            fields: combined,
            delete: fields == nil,
            isLegacyImport: legacyImport
        )
        accountRecords[key] = item
        persistRecordCache()
    }

    private func syncRecords(
        _ collection: RecordCollection,
        token: String,
        account: String,
        session: UUID
    ) async throws -> Bool {
        let prefix = collection.rawValue + "/"
        let keys = accountRecords.keys.filter {
            $0.hasPrefix(prefix) && accountRecords[$0]?.pending != nil && accountRecords[$0]?.conflicted != true
        }.sorted()
        var conflict = false

        for key in keys {
            try requireRecordsSession(account: account, token: token, session: session)
            guard let pending = accountRecords[key]?.pending else { continue }
            let id = String(key.dropFirst(prefix.count))
            do {
                let response = try await APIClient.shared.writeAccountRecord(collection, recordId: id, pending: pending, token: token)
                try requireRecordsSession(account: account, token: token, session: session)
                var item = accountRecords[key] ?? AccountRecordCacheItem()
                item.revision = response.revision
                item.baseline = response.fields
                item.conflicted = false
                if item.pending?.id == pending.id {
                    item.pending = nil
                    applyAccountRecord(response, for: collection)
                } else {
                    item.pending = item.pending?.afterAcknowledging(revision: response.revision)
                }
                accountRecords[key] = item
                persistRecordCache()
            } catch APIError.server(_, 409) {
                try requireRecordsSession(account: account, token: token, session: session)
                if pending.isLegacyImport, accountRecords[key]?.pending?.id == pending.id {
                    accountRecords[key] = AccountRecordCacheItem()
                    persistRecordCache()
                } else {
                    conflict = true
                }
            }
        }

        var cursor: String?
        repeat {
            try requireRecordsSession(account: account, token: token, session: session)
            let page = try await APIClient.shared.fetchAccountRecords(collection, after: cursor, token: token)
            try requireRecordsSession(account: account, token: token, session: session)
            for record in page.records {
                let key = recordKey(collection, record.recordId)
                let cached = accountRecords[key]
                let finalDeletion = record.fields == nil && (collection == .history || collection == .plan)
                if (cached?.pending == nil || finalDeletion) && (cached?.revision ?? 0) <= record.revision {
                    applyAccountRecord(record, for: collection)
                    accountRecords[key] = AccountRecordCacheItem(revision: record.revision, baseline: record.fields)
                } else {
                    accountRecords[key]?.receiveRemote(record)
                }
            }
            persistRecordCache()
            if let next = page.nextAfter, cursor == next {
                throw APIError.server("Invalid account records cursor.")
            }
            cursor = page.nextAfter
        } while cursor != nil
        return conflict
    }

    private func requireRecordsSession(account: String, token: String, session: UUID) throws {
        guard recordSession == session, currentUser?.id == account, accessToken == token else {
            throw CancellationError()
        }
        try Task.checkCancellation()
    }

    private func applyAccountRecord(_ record: AccountRecordVersion, for collection: RecordCollection) {
        switch collection {
        case .history:
            guard let id = UUID(uuidString: record.recordId) else { return }
            if let fields = record.fields {
                guard let result = fields.result else { return }
                let item = AnalysisHistoryItem(
                    id: id,
                    createdAt: record.date,
                    videoFilename: fields.videoFilename ?? "running-video",
                    result: result,
                    feedback: fields.feedback
                )
                if let index = history.firstIndex(where: { $0.id == id }) {
                    history[index] = item
                } else {
                    history.append(item)
                }
                history.sort { $0.createdAt > $1.createdAt }
            } else {
                history.removeAll { $0.id == id }
            }
            saveHistory()
        case .plan:
            guard let id = UUID(uuidString: record.recordId) else { return }
            if let fields = record.fields {
                guard let plan = fields.plan else { return }
                let item = SavedPlan(
                    id: id,
                    createdAt: record.date,
                    target: fields.target ?? plan.racePlan?.target ?? (plan.marathonPlan == nil ? "General Fitness" : "Marathon"),
                    weeklyKm: fields.weeklyKm ?? plan.plannedWeeklyKm,
                    plan: plan,
                    workoutLogs: fields.workoutLogs ?? [:]
                )
                if let index = savedPlans.firstIndex(where: { $0.id == id }) {
                    savedPlans[index] = item
                } else {
                    savedPlans.append(item)
                }
                savedPlans.sort { $0.createdAt > $1.createdAt }
                if nextWeekPlan?.id == id {
                    nextWeekPlan = item
                    saveNextWeekPlan()
                }
            } else {
                savedPlans.removeAll { $0.id == id }
                if nextWeekPlan?.id == id {
                    nextWeekPlan = nil
                    saveNextWeekPlan()
                }
            }
            saveSavedPlans()
        case .activePlan:
            let id = (record.fields?.planId).flatMap { UUID(uuidString: $0) }
            nextWeekPlan = savedPlans.first { $0.id == id }
            saveNextWeekPlan()
        case .manualPlan:
            manualNextWeekPlan = record.fields?.manualPlan
            saveManualNextWeekPlanToStorage()
        }
    }
}

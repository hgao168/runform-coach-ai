import Foundation

enum RecordCollection: String, CaseIterable {
    case history
    case plan
    case activePlan = "active-plan"
    case manualPlan = "manual-plan"
}

struct AccountRecordFields: Codable, Equatable {
    var result: AnalysisResponse?
    var videoFilename: String?
    var feedback: AnalysisFeedback?
    var plan: TrainingPlanResponse?
    var target: String?
    var weeklyKm: Double?
    var planType: String?
    var workoutLogs: [String: WorkoutStatus]?
    var planId: String?
    var manualPlan: ManualNextWeekPlan?

    enum CodingKeys: String, CodingKey {
        case result, feedback, plan, target
        case videoFilename = "video_filename"
        case weeklyKm = "weekly_km"
        case planType = "plan_type"
        case workoutLogs = "workout_logs"
        case planId = "plan_id"
        case manualPlan = "manual_plan"
    }

    static func history(_ item: AnalysisHistoryItem) -> Self {
        Self(result: item.result, videoFilename: item.videoFilename, feedback: item.feedback)
    }

    static func plan(_ item: SavedPlan) -> Self {
        Self(
            plan: item.plan,
            target: item.target,
            weeklyKm: item.weeklyKm,
            planType: item.plan.marathonPlan != nil ? "marathon" : item.plan.racePlan != nil ? "race" : "weekly",
            workoutLogs: item.workoutLogs
        )
    }

    func conflicts(with remote: Self, baseline: Self) -> Bool {
        (result != nil && baseline.result != remote.result) ||
        (videoFilename != nil && baseline.videoFilename != remote.videoFilename) ||
        (feedback != nil && baseline.feedback != remote.feedback) ||
        (plan != nil && baseline.plan != remote.plan) ||
        (target != nil && baseline.target != remote.target) ||
        (weeklyKm != nil && baseline.weeklyKm != remote.weeklyKm) ||
        (planType != nil && baseline.planType != remote.planType) ||
        (workoutLogs != nil && baseline.workoutLogs != remote.workoutLogs) ||
        (planId != nil && baseline.planId != remote.planId) ||
        (manualPlan != nil && baseline.manualPlan != remote.manualPlan)
    }

    func merged(with changes: Self) -> Self {
        Self(
            result: changes.result ?? result,
            videoFilename: changes.videoFilename ?? videoFilename,
            feedback: changes.feedback ?? feedback,
            plan: changes.plan ?? plan,
            target: changes.target ?? target,
            weeklyKm: changes.weeklyKm ?? weeklyKm,
            planType: changes.planType ?? planType,
            workoutLogs: changes.workoutLogs ?? workoutLogs,
            planId: changes.planId ?? planId,
            manualPlan: changes.manualPlan ?? manualPlan
        )
    }
}

struct AccountRecordVersion: Codable {
    let recordId: String
    let revision: Int
    let createdAt: Int64
    let fields: AccountRecordFields?

    var date: Date { Date(timeIntervalSince1970: Double(createdAt) / 1_000) }

    enum CodingKeys: String, CodingKey {
        case recordId = "record_id"
        case revision, fields
        case createdAt = "created_at"
    }
}

struct AccountRecordPage: Decodable {
    let records: [AccountRecordVersion]
    let nextAfter: String?

    enum CodingKeys: String, CodingKey {
        case records
        case nextAfter = "next_after"
    }
}

struct PendingAccountRecord: Codable {
    let id: UUID
    let expectedRevision: Int
    let createdAt: Int64
    let fields: AccountRecordFields?
    let delete: Bool
    var isLegacyImport = false

    enum CodingKeys: String, CodingKey {
        case id
        case expectedRevision = "expected_revision"
        case createdAt = "created_at"
        case fields, delete, isLegacyImport
    }

    func afterAcknowledging(revision: Int) -> Self {
        Self(id: id, expectedRevision: revision, createdAt: createdAt, fields: fields, delete: delete, isLegacyImport: isLegacyImport)
    }
}

struct AccountRecordCacheItem: Codable {
    var revision = 0
    var pending: PendingAccountRecord?
    var baseline: AccountRecordFields?
    var conflicted: Bool?

    mutating func receiveRemote(_ remote: AccountRecordVersion) {
        guard remote.revision > revision, let pending else { return }
        if let changes = pending.fields, let existing = baseline, let fields = remote.fields {
            conflicted = changes.conflicts(with: fields, baseline: existing)
        } else {
            conflicted = true
        }
        revision = remote.revision
        baseline = remote.fields
        if conflicted == false {
            self.pending = pending.afterAcknowledging(revision: remote.revision)
        }
    }

    mutating func reapplyConflict() {
        guard conflicted == true else { return }
        pending = pending?.afterAcknowledging(revision: revision)
        conflicted = false
    }
}

extension APIClient {
    func fetchAccountRecords(
        _ collection: RecordCollection,
        after: String?,
        token: String
    ) async throws -> AccountRecordPage {
        let endpoint = try accountRecordsURL(collection)
        guard var components = URLComponents(url: endpoint, resolvingAgainstBaseURL: false) else {
            throw APIError.configuration("Invalid account records URL.")
        }
        if let after {
            components.queryItems = [URLQueryItem(name: "after", value: after)]
        }
        guard let url = components.url else { throw APIError.configuration("Invalid account records URL.") }
        return try await performAccountRecordRequest(URLRequest(url: url), token: token)
    }

    func writeAccountRecord(
        _ collection: RecordCollection,
        recordId: String,
        pending: PendingAccountRecord,
        token: String
    ) async throws -> AccountRecordVersion {
        let endpoint = try accountRecordsURL(collection).appendingPathComponent(recordId)
        var request = URLRequest(url: endpoint)
        request.httpMethod = "PUT"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        request.httpBody = try encoder.encode(pending)
        return try await performAccountRecordRequest(request, token: token)
    }

    private func accountRecordsURL(_ collection: RecordCollection) throws -> URL {
        try Self.resolvedBaseURL()
            .appendingPathComponent("account-records")
            .appendingPathComponent(collection.rawValue)
    }

    private func performAccountRecordRequest<Response: Decodable>(
        _ request: URLRequest,
        token: String
    ) async throws -> Response {
        var request = request
        request.timeoutInterval = 20
        request.setValue("Bearer " + token, forHTTPHeaderField: "Authorization")
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw APIError.server("Account data sync failed.", statusCode: (response as? HTTPURLResponse)?.statusCode)
        }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        return try decoder.decode(Response.self, from: data)
    }
}

import Foundation

final class APIClient {
    static let shared = APIClient()
    private static let maxRetries = 2
    private static let baseRetryDelay: TimeInterval = 0.5

    /// Resolved base URL — throws if not configured, instead of fatalError.
    private static func resolvedBaseURL() throws -> URL {
        if let urlString = Bundle.main.object(forInfoDictionaryKey: "BACKEND_BASE_URL") as? String,
           !urlString.isEmpty,
           let url = URL(string: urlString) {
            return url
        }
        throw APIError.configuration("BACKEND_BASE_URL is not configured. Check project.yml build settings.")
    }

    /// Resolved Strava base URL with fallback chain.
    private static func resolvedStravaBaseURL() throws -> URL {
        if let urlString = Bundle.main.object(forInfoDictionaryKey: "STRAVA_BACKEND_BASE_URL") as? String,
           !urlString.isEmpty,
           let url = URL(string: urlString) {
            return url
        }
        if let fallback = Bundle.main.object(forInfoDictionaryKey: "BACKEND_BASE_URL") as? String,
           !fallback.isEmpty,
           let fallbackURL = URL(string: fallback) {
            return fallbackURL
        }
        return try resolvedBaseURL()
    }

    /// Resolved auth base URL with optional explicit override.
    private static func resolvedAuthBaseURL() throws -> URL {
        if let urlString = Bundle.main.object(forInfoDictionaryKey: "AUTH_BACKEND_BASE_URL") as? String,
           !urlString.isEmpty,
           let url = URL(string: urlString) {
            return url
        }
        return try resolvedBaseURL()
    }

    // MARK: - Retry policy

    /// Retry an async throwing operation up to `maxRetries` times with exponential backoff.
    private static func withRetry<T>(_ operation: @escaping () async throws -> T) async throws -> T {
        var lastError: Error? = nil
        for attempt in 0...maxRetries {
            do {
                return try await operation()
            } catch {
                lastError = error
                // Do not retry on cancellation or configuration errors
                if error is CancellationError || error is APIError.ConfigurationError {
                    throw error
                }
                // Do not retry on HTTP 4xx client errors — they won't resolve on retry
                if let apiError = error as? APIError, case .server(_, let code) = apiError,
                   let statusCode = code, (400..<500).contains(statusCode) {
                    throw error
                }
                if attempt < maxRetries {
                    let delay = baseRetryDelay * pow(2.0, Double(attempt))
                    try? await Task.sleep(nanoseconds: UInt64(delay * 1_000_000_000))
                }
            }
        }
        throw lastError ?? APIError.server("Request failed after \(maxRetries + 1) attempts")
    }

    // MARK: - API Methods

    private func authorize(_ request: inout URLRequest) throws {
        guard let token = UserDefaults.standard.string(forKey: "auth.access.token.v1"),
              !token.isEmpty else {
            throw APIError.configuration("Sign in to sync account data.")
        }
        request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
    }

    private func currentAccountID() throws -> String {
        guard let userID = UserDefaults.standard.string(forKey: "app.user.id.v1"),
              !userID.isEmpty else {
            throw APIError.configuration("Sign in to sync account data.")
        }
        return userID
    }

    func analyzeMetrics(_ metrics: PoseMetrics) async throws -> AnalysisResponse {
        let baseURL = try Self.resolvedBaseURL()
        let endpoint = baseURL.appendingPathComponent("analyze-metrics")
        return try await Self.withRetry { [self] in
            var request = URLRequest(url: endpoint)
            request.httpMethod = "POST"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.timeoutInterval = 45
            request.httpBody = try JSONEncoder().encode(metrics)

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                let message = String(data: data, encoding: .utf8) ?? "Bad server response"
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            return try JSONDecoder().decode(AnalysisResponse.self, from: data)
        }
    }

    func fetchStravaConnectResponse(iosUserID: String, appCallbackURL: String? = nil) async throws -> StravaConnectResponse {
        let queryItems = appCallbackURL.map { [URLQueryItem(name: "app_callback_url", value: $0)] } ?? []
        return try await requestStrava(
            path: "connect",
            method: "GET",
            iosUserID: iosUserID,
            queryItems: queryItems,
            notFoundMessage: "Strava connect route not found",
            exhaustedMessage: "Unable to load Strava connect URL from available backends."
        )
    }

    func fetchStravaStatus(iosUserID: String) async throws -> StravaStatusResponse {
        try await requestStrava(
            path: "status",
            method: "GET",
            iosUserID: iosUserID,
            notFoundMessage: "Strava status route not found",
            exhaustedMessage: "Unable to load Strava status from available backends."
        )
    }

    func disconnectStrava(iosUserID: String) async throws -> StravaDisconnectResponse {
        try await requestStrava(
            path: "disconnect",
            method: "POST",
            iosUserID: iosUserID,
            body: ["ios_user_id": iosUserID],
            notFoundMessage: "Strava disconnect route not found",
            exhaustedMessage: "Unable to disconnect Strava from available backends."
        )
    }

    func syncStravaActivities(iosUserID: String) async throws -> StravaSyncResponse {
        try await requestStrava(
            path: "sync",
            method: "POST",
            iosUserID: iosUserID,
            body: ["ios_user_id": iosUserID],
            timeout: 30,
            notFoundMessage: "Strava sync route not found",
            exhaustedMessage: "Unable to sync Strava activities from available backends."
        )
    }

    func fetchStravaSummary(iosUserID: String, weeks: Int = 4) async throws -> StravaSummaryResponse {
        let baseURL = try Self.resolvedBaseURL()
        var components = URLComponents(url: baseURL.appendingPathComponent("integrations/strava/summary"), resolvingAgainstBaseURL: false)
        components?.queryItems = [
            URLQueryItem(name: "ios_user_id", value: iosUserID),
            URLQueryItem(name: "weeks", value: String(weeks))
        ]
        guard let endpoint = components?.url else {
            throw APIError.configuration("Failed to build Strava summary URL.")
        }

        return try await Self.withRetry { [self] in
            var request = URLRequest(url: endpoint)
            request.httpMethod = "GET"
            try self.authorize(&request)
            request.timeoutInterval = 20

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                let message = String(data: data, encoding: .utf8) ?? "Bad server response"
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            return try JSONDecoder().decode(StravaSummaryResponse.self, from: data)
        }
    }

    // Backward-compatible fallback only. Prefer analyzeMetrics(_:), because it sends numeric pose metrics instead of the raw video.
    func analyzeVideo(fileURL: URL) async throws -> AnalysisResponse {
        let baseURL = try Self.resolvedBaseURL()
        let endpoint = baseURL.appendingPathComponent("analyze")
        return try await Self.withRetry { [self] in
            var request = URLRequest(url: endpoint)
            request.httpMethod = "POST"
            request.timeoutInterval = 60

            let boundary = "Boundary-\(UUID().uuidString)"
            request.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")

            let videoData = try Data(contentsOf: fileURL)
            let filename = fileURL.lastPathComponent.isEmpty ? "running-video.mov" : fileURL.lastPathComponent
            let mimeType = filename.lowercased().hasSuffix(".mp4") ? "video/mp4" : "video/quicktime"

            request.httpBody = self.makeMultipartBody(
                fieldName: "video",
                filename: filename,
                mimeType: mimeType,
                data: videoData,
                boundary: boundary
            )

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                let message = String(data: data, encoding: .utf8) ?? "Bad server response"
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            return try JSONDecoder().decode(AnalysisResponse.self, from: data)
        }
    }

    func generateTrainingPlan(input: TrainingPlanInput) async throws -> TrainingPlanResponse {
        let baseURL = try Self.resolvedBaseURL()
        let endpoint = baseURL.appendingPathComponent("training-plan")
        return try await Self.withRetry { [self] in
            var request = URLRequest(url: endpoint)
            request.httpMethod = "POST"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.timeoutInterval = 30
            request.httpBody = try JSONEncoder().encode(input)

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                let message = String(data: data, encoding: .utf8) ?? "Bad server response"
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            let decoder = JSONDecoder()
            return try decoder.decode(TrainingPlanResponse.self, from: data)
        }
    }

    func fetchAthletes() async throws -> [AthleteListItem] {
        let baseURL = try Self.resolvedBaseURL()
        let endpoint = baseURL.appendingPathComponent("athletes")
        return try await Self.withRetry { [self] in
            var request = URLRequest(url: endpoint)
            request.httpMethod = "GET"
            request.timeoutInterval = 20

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                let message = String(data: data, encoding: .utf8) ?? "Bad server response"
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            return try JSONDecoder().decode([AthleteListItem].self, from: data)
        }
    }

    func compareWithAthlete(athleteId: String, metrics: PoseMetrics) async throws -> CompareResponse {
        let baseURL = try Self.resolvedBaseURL()
        let endpoint = baseURL.appendingPathComponent("api/v1/compare")
        return try await Self.withRetry { [self] in
            var request = URLRequest(url: endpoint)
            request.httpMethod = "POST"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.timeoutInterval = 30
            let language = Bundle.main.preferredLocalizations.first ?? "en"
            request.httpBody = try JSONEncoder().encode(
                CompareRequest(userMetrics: metrics, athleteId: athleteId, language: language)
            )

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                let message = String(data: data, encoding: .utf8) ?? "Bad server response"
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            return try JSONDecoder().decode(CompareResponse.self, from: data)
        }
    }

    func fetchSessions() async throws -> [RunSessionResponse] {
        let baseURL = try Self.resolvedBaseURL()
        var components = URLComponents(url: baseURL.appendingPathComponent("api/v1/sessions"), resolvingAgainstBaseURL: false)
        components?.queryItems = [URLQueryItem(name: "ios_user_id", value: try currentAccountID())]
        guard let endpoint = components?.url else {
            throw APIError.configuration("Failed to build sessions URL.")
        }
        return try await Self.withRetry { [self] in
            var request = URLRequest(url: endpoint)
            request.httpMethod = "GET"
            try self.authorize(&request)
            request.timeoutInterval = 20

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                let message = String(data: data, encoding: .utf8) ?? "Bad server response"
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            let decoder = JSONDecoder()
            decoder.dateDecodingStrategy = .iso8601
            return try decoder.decode([RunSessionResponse].self, from: data)
        }
    }

    func fetchWeeklyTrends() async throws -> WeeklyTrendsResponse {
        let baseURL = try Self.resolvedBaseURL()
        var components = URLComponents(url: baseURL.appendingPathComponent("api/v1/sessions/trends"), resolvingAgainstBaseURL: false)
        components?.queryItems = [URLQueryItem(name: "ios_user_id", value: try currentAccountID())]
        guard let endpoint = components?.url else {
            throw APIError.configuration("Failed to build session trends URL.")
        }
        return try await Self.withRetry { [self] in
            var request = URLRequest(url: endpoint)
            request.httpMethod = "GET"
            try self.authorize(&request)
            request.timeoutInterval = 20

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                let message = String(data: data, encoding: .utf8) ?? "Bad server response"
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            return try JSONDecoder().decode(WeeklyTrendsResponse.self, from: data)
        }
    }

    func saveProfile(iosUserID: String, profile: TesterProfile) async throws -> ProfileSaveResponse {
        let baseURL = try Self.resolvedBaseURL()
        let endpoint = baseURL.appendingPathComponent("profile")
        return try await Self.withRetry { [self] in
            var request = URLRequest(url: endpoint)
            request.httpMethod = "PUT"
            try self.authorize(&request)
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.timeoutInterval = 20

            let dateFormatter = ISO8601DateFormatter()
            dateFormatter.formatOptions = [.withFullDate]

            let payload = ProfileSaveRequest(
                iosUserId: iosUserID,
                firstName: profile.firstName.isEmpty ? nil : profile.firstName,
                lastName: profile.lastName.isEmpty ? nil : profile.lastName,
                nickname: profile.nickname.isEmpty ? nil : profile.nickname,
                level: profile.level.rawValue,
                weeklyMileageKm: profile.weeklyMileageKm,
                runningDaysPerWeek: profile.runningDaysPerWeek,
                heightCm: profile.heightCm,
                weightKg: profile.weightKg,
                target: profile.target,
                injuryNote: profile.injuryNote.isEmpty ? nil : profile.injuryNote,
                gender: profile.gender.rawValue,
                shoeSize: profile.shoeSize.isEmpty ? nil : profile.shoeSize,
                shoeBrandModel: profile.shoeBrandModel.isEmpty ? nil : profile.shoeBrandModel,
                legLengthCm: profile.legLengthCm,
                dateOfBirth: profile.dateOfBirth.map { dateFormatter.string(from: $0) },
                weeklyExerciseHours: profile.weeklyExerciseHours,
                email: nil
            )
            request.httpBody = try JSONEncoder().encode(payload)

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                let message = String(data: data, encoding: .utf8) ?? "Bad server response"
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            return try JSONDecoder().decode(ProfileSaveResponse.self, from: data)
        }
    }

    func register(email: String, password: String, name: String?) async throws -> AuthResponse {
        let payload = RegisterRequest(
            email: email,
            password: password,
            name: name?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == true ? nil : name
        )
        return try await requestAuth(
            path: "register",
            payload: payload,
            notFoundMessage: "Auth register route not found",
            exhaustedMessage: "Unable to reach auth service from available backends."
        )
    }

    func login(email: String, password: String) async throws -> AuthResponse {
        let payload = LoginRequest(email: email, password: password)
        return try await requestAuth(
            path: "login",
            payload: payload,
            notFoundMessage: "Auth login route not found",
            exhaustedMessage: "Unable to reach auth service from available backends."
        )
    }

    func googleAuth(accessToken: String) async throws -> AuthResponse {
        let endpoint = try Self.resolvedAuthBaseURL().appendingPathComponent("api/v1/auth/google")
        var request = URLRequest(url: endpoint)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.timeoutInterval = 20
        request.httpBody = try JSONEncoder().encode(GoogleAuthRequest(accessToken: accessToken))
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw APIError.server("Google sign-in service unavailable.")
        }
        guard (200..<300).contains(http.statusCode) else {
            throw APIError.server(
                Self.extractServerMessage(from: data, fallback: "Google sign-in failed."),
                statusCode: http.statusCode
            )
        }
        return try JSONDecoder().decode(AuthResponse.self, from: data)
    }

    func linkGoogle(password: String, idToken: String) async throws -> AuthResponse {
        let endpoint = try Self.resolvedAuthBaseURL()
            .appendingPathComponent("api/v1/auth/google/link")
        var request = URLRequest(url: endpoint)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.timeoutInterval = 20
        try authorize(&request)
        request.httpBody = try JSONEncoder().encode(GoogleLinkRequest(password: password, idToken: idToken))
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw APIError.server("Google linking service unavailable.")
        }
        guard (200..<300).contains(http.statusCode) else {
            throw APIError.server(
                Self.extractServerMessage(from: data, fallback: "Google account could not be linked."),
                statusCode: http.statusCode
            )
        }
        return try JSONDecoder().decode(AuthResponse.self, from: data)
    }

    func requestPasswordReset(email: String) async throws -> PasswordResetRequestResponse {
        let payload = PasswordResetRequest(email: email)
        return try await requestAuth(
            path: "forgot-password",
            payload: payload,
            notFoundMessage: "Auth forgot-password route not found",
            exhaustedMessage: "Unable to reach auth service from available backends."
        )
    }

    // MARK: - Challenges

    func fetchChallenges(iosUserID: String) async throws -> [ChallengeInfo] {
        let baseURL = try Self.resolvedBaseURL()
        var components = URLComponents(url: baseURL.appendingPathComponent("api/v1/challenges"), resolvingAgainstBaseURL: false)
        components?.queryItems = [
            URLQueryItem(name: "ios_user_id", value: iosUserID)
        ]
        guard let endpoint = components?.url else {
            throw APIError.configuration("Failed to build challenges URL.")
        }

        return try await Self.withRetry { [self] in
            var request = URLRequest(url: endpoint)
            request.httpMethod = "GET"
            try self.authorize(&request)
            request.timeoutInterval = 20

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                let message = String(data: data, encoding: .utf8) ?? "Bad server response"
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            return try JSONDecoder().decode([ChallengeInfo].self, from: data)
        }
    }

    func joinChallenge(challengeID: String, iosUserID: String) async throws -> ChallengeJoinResponse {
        let baseURL = try Self.resolvedBaseURL()
        let endpoint = baseURL.appendingPathComponent("api/v1/challenges/\(challengeID)/join")
        return try await Self.withRetry { [self] in
            var request = URLRequest(url: endpoint)
            request.httpMethod = "POST"
            try self.authorize(&request)
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.setValue("runform-coach-ai-2025-secure-key", forHTTPHeaderField: "X-API-Key")
            request.timeoutInterval = 20
            request.httpBody = try JSONEncoder().encode(["ios_user_id": iosUserID])

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                let message = String(data: data, encoding: .utf8) ?? "Bad server response"
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            return try JSONDecoder().decode(ChallengeJoinResponse.self, from: data)
        }
    }

    func fetchLeaderboard(challengeID: String, iosUserID: String) async throws -> [ChallengeLeaderboardEntry] {
        let baseURL = try Self.resolvedBaseURL()
        var components = URLComponents(url: baseURL.appendingPathComponent("api/v1/challenges/\(challengeID)/leaderboard"), resolvingAgainstBaseURL: false)
        components?.queryItems = [
            URLQueryItem(name: "ios_user_id", value: iosUserID)
        ]
        guard let endpoint = components?.url else {
            throw APIError.configuration("Failed to build leaderboard URL.")
        }

        return try await Self.withRetry { [self] in
            var request = URLRequest(url: endpoint)
            request.httpMethod = "GET"
            try self.authorize(&request)
            request.timeoutInterval = 20

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                let message = String(data: data, encoding: .utf8) ?? "Bad server response"
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            return try JSONDecoder().decode([ChallengeLeaderboardEntry].self, from: data)
        }
    }

    func checkIn(challengeID: String, userID: String) async throws -> ChallengeCheckInResponse {
        let baseURL = try Self.resolvedBaseURL()
        let endpoint = baseURL.appendingPathComponent("api/v1/challenges/\(challengeID)/check-in")
        return try await Self.withRetry { [self] in
            var request = URLRequest(url: endpoint)
            request.httpMethod = "POST"
            try self.authorize(&request)
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.setValue("runform-coach-ai-2025-secure-key", forHTTPHeaderField: "X-API-Key")
            request.timeoutInterval = 20
            request.httpBody = try JSONEncoder().encode(["user_id": userID])

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                let message = String(data: data, encoding: .utf8) ?? "Bad server response"
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            return try JSONDecoder().decode(ChallengeCheckInResponse.self, from: data)
        }
    }

    // MARK: - Private helpers

    private func makeMultipartBody(
        fieldName: String,
        filename: String,
        mimeType: String,
        data: Data,
        boundary: String
    ) -> Data {
        var body = Data()
        body.append("--\(boundary)\r\n")
        body.append("Content-Disposition: form-data; name=\"\(fieldName)\"; filename=\"\(filename)\"\r\n")
        body.append("Content-Type: \(mimeType)\r\n\r\n")
        body.append(data)
        body.append("\r\n--\(boundary)--\r\n")
        return body
    }

    private func stravaEndpoint(
        path: String,
        iosUserID: String,
        baseURL: URL? = nil,
        queryItems: [URLQueryItem] = []
    ) throws -> URL {
        let resolvedBaseURL = try baseURL ?? Self.resolvedStravaBaseURL()
        var components = URLComponents(url: resolvedBaseURL.appendingPathComponent("integrations/strava").appendingPathComponent(path), resolvingAgainstBaseURL: false)
        components?.queryItems = [URLQueryItem(name: "ios_user_id", value: iosUserID)] + queryItems
        guard let url = components?.url else {
            throw APIError.configuration("Failed to build Strava API URL for path: \(path)")
        }
        return url
    }

    private func stravaBaseURLCandidates() throws -> [URL] {
        [try Self.resolvedStravaBaseURL()]
    }

    private func authBaseURLCandidates() throws -> [URL] {
        [try Self.resolvedAuthBaseURL()]
    }

    /// Generic Strava request with backend-URL fallback. Tries each candidate base URL,
    /// returning on the first 2xx and falling through on 404 so callers can degrade across
    /// staging/production. Non-404 errors surface immediately.
    private func requestStrava<T: Decodable>(
        path: String,
        method: String,
        iosUserID: String,
        queryItems: [URLQueryItem] = [],
        body: [String: Any]? = nil,
        timeout: TimeInterval = 20,
        notFoundMessage: String,
        exhaustedMessage: String
    ) async throws -> T {
        var lastError: APIError?
        let candidates = try stravaBaseURLCandidates()
        for candidateBaseURL in candidates {
            let endpoint = try stravaEndpoint(
                path: path,
                iosUserID: iosUserID,
                baseURL: candidateBaseURL,
                queryItems: queryItems
            )
            var request = URLRequest(url: endpoint)
            request.httpMethod = method
            try authorize(&request)
            request.timeoutInterval = timeout
            if let body {
                request.httpBody = try JSONSerialization.data(withJSONObject: body, options: [])
                request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            }

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse else {
                continue
            }
            if (200..<300).contains(http.statusCode) {
                return try JSONDecoder().decode(T.self, from: data)
            }
            if http.statusCode != 404 {
                let message = String(data: data, encoding: .utf8) ?? "Bad server response"
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            lastError = .server(String(data: data, encoding: .utf8) ?? notFoundMessage, statusCode: http.statusCode)
        }
        throw lastError ?? APIError.server(exhaustedMessage)
    }

    /// Generic auth request with backend-URL fallback. Falls through on 404 so
    /// auth can still function if the primary backend is temporarily missing auth routes.
    private func requestAuth<T: Decodable, P: Encodable>(
        path: String,
        payload: P,
        notFoundMessage: String,
        exhaustedMessage: String
    ) async throws -> T {
        var lastError: APIError?
        let candidates = try authBaseURLCandidates()
        for candidateBaseURL in candidates {
            let endpoint = candidateBaseURL.appendingPathComponent("api/v1/auth").appendingPathComponent(path)
            var request = URLRequest(url: endpoint)
            request.httpMethod = "POST"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.timeoutInterval = 20
            request.httpBody = try JSONEncoder().encode(payload)

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse else {
                continue
            }
            if (200..<300).contains(http.statusCode) {
                return try JSONDecoder().decode(T.self, from: data)
            }

            let message = Self.extractServerMessage(from: data, fallback: "Bad server response")
            // For auth, user/action errors should surface immediately. Route-not-found
            // and backend outages should fall through to the next candidate backend.
            if http.statusCode == 400 || http.statusCode == 401 || http.statusCode == 403 || http.statusCode == 409 {
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            if http.statusCode != 404 && !(500...599).contains(http.statusCode) {
                throw APIError.server(message, statusCode: (response as? HTTPURLResponse)?.statusCode)
            }
            lastError = .server(message.isEmpty ? notFoundMessage : message, statusCode: http.statusCode)
        }
        throw lastError ?? APIError.server(exhaustedMessage)
    }

    private static func extractServerMessage(from data: Data, fallback: String) -> String {
        guard !data.isEmpty else { return fallback }

        struct ErrorBody: Decodable {
            let detail: String?
            let message: String?
            let error: String?
        }

        if let parsed = try? JSONDecoder().decode(ErrorBody.self, from: data) {
            if let detail = parsed.detail?.trimmingCharacters(in: .whitespacesAndNewlines), !detail.isEmpty {
                return detail
            }
            if let message = parsed.message?.trimmingCharacters(in: .whitespacesAndNewlines), !message.isEmpty {
                return message
            }
            if let error = parsed.error?.trimmingCharacters(in: .whitespacesAndNewlines), !error.isEmpty {
                return error
            }
        }

        let raw = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines)
        if let raw, !raw.isEmpty {
            return raw
        }
        return fallback
    }
}

enum APIError: LocalizedError {
    case server(String, statusCode: Int? = nil)
    case configuration(String)

    var errorDescription: String? {
        switch self {
        case .server(let message, _): return message
        case .configuration(let message): return message
        }
    }
}

/// Marker protocol for configuration errors that should not be retried.
extension APIError {
    struct ConfigurationError: Error { }
}

private extension Data {
    mutating func append(_ string: String) {
        if let data = string.data(using: .utf8) {
            append(data)
        }
    }
}

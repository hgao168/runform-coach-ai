package com.runformcoach.runformcoachai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.runformcoach.runformcoachai.auth.TokenManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

// ═══════════════════════════════════════════════════════════════════════════════
// Challenge ViewModel
// ═══════════════════════════════════════════════════════════════════════════════

@HiltViewModel
class ChallengeViewModel
    @Inject
    constructor(
        private val api: RunFormApi,
        private val tokenManager: TokenManager,
    ) : ViewModel() {
        private var boundAccountId: String? = tokenManager.currentUserId
        private var accountJob = SupervisorJob(viewModelScope.coroutineContext[Job])
        private var accountScope = CoroutineScope(viewModelScope.coroutineContext + accountJob)
        // ── Challenge List ──────────────────────────────────────────────────────────

        private val _listState = MutableStateFlow<ChallengeListState>(ChallengeListState.Loading)
        val listState: StateFlow<ChallengeListState> = _listState.asStateFlow()

        // ── Join State ──────────────────────────────────────────────────────────────

        private val _joinState = MutableStateFlow<ChallengeJoinState>(ChallengeJoinState.Idle)
        val joinState: StateFlow<ChallengeJoinState> = _joinState.asStateFlow()

        // ── Check-In State ──────────────────────────────────────────────────────────

        private val _checkInState = MutableStateFlow<ChallengeCheckInState>(ChallengeCheckInState.Idle)
        val checkInState: StateFlow<ChallengeCheckInState> = _checkInState.asStateFlow()

        // ── Leaderboard State ───────────────────────────────────────────────────────

        private val _leaderboardState = MutableStateFlow<ChallengeLeaderboardState>(ChallengeLeaderboardState.Loading)
        val leaderboardState: StateFlow<ChallengeLeaderboardState> = _leaderboardState.asStateFlow()

        // ── Active Challenge (set after loadChallenges or join) ─────────────────────

        private var activeChallenge: ChallengeInfo? = null

        init {
            if (boundAccountId != null) loadChallenges()
        }

        /** Synchronously hide previous account state before rendering this screen. */
        fun bindAccount(accountId: String?) {
            if (boundAccountId == accountId) return
            accountJob.cancel()
            accountJob = SupervisorJob(viewModelScope.coroutineContext[Job])
            accountScope = CoroutineScope(viewModelScope.coroutineContext + accountJob)
            boundAccountId = accountId
            activeChallenge = null
            _listState.value = ChallengeListState.Loading
            _joinState.value = ChallengeJoinState.Idle
            _checkInState.value = ChallengeCheckInState.Idle
            _leaderboardState.value = ChallengeLeaderboardState.Loading
            if (accountId != null) loadChallenges()
        }

        // ── Load Challenges ─────────────────────────────────────────────────────────

        fun loadChallenges() {
            val userId = tokenManager.currentUserId
            if (boundAccountId != userId) {
                bindAccount(userId)
                return
            }
            if (userId == null) return
            _listState.value = ChallengeListState.Loading
            accountScope.launch {
                try {
                    val challenges = api.listChallenges(userId)
                    if (boundAccountId != userId) return@launch
                    _listState.value = ChallengeListState.Success(challenges)
                    // Auto-select first active challenge
                    activeChallenge = challenges.firstOrNull { it.status == "active" }
                    if (activeChallenge != null) {
                        loadLeaderboard(activeChallenge!!.id)
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    if (boundAccountId != userId) return@launch
                    _listState.value =
                        ChallengeListState.Error(
                            e.message ?: "Failed to load challenges",
                        )
                }
            }
        }

        // ── Join Challenge ──────────────────────────────────────────────────────────

        fun joinChallenge(challengeId: String) {
            bindAccount(tokenManager.currentUserId)
            val userId = boundAccountId ?: return
            _joinState.value = ChallengeJoinState.Joining
            accountScope.launch {
                try {
                    val response =
                        api.joinChallenge(
                            challengeId,
                            ChallengeJoinRequest(iosUserId = userId),
                        )
                    if (boundAccountId != userId) return@launch
                    _joinState.value = ChallengeJoinState.Joined(response)
                    // Refresh challenges to get updated participation state
                    loadChallenges()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    if (boundAccountId != userId) return@launch
                    _joinState.value =
                        ChallengeJoinState.Error(
                            e.message ?: "Failed to join challenge",
                        )
                }
            }
        }

        fun resetJoinState() {
            _joinState.value = ChallengeJoinState.Idle
        }

        // ── Daily Check-In ──────────────────────────────────────────────────────────

        fun checkIn(challengeId: String) {
            bindAccount(tokenManager.currentUserId)
            val userId = boundAccountId ?: return
            val current = activeChallenge
            if (current?.todayCompleted == true) {
                _checkInState.value = ChallengeCheckInState.AlreadyCheckedIn("Already checked in today")
                return
            }
            _checkInState.value = ChallengeCheckInState.CheckingIn
            accountScope.launch {
                try {
                    val response =
                        api.checkInChallenge(
                            challengeId,
                            ChallengeCheckInRequest(userId = userId),
                        )
                    if (boundAccountId != userId) return@launch
                    _checkInState.value = ChallengeCheckInState.CheckedIn(response)
                    // Refresh challenges and leaderboard
                    loadChallenges()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    if (boundAccountId != userId) return@launch
                    _checkInState.value =
                        ChallengeCheckInState.Error(
                            e.message ?: "Failed to check in",
                        )
                }
            }
        }

        fun resetCheckInState() {
            _checkInState.value = ChallengeCheckInState.Idle
        }

        // ── Leaderboard ─────────────────────────────────────────────────────────────

        fun loadLeaderboard(challengeId: String) {
            val userId = tokenManager.currentUserId
            if (boundAccountId != userId) {
                bindAccount(userId)
                return
            }
            if (userId == null) return
            _leaderboardState.value = ChallengeLeaderboardState.Loading
            accountScope.launch {
                try {
                    val entries = api.getChallengeLeaderboard(challengeId, userId)
                    if (boundAccountId != userId) return@launch
                    val myRank = entries.firstOrNull { it.isMe }?.rank
                    _leaderboardState.value =
                        if (entries.isEmpty()) {
                            ChallengeLeaderboardState.Empty
                        } else {
                            ChallengeLeaderboardState.Success(entries, myRank)
                        }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    if (boundAccountId != userId) return@launch
                    _leaderboardState.value =
                        ChallengeLeaderboardState.Error(
                            e.message ?: "Failed to load leaderboard",
                        )
                }
            }
        }
    }

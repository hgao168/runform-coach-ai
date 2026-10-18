package com.runformcoach.runformcoachai.viewmodel

import com.runformcoach.runformcoachai.ChallengeCheckInRequest
import com.runformcoach.runformcoachai.ChallengeCheckInResponse
import com.runformcoach.runformcoachai.ChallengeJoinRequest
import com.runformcoach.runformcoachai.ChallengeJoinResponse
import com.runformcoach.runformcoachai.ChallengeListState
import com.runformcoach.runformcoachai.ChallengeViewModel
import com.runformcoach.runformcoachai.RunFormApi
import com.runformcoach.runformcoachai.auth.TokenManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChallengeViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)
    private val api: RunFormApi = mockk()
    private val tokenManager: TokenManager = mockk()
    private var activeId: String? = "account-a"

    @BeforeEach
    fun setup() {
        Dispatchers.setMain(dispatcher)
        every { tokenManager.currentUserId } answers { activeId }
        coEvery { api.listChallenges(any()) } returns emptyList()
        coEvery { api.getChallengeLeaderboard(any(), any()) } returns emptyList()
    }

    @AfterEach
    fun tearDown() {
        dispatcher.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    @Test
    fun `challenge requests use authenticated server account ID`() =
        runTest {
            coEvery { api.joinChallenge(any(), any()) } returns ChallengeJoinResponse(true, "challenge", "joined")
            coEvery { api.checkInChallenge(any(), any()) } returns ChallengeCheckInResponse("ok", 1, 1)
            val viewModel = ChallengeViewModel(api, tokenManager)
            dispatcher.scheduler.advanceUntilIdle()

            viewModel.joinChallenge("challenge")
            viewModel.checkIn("challenge")
            viewModel.loadLeaderboard("challenge")
            dispatcher.scheduler.advanceUntilIdle()

            coVerify { api.listChallenges("account-a") }
            coVerify { api.joinChallenge("challenge", match<ChallengeJoinRequest> { it.iosUserId == "account-a" }) }
            coVerify { api.checkInChallenge("challenge", match<ChallengeCheckInRequest> { it.userId == "account-a" }) }
            coVerify { api.getChallengeLeaderboard("challenge", "account-a") }
        }

    @Test
    fun `account change clears challenge state and loads new account`() =
        runTest {
            val viewModel = ChallengeViewModel(api, tokenManager)
            dispatcher.scheduler.advanceUntilIdle()

            activeId = "account-b"
            viewModel.bindAccount(activeId)
            assertTrue(viewModel.listState.value is ChallengeListState.Loading)
            dispatcher.scheduler.advanceUntilIdle()
            coVerify { api.listChallenges("account-b") }

            activeId = null
            viewModel.bindAccount(null)
            viewModel.joinChallenge("challenge")
            dispatcher.scheduler.advanceUntilIdle()
            coVerify(exactly = 0) { api.joinChallenge(any(), any()) }
        }
}

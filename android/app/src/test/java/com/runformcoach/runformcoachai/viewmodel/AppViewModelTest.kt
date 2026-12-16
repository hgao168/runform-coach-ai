package com.runformcoach.runformcoachai.viewmodel

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.google.gson.Gson
import com.runformcoach.runformcoachai.AnalysisResponse
import com.runformcoach.runformcoachai.AnalysisState
import com.runformcoach.runformcoachai.AppViewModel
import com.runformcoach.runformcoachai.AuthResponse
import com.runformcoach.runformcoachai.Exercise
import com.runformcoach.runformcoachai.Issue
import com.runformcoach.runformcoachai.Metric
import com.runformcoach.runformcoachai.ProfileSaveConfirmation
import com.runformcoach.runformcoachai.ProfileSaveState
import com.runformcoach.runformcoachai.RunFormApi
import com.runformcoach.runformcoachai.SharedProfile
import com.runformcoach.runformcoachai.TesterProfile
import com.runformcoach.runformcoachai.UserResponse
import com.runformcoach.runformcoachai.auth.TokenManager
import com.runformcoach.runformcoachai.data.AccountRecordSync
import com.runformcoach.runformcoachai.data.AnalysisDao
import com.runformcoach.runformcoachai.data.AnalysisHistoryEntity
import com.runformcoach.runformcoachai.data.PlanDao
import com.runformcoach.runformcoachai.data.ProfileDao
import com.runformcoach.runformcoachai.data.RunFormDatabase
import com.runformcoach.runformcoachai.data.RunnerProfileEntity
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import retrofit2.HttpException
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelTest {
    private val testScheduler = TestCoroutineScheduler()
    private val testDispatcher: TestDispatcher = StandardTestDispatcher(testScheduler)

    // Mocks
    private val languagePreferences: SharedPreferences =
        mockk(relaxed = true) {
            every { getString("language", null) } returns "en"
        }
    private val appContext: Context =
        mockk(relaxed = true) {
            every { cacheDir } returns java.io.File(System.getProperty("java.io.tmpdir"))
            every { contentResolver.openInputStream(any()) } returns java.io.ByteArrayInputStream("mock-video".toByteArray())
            every { getSharedPreferences("app_language_preferences", Context.MODE_PRIVATE) } returns languagePreferences
        }
    private val api: RunFormApi = mockk()
    private val tokenManager: TokenManager = mockk(relaxed = true)
    private val database: RunFormDatabase = mockk()
    private val records: AccountRecordSync = mockk(relaxed = true)
    private val analysisDao: AnalysisDao = mockk()
    private val profileDao: ProfileDao = mockk()
    private val planDao: PlanDao = mockk()

    private lateinit var viewModel: AppViewModel

    @BeforeEach
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { tokenManager.isAuthenticated } returns true
        every { tokenManager.currentUserId } returns "test-account"
        // DAOs return empty by default
        coEvery { profileDao.getByUser(any()) } returns null
        coEvery { api.getProfile() } throws java.io.IOException("Offline")
        coEvery { api.saveProfile(any()) } answers {
            ProfileSaveConfirmation(saved = true, userId = firstArg<SharedProfile>().userId)
        }
        coEvery { analysisDao.observeAll(any()) } returns emptyFlow()
        coEvery { analysisDao.countByUser(any()) } returns 0
        every { planDao.observeAll(any()) } returns emptyFlow()

        viewModel = AppViewModel(appContext, api, tokenManager, database, analysisDao, profileDao, planDao, records)
    }

    @AfterEach
    fun tearDown() {
        drainDispatchers()
        Dispatchers.resetMain()
    }

    private fun TestScope.advanceUntilIdle() {
        drainDispatchers()
    }

    private fun drainDispatchers() {
        repeat(20) {
            testDispatcher.scheduler.advanceUntilIdle()
            Thread.sleep(5)
        }
        testDispatcher.scheduler.advanceUntilIdle()
    }

    // ── Analysis state machine tests ───────────────────────────────────────────

    @Test
    fun `analysis state starts as Idle`() =
        runTest {
            assertTrue(viewModel.analysisState is AnalysisState.Idle)
        }

    @Test
    fun `analyzeVideo transitions Idle to Loading`() =
        runTest {
            // Arrange: set a video URI
            val uri: Uri = mockk(relaxed = true)
            viewModel.selectedVideoUri = uri

            // Act
            viewModel.analyzeVideo()

            // Assert: state transitions to Loading immediately (before coroutine executes)
            assertEquals(AnalysisState.Loading::class, viewModel.analysisState::class)
        }

    @Test
    fun `analyzeVideo transitions to Success on API success`() =
        runTest {
            val uri: Uri = mockk(relaxed = true)
            viewModel.selectedVideoUri = uri

            val mockResponse =
                AnalysisResponse(
                    summary = "Good form",
                    confidence = 0.85,
                    metrics = listOf(Metric("Cadence", 0.8, "good", "Steady rhythm")),
                    issues = emptyList(),
                    videoQualityScore = null,
                )

            coEvery { api.analyzeVideo(any(), any(), any()) } returns mockResponse
            every { database.analysisDao() } returns analysisDao

            viewModel.analyzeVideo()
            advanceUntilIdle()

            val state = viewModel.analysisState
            assertTrue(state is AnalysisState.Success)
            assertEquals(0.85, (state as AnalysisState.Success).result.confidence, 0.001)
            assertEquals("Good form", state.result.summary)
        }

    @Test
    fun `analyzeVideo sends persisted Simplified Chinese language`() =
        runTest {
            every { languagePreferences.getString("language", null) } returns "zh-CN"
            viewModel.selectedVideoUri = mockk(relaxed = true)
            val languagePart = slot<okhttp3.MultipartBody.Part>()
            coEvery { api.analyzeVideo(any(), any(), capture(languagePart)) } returns
                AnalysisResponse("良好", 0.8, emptyList(), emptyList(), null)

            viewModel.analyzeVideo()
            advanceUntilIdle()

            val buffer = Buffer()
            languagePart.captured.body.writeTo(buffer)
            assertEquals("zh", buffer.readUtf8())
            assertTrue(
                languagePart.captured.headers
                    ?.get("Content-Disposition")
                    ?.contains("name=\"language\"") == true,
            )
        }

    @Test
    fun `analyzeVideo keeps strength focus issues in state and persisted history`() =
        runTest {
            viewModel.selectedVideoUri = mockk(relaxed = true)
            val exercise = Exercise("Box Jumps", "Plyometrics", 3, "10", 2, "Reduce vertical bounce")
            val issue = Issue("Vertical Oscillation", "High", "Too much upward movement", listOf(exercise))
            val response =
                AnalysisResponse(
                    summary = "Reduce bounce",
                    confidence = 0.72,
                    metrics = List(12) { Metric("Metric $it", 0.6, "Needs work", "Detail") },
                    issues = listOf(issue),
                    videoQualityScore = 0.9,
                )
            coEvery { api.analyzeVideo(any(), any(), any()) } returns response

            viewModel.analyzeVideo()
            advanceUntilIdle()

            val result = (viewModel.analysisState as AnalysisState.Success).result
            assertEquals("Vertical Oscillation", result.issues.single().title)
            assertEquals(
                "Box Jumps",
                result.issues
                    .single()
                    .recommendedExercises
                    .single()
                    .name,
            )
            coVerify {
                records.addHistory(
                    match { entity ->
                        Gson()
                            .fromJson(entity.analysisJson, AnalysisResponse::class.java)
                            .issues
                            .single()
                            .recommendedExercises
                            .single()
                            .reason == "Reduce vertical bounce"
                    },
                    any(),
                )
            }
        }

    @Test
    fun `analyzeVideo transitions to Error on API failure`() =
        runTest {
            val uri: Uri = mockk(relaxed = true)
            viewModel.selectedVideoUri = uri

            coEvery { api.analyzeVideo(any(), any(), any()) } throws RuntimeException("Network error")

            viewModel.analyzeVideo()
            advanceUntilIdle()

            val state = viewModel.analysisState
            assertTrue(state is AnalysisState.Error)
            assertEquals("Network error", (state as AnalysisState.Error).message)
        }

    @Test
    fun `analyzeVideo explains 503 without clearing selected video`() =
        runTest {
            val uri: Uri = mockk(relaxed = true)
            viewModel.selectedVideoUri = uri
            val body =
                """{"detail":"analysis provider unavailable"}"""
                    .toResponseBody("application/json".toMediaType())
            coEvery { api.analyzeVideo(any(), any(), any()) } throws
                HttpException(Response.error<AnalysisResponse>(503, body))

            viewModel.analyzeVideo()
            advanceUntilIdle()

            val state = viewModel.analysisState
            assertTrue(state is AnalysisState.Error)
            assertTrue((state as AnalysisState.Error).message.contains("temporarily unavailable"))
            assertTrue(state.message.contains("analysis provider unavailable"))
            assertEquals(uri, viewModel.selectedVideoUri)
        }

    @Test
    fun `analyzeVideo does nothing when no video selected`() =
        runTest {
            viewModel.selectedVideoUri = null
            viewModel.analyzeVideo()
            assertTrue(viewModel.analysisState is AnalysisState.Idle)
        }

    @Test
    fun `resetAnalysis returns to Idle and clears URI`() =
        runTest {
            val uri: Uri = mockk(relaxed = true)
            viewModel.selectedVideoUri = uri
            viewModel.analysisState =
                AnalysisState.Success(
                    AnalysisResponse("ok", 0.5, emptyList(), emptyList(), null),
                )

            viewModel.resetAnalysis()

            assertTrue(viewModel.analysisState is AnalysisState.Idle)
            assertNull(viewModel.selectedVideoUri)
        }

    // ── History CRUD tests ─────────────────────────────────────────────────────

    @Test
    fun `history is initially empty`() =
        runTest {
            coEvery { analysisDao.observeAll(any()) } returns flowOf(emptyList())
            advanceUntilIdle()
            assertTrue(viewModel.history.isEmpty())
        }

    @Test
    fun `history loads from Room on init`() =
        runTest {
            val entity =
                AnalysisHistoryEntity(
                    id = 1,
                    userId = "local",
                    videoUri = "content://video/1",
                    analysisJson = """{"summary":"test","confidence":0.9,"metrics":[],"issues":[]}""",
                    metricsJson = "[]",
                    confidence = 0.9,
                    createdAt = 1000L,
                )

            coEvery { analysisDao.observeAll(any()) } returns flowOf(listOf(entity))
            coEvery { profileDao.getByUser(any()) } returns null

            // Re-create ViewModel so init picks up the flow
            viewModel = AppViewModel(appContext, api, tokenManager, database, analysisDao, profileDao, planDao, records)
            advanceUntilIdle()

            assertEquals(1, viewModel.history.size)
            assertEquals("test", viewModel.history[0].result.summary)
            assertEquals("1", viewModel.history[0].id)
        }

    @Test
    fun `clearHistory deletes all from DAO`() =
        runTest {
            viewModel.clearHistory()
            advanceUntilIdle()

            coVerify(exactly = 1) { records.clearHistory("test-account") }
        }

    // ── Profile tests ──────────────────────────────────────────────────────────

    @Test
    fun `updateProfile updates state and persists`() =
        runTest {
            coEvery { profileDao.upsert(any()) } just Runs

            val newProfile =
                TesterProfile(
                    firstName = "Test",
                    lastName = "Runner",
                    level = "Advanced",
                    weeklyMileageKm = 50.0,
                    selectedRunDays = listOf("Tue", "Thu"),
                )
            viewModel.updateProfile(viewModel.profile, newProfile)
            advanceUntilIdle()

            assertEquals("Test Runner", viewModel.profile.displayName)
            assertEquals("Advanced", viewModel.profile.level)
            assertEquals(50.0, viewModel.profile.weeklyMileageKm, 0.001)
            assertEquals(setOf("Tue", "Thu"), viewModel.planSelectedDays)

            assertEquals(ProfileSaveState.Saved, viewModel.profileSaveState)
            coVerify(exactly = 1) { profileDao.upsert(any()) }
        }

    @Test
    fun remoteProfileIsReadWithoutWriteAndFailedEditsCanBeRetried() =
        runTest {
            coEvery { api.getProfile() } returns SharedProfile("test-account", firstName = "iOS", weeklyMileageKm = 22.5)
            coEvery { profileDao.upsert(any()) } just Runs
            advanceUntilIdle()

            assertEquals("iOS", viewModel.profile.firstName)
            assertEquals(22.5, viewModel.profile.weeklyMileageKm)
            coVerify(exactly = 0) { api.saveProfile(any()) }

            val baseline = viewModel.profile
            val edited = baseline.copy(nickname = "Android")
            coEvery { api.saveProfile(any()) } throws java.io.IOException("Offline")
            viewModel.updateProfile(baseline, edited)
            advanceUntilIdle()

            assertEquals(ProfileSaveState.Failed, viewModel.profileSaveState)
            assertEquals("", viewModel.profile.nickname)

            val submitted = slot<SharedProfile>()
            coEvery { api.saveProfile(capture(submitted)) } returns ProfileSaveConfirmation(true, "test-account")
            viewModel.updateProfile(baseline, edited)
            advanceUntilIdle()

            assertEquals(ProfileSaveState.Saved, viewModel.profileSaveState)
            assertEquals("Android", viewModel.profile.nickname)
            assertEquals("iOS", viewModel.profile.firstName)
            assertEquals("""{"ios_user_id":"test-account","nickname":"Android"}""", Gson().toJson(submitted.captured))
        }

    @Test
    fun `loads profile from Room on init`() =
        runTest {
            val storedProfile =
                TesterProfile(
                    firstName = "Jane",
                    level = "Intermediate",
                    selectedRunDays = listOf("Mon", "Fri", "Sun"),
                )
            val entity =
                RunnerProfileEntity(
                    id = 1,
                    userId = "local",
                    profileJson = Gson().toJson(storedProfile),
                    updatedAt = System.currentTimeMillis(),
                )

            coEvery { profileDao.getByUser(any()) } returns entity
            coEvery { analysisDao.observeAll(any()) } returns emptyFlow()

            viewModel = AppViewModel(appContext, api, tokenManager, database, analysisDao, profileDao, planDao, records)
            advanceUntilIdle()

            assertEquals("Jane", viewModel.profile.firstName)
            assertEquals("Intermediate", viewModel.profile.level)
            assertEquals(setOf("Mon", "Fri", "Sun"), viewModel.planSelectedDays)
        }

    @Test
    fun `profile defaults when Room returns null`() =
        runTest {
            coEvery { profileDao.getByUser(any()) } returns null
            coEvery { analysisDao.observeAll(any()) } returns emptyFlow()

            viewModel = AppViewModel(appContext, api, tokenManager, database, analysisDao, profileDao, planDao, records)
            advanceUntilIdle()

            // Default TesterProfile values
            assertEquals("Runner", viewModel.profile.displayName)
            assertEquals("Beginner", viewModel.profile.level)
            assertEquals(15.0, viewModel.profile.weeklyMileageKm, 0.001)
            assertEquals(setOf("Mon", "Wed", "Fri"), viewModel.planSelectedDays)
        }

    @Test
    fun `plan day keys remain stable when app language changes`() =
        runTest {
            viewModel.updatePlanSelectedDays(setOf("Sun", "Tue"))

            every { languagePreferences.getString("language", null) } returns "zh-CN"

            assertEquals(setOf("Tue", "Sun"), viewModel.planSelectedDays)
        }

    @Test
    fun `account startup reads only current user's Room rows`() =
        runTest {
            advanceUntilIdle()

            coVerify { profileDao.getByUser("test-account") }
            verify { analysisDao.observeAll("test-account") }
            verify { planDao.observeAll("test-account") }
        }

    @Test
    fun `logout clears in-memory account state without deleting retained Room rows`() =
        runTest {
            coEvery { profileDao.upsert(any()) } returns Unit
            viewModel.selectedVideoUri = mockk(relaxed = true)
            viewModel.analysisState =
                AnalysisState.Success(AnalysisResponse("private", 0.9, emptyList(), emptyList(), null))
            viewModel.planState = com.runformcoach.runformcoachai.PlanState.Loading
            viewModel.updateProfile(viewModel.profile, TesterProfile(firstName = "Private"))

            viewModel.logout()
            advanceUntilIdle()

            assertTrue(viewModel.analysisState is AnalysisState.Idle)
            assertNull(viewModel.selectedVideoUri)
            assertTrue(viewModel.planState is com.runformcoach.runformcoachai.PlanState.Idle)
            assertEquals("Runner", viewModel.profile.displayName)
            assertTrue(viewModel.history.isEmpty())
            assertTrue(viewModel.savedPlans.isEmpty())
            verify { tokenManager.clear() }
            coVerify(exactly = 0) { database.clearAllTables() }
        }

    @Test
    fun `direct login switch observes only the new account after prior work stops`() =
        runTest {
            var activeId = "test-account"
            every { tokenManager.currentUserId } answers { activeId }
            every { tokenManager.currentUserId = any() } answers { activeId = firstArg() }
            coEvery { api.login(any()) } returns AuthResponse("signed-token", UserResponse(id = "second-account"))
            coEvery { profileDao.upsert(any()) } returns Unit
            viewModel.updateProfile(viewModel.profile, TesterProfile(firstName = "Private"))
            advanceUntilIdle()

            viewModel.login("second@example.com", "password")
            advanceUntilIdle()

            assertEquals("second-account", activeId)
            assertEquals("Runner", viewModel.profile.displayName)
            coVerify { profileDao.getByUser("second-account") }
            verify { analysisDao.observeAll("second-account") }
            verify { planDao.observeAll("second-account") }
        }
}

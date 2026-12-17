package com.runformcoach.runformcoachai.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.runformcoach.runformcoachai.MarathonCalendar
import com.runformcoach.runformcoachai.MarathonPlan
import com.runformcoach.runformcoachai.MarathonPlanWeek
import com.runformcoach.runformcoachai.MarathonRace
import com.runformcoach.runformcoachai.RaceCalendar
import com.runformcoach.runformcoachai.RacePlan
import com.runformcoach.runformcoachai.RacePlanDates
import com.runformcoach.runformcoachai.RacePlanWeek
import com.runformcoach.runformcoachai.RunFormApi
import com.runformcoach.runformcoachai.TrainingPlanResponse
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.HttpException
import retrofit2.Response
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AccountRecordSyncTest {
    @Test
    fun importsIosRecordsPersistsOfflineAndroidEditsAndKeepsTombstones(): Unit =
        runBlocking {
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            val server = RecordFixture()
            val user = "test-account"
            val token = "test-token"
            val planId = UUID.randomUUID().toString()
            val historyId = UUID.randomUUID().toString()
            server.put(
                "plan",
                planId,
                1,
                JsonObject().apply {
                    addProperty("target", "Marathon")
                    add("plan", weeklyPlan("iOS plan"))
                    add("workout_logs", JsonObject().apply { addProperty("Mon", "Done") })
                },
            )
            server.put(
                "history",
                historyId,
                1,
                JsonObject().apply {
                    addProperty("video_filename", "ios-run.mp4")
                    add(
                        "result",
                        JsonObject().apply {
                            addProperty("summary", "iOS run")
                            addProperty("confidence", .9)
                            add("metrics", com.google.gson.JsonArray())
                            add("issues", com.google.gson.JsonArray())
                        },
                    )
                },
            )
            server.put(
                "active-plan",
                "current",
                1,
                JsonObject().apply { addProperty("plan_id", planId) },
            )

            val db = Room.inMemoryDatabaseBuilder(ctx, RunFormDatabase::class.java).build()
            try {
                val recording = AccountRecordSync(db, server.api)
                assertTrue(recording.synchronize(user, token))
                val iosPlan = db.planDao().getAll(user).single()
                assertTrue(iosPlan.planJson.contains("iOS plan"))
                assertEquals(iosPlan.id, recording.currentPlan(user)?.id)
                assertEquals(
                    "ios-run.mp4",
                    db
                        .analysisDao()
                        .getAll(user)
                        .single()
                        .videoUri,
                )
                assertTrue(db.planDao().getAll("other-account").isEmpty())

                recording.savePlan(iosPlan.copy(planJson = weeklyPlan("Android edit").toString()), makeActive = true)
                server.offline = true
                val failed = runCatching { recording.synchronize(user, token) }
                assertTrue(failed.exceptionOrNull() is IllegalStateException)
                assertTrue(
                    db
                        .planDao()
                        .getAll(user)
                        .single()
                        .planJson
                        .contains("Android edit"),
                )

                server.offline = false
                val reopened = AccountRecordSync(db, server.api)
                assertTrue(reopened.synchronize(user, token))
                val saved = server.lookup("plan", planId)?.fields
                assertEquals("Android edit", saved?.getAsJsonObject("plan")?.get("summary")?.asString)
                assertEquals("Done", saved?.getAsJsonObject("workout_logs")?.get("Mon")?.asString)
                assertEquals("Marathon", saved?.get("target")?.asString)

                val disjoint = checkNotNull(server.lookup("plan", planId))
                server.put(
                    "plan",
                    planId,
                    disjoint.revision + 1,
                    disjoint.fields!!.deepCopy().apply {
                        getAsJsonObject("workout_logs").addProperty("Wed", "Skipped")
                    },
                )
                reopened.savePlan(
                    db
                        .planDao()
                        .getAll(user)
                        .single()
                        .copy(planJson = weeklyPlan("Rebased edit").toString()),
                )
                assertTrue(!reopened.synchronize(user, token))
                assertTrue(!reopened.hasConflicts(user))
                assertTrue(reopened.synchronize(user, token))
                assertEquals(
                    "Skipped",
                    server
                        .lookup("plan", planId)
                        ?.fields
                        ?.getAsJsonObject("workout_logs")
                        ?.get("Wed")
                        ?.asString,
                )

                val overlapping = checkNotNull(server.lookup("plan", planId))
                server.put(
                    "plan",
                    planId,
                    overlapping.revision + 1,
                    overlapping.fields!!.deepCopy().apply { add("plan", weeklyPlan("iOS edit")) },
                )
                reopened.savePlan(
                    db
                        .planDao()
                        .getAll(user)
                        .single()
                        .copy(planJson = weeklyPlan("Kept pending").toString()),
                )
                assertTrue(!reopened.synchronize(user, token))
                assertTrue(reopened.hasConflicts(user))
                assertEquals(
                    "iOS edit",
                    server
                        .lookup("plan", planId)
                        ?.fields
                        ?.getAsJsonObject("plan")
                        ?.get("summary")
                        ?.asString,
                )
                reopened.reapplyConflicts(user)
                assertTrue(reopened.synchronize(user, token))
                assertEquals(
                    "Kept pending",
                    server
                        .lookup("plan", planId)
                        ?.fields
                        ?.getAsJsonObject("plan")
                        ?.get("summary")
                        ?.asString,
                )

                val active = checkNotNull(server.lookup("active-plan", "current"))
                server.put("active-plan", "current", active.revision + 1, null)
                assertTrue(reopened.synchronize(user, token))
                assertNull(reopened.currentPlan(user))
                assertTrue(reopened.wasActivePlanCleared(user))

                reopened.clearHistory(user)
                reopened.deletePlan(db.planDao().getAll(user).single())
                assertTrue(reopened.synchronize(user, token))
                assertNull(server.lookup("history", historyId)?.fields)
                assertNull(server.lookup("plan", planId)?.fields)
                assertNull(reopened.currentPlan(user))
                assertTrue(db.analysisDao().getAll(user).isEmpty())
                assertTrue(db.planDao().getAll(user).isEmpty())
            } finally {
                db.close()
            }
        }

    @Test
    fun datedMarathonSurvivesAccountSyncAndRestoreOnAnotherInstallation(): Unit =
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val server = RecordFixture()
            val gson = Gson()
            val user = "marathon-test-account"
            val token = "test-token"
            val start = LocalDate.of(2027, 3, 10)
            val race = requireNotNull(MarathonRace.LONDON.presetDate)
            val template =
                TrainingPlanResponse(
                    summary = "Marathon template",
                    plannedWeeklyKm = 30.0,
                    runningDays = 3,
                    workouts = emptyList(),
                    marathonPlan = MarathonPlan("London", "AM", 1, listOf(MarathonPlanWeek(1, "Taper", 12.0, 0.0))),
                )
            val plan = MarathonCalendar.schedule(template, start, race, "London", true)
            val first = Room.inMemoryDatabaseBuilder(context, RunFormDatabase::class.java).build()
            try {
                val records = AccountRecordSync(first, server.api)
                val entity = SavedPlanEntity(userId = user, planJson = gson.toJson(plan), planType = "marathon", createdAt = 1767000000000)
                records.savePlan(entity, target = "Marathon", weeklyKm = 30.0, makeActive = true)
                assertTrue(records.synchronize(user, token))
            } finally {
                first.close()
            }
            val second = Room.inMemoryDatabaseBuilder(context, RunFormDatabase::class.java).build()
            try {
                val records = AccountRecordSync(second, server.api)
                assertTrue(records.synchronize(user, token))
                val restored = requireNotNull(records.currentPlan(user))
                assertEquals("marathon", restored.planType)
                assertEquals(plan, gson.fromJson(restored.planJson, TrainingPlanResponse::class.java))
                assertTrue(second.planDao().getAll("another-account").isEmpty())
            } finally {
                second.close()
            }
        }

    @Test
    fun restoresDatedRaceNameAndSessionFromAnotherInstallation(): Unit =
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val server = RecordFixture()
            val gson = Gson()
            val user = "race-test-account"
            val token = "test-token"
            val dates = RacePlanDates("City 10K", LocalDate.of(2027, 3, 10), LocalDate.of(2027, 4, 19))
            val template =
                TrainingPlanResponse(
                    summary = "10K",
                    plannedWeeklyKm = 30.0,
                    runningDays = 3,
                    workouts = emptyList(),
                    racePlan = RacePlan("10K", "Intermediate", 1, listOf(RacePlanWeek(1, "Taper", 12.0, 0.0))),
                )
            val plan = RaceCalendar.schedule(template, dates)
            val first = Room.inMemoryDatabaseBuilder(context, RunFormDatabase::class.java).build()
            val second = Room.inMemoryDatabaseBuilder(context, RunFormDatabase::class.java).build()
            try {
                val source = AccountRecordSync(first, server.api)
                source.savePlan(
                    SavedPlanEntity(userId = user, planJson = gson.toJson(plan), planType = "race", createdAt = 1767000000000),
                    target = "10K",
                    makeActive = true,
                )
                assertTrue(source.synchronize(user, token))
                val added = AccountRecordSync(second, server.api)
                assertTrue(added.synchronize(user, token))
                val restored = requireNotNull(added.currentPlan(user))
                assertEquals("race", restored.planType)
                assertEquals(plan, gson.fromJson(restored.planJson, TrainingPlanResponse::class.java))
                assertNull(added.currentPlan("another-account"))
            } finally {
                second.close()
                first.close()
            }
        }

    private fun weeklyPlan(summary: String) =
        JsonObject().apply {
            addProperty("summary", summary)
            addProperty("planned_weekly_km", 22)
            addProperty("running_days", 3)
            addProperty("connected_analysis_used", false)
            add("workouts", com.google.gson.JsonArray())
            add("notes", com.google.gson.JsonArray())
        }

    private class RecordFixture {
        private val records = mutableMapOf<Pair<String, String>, AccountRecordVersion>()
        var offline = false
        val api =
            Proxy.newProxyInstance(
                RunFormApi::class.java.classLoader,
                arrayOf(RunFormApi::class.java),
            ) { _, method, args ->
                if (offline) throw IllegalStateException("offline fixture")
                check(args[0] == "Bearer test-token")
                val kind = args[1] as String
                when (method.name) {
                    "getAccountRecords" -> {
                        check(args[2] == null)
                        AccountRecordPage(records.filterKeys { it.first == kind }.values.toList(), null)
                    }
                    "saveAccountRecord" -> {
                        val id = args[2] as String
                        val change = args[3] as AccountRecordChange
                        val current = lookup(kind, id)
                        if ((current?.revision ?: 0) != change.expectedRevision) {
                            throw HttpException(Response.error<Any>(409, "conflict".toResponseBody()))
                        }
                        val fields =
                            if (change.delete) {
                                null
                            } else {
                                (current?.fields?.deepCopy() ?: JsonObject()).apply {
                                    change.fields?.entrySet()?.forEach { (key, value) -> add(key, value) }
                                }
                            }
                        put(kind, id, change.expectedRevision + 1, fields)
                    }
                    else -> error("Unexpected API call: " + method.name)
                }
            } as RunFormApi

        fun lookup(
            kind: String,
            id: String,
        ) = records[kind to id]

        fun put(
            kind: String,
            id: String,
            revision: Int,
            fields: JsonObject?,
        ): AccountRecordVersion = AccountRecordVersion(id, revision, 1_767_000_000_000, fields).also { records[kind to id] = it }
    }
}

package com.runformcoach.runformcoachai.data

import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.runformcoach.runformcoachai.AnalysisResponse
import com.runformcoach.runformcoachai.PlannedWorkout
import com.runformcoach.runformcoachai.RUN_DAY_KEYS
import com.runformcoach.runformcoachai.RunFormApi
import com.runformcoach.runformcoachai.TrainingPlanResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import java.util.UUID
import javax.inject.Inject
import kotlin.coroutines.coroutineContext

private const val HISTORY = "history"
private const val PLAN = "plan"
private const val ACTIVE_PLAN = "active-plan"
private const val MANUAL_PLAN = "manual-plan"
private const val CURRENT = "current"

class AccountRecordSync
    @Inject
    constructor(
        private val database: RunFormDatabase,
        private val api: RunFormApi,
    ) {
        private val gson = Gson()
        private val lock = Mutex()
        private val links get() = database.accountRecordDao()
        private val history get() = database.analysisDao()
        private val plans get() = database.planDao()

        suspend fun addHistory(
            entity: AnalysisHistoryEntity,
            filename: String,
        ) = lock.withLock {
            database.withTransaction {
                val id = history.insert(entity)
                queueHistory(entity.copy(id = id), filename)
            }
        }

        suspend fun clearHistory(user: String) =
            lock.withLock {
                database.withTransaction {
                    history.getAll(user).forEach {
                        queueHistory(it)
                        tombstone(checkNotNull(links.forLocal(user, HISTORY, it.id)))
                    }
                    history.deleteAll(user)
                }
            }

        suspend fun savePlan(
            entity: SavedPlanEntity,
            target: String? = null,
            weeklyKm: Double? = null,
            makeActive: Boolean = false,
        ): Long =
            lock.withLock {
                database.withTransaction {
                    val id = plans.insert(entity)
                    val link = queuePlan(entity.copy(id = id), target, weeklyKm)
                    if (makeActive) queueActive(entity.userId, link.recordId)
                    id
                }
            }

        suspend fun activate(entity: SavedPlanEntity) =
            lock.withLock {
                database.withTransaction {
                    if (entity.planType != "manual") {
                        val link = links.forLocal(entity.userId, PLAN, entity.id) ?: queuePlan(entity)
                        queueActive(entity.userId, link.recordId)
                    }
                }
            }

        suspend fun clearActive(user: String) =
            lock.withLock {
                database.withTransaction { queueActive(user, null) }
            }

        suspend fun deletePlan(entity: SavedPlanEntity) =
            lock.withLock {
                database.withTransaction {
                    val kind = if (entity.planType == "manual") MANUAL_PLAN else PLAN
                    val link = links.forLocal(entity.userId, kind, entity.id) ?: queuePlan(entity)
                    tombstone(link)
                    plans.delete(entity)
                    val active = links.get(entity.userId, ACTIVE_PLAN, CURRENT)
                    val activeId = active?.let(::activeId)
                    if (activeId == link.recordId) queueActive(entity.userId, null)
                }
            }

        suspend fun currentPlan(user: String): SavedPlanEntity? =
            lock.withLock {
                val link = links.get(user, ACTIVE_PLAN, CURRENT) ?: return@withLock null
                val remoteId = activeId(link) ?: return@withLock null
                val planId = links.get(user, PLAN, remoteId)?.localId ?: return@withLock null
                plans.getById(planId, user)
            }

        suspend fun wasActivePlanCleared(user: String): Boolean =
            lock.withLock {
                val selection = links.get(user, ACTIVE_PLAN, CURRENT) ?: return@withLock false
                if (selection.revision == 0 || selection.hasPending()) return@withLock false
                val remoteId = activeId(selection) ?: return@withLock true
                val plan = links.get(user, PLAN, remoteId) ?: return@withLock false
                plan.revision > 0 && plan.remoteJson == null && !plan.hasPending()
            }

        suspend fun synchronize(
            user: String,
            token: String,
        ): Boolean =
            lock.withLock {
                val auth = "Bearer " + token
                database.withTransaction {
                    history.getAll(user).forEach {
                        if (links.forLocal(user, HISTORY, it.id) == null) queueHistory(it)
                    }
                    plans.getAll(user).forEach {
                        if (it.planType != "manual" && links.forLocal(user, PLAN, it.id) == null) queuePlan(it)
                    }
                }
                var synchronized = true
                for (collection in listOf(HISTORY, PLAN, ACTIVE_PLAN, MANUAL_PLAN)) {
                    var pendingConflict = false
                    for (link in links.pending(user, collection).filterNot(AccountRecordLink::conflicted)) {
                        coroutineContext.ensureActive()
                        try {
                            val remote = api.saveAccountRecord(auth, collection, link.recordId, link.change())
                            database.withTransaction { applyRemote(user, collection, remote, link) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: HttpException) {
                            if (error.code() != 409) throw error
                            pendingConflict = true
                        }
                    }
                    var cursor: String? = null
                    do {
                        coroutineContext.ensureActive()
                        val page = api.getAccountRecords(auth, collection, cursor)
                        database.withTransaction {
                            page.records.forEach { remote ->
                                val link = links.get(user, collection, remote.recordId)
                                val finalDeletion = remote.fields == null && (collection == HISTORY || collection == PLAN)
                                if (link == null || !link.hasPending() || finalDeletion) {
                                    applyRemote(user, collection, remote, link)
                                } else if (remote.revision > link.revision) {
                                    val baseline = link.remoteJson?.let { JsonParser.parseString(it).asJsonObject }
                                    val changes = link.pendingJson?.let { JsonParser.parseString(it).asJsonObject }
                                    val disjoint =
                                        baseline != null &&
                                            changes != null &&
                                            remote.fields != null &&
                                            changes.keySet().all { baseline.get(it) == remote.fields.get(it) }
                                    links.put(
                                        link.copy(
                                            revision = remote.revision,
                                            remoteJson = remote.fields?.toString(),
                                            conflicted = !disjoint,
                                        ),
                                    )
                                }
                            }
                        }
                        check(page.nextAfter == null || page.nextAfter != cursor)
                        cursor = page.nextAfter
                    } while (cursor != null)
                    synchronized = synchronized && !pendingConflict && links.conflicts(user).isEmpty()
                }
                synchronized
            }

        suspend fun hasConflicts(user: String): Boolean =
            lock.withLock {
                links.conflicts(user).isNotEmpty()
            }

        suspend fun reapplyConflicts(user: String) =
            lock.withLock {
                database.withTransaction {
                    links.conflicts(user).forEach { links.put(it.copy(conflicted = false)) }
                }
            }

        private suspend fun queueHistory(
            entity: AnalysisHistoryEntity,
            filename: String? = null,
        ) {
            val current = links.forLocal(entity.userId, HISTORY, entity.id)
            if (current != null) return
            val fields =
                JsonObject().apply {
                    addProperty("video_filename", filename ?: entity.videoUri.substringBefore('?').substringAfterLast('/'))
                    add("result", JsonParser.parseString(entity.analysisJson))
                }
            links.put(newLink(entity.userId, HISTORY, entity.id, entity.createdAt, fields))
        }

        private suspend fun queuePlan(
            entity: SavedPlanEntity,
            target: String? = null,
            weeklyKm: Double? = null,
        ): AccountRecordLink {
            val current = links.forLocal(entity.userId, PLAN, entity.id)
            val fields =
                JsonObject().apply {
                    add("plan", JsonParser.parseString(entity.planJson))
                    addProperty("plan_type", entity.planType)
                    if (target != null) addProperty("target", target)
                    if (weeklyKm != null) addProperty("weekly_km", weeklyKm)
                }
            val link = current ?: newLink(entity.userId, PLAN, entity.id, entity.createdAt, fields)
            val pending = link.pendingJson?.let { JsonParser.parseString(it).asJsonObject } ?: JsonObject()
            fields.entrySet().forEach { (key, value) -> pending.add(key, value) }
            return link.copy(pendingJson = pending.toString(), pendingDelete = false).also { links.put(it) }
        }

        private suspend fun queueActive(
            user: String,
            planId: String?,
        ) {
            val now = System.currentTimeMillis()
            val link = links.get(user, ACTIVE_PLAN, CURRENT) ?: AccountRecordLink(user, ACTIVE_PLAN, CURRENT, createdAt = now)
            val fields = planId?.let { JsonObject().apply { addProperty("plan_id", it) } }
            links.put(link.copy(createdAt = now, pendingJson = fields?.toString(), pendingDelete = fields == null))
        }

        private suspend fun tombstone(link: AccountRecordLink) {
            links.put(link.copy(localId = null, pendingJson = null, pendingDelete = true))
        }

        private suspend fun applyRemote(
            user: String,
            collection: String,
            remote: AccountRecordVersion,
            link: AccountRecordLink?,
        ) {
            if (link != null && link.revision > remote.revision) return
            val fields = remote.fields
            val localId =
                when (collection) {
                    HISTORY -> applyHistory(user, remote, link?.localId)
                    PLAN -> applyPlan(user, remote, link?.localId)
                    MANUAL_PLAN -> applyManualPlan(user, remote, link?.localId)
                    else -> null
                }
            links.put(
                AccountRecordLink(
                    userId = user,
                    collection = collection,
                    recordId = remote.recordId,
                    localId = localId,
                    revision = remote.revision,
                    createdAt = remote.createdAt,
                    remoteJson = fields?.toString(),
                ),
            )
        }

        private suspend fun applyHistory(
            user: String,
            remote: AccountRecordVersion,
            id: Long?,
        ): Long? {
            val old = id?.let { history.getById(it, user) }
            val result = remote.fields?.getAsJsonObject("result")
            if (remote.fields == null) {
                if (old != null) history.delete(old)
                return null
            }
            if (result == null) return id
            if (!result.has("quality_notes") || result.get("quality_notes").isJsonNull) {
                result.add("quality_notes", JsonArray())
            }
            val decoded = gson.fromJson(result, AnalysisResponse::class.java)
            return history.insert(
                AnalysisHistoryEntity(
                    id = id ?: 0,
                    userId = user,
                    videoUri = old?.videoUri ?: remote.fields.text("video_filename").orEmpty(),
                    analysisJson = result.toString(),
                    metricsJson = gson.toJson(decoded.metrics),
                    confidence = decoded.confidence,
                    createdAt = remote.createdAt,
                ),
            )
        }

        private suspend fun applyPlan(
            user: String,
            remote: AccountRecordVersion,
            id: Long?,
        ): Long? {
            if (remote.fields == null) {
                id?.let { plans.getById(it, user) }?.let { plans.delete(it) }
                return null
            }
            val plan = remote.fields.getAsJsonObject("plan") ?: return id
            val type =
                remote.fields.text("plan_type")
                    ?: when {
                        plan.get("marathon_plan")?.isJsonObject == true -> "marathon"
                        plan.get("race_plan")?.isJsonObject == true -> "race"
                        else -> "weekly"
                    }
            return plans.insert(
                SavedPlanEntity(
                    id = id ?: 0,
                    userId = user,
                    planJson = plan.toString(),
                    planType = type,
                    createdAt = remote.createdAt,
                ),
            )
        }

        private suspend fun applyManualPlan(
            user: String,
            remote: AccountRecordVersion,
            id: Long?,
        ): Long? {
            if (remote.fields == null) {
                id?.let { plans.getById(it, user) }?.let { plans.delete(it) }
                return null
            }
            val manual = remote.fields.getAsJsonObject("manual_plan") ?: return id
            val days = manual.getAsJsonArray("days") ?: return id
            val workouts =
                days.mapIndexedNotNull { index, value ->
                    val day = RUN_DAY_KEYS.getOrNull(index) ?: return@mapIndexedNotNull null
                    val data = value.asJsonObject
                    val details = data.text("planText").orEmpty()
                    if (details.isBlank()) return@mapIndexedNotNull null
                    PlannedWorkout(day, data.text("dayName") ?: day, "manual", "", details, "", null, null, null)
                }
            val dateStart = manual.text("weekStartMonday")?.substringBefore('T')
            val dateEnd = manual.text("weekEndSunday")?.substringBefore('T')
            val summary = listOfNotNull(dateStart, dateEnd).distinct().joinToString(" – ")
            val plan = TrainingPlanResponse(summary, 0.0, workouts.size, workouts)
            return plans.insert(
                SavedPlanEntity(
                    id = id ?: 0,
                    userId = user,
                    planJson = gson.toJson(plan),
                    planType = "manual",
                    createdAt = remote.createdAt,
                ),
            )
        }

        private fun newLink(
            user: String,
            kind: String,
            id: Long,
            date: Long,
            fields: JsonObject,
        ): AccountRecordLink =
            AccountRecordLink(user, kind, UUID.randomUUID().toString(), id, createdAt = date, pendingJson = fields.toString())

        private fun activeId(link: AccountRecordLink): String? =
            if (link.pendingDelete) {
                null
            } else {
                (link.pendingJson ?: link.remoteJson)?.let {
                    JsonParser.parseString(it).asJsonObject.text("plan_id")
                }
            }

        private fun AccountRecordLink.hasPending(): Boolean = pendingJson != null || pendingDelete

        private fun AccountRecordLink.change(): AccountRecordChange =
            AccountRecordChange(
                revision,
                createdAt,
                pendingJson?.let { JsonParser.parseString(it).asJsonObject },
                pendingDelete,
            )

        private fun JsonObject.text(name: String): String? = get(name)?.takeIf { it.isJsonPrimitive }?.asString
    }

package com.melopair.app.taste

import com.melopair.app.db.MeloPairDatabase

/** SQLite-backed [TasteStore]. */
class DatabaseTasteStore(private val database: MeloPairDatabase) : TasteStore {

    override suspend fun createJob(job: TasteImportJob) =
        database.createTasteImportJob(job)

    override suspend fun updateJob(job: TasteImportJob) =
        database.updateTasteImportJob(
            jobId = job.id,
            status = job.status,
            totalItems = job.totalItems,
            matchedItems = job.matchedItems,
            lastOffset = job.lastOffset,
            errorMessage = job.errorMessage,
            finishedAtMs = job.finishedAtMs
        )

    override suspend fun insertItems(jobId: String, items: List<RawTasteItem>): Int =
        database.insertImportedTasteItems(jobId, items)

    override suspend fun itemsForJob(jobId: String): List<RawTasteItem> =
        database.getImportedTasteItems(jobId)

    override suspend fun saveMatch(match: MatchedTasteItem) =
        database.saveMatchedTasteItem(match)

    override suspend fun saveProfile(profile: TasteProfile) =
        database.saveTasteProfile(profile)

    override suspend fun loadProfile(): TasteProfile? = database.getTasteProfile()

    override suspend fun deleteAll() = database.deleteAllTasteData()
}

package com.melopair.app.taste

/**
 * Storage boundary for the taste pipeline, so the import orchestration can be tested
 * on the JVM and backed by SQLite on device.
 */
interface TasteStore {
    suspend fun createJob(job: TasteImportJob)
    suspend fun updateJob(job: TasteImportJob)
    suspend fun insertItems(jobId: String, items: List<RawTasteItem>): Int
    suspend fun itemsForJob(jobId: String): List<RawTasteItem>
    suspend fun saveMatch(match: MatchedTasteItem)
    suspend fun saveProfile(profile: TasteProfile)
    suspend fun loadProfile(): TasteProfile?
    suspend fun deleteAll()
}

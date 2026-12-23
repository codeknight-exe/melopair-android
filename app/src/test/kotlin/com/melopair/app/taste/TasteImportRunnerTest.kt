package com.melopair.app.taste

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TasteImportRunnerTest {

    private class InMemoryTasteStore : TasteStore {
        val jobs = mutableMapOf<String, TasteImportJob>()
        val items = linkedMapOf<String, RawTasteItem>()
        val matches = mutableMapOf<String, MatchedTasteItem>()
        var profile: TasteProfile? = null

        override suspend fun createJob(job: TasteImportJob) {
            jobs[job.id] = job
        }

        override suspend fun updateJob(job: TasteImportJob) {
            jobs[job.id] = job
        }

        override suspend fun insertItems(jobId: String, items: List<RawTasteItem>): Int {
            var inserted = 0
            for (item in items) {
                val key = "${item.source.wire}:${item.sourceId}"
                if (this.items.putIfAbsent(key, item) == null) inserted++
            }
            return inserted
        }

        override suspend fun itemsForJob(jobId: String): List<RawTasteItem> = items.values.toList()

        override suspend fun saveMatch(match: MatchedTasteItem) {
            matches[match.id] = match
        }

        override suspend fun saveProfile(profile: TasteProfile) {
            this.profile = profile
        }

        override suspend fun loadProfile(): TasteProfile? = profile

        override suspend fun deleteAll() {
            jobs.clear()
            items.clear()
            matches.clear()
            profile = null
        }
    }

    private fun sourceOf(vararg items: RawTasteItem) = object : TasteSource {
        override val id = TasteSourceId.YTM_TAKEOUT
        override suspend fun collect(
            request: TasteImportRequest,
            emit: suspend (List<RawTasteItem>) -> Unit
        ) {
            emit(items.toList())
        }
    }

    private fun sampleItems() = listOf(
        RawTasteItem(TasteSourceId.YTM_TAKEOUT, "vid1234567a", "Kesa", "HK Dybala", weight = TasteWeights.HISTORY),
        RawTasteItem(TasteSourceId.YTM_TAKEOUT, "vid1234567b", "Tu Hai", "Darshan Raval", weight = TasteWeights.LIKED),
        // No video id and no candidates yet: must be left unmatched, not guessed.
        RawTasteItem(TasteSourceId.LASTFM, "artist|song", "Unknown", "Someone")
    )

    @Test
    fun `import runs source to profile end to end`() = runBlocking {
        val store = InMemoryTasteStore()
        val runner = TasteImportRunner(store, nowMs = { 1_000L })

        val job = runner.import(
            source = sourceOf(*sampleItems().toTypedArray()),
            request = TasteImportRequest(TasteSourceId.YTM_TAKEOUT, takeoutUri = "content://fake")
        )

        assertEquals(TasteImportStatus.DONE, job.status)
        assertEquals(3, job.totalItems)
        assertEquals(2, job.matchedItems)
        assertEquals(2, store.matches.size)
        assertNotNull(job.finishedAtMs)

        val saved = store.profile
        assertNotNull(saved)
        val vector = TasteProfileVector.fromJson(saved!!.vectorJson)
        assertNotNull(vector)
        assertEquals(2, vector?.tracks?.size)
        assertTrue((vector?.tracks?.containsKey("vid1234567b") ?: false))
    }

    @Test
    fun `re-import is idempotent`() = runBlocking {
        val store = InMemoryTasteStore()
        val runner = TasteImportRunner(store, nowMs = { 1_000L })
        val source = sourceOf(*sampleItems().toTypedArray())

        runner.import(source, TasteImportRequest(TasteSourceId.YTM_TAKEOUT))
        val second = runner.import(source, TasteImportRequest(TasteSourceId.YTM_TAKEOUT))

        assertEquals(TasteImportStatus.DONE, second.status)
        assertEquals("no new raw items on re-import", 0, second.totalItems)
        assertEquals(2, second.matchedItems)
        assertEquals(3, store.items.size)
        assertEquals(2, store.matches.size)
    }

    @Test
    fun `candidate provider resolves items without a video id`() = runBlocking {
        val store = InMemoryTasteStore()
        val lastFmItem = RawTasteItem(
            source = TasteSourceId.LASTFM,
            sourceId = "arijit singh|kesariya",
            title = "Kesariya",
            artist = "Arijit Singh"
        )
        val runner = TasteImportRunner(
            store = store,
            candidateProvider = { item ->
                listOf(MatchCandidate("fNnQN8dfJrA", item.title, item.artist, 268_000))
            },
            nowMs = { 1_000L }
        )

        val job = runner.import(sourceOf(lastFmItem), TasteImportRequest(TasteSourceId.LASTFM))

        assertEquals(TasteImportStatus.DONE, job.status)
        assertEquals(1, job.matchedItems)
        val vector = TasteProfileVector.fromJson(store.profile!!.vectorJson)
        assertTrue(vector!!.tracks.containsKey("fNnQN8dfJrA"))
    }

    @Test
    fun `a failing source ends in FAILED with the message`() = runBlocking {
        val store = InMemoryTasteStore()
        val runner = TasteImportRunner(store, nowMs = { 1_000L })
        val failing = object : TasteSource {
            override val id = TasteSourceId.SPOTIFY
            override suspend fun collect(
                request: TasteImportRequest,
                emit: suspend (List<RawTasteItem>) -> Unit
            ) {
                throw IllegalStateException("boom")
            }
        }

        val job = runner.import(failing, TasteImportRequest(TasteSourceId.SPOTIFY))

        assertEquals(TasteImportStatus.FAILED, job.status)
        assertEquals("boom", job.errorMessage)
        assertNull(store.profile)
    }

    @Test
    fun `an old profile is decayed on load and persisted`() = runBlocking {
        val store = InMemoryTasteStore()
        val now = 2_000_000_000_000L
        store.profile = TasteProfile(
            version = TasteProfileBuilder.VERSION,
            vectorJson = TasteProfileVector(influence = 1.0, artists = mapOf("a" to 1.0)).toJson(),
            updatedAtMs = now - 14L * 86_400_000L
        )

        val profileStore = TasteProfileStore(store, nowMs = { now })
        profileStore.load()

        assertEquals(0.81, profileStore.vector.value?.influence ?: 0.0, 1e-9)
        val persisted = TasteProfileVector.fromJson(store.profile!!.vectorJson)
        assertEquals(0.81, persisted?.influence ?: 0.0, 1e-9)
    }

    @Test
    fun `a fresh profile is loaded without decay`() = runBlocking {
        val store = InMemoryTasteStore()
        val now = 2_000_000_000_000L
        store.profile = TasteProfile(
            version = TasteProfileBuilder.VERSION,
            vectorJson = TasteProfileVector(influence = 1.0).toJson(),
            updatedAtMs = now - 86_400_000L
        )

        TasteProfileStore(store, nowMs = { now }).load()

        assertEquals(1.0, TasteProfileVector.fromJson(store.profile!!.vectorJson)?.influence ?: 0.0, 1e-9)
    }

    @Test
    fun `profile store loads decays and clears`() = runBlocking {
        val store = InMemoryTasteStore()
        val runner = TasteImportRunner(store, nowMs = { 1_000L })
        runner.import(sourceOf(*sampleItems().toTypedArray()), TasteImportRequest(TasteSourceId.YTM_TAKEOUT))

        val profileStore = TasteProfileStore(store)
        profileStore.load()
        assertNotNull(profileStore.vector.value)

        profileStore.decay(1.0)
        assertEquals(0.9, profileStore.vector.value?.influence ?: 0.0, 1e-9)

        profileStore.clear()
        assertNull(profileStore.vector.value)
        assertNull(store.profile)
    }
}

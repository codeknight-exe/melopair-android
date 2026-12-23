package com.melopair.app.taste

import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Runs one import end to end: source -> raw items -> matches -> taste profile.
 *
 * The runner owns no Android APIs, so the whole pipeline is unit-testable with a fake
 * [TasteStore] and a fake [TasteSource]; on device it is wired to SQLite.
 */
class TasteImportRunner(
    private val store: TasteStore,
    private val profileStore: TasteProfileStore = TasteProfileStore(store),
    /**
     * Resolves search candidates for items that do not carry a videoId (Last.fm,
     * Spotify). Null keeps matching to items with an id, which is enough for Takeout.
     */
    private val candidateProvider: (suspend (RawTasteItem) -> List<MatchCandidate>)? = null,
    private val maxCandidateLookups: Int = 200,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {

    data class Progress(
        val job: TasteImportJob,
        val profile: TasteProfileVector? = null
    )

    suspend fun import(
        source: TasteSource,
        request: TasteImportRequest,
        onProgress: (Progress) -> Unit = {}
    ): TasteImportJob {
        var job = TasteImportJob(
            id = "job_${UUID.randomUUID().toString().take(8)}",
            source = source.id,
            status = TasteImportStatus.QUEUED,
            startedAtMs = nowMs()
        )
        store.createJob(job)
        onProgress(Progress(job))

        try {
            job = job.copy(status = TasteImportStatus.FETCHING)
            store.updateJob(job)
            onProgress(Progress(job))

            var total = 0
            source.collect(request) { batch ->
                total += store.insertItems(job.id, batch)
                job = job.copy(totalItems = total, lastOffset = total)
                store.updateJob(job)
                onProgress(Progress(job))
            }

            if (store.itemsForJob(job.id).isEmpty()) {
                throw IllegalStateException("No music entries found in the selected file")
            }

            job = job.copy(status = TasteImportStatus.MATCHING)
            store.updateJob(job)
            onProgress(Progress(job))

            val signals = mutableListOf<TasteSignal>()
            var matched = 0
            var candidateLookups = 0
            for (item in store.itemsForJob(job.id)) {
                var match = TasteMatcher.match(item, candidates = emptyList())
                val provider = candidateProvider
                if (match == null && provider != null && candidateLookups < maxCandidateLookups) {
                    candidateLookups++
                    val candidates = runCatching { provider(item) }.getOrDefault(emptyList())
                    match = TasteMatcher.match(item, candidates)
                }
                if (match == null) continue
                store.saveMatch(
                    MatchedTasteItem(
                        id = "match:${item.source.wire}:${item.sourceId}",
                        importedItemId = "${item.source.wire}:${item.sourceId}",
                        trackId = match.trackId,
                        confidence = match.confidence,
                        status = match.status
                    )
                )
                // Uncertain matches wait in the review queue; only accepted matches
                // are allowed to shape the profile.
                if (match.status == TasteMatchStatus.AUTO) {
                    signals.add(
                        TasteSignal(
                            trackId = match.trackId,
                            title = item.title,
                            artist = item.artist,
                            baseWeight = item.weight,
                            playedAtMs = item.playedAtMs
                        )
                    )
                }
                matched++
            }

            job = job.copy(matchedItems = matched)
            store.updateJob(job)
            onProgress(Progress(job))

            job = job.copy(status = TasteImportStatus.PROFILE)
            store.updateJob(job)
            onProgress(Progress(job))

            val vector = TasteProfileBuilder.build(signals, nowMs())
            profileStore.save(vector)

            job = job.copy(
                status = TasteImportStatus.DONE,
                finishedAtMs = nowMs()
            )
            store.updateJob(job)
            onProgress(Progress(job, vector))
            return job
        } catch (e: CancellationException) {
            store.updateJob(job.copy(status = TasteImportStatus.FAILED, errorMessage = "cancelled"))
            throw e
        } catch (t: Throwable) {
            val failed = job.copy(
                status = TasteImportStatus.FAILED,
                errorMessage = t.message ?: t.javaClass.simpleName,
                finishedAtMs = nowMs()
            )
            store.updateJob(failed)
            onProgress(Progress(failed))
            return failed
        }
    }
}

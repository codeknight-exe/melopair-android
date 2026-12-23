package com.melopair.app.taste

/** Input needed to start an import. Only the fields relevant to a source are used. */
data class TasteImportRequest(
    val source: TasteSourceId,
    /** SAF document URI for a Takeout zip. */
    val takeoutUri: String? = null,
    /** Last.fm username. */
    val username: String? = null
)

/**
 * One adapter per source. Adapters only fetch and normalize; matching and profile
 * building are separate stages so sources stay independent of the recommender.
 */
interface TasteSource {
    val id: TasteSourceId

    /**
     * Collects every item for [request], emitting them in batches so a large import
     * can be persisted incrementally. Item-level idempotency is handled by storage:
     * the same (source, sourceId) emitted twice is stored once.
     */
    suspend fun collect(
        request: TasteImportRequest,
        emit: suspend (List<RawTasteItem>) -> Unit
    )
}

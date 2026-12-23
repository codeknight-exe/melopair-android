package com.melopair.app.recommendation

import com.melopair.app.cache.RecentPlayHistoryStore
import com.melopair.app.innertube.InnerTubeAudioPlugin
import com.melopair.app.model.Track
import com.melopair.app.taste.TastePrior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.exp

data class DailyMixShelf(
    val id: String,
    val title: String,
    val subtitle: String,
    val tracks: List<Track>
)

data class HomeFeedState(
    val quickPicks: List<Track> = emptyList(),
    val speedDial: List<Track> = emptyList(),
    val dailyMixes: List<DailyMixShelf> = emptyList(),
    val discoverWeekly: List<Track> = emptyList(),
    val discoverSubtitle: String = "Fresh picks based on your taste",
    val trendingNow: List<Track> = emptyList(),
    val newReleases: List<Track> = emptyList(),
    val isColdStart: Boolean = false
)

/**
 * Two-stage Home Feed & Discovery Engine:
 * Candidate Generation -> Multi-Objective Ranking -> Shelf Assembly
 * with a shared [seenTrackIds] set so zero tracks repeat across shelves.
 */
class HomeFeedEngine(
    private val innerTube: InnerTubeAudioPlugin,
    private val tasteScoringEngine: TasteScoringEngine,
    private val recentPlayHistoryStore: RecentPlayHistoryStore
) {

    companion object {
        private val CHILL_KEYWORDS = Regex(
            "\\b(acoustic|lofi|lo-fi|chill|unplugged|slow|piano|ambient|ballad|sad|sukoon|rahat|soft)\\b",
            RegexOption.IGNORE_CASE
        )
        private val HIGH_ENERGY_KEYWORDS = Regex(
            "\\b(remix|club|dance|party|bass|workout|gym|hype|banger|dj|drop|trap|phonk|pop)\\b",
            RegexOption.IGNORE_CASE
        )
    }

    suspend fun buildHomeFeed(
        historyTracks: List<Track>,
        likedTracks: List<Track>,
        countryCode: String = "IN",
        moodFilter: String? = null,
        hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    ): HomeFeedState = withContext(Dispatchers.IO) {
        val seenTrackIds = LinkedHashSet<String>()
        val isLateNight = hourOfDay >= 21 || hourOfDay < 5
        val isDaytimeHighEnergy = hourOfDay in 8..20

        val trackSignals = tasteScoringEngine.getTrackSignalSnapshots()
        val recentPairs = recentPlayHistoryStore.getRecentTracksWithTimestamps()
        val recentIdSet = recentPlayHistoryStore.getRecentIds()
        val playedIds = buildSet {
            addAll(recentIdSet)
            addAll(tasteScoringEngine.getPlayedTrackIds())
            historyTracks.forEach { if (it.effectiveId.isNotBlank()) add(it.effectiveId) }
        }
        val likedIds = likedTracks.mapNotNull { it.effectiveId.takeIf(String::isNotBlank) }.toSet()
        val allKnownPlayedOrLiked = playedIds + likedIds
        val priorArtists = TastePrior.artists(tasteScoringEngine.getTastePrior(), limit = 5)

        val hasNoLocalSignal = historyTracks.isEmpty() && likedTracks.isEmpty() && recentIdSet.isEmpty()
        val isColdStart = hasNoLocalSignal && priorArtists.isEmpty()

        // Fetch regional InnerTube Home + Charts in parallel with personal radio seeds
        coroutineScope {
            val baseHomeDeferred = async {
                runCatching { innerTube.getHomeFeed(countryCode, moodFilter) }
                    .getOrNull()
            }

            // Imported taste, no local history yet: build the day-one feed from the prior.
            if (hasNoLocalSignal && priorArtists.isNotEmpty()) {
                val importedFeed = buildImportedTasteFeed(
                    priorArtists = priorArtists,
                    seenTrackIds = seenTrackIds,
                    isDaytimeHighEnergy = isDaytimeHighEnergy,
                    isLateNight = isLateNight
                )
                if (importedFeed != null) return@coroutineScope importedFeed
            }

            if (isColdStart) {
                val baseHome = baseHomeDeferred.await()
                val rawPicks = baseHome?.quickPicks.orEmpty()
                val rawNewReleases = baseHome?.newReleases.orEmpty()
                val rawTrending = (baseHome?.trending.orEmpty() + baseHome?.charts.orEmpty())

                val quickPicks = takeUnique(rawPicks + rawTrending, seenTrackIds, 8)
                val speedDial = takeUnique(rawPicks + rawTrending + rawNewReleases, seenTrackIds, 17)
                val newReleases = takeUnique(rawNewReleases, seenTrackIds, 12)
                val trending = takeUnique(rawTrending + rawPicks, seenTrackIds, 30)

                return@coroutineScope HomeFeedState(
                    quickPicks = quickPicks,
                    speedDial = speedDial,
                    dailyMixes = emptyList(),
                    discoverWeekly = emptyList(),
                    discoverSubtitle = "Play a couple songs to unlock your personal discovery mix",
                    trendingNow = trending,
                    newReleases = newReleases,
                    isColdStart = true
                )
            }

            val knownTrackPool = (historyTracks + likedTracks)
                .filter { it.effectiveId.isNotBlank() }
                .distinctBy { it.effectiveId }
            val knownById = knownTrackPool.associateBy { it.effectiveId }

            // -----------------------------------------------------------------
            // SHELF 1: Quick Picks Grid (6-8 compact cards, frecency + time-of-day)
            // -----------------------------------------------------------------
            val nowMs = System.currentTimeMillis()
            val quickPickCandidates = knownTrackPool
                .filterNot { tasteScoringEngine.isEarlySkipped(it) }
                .map { track ->
                    val id = track.effectiveId
                    val sig = trackSignals[id]
                    val playCount = (sig?.playCount ?: 1).coerceAtLeast(1)
                    val lastPlayedMs = sig?.lastPlayedAtMs?.takeIf { it > 0L }
                        ?: recentPairs.firstOrNull { it.first == id }?.second
                        ?: nowMs
                    val ageHours = ((nowMs - lastPlayedMs).coerceAtLeast(0L)) / 3_600_000.0
                    val frecency = playCount * exp(-ageHours / 168.0)
                    val likedBoost = if (id in likedIds) 1.5 else 0.0
                    val todBoost = timeOfDayAffinityBoost(track, isDaytimeHighEnergy, isLateNight)
                    // Imported taste is a prior, so it nudges Quick Picks without overruling behavior.
                    val priorBoost =
                        TastePrior.boost(tasteScoringEngine.getTastePrior(), id, track.artist) / 20.0
                    track to (frecency + likedBoost + todBoost + priorBoost)
                }
                .sortedByDescending { it.second }
                .map { it.first }

            val quickPicks = takeUnique(quickPickCandidates, seenTrackIds, 8)

            // -----------------------------------------------------------------
            // SHELF 2: Speed Dial / Listen Again (High-completion favorites)
            // -----------------------------------------------------------------
            val speedDialCandidates = knownTrackPool
                .filter { it.effectiveId !in seenTrackIds && !tasteScoringEngine.isEarlySkipped(it) }
                .map { track ->
                    val sig = trackSignals[track.effectiveId]
                    val completionRate = if (sig != null && sig.playCount > 0) {
                        sig.completedCount.toFloat() / sig.playCount.toFloat()
                    } else if (track.effectiveId in likedIds) {
                        0.9f
                    } else {
                        0.5f
                    }
                    val replayScore = (sig?.completedCount ?: 0) * 2f +
                        (if (track.effectiveId in likedIds) 3f else 0f) +
                        (if (completionRate >= 0.8f) 5f else 0f)
                    track to replayScore
                }
                .sortedByDescending { it.second }
                .map { it.first }

            val speedDial = takeUnique(speedDialCandidates, seenTrackIds, 17).toMutableList()

            // -----------------------------------------------------------------
            // SHELF 3: Clustered Artist / Taste Mixes ("Daily Mix 1-3")
            // -----------------------------------------------------------------
            val topArtists = deriveTopArtists(knownTrackPool)
            val clusterSeeds = topArtists.take(3).mapNotNull { artistKey ->
                val seedTrack = knownTrackPool.firstOrNull { track ->
                    val tokens = SearchRanker.splitArtistTokens(track.artist)
                    track.artist.trim().lowercase() == artistKey || artistKey in tokens
                }
                if (seedTrack != null) artistKey to seedTrack else null
            }

            // Imported artists get their own seed even when the local library has nothing
            // by them, otherwise an import would be invisible for existing users.
            val importedSeeds = priorArtists
                .filter { artist -> clusterSeeds.none { it.first == artist } }
                .take(2)
                .mapNotNull { artist ->
                    runCatching { innerTube.searchMusic(artist) }
                        .getOrNull()
                        ?.firstOrNull()
                        ?.let { artist to it }
                }
            val allClusterSeeds = (clusterSeeds + importedSeeds)
                .distinctBy { it.second.effectiveId }
                .take(4)

            val clusterRadiosDeferred = allClusterSeeds.map { (artistKey, seed) ->
                async {
                    val radio = runCatching {
                        innerTube.getUpNextQueue(seed.effectiveId, seed.artist, seed.title)
                    }.getOrDefault(emptyList())
                    Triple(artistKey, seed, radio)
                }
            }

            // -----------------------------------------------------------------
            // SHELF 4: Discover Weekly / New For You (Top 3 artists + Last 2 session tracks)
            // -----------------------------------------------------------------
            val sessionLast2Seeds = recentPairs
                .mapNotNull { (vid, _) -> knownById[vid] }
                .ifEmpty { historyTracks.take(2) }
                .take(2)

            val discoverSeeds = (allClusterSeeds.map { it.second } + sessionLast2Seeds)
                .distinctBy { it.effectiveId }
                .take(5)

            val discoverRadiosDeferred = discoverSeeds.map { seed ->
                async {
                    runCatching {
                        innerTube.getUpNextQueue(seed.effectiveId, seed.artist, seed.title)
                    }.getOrDefault(emptyList())
                }
            }

            val clusterRadios = clusterRadiosDeferred.awaitAll()
            val dailyMixes = clusterRadios.mapIndexedNotNull { idx, (artistKey, seed, radioTracks) ->
                val familiar = radioTracks.filter {
                    val tokens = SearchRanker.splitArtistTokens(it.artist)
                    it.artist.trim().lowercase() == artistKey || artistKey in tokens
                }
                val adjacent = radioTracks.filterNot { it in familiar }
                val blended = (familiar.take(8) + adjacent.take(5) + listOf(seed))
                    .distinctBy { it.effectiveId }
                    .filter { it.effectiveId !in seenTrackIds && !tasteScoringEngine.isEarlySkipped(it) }

                val rankedMix = EnergyArcBuilder.order(
                    tracks = blended.sortedByDescending { tasteScoringEngine.getArtistAffinityScore(it.artist) },
                    seedKey = null,
                    meta = emptyMap(),
                    mode = if (isDaytimeHighEnergy) EnergyArcMode.HIGH_ENERGY else EnergyArcMode.WARM_UP_PEAK_COOL_DOWN
                )
                val finalTracks = takeUnique(rankedMix, seenTrackIds, 10)
                if (finalTracks.isEmpty()) {
                    null
                } else {
                    val displayArtist = formatArtistDisplay(artistKey)
                    DailyMixShelf(
                        id = "daily_mix_${idx + 1}",
                        title = "$displayArtist & Friends Mix",
                        subtitle = "Daily Mix ${idx + 1} • Tailored to your heavy rotation",
                        tracks = finalTracks
                    )
                }
            }

            // Assemble Discover Weekly with Hard Novelty Filter + Co-Occurrence (+35)
            val discoverRadios = discoverRadiosDeferred.awaitAll()
            val coOccurrence = HashMap<String, Int>()
            val candidateById = LinkedHashMap<String, Track>()

            discoverRadios.forEach { list ->
                val uniqueInMix = LinkedHashSet<String>()
                list.forEach { track ->
                    val id = track.effectiveId
                    if (id.isNotBlank() && uniqueInMix.add(id)) {
                        candidateById.putIfAbsent(id, track)
                        coOccurrence[id] = (coOccurrence[id] ?: 0) + 1
                    }
                }
            }

            val discoverWeeklyCandidates = candidateById.values
                .filter { track ->
                    val id = track.effectiveId
                    // Hard Novelty Filter: 100% unseen (never played, never liked, not in earlier shelves)
                    id !in allKnownPlayedOrLiked && id !in seenTrackIds
                }
                .map { track ->
                    val id = track.effectiveId
                    val count = coOccurrence[id] ?: 1
                    val coOccurBoost = if (count >= 2) 35f + (count - 2) * 10f else 0f
                    val artistAffinity = tasteScoringEngine.getArtistAffinityScore(track.artist)
                    val skipPenalty = if (tasteScoringEngine.isEarlySkipped(track)) -150f else 0f
                    val todScore = timeOfDayAffinityBoost(track, isDaytimeHighEnergy, isLateNight).toFloat() * 10f
                    track to (coOccurBoost + artistAffinity + skipPenalty + todScore)
                }
                .sortedByDescending { it.second }
                .map { it.first }

            val discoverWeekly = takeUnique(discoverWeeklyCandidates, seenTrackIds, 20)
            val topArtistDisplay = topArtists.firstOrNull()?.let { formatArtistDisplay(it) }
            val vibeLabel = if (isLateNight) "late-night vibe" else "daytime energy"
            val discoverSubtitle = if (topArtistDisplay != null) {
                "Fresh picks based on $topArtistDisplay & your $vibeLabel"
            } else {
                "100% unseen tracks tailored to your $vibeLabel"
            }

            // -----------------------------------------------------------------
            // SHELF 5: New Releases + Trending Now (gl = "IN"), deduplicated
            // -----------------------------------------------------------------
            val baseHome = baseHomeDeferred.await()
            if (speedDial.size < 17) {
                val topUpPool = baseHome?.quickPicks.orEmpty() + baseHome?.charts.orEmpty() + baseHome?.trending.orEmpty()
                speedDial.addAll(takeUnique(topUpPool, seenTrackIds, 17 - speedDial.size))
            }
            val newReleases = takeUnique(baseHome?.newReleases.orEmpty(), seenTrackIds, 12)
            val rawTrending = (baseHome?.trending.orEmpty() + baseHome?.charts.orEmpty() + baseHome?.quickPicks.orEmpty())
            val trendingNow = takeUnique(rawTrending, seenTrackIds, 30)

            HomeFeedState(
                quickPicks = quickPicks,
                speedDial = speedDial,
                dailyMixes = dailyMixes,
                discoverWeekly = discoverWeekly,
                discoverSubtitle = discoverSubtitle,
                trendingNow = trendingNow,
                newReleases = newReleases,
                isColdStart = false
            )
        }
    }

    /**
     * Day-one feed for a user whose only signal is an imported taste profile:
     * search a seed track per top imported artist, expand each into a radio, and
     * assemble Quick Picks + artist mixes. Returns null when nothing usable came back.
     */
    private suspend fun buildImportedTasteFeed(
        priorArtists: List<String>,
        seenTrackIds: LinkedHashSet<String>,
        isDaytimeHighEnergy: Boolean,
        isLateNight: Boolean
    ): HomeFeedState? = coroutineScope {
        val seeds = priorArtists.take(3).mapNotNull { artist ->
            runCatching { innerTube.searchMusic(artist) }
                .getOrNull()
                ?.firstOrNull()
                ?.let { artist to it }
        }
        if (seeds.isEmpty()) return@coroutineScope null

        val radios = seeds.map { (artist, seed) ->
            async {
                Triple(
                    artist,
                    seed,
                    runCatching {
                        innerTube.getUpNextQueue(seed.effectiveId, seed.artist, seed.title)
                    }.getOrDefault(emptyList())
                )
            }
        }.awaitAll()

        val quickPool = mutableListOf<Track>()
        val mixes = mutableListOf<DailyMixShelf>()
        for ((artist, seed, radio) in radios) {
            val familiar = radio.filter { track ->
                val tokens = SearchRanker.splitArtistTokens(track.artist)
                track.artist.trim().lowercase() == artist || artist in tokens
            }
            quickPool += familiar.take(4)
            quickPool += seed

            val blended = (familiar.take(8) + radio.take(6) + seed)
                .distinctBy { it.effectiveId }
                .filter { it.effectiveId !in seenTrackIds && !tasteScoringEngine.isEarlySkipped(it) }
            val ordered = EnergyArcBuilder.order(
                tracks = blended,
                seedKey = null,
                meta = emptyMap(),
                mode = if (isDaytimeHighEnergy) EnergyArcMode.HIGH_ENERGY else EnergyArcMode.WARM_UP_PEAK_COOL_DOWN
            )
            val mixTracks = takeUnique(ordered, seenTrackIds, 10)
            if (mixTracks.isNotEmpty()) {
                mixes.add(
                    DailyMixShelf(
                        id = "imported_mix_${mixes.size + 1}",
                        title = "${formatArtistDisplay(artist)} & Friends Mix",
                        subtitle = "Because you listen to ${formatArtistDisplay(artist)}",
                        tracks = mixTracks
                    )
                )
            }
        }

        val quickPicks = takeUnique(quickPool, seenTrackIds, 8)
        val allRadio = radios.flatMap { it.third }
        val speedDial = takeUnique(allRadio, seenTrackIds, 17)
        val trendingNow = takeUnique(allRadio + quickPool, seenTrackIds, 30)
        if (quickPicks.isEmpty() && mixes.isEmpty()) return@coroutineScope null

        HomeFeedState(
            quickPicks = quickPicks,
            speedDial = speedDial,
            dailyMixes = mixes,
            discoverWeekly = emptyList(),
            discoverSubtitle = if (isLateNight) {
                "Late-night picks from your imported taste"
            } else {
                "Picks from the taste you brought with you"
            },
            trendingNow = trendingNow,
            newReleases = emptyList(),
            isColdStart = false
        )
    }

    private fun deriveTopArtists(knownTracks: List<Track>): List<String> {
        val fromTaste = tasteScoringEngine.getTopAffinityArtists(6)
            .flatMap { SearchRanker.splitArtistTokens(it) }
            .filter { it.isNotBlank() }
        val fromHistory = knownTracks
            .flatMap { SearchRanker.splitArtistTokens(it.artist) }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
        return (fromTaste + fromHistory).distinct().take(6)
    }

    private fun timeOfDayAffinityBoost(
        track: Track,
        isDaytimeHighEnergy: Boolean,
        isLateNight: Boolean
    ): Double {
        val title = track.title
        return when {
            isLateNight && CHILL_KEYWORDS.containsMatchIn(title) -> 1.8
            isDaytimeHighEnergy && HIGH_ENERGY_KEYWORDS.containsMatchIn(title) -> 1.5
            else -> 0.0
        }
    }

    private fun formatArtistDisplay(raw: String): String {
        return raw.split(" ")
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }
    }

    private fun takeUnique(
        source: List<Track>,
        seenTrackIds: MutableSet<String>,
        limit: Int
    ): List<Track> {
        val out = mutableListOf<Track>()
        for (track in source) {
            if (out.size >= limit) break
            val id = track.effectiveId
            if (id.isNotBlank() && seenTrackIds.add(id)) {
                out.add(track)
            }
        }
        return out
    }
}

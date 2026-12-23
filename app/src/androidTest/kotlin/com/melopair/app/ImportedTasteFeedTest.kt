package com.melopair.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.melopair.app.cache.RecentPlayHistoryStore
import com.melopair.app.innertube.InnerTubeAudioPlugin
import com.melopair.app.recommendation.HomeFeedEngine
import com.melopair.app.recommendation.TasteScoringEngine
import com.melopair.app.taste.TasteProfileVector
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * An imported taste profile must produce a personalized Home feed even when the
 * device has no local history at all - that is the "day one" promise.
 */
@RunWith(AndroidJUnit4::class)
class ImportedTasteFeedTest {

    @Test
    fun importedTasteSeedsHomeFeedWithoutHistory() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = TasteScoringEngine(context)
        engine.setTastePrior(
            TasteProfileVector(
                influence = 1.0,
                artists = mapOf("darshan raval" to 0.6, "arijit singh" to 0.4)
            )
        )

        val feed = HomeFeedEngine(
            innerTube = InnerTubeAudioPlugin(context),
            tasteScoringEngine = engine,
            recentPlayHistoryStore = RecentPlayHistoryStore(context)
        ).buildHomeFeed(historyTracks = emptyList(), likedTracks = emptyList())

        engine.setTastePrior(null)

        assertFalse("imported user must not be treated as cold start", feed.isColdStart)
        assertTrue(
            "imported taste should seed picks or mixes",
            feed.quickPicks.isNotEmpty() || feed.dailyMixes.isNotEmpty()
        )
    }
}

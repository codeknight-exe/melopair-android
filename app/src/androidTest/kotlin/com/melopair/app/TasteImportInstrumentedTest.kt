package com.melopair.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.melopair.app.db.MeloPairDatabase
import com.melopair.app.taste.DatabaseTasteStore
import com.melopair.app.taste.TakeoutTasteSource
import com.melopair.app.taste.TasteImportRequest
import com.melopair.app.taste.TasteImportRunner
import com.melopair.app.taste.MatchedTasteItem
import com.melopair.app.taste.RawTasteItem
import com.melopair.app.taste.TasteImportJob
import com.melopair.app.taste.TasteImportStatus
import com.melopair.app.taste.TasteMatchStatus
import com.melopair.app.taste.TasteProfileVector
import com.melopair.app.taste.TasteSourceId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * End-to-end import on a real device: SQLite schema, Takeout parser, matcher, profile.
 * Runs with the DB exactly as the app ships it (no fakes).
 */
@RunWith(AndroidJUnit4::class)
class TasteImportInstrumentedTest {

    private val historyJson = """
        [
          {"header":"YouTube Music","title":"Watched Kesa","titleUrl":"https://music.youtube.com/watch?v=fNnQN8dfJrA",
           "subtitles":[{"name":"HK Dybala"}],"time":"2026-12-20T18:12:03.123Z","products":["YouTube Music"]},
          {"header":"YouTube","title":"Watched a tech review","titleUrl":"https://www.youtube.com/watch?v=dQw4w9WgXcQ",
           "time":"2026-12-19T10:00:00.000Z"},
          {"header":"YouTube Music","title":"Watched Tu Hai","titleUrl":"https://music.youtube.com/watch?v=jNQXAC9IVRw",
           "subtitles":[{"name":"Darshan Raval"}],"time":"2026-12-18T09:30:00.000Z"}
        ]
    """.trimIndent()

    @Test
    fun takeoutImportStoresItemsAndBuildsProfile() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = MeloPairDatabase.getInstance(context)
        database.deleteAllTasteData()

        val zip = File(context.cacheDir, "taste-e2e-takeout.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("Takeout/YouTube and YouTube Music/history/watch-history.json"))
            out.write(historyJson.toByteArray(Charsets.UTF_8))
            out.closeEntry()
        }

        try {
            val job = TasteImportRunner(DatabaseTasteStore(database)).import(
                source = TakeoutTasteSource(context),
                request = TasteImportRequest(
                    source = TasteSourceId.YTM_TAKEOUT,
                    takeoutUri = Uri.fromFile(zip).toString()
                )
            )

            assertEquals(TasteImportStatus.DONE, job.status)
            assertEquals(2, job.totalItems)
            assertEquals(2, job.matchedItems)
            assertEquals(2, database.countImportedTasteItems(job.id))

            val stored = database.getImportedTasteItems(job.id)
            assertTrue(stored.any { it.sourceId == "fNnQN8dfJrA" && it.title == "Kesa" })
            assertTrue(stored.any { it.sourceId == "jNQXAC9IVRw" && it.artist == "Darshan Raval" })

            val profile = database.getTasteProfile()
            assertNotNull(profile)
            val vector = TasteProfileVector.fromJson(profile!!.vectorJson)
            assertNotNull(vector)
            assertEquals(2, vector?.tracks?.size)
        } finally {
            database.deleteAllTasteData()
            zip.delete()
        }
    }

    @Test
    fun reviewMatchBecomesSignalOnlyAfterAccepting() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = MeloPairDatabase.getInstance(context)
        database.deleteAllTasteData()

        try {
            database.createTasteImportJob(
                TasteImportJob(id = "job_review", source = TasteSourceId.LASTFM)
            )
            database.insertImportedTasteItems(
                "job_review",
                listOf(
                    RawTasteItem(
                        source = TasteSourceId.LASTFM,
                        sourceId = "artist|song",
                        title = "Song",
                        artist = "Artist"
                    )
                )
            )
            database.saveMatchedTasteItem(
                MatchedTasteItem(
                    id = "match:lastfm:artist|song",
                    importedItemId = "lastfm:artist|song",
                    trackId = "fNnQN8dfJrA",
                    confidence = 0.7,
                    status = TasteMatchStatus.REVIEW
                )
            )

            assertEquals(1, database.getTasteReviewItems().size)
            assertTrue(database.getAcceptedTasteSignals().isEmpty())

            database.updateTasteMatchStatus("match:lastfm:artist|song", TasteMatchStatus.AUTO)

            assertTrue(database.getTasteReviewItems().isEmpty())
            val signals = database.getAcceptedTasteSignals()
            assertEquals(1, signals.size)
            assertEquals("fNnQN8dfJrA", signals[0].trackId)
        } finally {
            database.deleteAllTasteData()
        }
    }
}

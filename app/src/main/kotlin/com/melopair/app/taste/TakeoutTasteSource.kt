package com.melopair.app.taste

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Google Takeout adapter: the user picks the exported zip with the system file picker,
 * and the archive is parsed on-device. Nothing is uploaded.
 */
class TakeoutTasteSource(private val context: Context) : TasteSource {

    override val id: TasteSourceId = TasteSourceId.YTM_TAKEOUT

    override suspend fun collect(
        request: TasteImportRequest,
        emit: suspend (List<RawTasteItem>) -> Unit
    ) {
        val uri = request.takeoutUri?.takeIf { it.isNotBlank() } ?: return
        withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(Uri.parse(uri))
                ?: throw IOException("Could not open the selected Takeout file")
            input.use {
                Log.i("TakeoutTasteSource", "Parsing Takeout archive from $uri")
                TakeoutParser.parseTakeout(it, emit = emit)
            }
        }
    }
}

package com.melopair.app.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ContextProfileState(
    val id: String,
    val name: String,
    val queueIds: List<String> = emptyList(),
    val currentIndex: Int = 0,
    val positionMs: Long = 0L,
    val eqPresetId: String = "default",
    val crossfadeMs: Int = 0,
    val spatialEnabled: Boolean = false
)

/**
 * Multi-Context Queue Profiles (Commute, Study, Gym, Sleep).
 * Snapshots and restores queue + DSP state atomically.
 */
class ContextProfileManager(context: Context) {

    companion object {
        val DEFAULT_PROFILES = listOf("Commute", "Study", "Gym", "Sleep")
    }

    private val prefs = context.getSharedPreferences("melopair_context_profiles", Context.MODE_PRIVATE)

    fun getProfile(name: String): ContextProfileState {
        val raw = prefs.getString("profile_$name", null)
            ?: return ContextProfileState(id = name.lowercase(), name = name)
        return runCatching {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("queueIds") ?: JSONArray()
            val ids = List(arr.length()) { i -> arr.optString(i) }.filter { it.isNotBlank() }
            ContextProfileState(
                id = obj.optString("id", name.lowercase()),
                name = obj.optString("name", name),
                queueIds = ids,
                currentIndex = obj.optInt("currentIndex", 0),
                positionMs = obj.optLong("positionMs", 0L),
                eqPresetId = obj.optString("eqPresetId", "default"),
                crossfadeMs = obj.optInt("crossfadeMs", 0),
                spatialEnabled = obj.optBoolean("spatialEnabled", false)
            )
        }.getOrElse { ContextProfileState(id = name.lowercase(), name = name) }
    }

    fun saveProfile(state: ContextProfileState) {
        val obj = JSONObject().apply {
            put("id", state.id)
            put("name", state.name)
            put("queueIds", JSONArray(state.queueIds))
            put("currentIndex", state.currentIndex)
            put("positionMs", state.positionMs)
            put("eqPresetId", state.eqPresetId)
            put("crossfadeMs", state.crossfadeMs)
            put("spatialEnabled", state.spatialEnabled)
        }
        prefs.edit().putString("profile_${state.name}", obj.toString()).apply()
    }
}

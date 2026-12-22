package com.melopair.app.rooms

import android.os.Build
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.melopair.app.model.Track
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Wire protocol for Melo Rooms.
 *
 * Two transports exist in the MeloPair family and Android must speak both:
 *
 * 1. [RoomTransport.DESKTOP_HOST] - the Electron app hosts an HTTP audio server plus a
 *    `ws` server on the same port. Satellites connect to `ws://host:port`, send
 *    `{type:"join", room, deviceName}` and then receive `state_sync` snapshots whose
 *    playback position is expressed in **seconds** (`position`) alongside `hostTime`.
 *
 * 2. [RoomTransport.CLOUD_RELAY] - the Cloudflare Durable Object at
 *    `wss://melopair-cloudflare.melopair.workers.dev/room/{code}` simply rebroadcasts
 *    every JSON payload to the other peers. Android hosts publish the same snapshot
 *    shape the Desktop publishes (`track`, `position`, `positionSec`, `isPlaying`)
 *    plus flat/`ms` mirrors so older Android builds and web satellites both parse it.
 *
 * Everything here is pure Kotlin so it can be unit tested without Android.
 */
enum class RoomTransport { CLOUD_RELAY, DESKTOP_HOST }

enum class RoomDriftAction { NONE, NUDGE, SEEK }

/** Where a room code came from and how to reach it. */
data class RoomJoinTarget(
    val transport: RoomTransport,
    val roomCode: String,
    val hostAddress: String = "",
    /** Capability token from the LAN join URL; required by the embedded host server. */
    val hostToken: String = ""
) {
    val isLan: Boolean get() = transport == RoomTransport.DESKTOP_HOST
}

/**
 * Playback snapshot received from the room host.
 *
 * [anchorLocalMs] is the host timestamp translated onto **this device's** monotonic-ish
 * `System.currentTimeMillis()` scale, so extrapolation needs no further clock plumbing.
 */
data class RemoteRoomState(
    val track: Track?,
    val positionMs: Long,
    val isPlaying: Boolean,
    val anchorLocalMs: Long,
    val receivedAtLocalMs: Long,
    val sequenceId: Long,
    val karaokeMode: Boolean,
    val isCrossfading: Boolean = false,
    val crossfadeProgress: Float = 0f,
    val incomingTrack: Track? = null,
    val incomingPositionMs: Long = 0L,
    val nextTrack: Track? = null,
    val currentRoomLyrics: String? = null,
    val hostMonoMs: Double = 0.0,
    val stateVersion: Long = 0L,
    val explicitStopped: Boolean = false
) {
    /** Track that should be audible right now (the incoming deck during a crossfade). */
    val audibleTrack: Track? get() = incomingTrack ?: track

    /** Position the local player should be at right now. */
    fun expectedPositionMs(latencyNudgeMs: Long = 0L): Long {
        if (!isPlaying) return positionMs.coerceAtLeast(0L)
        val elapsed = (System.currentTimeMillis() - anchorLocalMs).coerceIn(0L, 10_000L)
        return (positionMs + elapsed + latencyNudgeMs).coerceAtLeast(0L)
    }
}

data class RoomMember(
    val uid: String,
    val deviceName: String,
    val platform: String,
    val lastSeenMs: Long
)

data class RoomQueueItem(
    val id: String,
    val videoId: String,
    val title: String,
    val artist: String,
    val artwork: String,
    val durationSec: Long,
    val addedBy: String,
    val upvotes: Int = 0,
    val upvotedBy: List<String> = emptyList()
)

data class RoomReaction(
    val id: String,
    val uid: String,
    val emoji: String,
    val atMs: Long,
    val senderName: String = ""
)

data class RoomVibePrompt(
    val id: String,
    val senderName: String,
    val text: String,
    val atMs: Long
)

object RoomProtocol {

    const val QR_PREFIX = "melopair://room/"
    const val CLOUD_JOIN_URL_PREFIX = "https://melopair-cloudflare.melopair.workers.dev/join/"
    const val TYPE_STATE = "state_sync"
    const val TYPE_TRACK_CHANGE = "track_change"
    const val TYPE_PLAY = "play"
    const val TYPE_PAUSE = "pause"
    const val TYPE_SEEK = "seek"
    const val TYPE_MEMBER_JOIN = "member_join"
    const val TYPE_MEMBER_PRESENCE = "member_presence"
    const val TYPE_QUEUE_ADD = "queue_add"
    const val TYPE_QUEUE_VOTE = "queue_vote"
    const val TYPE_QUEUE_STATE = "queue_state"
    const val TYPE_REACTION = "reaction"
    const val TYPE_KARAOKE = "karaoke_set"
    const val TYPE_LYRICS_SYNC = "lyrics_sync"
    const val TYPE_PASS_THE_AUX = "pass_the_aux"
    const val TYPE_HOST_TRANSFER = "host_transfer"
    const val TYPE_KICK_MEMBER = "kick_member"
    const val TYPE_KICK_SHORT = "kick"
    const val TYPE_MEMBER_LIST = "member_list"
    const val TYPE_BROWSER_LISTENERS = "browser_listeners"
    const val TYPE_VIBE_PROMPT = "vibe_prompt"
    const val TYPE_HOST_HELLO = "host_hello"
    const val TYPE_SYNC_BEEP = "sync_beep"
    const val TYPE_REQUEST_SYNC = "room-request-sync"
    const val TYPE_PING = "ping"
    const val TYPE_PONG = "pong"
    const val TYPE_PULSE = "pulse"

    // Unified Phase 2 global protocol envelopes
    const val TYPE_SYNC_SNAPSHOT = "SYNC_SNAPSHOT"
    const val TYPE_PLAY_STATE = "PLAY_STATE"
    const val TYPE_ROOM_STOPPED = "ROOM_STOPPED"
    const val TYPE_STOP = "STOP"
    const val TYPE_PRELOAD_NEXT = "PRELOAD_NEXT"
    const val TYPE_LYRIC_SYNC = "LYRIC_SYNC"
    const val TYPE_ROOM_PERMS = "ROOM_PERMS"
    const val TYPE_CHAT_MSG = "CHAT_MSG"
    const val TYPE_PING_UPPER = "PING"
    const val TYPE_PONG_UPPER = "PONG"
    const val TYPE_CLOCK_SYNC = "CLOCK_SYNC"
    const val TYPE_CLOCK_PONG = "CLOCK_PONG"

    /** Host snapshot types Android treats as authoritative playback state. */
    private val STATE_TYPES = setOf(
        TYPE_STATE, TYPE_TRACK_CHANGE, TYPE_PLAY, TYPE_PAUSE, TYPE_SEEK,
        TYPE_SYNC_SNAPSHOT, TYPE_PLAY_STATE, TYPE_ROOM_STOPPED, TYPE_STOP,
        "force_snap", "playback-control"
    )

    val deviceName: String by lazy {
        val maker = Build.MANUFACTURER?.replaceFirstChar { it.uppercase() } ?: "Android"
        val model = Build.MODEL ?: "Device"
        "$maker $model"
    }

    /**
     * Accepts every join format MeloPair emits:
     *  - `melopair://room/123456`
     *  - `http://192.168.1.5:38472/room/123456` (Desktop LAN join URL)
     *  - `https://<tunnel>/room/123456`
     *  - `ws://192.168.1.5:38472` + a plain code typed next to it (`192.168.1.5:38472 123456`)
     *  - `123456`
     */
    fun parseJoinTarget(rawInput: String): RoomJoinTarget? {
        var input = rawInput.trim()
        if (input.isEmpty()) return null

        if (input.startsWith(QR_PREFIX, ignoreCase = true)) {
            input = input.substring(QR_PREFIX.length)
        }

        // App deep link: melopair://room/CODE
        val deepLink = Regex("^melopair://room/([A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE).find(input)
        if (deepLink != null) {
            val code = sanitizeCode(deepLink.groupValues[1])
            return if (code.isNotEmpty()) RoomJoinTarget(RoomTransport.CLOUD_RELAY, code) else null
        }

        // Clickable HTTPS join link (workers.dev or legacy pages.dev)
        val cloudJoinSegment = Regex(
            "^https?://(?:melopair-cloudflare\\.melopair\\.workers\\.dev|melopair-rooms\\.pages\\.dev)/join/([A-Za-z0-9_-]+)(?:[/?#].*)?$",
            RegexOption.IGNORE_CASE
        ).find(input)
        if (cloudJoinSegment != null) {
            val code = sanitizeCode(cloudJoinSegment.groupValues[1])
            return if (code.isNotEmpty()) RoomJoinTarget(RoomTransport.CLOUD_RELAY, code) else null
        }

        // Full URL with a /room/ segment: carry the host so we can reach the Desktop directly.
        val roomSegment = Regex("(?:https?|wss?)://[^\\s/]+/[A-Za-z0-9_\\-]*room/([A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE)
            .find(input)
        if (roomSegment != null) {
            val code = roomSegment.groupValues[1].uppercase()
            val host = hostPortFrom(input)
            return if (host.isNotEmpty()) {
                RoomJoinTarget(RoomTransport.DESKTOP_HOST, code, host, hostTokenFrom(input))
            } else {
                RoomJoinTarget(RoomTransport.CLOUD_RELAY, code)
            }
        }

        val parts = input.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (parts.size >= 2) {
            val code = sanitizeCode(parts[1])
            val host = hostPortFrom(parts[0])
            if (code.isNotEmpty() && host.isNotEmpty()) {
                return RoomJoinTarget(RoomTransport.DESKTOP_HOST, code, host)
            }
        }

        val single = parts.firstOrNull().orEmpty()
        val embeddedHost = hostPortFrom(single)
        if (embeddedHost.isNotEmpty() && single.contains(":")) {
            val code = sanitizeCode(single.substringAfterLast("/"))
            if (code.isNotEmpty()) {
                return RoomJoinTarget(RoomTransport.DESKTOP_HOST, code, embeddedHost, hostTokenFrom(single))
            }
        }

        val code = sanitizeCode(single)
        if (code.isEmpty()) return null
        return RoomJoinTarget(RoomTransport.CLOUD_RELAY, code)
    }

    /** Extracts `?token=...` from a LAN join URL; absent -> "". */
    fun hostTokenFrom(value: String): String =
        Regex("[?&]token=([A-Za-z0-9]+)").find(value)?.groupValues?.get(1).orEmpty()

    /** `http://1.2.3.4:38472/room/X` -> `1.2.3.4:38472`; bare codes -> "". */
    fun hostPortFrom(value: String): String {
        val withoutScheme = value.trim()
            .replace(Regex("^(https?|wss?)://", RegexOption.IGNORE_CASE), "")
        if (!withoutScheme.contains(":")) return ""
        val hostPort = withoutScheme.substringBefore("/").substringBefore("?").trim()
        val host = hostPort.substringBefore(":")
        val port = hostPort.substringAfter(":", "").takeWhile { it.isDigit() }
        if (host.isBlank() || port.isBlank()) return ""
        if (!host.any { it.isDigit() }) return ""
        return "$host:$port"
    }

    fun sanitizeCode(value: String): String =
        value.trim().substringBefore("?").uppercase().replace(Regex("[^A-Z0-9_-]"), "")

    // ---------------------------------------------------------------------
    // Serialization
    // ---------------------------------------------------------------------

    fun buildHostState(
        roomCode: String,
        track: Track?,
        positionMs: Long,
        isPlaying: Boolean,
        updatedAtServerMs: Long,
        sequenceId: Long,
        deviceName: String,
        karaokeMode: Boolean,
        isCrossfading: Boolean = false,
        crossfadeProgress: Float = 0f,
        incomingTrack: Track? = null,
        nextTrack: Track? = null,
        currentRoomLyrics: String? = null,
        trackEpoch: Long = 0L
    ): String {
        val root = JsonObject()
        root.addProperty("type", TYPE_STATE)
        root.addProperty("roomCode", roomCode)
        root.addProperty("room", roomCode)
        root.addProperty("deviceName", deviceName)
        root.addProperty("platform", "android")
        root.addProperty("isPlaying", isPlaying)
        root.addProperty("positionMs", positionMs)
        root.addProperty("positionSec", positionMs / 1000.0)
        // Desktop satellite handler reads `position` (seconds) + `hostTime` (host clock).
        root.addProperty("position", positionMs / 1000.0)
        root.addProperty("hostTime", updatedAtServerMs)
        root.addProperty("hostSentAtMs", updatedAtServerMs)
        root.addProperty("updatedAtServerMs", updatedAtServerMs)
        root.addProperty("sequenceId", sequenceId)
        root.addProperty("trackEpoch", trackEpoch)
        root.addProperty("karaokeMode", karaokeMode)
        root.addProperty("isCrossfading", isCrossfading)
        root.addProperty("crossfadeProgress", crossfadeProgress)
        root.addProperty("trackId", track?.effectiveId ?: "")
        root.addProperty("title", track?.title ?: "")
        root.addProperty("artist", track?.artist ?: "")
        root.addProperty("artwork", track?.effectiveArtwork ?: "")
        root.addProperty("durationSec", track?.durationSec ?: 0L)
        if (track != null) root.add("track", trackToJson(track))
        if (incomingTrack != null) root.add("incomingTrack", trackToJson(incomingTrack))
        if (nextTrack != null) root.add("nextTrack", trackToJson(nextTrack))
        if (!currentRoomLyrics.isNullOrBlank()) root.addProperty("currentRoomLyrics", currentRoomLyrics)
        return root.toString()
    }

    fun trackToJson(track: Track): JsonObject = JsonObject().apply {
        addProperty("id", track.effectiveId)
        addProperty("videoId", track.effectiveId)
        addProperty("title", track.title)
        addProperty("artist", track.artist)
        addProperty("album", track.album ?: "")
        addProperty("artwork", track.effectiveArtwork)
        addProperty("thumbnail", track.effectiveArtwork)
        addProperty("duration", track.durationSec)
        addProperty("durationSec", track.durationSec)
        addProperty("isSong", track.isSong)
    }

    fun trackFromJson(obj: JsonObject): Track? {
        val id = obj.str("id") ?: obj.str("videoId") ?: obj.str("trackId") ?: return null
        if (id.isBlank()) return null
        val duration = obj.num("durationSec") ?: obj.num("duration") ?: 0L
        return Track(
            id = id,
            videoId = id,
            title = obj.str("title") ?: "Unknown",
            artist = obj.str("artist") ?: "Unknown",
            album = obj.str("album"),
            artwork = obj.str("artwork") ?: "",
            thumbnail = obj.str("thumbnail") ?: "",
            durationSec = duration,
            duration = duration,
            isSong = obj.flag("isSong") ?: true
        )
    }

    fun parseJson(text: String): JsonObject? = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull()

    // ---------------------------------------------------------------------
    // Type-safe accessors
    //
    // Room payloads are authored by *other devices* (Desktop satellites, web clients,
    // older Android builds) and by whatever is on the other end of a public relay room.
    // Gson's asString/asLong/asBoolean/asDouble and getAsJsonArray throw on a type
    // mismatch, so reading them directly from the network would crash the process.
    // Every field below degrades to null instead.
    // ---------------------------------------------------------------------

    private fun JsonObject.raw(name: String): JsonElement? = get(name)?.takeIf { !it.isJsonNull }

    private fun JsonObject.str(name: String): String? =
        raw(name)?.let { runCatching { it.asString }.getOrNull() }

    private fun JsonObject.num(name: String): Long? =
        raw(name)?.let { runCatching { it.asLong }.getOrNull() }

    private fun JsonObject.dec(name: String): Double? =
        raw(name)?.let { runCatching { it.asDouble }.getOrNull() }

    private fun JsonObject.flag(name: String): Boolean? =
        raw(name)?.let { runCatching { it.asBoolean }.getOrNull() }

    private fun JsonObject.int(name: String): Int? =
        raw(name)?.let { runCatching { it.asInt }.getOrNull() }

    private fun JsonObject.obj(name: String): JsonObject? =
        get(name)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.arr(name: String): JsonArray? =
        get(name)?.takeIf { it.isJsonArray }?.asJsonArray

    fun isStateType(type: String): Boolean = type in STATE_TYPES

    /**
     * Parses playback state from either transport.
     * Position resolution order: `positionMs` -> `positionSec * 1000` -> `position * 1000`.
     */
    fun parseRoomState(
        json: JsonObject,
        receivedAtLocalMs: Long,
        clockOffsetMs: Long = 0L
    ): RemoteRoomState? {
        val type = json.str("type") ?: return null
        if (!isStateType(type)) return null

        val nested = json.obj("track")
        val track = when {
            nested != null -> trackFromJson(nested)
            json.str("videoId")?.isNotBlank() == true || json.str("trackId")?.isNotBlank() == true -> trackFromJson(json)
            else -> null
        }

        val playbackObj = json.obj("playback")
        val positionMs = when {
            playbackObj?.dec("positionMs") != null -> playbackObj.dec("positionMs")!!.roundToLong()
            json.dec("positionMs") != null -> json.dec("positionMs")!!.roundToLong()
            json.dec("positionSec") != null -> (json.dec("positionSec")!! * 1000.0).roundToLong()
            json.dec("position") != null -> (json.dec("position")!! * 1000.0).roundToLong()
            else -> 0L
        }

        val anchor = playbackObj?.num("serverTimestampMs")
            ?: json.num("serverTimestampMs")
            ?: json.num("updatedAtServerMs")
            ?: json.num("hostTime")
            ?: json.num("hostSentAtMs")
            ?: 0L

        val incoming = json.obj("incomingTrack")?.let { trackFromJson(it) }
        val nextTrack = json.obj("nextTrack")?.let { trackFromJson(it) }
        val incomingPos = (json.dec("incomingPosition") ?: 0.0) * 1000.0
        val cfProgress = json.dec("crossfadeProgress")?.toFloat()?.coerceIn(0f, 1f) ?: 0f
        val lyrics = json.str("currentRoomLyrics")

        // Translate the host's clock onto our clock: localAnchor = now - (hostNow - hostSentAt).
        val anchorLocal = if (anchor > 0L && clockOffsetMs != 0L) {
            receivedAtLocalMs - (System.currentTimeMillis() + clockOffsetMs - anchor)
        } else {
            receivedAtLocalMs
        }

        val explicitStopped = playbackObj?.flag("explicitStopped")
            ?: json.flag("explicitStopped")
            ?: (type == TYPE_ROOM_STOPPED || type.equals("stop", ignoreCase = true))
        val stateVersion = playbackObj?.num("stateVersion") ?: json.num("stateVersion") ?: 0L
        val rawIsPlaying = playbackObj?.flag("isPlaying") ?: json.flag("isPlaying") ?: (type == TYPE_PLAY)

        return RemoteRoomState(
            track = track,
            positionMs = if (explicitStopped) 0L else positionMs,
            isPlaying = if (explicitStopped) false else rawIsPlaying,
            anchorLocalMs = anchorLocal,
            receivedAtLocalMs = receivedAtLocalMs,
            sequenceId = json.num("sequenceId") ?: 0L,
            karaokeMode = json.flag("karaokeMode") ?: false,
            isCrossfading = json.flag("isCrossfading") ?: false,
            crossfadeProgress = cfProgress,
            incomingTrack = incoming,
            incomingPositionMs = incomingPos.roundToLong(),
            nextTrack = nextTrack,
            currentRoomLyrics = lyrics,
            hostMonoMs = json.dec("hostMonoMs") ?: 0.0,
            stateVersion = stateVersion,
            explicitStopped = explicitStopped
        )
    }

    fun parseQueueItem(json: JsonObject): RoomQueueItem? {
        val videoId = json.str("videoId") ?: json.str("id") ?: return null
        if (videoId.isBlank()) return null
        val voters = json.arr("upvotedBy")?.mapNotNull { runCatching { it.asString }.getOrNull() }
            ?: emptyList()
        return RoomQueueItem(
            id = json.str("itemId") ?: videoId,
            videoId = videoId,
            title = json.str("title") ?: "Unknown",
            artist = json.str("artist") ?: "Unknown",
            artwork = json.str("artwork") ?: "",
            durationSec = json.num("durationSec") ?: 0L,
            addedBy = json.str("addedBy") ?: "",
            upvotes = json.int("upvotes") ?: voters.size,
            upvotedBy = voters
        )
    }

    fun queueItemToJson(item: RoomQueueItem): JsonObject = JsonObject().apply {
        addProperty("itemId", item.id)
        addProperty("videoId", item.videoId)
        addProperty("title", item.title)
        addProperty("artist", item.artist)
        addProperty("artwork", item.artwork)
        addProperty("durationSec", item.durationSec)
        addProperty("addedBy", item.addedBy)
        addProperty("upvotes", item.upvotes)
    }

    fun queueItemToTrack(item: RoomQueueItem): Track = Track(
        id = item.videoId,
        videoId = item.videoId,
        title = item.title,
        artist = item.artist,
        artwork = item.artwork,
        thumbnail = item.artwork,
        durationSec = item.durationSec,
        duration = item.durationSec,
        isSong = true
    )

    // ---------------------------------------------------------------------
    // Drift correction (Silent Disco)
    // ---------------------------------------------------------------------

    const val DRIFT_NUDGE_MIN_MS = 15L
    const val DRIFT_SEEK_MS = 300L

    fun classifyDrift(driftMs: Long): RoomDriftAction {
        val abs = abs(driftMs)
        return when {
            abs >= DRIFT_SEEK_MS -> RoomDriftAction.SEEK
            abs >= DRIFT_NUDGE_MIN_MS -> RoomDriftAction.NUDGE
            else -> RoomDriftAction.NONE
        }
    }

    /**
     * Gentle SonicAudioProcessor speed nudge, clamped to the 0.98x..1.02x window.
     * A positive drift means we are behind and need to speed up slightly.
     */
    fun nudgeSpeed(driftMs: Long): Float {
        val raw = 1f + (driftMs.toFloat() / 4000f)
        return raw.coerceIn(0.98f, 1.02f)
    }
}

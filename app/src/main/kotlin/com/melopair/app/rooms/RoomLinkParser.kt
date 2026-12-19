package com.melopair.app.rooms

data class ParsedRoomTarget(
    val mode: RoomTransport,
    val code: String,
    val hostAddress: String? = null
)

object RoomLinkParser {
    fun parse(rawInput: String): ParsedRoomTarget? {
        val target = RoomProtocol.parseJoinTarget(rawInput) ?: return null
        return ParsedRoomTarget(
            mode = target.transport,
            code = target.roomCode,
            hostAddress = target.hostAddress.takeIf { it.isNotBlank() }
        )
    }
}

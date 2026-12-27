package dev.caraalink.aa

/**
 * Lightweight metadata from Android Auto's MEDIA_PLAYBACK and NAVIGATION
 * channels: current track and the next navigation turn. Parsed from the
 * public aasdk/headunit-revived message layouts (field numbers only; no
 * code copied) and surfaced on the car's own "car apps" desktop.
 */
object AaMetadata {

    data class MediaState(
        val playing: Boolean = false,
        val song: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val source: String? = null,
        val durationSeconds: Int? = null,
    )

    enum class Turn {
        STRAIGHT, SLIGHT_LEFT, LEFT, SHARP_LEFT,
        SLIGHT_RIGHT, RIGHT, SHARP_RIGHT,
        U_TURN, ROUNDABOUT, ROUNDABOUT_EXIT,
        MERGE_LEFT, MERGE_RIGHT, DESTINATION, START,
    }

    data class NavState(
        val active: Boolean = false,
        val road: String? = null,
        val turn: Turn = Turn.STRAIGHT,
        val distanceMeters: Int? = null,
        val timeSeconds: Int? = null,
        val destinationMeters: Int? = null,
    )

    data class Snapshot(val media: MediaState?, val nav: NavState?)

    @Volatile var media: MediaState? = null
        private set
    @Volatile var nav: NavState? = null
        private set

    const val MEDIA_STATUS = 0x8001
    const val MEDIA_METADATA = 0x8003

    const val NAV_START = 0x8001
    const val NAV_STOP = 0x8002
    const val NAV_STATUS = 0x8003
    const val NAV_TURN = 0x8004
    const val NAV_DISTANCE = 0x8005
    const val NAV_STATE = 0x8006
    const val NAV_POSITION = 0x8007

    fun snapshot(): Snapshot = Snapshot(media, nav)

    fun clear() {
        media = null
        nav = null
    }

    /** Handles one channel-specific message; returns a short log line or null for unknown ids. */
    @Synchronized
    fun handle(channelId: Int, messageType: Int, body: ByteArray): String? = runCatching {
        when (channelId) {
            AaServiceDiscovery.CHANNEL_MEDIA_PLAYBACK_STATUS -> handlePlayback(messageType, body)
            AaServiceDiscovery.CHANNEL_NAVIGATION -> handleNavigation(messageType, body)
            else -> null
        }
    }.getOrElse { "parse error: ${it.javaClass.simpleName}" }

    private fun handlePlayback(type: Int, body: ByteArray): String? {
        val f = parse(body) ?: return null
        return when (type) {
            MEDIA_STATUS -> {
                val state = int(f, 1)
                val source = str(f, 2)
                val prev = media ?: MediaState()
                val updated = prev.copy(
                    playing = state == 2,
                    source = source?.takeIf { it.isNotBlank() } ?: prev.source,
                )
                media = updated
                "playback state=${stateName(state)} source=${updated.source ?: "-"}"
            }
            MEDIA_METADATA -> {
                val prev = media ?: MediaState()
                val updated = prev.copy(
                    song = str(f, 1)?.takeIf { it.isNotBlank() },
                    artist = str(f, 2)?.takeIf { it.isNotBlank() },
                    album = str(f, 3)?.takeIf { it.isNotBlank() },
                    durationSeconds = int(f, 6),
                )
                media = updated
                "track \"${updated.song ?: "-"}\" — ${updated.artist ?: "-"}"
            }
            else -> null
        }
    }

    private fun handleNavigation(type: Int, body: ByteArray): String? {
        val f = parse(body)
        val prev = nav ?: NavState()
        return when (type) {
            NAV_START -> {
                nav = prev.copy(active = true)
                "navigation start"
            }
            NAV_STOP -> {
                nav = prev.copy(active = false)
                "navigation stop"
            }
            NAV_STATUS -> {
                val status = f?.let { int(it, 1) } ?: return null
                val active = status == 1 || status == 3
                nav = prev.copy(active = active)
                "navigation status=${statusName(status)}"
            }
            NAV_TURN -> {
                if (f == null) return null
                val road = str(f, 1)?.takeIf { it.isNotBlank() }
                val side = int(f, 2)
                val event = int(f, 3) ?: 0
                val updated = prev.copy(
                    road = road ?: prev.road,
                    turn = legacyTurn(event, side),
                )
                nav = updated
                "legacy turn=${updated.turn} road=\"${updated.road ?: "-"}\""
            }
            NAV_DISTANCE -> {
                if (f == null) return null
                val meters = int(f, 1) ?: return null
                val updated = prev.copy(distanceMeters = meters, timeSeconds = int(f, 2))
                nav = updated
                "legacy distance=${meters}m time=${updated.timeSeconds ?: "-"}s"
            }
            NAV_STATE -> {
                if (f == null) return null
                val step = msg(f, 1) ?: return null
                val maneuver = msg(step, 1)
                val road = msg(step, 2)?.let { str(it, 1) }?.takeIf { it.isNotBlank() }
                    ?: msg(step, 4)?.let { str(it, 1) }?.takeIf { it.isNotBlank() }
                val updated = prev.copy(
                    road = road ?: prev.road,
                    turn = turnFromManeuver(maneuver?.let { int(it, 1) } ?: 0),
                )
                nav = updated
                "turn=${updated.turn} road=\"${updated.road ?: "-"}\""
            }
            NAV_POSITION -> {
                if (f == null) return null
                val stepDistance = msg(f, 1)
                val meters = stepDistance?.let { msg(it, 1) }?.let { int(it, 1) }
                val time = stepDistance?.let { int(it, 2) }
                val dest = msg(f, 2)?.let { msg(it, 1) }?.let { int(it, 1) }
                val cur = msg(f, 3)?.let { str(it, 1) }?.takeIf { it.isNotBlank() }
                val updated = prev.copy(
                    distanceMeters = meters ?: prev.distanceMeters,
                    timeSeconds = time ?: prev.timeSeconds,
                    destinationMeters = dest ?: prev.destinationMeters,
                    road = cur ?: prev.road,
                )
                nav = updated
                "position distance=${updated.distanceMeters ?: "-"}m time=${updated.timeSeconds ?: "-"}s road=\"${updated.road ?: "-"}\""
            }
            else -> null
        }
    }

    // --- protobuf helpers (varint + length-delimited fields only) ---

    private fun parse(body: ByteArray): List<AaProtobuf.Field>? =
        runCatching { AaProtobuf.parse(body) }.getOrNull()

    private fun int(fields: List<AaProtobuf.Field>, number: Int): Int? =
        fields.firstOrNull { it.number == number && it.wireType == AaProtobuf.WIRE_VARINT }?.varint?.toInt()

    private fun str(fields: List<AaProtobuf.Field>, number: Int): String? =
        fields.firstOrNull { it.number == number && it.bytes != null }?.let { AaProtobuf.utf8(it) }

    private fun msg(fields: List<AaProtobuf.Field>, number: Int): List<AaProtobuf.Field>? =
        fields.firstOrNull { it.number == number && it.bytes != null }?.bytes?.let { parse(it) }

    // --- mapping tables (public AA NavigationManeuver / legacy NextTurn enum values) ---

    fun turnFromManeuver(type: Int): Turn = when (type) {
        1 -> Turn.START
        3 -> Turn.SLIGHT_LEFT
        4 -> Turn.SLIGHT_RIGHT
        5 -> Turn.SLIGHT_LEFT
        6 -> Turn.SLIGHT_RIGHT
        7 -> Turn.LEFT
        8 -> Turn.RIGHT
        9 -> Turn.SHARP_LEFT
        10 -> Turn.SHARP_RIGHT
        11, 12, 19, 20 -> Turn.U_TURN
        13, 15, 17 -> Turn.SLIGHT_LEFT
        14, 16, 18 -> Turn.SLIGHT_RIGHT
        21, 23 -> Turn.SLIGHT_LEFT
        22, 24 -> Turn.SLIGHT_RIGHT
        25 -> Turn.MERGE_LEFT
        26 -> Turn.MERGE_RIGHT
        27 -> Turn.MERGE_LEFT
        28 -> Turn.MERGE_RIGHT
        29, 36 -> Turn.STRAIGHT
        30, 32, 33, 34, 35 -> Turn.ROUNDABOUT
        31 -> Turn.ROUNDABOUT_EXIT
        37, 38 -> Turn.STRAIGHT
        39, 40, 41, 42 -> Turn.DESTINATION
        else -> Turn.STRAIGHT
    }

    fun legacyTurn(event: Int, side: Int?): Turn {
        val left = side == 1
        val right = side == 2
        return when (event) {
            1 -> Turn.START
            3 -> if (left) Turn.SLIGHT_LEFT else if (right) Turn.SLIGHT_RIGHT else Turn.STRAIGHT
            4 -> if (left) Turn.LEFT else if (right) Turn.RIGHT else Turn.STRAIGHT
            5 -> if (left) Turn.SHARP_LEFT else if (right) Turn.SHARP_RIGHT else Turn.STRAIGHT
            6 -> Turn.U_TURN
            7 -> if (left) Turn.SLIGHT_LEFT else if (right) Turn.SLIGHT_RIGHT else Turn.STRAIGHT
            8 -> if (left) Turn.SLIGHT_LEFT else if (right) Turn.SLIGHT_RIGHT else Turn.STRAIGHT
            9 -> if (left) Turn.MERGE_LEFT else if (right) Turn.MERGE_RIGHT else Turn.STRAIGHT
            10 -> if (left) Turn.MERGE_LEFT else if (right) Turn.MERGE_RIGHT else Turn.STRAIGHT
            11, 13 -> Turn.ROUNDABOUT
            12 -> Turn.ROUNDABOUT_EXIT
            14 -> Turn.STRAIGHT
            19 -> Turn.DESTINATION
            else -> Turn.STRAIGHT
        }
    }

    private fun stateName(s: Int?) = when (s) {
        1 -> "STOPPED"
        2 -> "PLAYING"
        3 -> "PAUSED"
        else -> "?$s"
    }

    private fun statusName(s: Int) = when (s) {
        0 -> "UNAVAILABLE"
        1 -> "ACTIVE"
        2 -> "INACTIVE"
        3 -> "REROUTING"
        else -> "?$s"
    }
}

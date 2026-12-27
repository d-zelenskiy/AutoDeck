package dev.caraalink.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AaMetadataTest {

    @Before
    fun reset() = AaMetadata.clear()

    @Test
    fun `media status and metadata update the shared track state`() {
        val status = AaProtobuf.Writer().int(1, 2).string(2, "Spotify").int(3, 42).build()
        AaMetadata.handle(AaServiceDiscovery.CHANNEL_MEDIA_PLAYBACK_STATUS, AaMetadata.MEDIA_STATUS, status)
        assertTrue(AaMetadata.media!!.playing)
        assertEquals("Spotify", AaMetadata.media!!.source)

        val metadata = AaProtobuf.Writer()
            .string(1, "Song")
            .string(2, "Artist")
            .string(3, "Album")
            .bytes(4, byteArrayOf(1, 2, 3))
            .int(6, 200)
            .build()
        AaMetadata.handle(AaServiceDiscovery.CHANNEL_MEDIA_PLAYBACK_STATUS, AaMetadata.MEDIA_METADATA, metadata)
        val media = AaMetadata.media!!
        assertTrue(media.playing)
        assertEquals("Song", media.song)
        assertEquals("Artist", media.artist)
        assertEquals("Album", media.album)
        assertEquals(200, media.durationSeconds)
    }

    @Test
    fun `navigation status and modern state produce turn and road`() {
        AaMetadata.handle(
            AaServiceDiscovery.CHANNEL_NAVIGATION, AaMetadata.NAV_STATUS,
            AaProtobuf.Writer().int(1, 1).build(),
        )
        assertTrue(AaMetadata.nav!!.active)

        val maneuver = AaProtobuf.Writer().int(1, 7).build() // TURN_NORMAL_LEFT
        val road = AaProtobuf.Writer().string(1, "Tverskaya").build()
        val step = AaProtobuf.Writer().message(1, maneuver).message(2, road).build()
        val state = AaProtobuf.Writer().message(1, step).build()
        AaMetadata.handle(AaServiceDiscovery.CHANNEL_NAVIGATION, AaMetadata.NAV_STATE, state)

        val nav = AaMetadata.nav!!
        assertEquals(AaMetadata.Turn.LEFT, nav.turn)
        assertEquals("Tverskaya", nav.road)
        assertTrue(nav.active)
    }

    @Test
    fun `navigation position gives step distance, destination distance and current road`() {
        val distance = AaProtobuf.Writer().int(1, 250).build()
        val stepDistance = AaProtobuf.Writer().message(1, distance).int(2, 12).build()
        val destDistance = AaProtobuf.Writer().int(1, 5000).build()
        val dest = AaProtobuf.Writer().message(1, destDistance).build()
        val currentRoad = AaProtobuf.Writer().string(1, "Leninsky").build()
        val position = AaProtobuf.Writer()
            .message(1, stepDistance)
            .message(2, dest)
            .message(3, currentRoad)
            .build()

        AaMetadata.handle(AaServiceDiscovery.CHANNEL_NAVIGATION, AaMetadata.NAV_POSITION, position)

        val nav = AaMetadata.nav!!
        assertEquals(250, nav.distanceMeters)
        assertEquals(12, nav.timeSeconds)
        assertEquals(5000, nav.destinationMeters)
        assertEquals("Leninsky", nav.road)
    }

    @Test
    fun `legacy turn and distance events are mapped`() {
        val legacyTurn = AaProtobuf.Writer().string(1, "Main St").int(2, 2).int(3, 4).build()
        AaMetadata.handle(AaServiceDiscovery.CHANNEL_NAVIGATION, AaMetadata.NAV_TURN, legacyTurn)
        assertEquals(AaMetadata.Turn.RIGHT, AaMetadata.nav!!.turn)
        assertEquals("Main St", AaMetadata.nav!!.road)

        val legacyDistance = AaProtobuf.Writer().int(1, 180).int(2, 8).build()
        AaMetadata.handle(AaServiceDiscovery.CHANNEL_NAVIGATION, AaMetadata.NAV_DISTANCE, legacyDistance)
        assertEquals(180, AaMetadata.nav!!.distanceMeters)
        assertEquals(8, AaMetadata.nav!!.timeSeconds)

        val stop = AaProtobuf.Writer().build()
        AaMetadata.handle(AaServiceDiscovery.CHANNEL_NAVIGATION, AaMetadata.NAV_STOP, stop)
        assertFalse(AaMetadata.nav!!.active)
    }

    @Test
    fun `unknown message ids are ignored and clear resets both`() {
        assertNull(AaMetadata.handle(AaServiceDiscovery.CHANNEL_NAVIGATION, 0x9999, ByteArray(0)))
        assertNull(AaMetadata.handle(999, 0x8001, ByteArray(0)))
        AaMetadata.handle(
            AaServiceDiscovery.CHANNEL_MEDIA_PLAYBACK_STATUS, AaMetadata.MEDIA_STATUS,
            AaProtobuf.Writer().int(1, 2).build(),
        )
        AaMetadata.clear()
        assertNull(AaMetadata.media)
        assertNull(AaMetadata.nav)
    }
}

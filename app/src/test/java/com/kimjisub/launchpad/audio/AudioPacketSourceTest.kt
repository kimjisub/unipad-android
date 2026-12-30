package com.kimjisub.launchpad.audio

import android.media.MediaExtractor
import android.media.MediaFormat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer

class AudioPacketSourceTest {
    @get:Rule val temporary = TemporaryFolder()
    private val platformFormat = mockk<MediaFormat>()
    private val fallbackFormat = mockk<MediaFormat>(relaxed = true)

    @Before fun setUp() {
        mockkConstructor(MediaExtractor::class)
        every { anyConstructed<MediaExtractor>().setDataSource(any<String>()) } returns Unit
        every { anyConstructed<MediaExtractor>().trackCount } returns 1
        every { anyConstructed<MediaExtractor>().getTrackFormat(0) } returns platformFormat
        every { anyConstructed<MediaExtractor>().selectTrack(any()) } returns Unit
        every { anyConstructed<MediaExtractor>().release() } returns Unit
        every { platformFormat.getString(MediaFormat.KEY_MIME) } returns MediaFormat.MIMETYPE_AUDIO_OPUS
        every { platformFormat.containsKey(any()) } returns true
        every { platformFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) } returns 48_000
        every { platformFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) } returns 1
        mockkStatic(MediaFormat::class)
        every { MediaFormat.createAudioFormat(any(), any(), any()) } returns fallbackFormat
    }

    @After fun tearDown() = unmockkAll()

    @Test fun unknownAudioUsesTheMp4OpusPackets() {
        every { platformFormat.getString(MediaFormat.KEY_MIME) } returns "audio/unknown"
        assertFallback()
    }

    @Test fun missingSampleRateUsesTheMp4OpusPackets() {
        every { platformFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE) } returns false
        assertFallback()
    }

    @Test fun missingChannelsUsesTheMp4OpusPackets() {
        every { platformFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT) } returns false
        assertFallback()
    }

    @Test fun zeroSampleRateUsesTheMp4OpusPackets() {
        every { platformFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) } returns 0
        assertFallback()
    }

    @Test fun negativeChannelsUsesTheMp4OpusPackets() {
        every { platformFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) } returns -1
        assertFallback()
    }

    @Test fun nonAudioTrackUsesTheMp4OpusPackets() {
        every { platformFormat.getString(MediaFormat.KEY_MIME) } returns "application/octet-stream"
        assertFallback()
    }

    @Test fun validAudioKeepsThePlatformSourceUntilClosed() {
        val source = openAudioPacketSource(fixture())!!
        assertSame(platformFormat, source.format)
        verify(exactly = 1) { anyConstructed<MediaExtractor>().selectTrack(0) }
        verify(exactly = 0) { anyConstructed<MediaExtractor>().release() }
        source.close()
        verify(exactly = 1) { anyConstructed<MediaExtractor>().release() }
    }

    @Test fun skipsAnIncompleteTrackBeforeSelectingAValidOne() {
        val validFormat = mockk<MediaFormat> {
            every { getString(MediaFormat.KEY_MIME) } returns MediaFormat.MIMETYPE_AUDIO_AAC
            every { containsKey(any()) } returns true
            every { getInteger(MediaFormat.KEY_SAMPLE_RATE) } returns 44_100
            every { getInteger(MediaFormat.KEY_CHANNEL_COUNT) } returns 2
        }
        every { platformFormat.getString(MediaFormat.KEY_MIME) } returns "audio/unknown"
        every { anyConstructed<MediaExtractor>().trackCount } returns 2
        every { anyConstructed<MediaExtractor>().getTrackFormat(1) } returns validFormat
        openAudioPacketSource(fixture())!!.use { assertSame(validFormat, it.format) }
        verify(exactly = 0) { anyConstructed<MediaExtractor>().selectTrack(0) }
        verify(exactly = 1) { anyConstructed<MediaExtractor>().selectTrack(1) }
        verify(exactly = 1) { anyConstructed<MediaExtractor>().release() }
    }

    @Test fun unknownAudioDoesNotTurnAacIntoOpus() {
        every { platformFormat.getString(MediaFormat.KEY_MIME) } returns "audio/unknown"
        assertNull(openAudioPacketSource(fixture("tone.m4a")))
        verify(exactly = 1) { anyConstructed<MediaExtractor>().release() }
    }

    /** The platform's MIDI extractor claims some MP3 files and reports no track in them. */
    @Test fun mp3WithoutAPlatformTrackUsesTheMpegFrames() {
        every { anyConstructed<MediaExtractor>().trackCount } returns 0
        openAudioPacketSource(fixture("info.mp3", "mpeg-fallback"))!!.use { source ->
            assertTrue("An MP3 without a platform track must use the MPEG frames", source is MpegPacketSource)
            assertSame(fallbackFormat, source.format)
            verify { MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_MPEG, 44_100, 2) }
            verify { fallbackFormat.setInteger("encoder-delay", 576) }
            verify { fallbackFormat.setInteger("encoder-padding", 1170) }
            val packet = ByteBuffer.allocate(4096)
            assertEquals(417, source.readPacket(packet))
            assertEquals(0xfffb9044.toInt(), packet.getInt(0))
            assertEquals(0L, source.packetTimeUs)
            source.advance()
            assertEquals(418, source.readPacket(packet))
            assertEquals(1152L * 1_000_000 / 44_100, source.packetTimeUs)
            repeat(12) { source.advance() }
            assertEquals(-1, source.readPacket(packet))
        }
        verify(exactly = 0) { anyConstructed<MediaExtractor>().selectTrack(any()) }
        verify(exactly = 1) { anyConstructed<MediaExtractor>().release() }
    }

    @Test fun mp3WithAPlatformTrackKeepsThePlatformSource() {
        every { platformFormat.getString(MediaFormat.KEY_MIME) } returns MediaFormat.MIMETYPE_AUDIO_MPEG
        openAudioPacketSource(fixture("info.mp3", "mpeg-fallback"))!!.use { assertSame(platformFormat, it.format) }
    }

    @Test fun noTrackInAnythingElseIsNoSource() {
        every { anyConstructed<MediaExtractor>().trackCount } returns 0
        assertNull(openAudioPacketSource(fixture("tone.m4a")))
        verify(exactly = 1) { anyConstructed<MediaExtractor>().release() }
    }

    private fun assertFallback() {
        openAudioPacketSource(fixture())!!.use { source ->
            assertTrue("Incomplete platform tracks must use the MP4 Opus reader", source is Mp4OpusPacketSource)
            assertSame(fallbackFormat, source.format)
            assertEquals(307, source.readPacket(ByteBuffer.allocate(4096)))
            assertEquals(0L, source.packetTimeUs)
        }
        verify(exactly = 0) { anyConstructed<MediaExtractor>().selectTrack(any()) }
        verify(exactly = 1) { anyConstructed<MediaExtractor>().release() }
    }

    private fun fixture(name: String = "libopus-48000-1.m4a", folder: String = "audio-safety"): File = temporary.newFile(name).also { file ->
        javaClass.getResourceAsStream("/$folder/$name")!!.use { input -> file.outputStream().use(input::copyTo) }
    }
}

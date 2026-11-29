package com.kimjisub.launchpad.audio

import android.graphics.Point
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.audio.OboeAudioEngine.DecodedAudio
import com.kimjisub.launchpad.basefeatures.FeatureScreen
import com.kimjisub.launchpad.basefeatures.Fingers
import com.kimjisub.launchpad.midi.controller.MidiController
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.core.context.unloadKoinModules
import org.koin.dsl.module
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/**
 * Real screen dispatch, decoder and Oboe output. The host, not this test, judges recorded sound.
 *
 * With `audioPack` (an archive inside this app's files folder) the screen opens that pack instead
 * of the pinned fixture, so the host can record a real pack's pads; commands may then select a
 * chain first and hold a pad for up to [PACK_HOLD_LIMIT_MS].
 */
@RunWith(AndroidJUnit4::class)
class EmulatorOutputScreenTest {
    @Test fun drivesScreenForExternalOutput() {
        val screen = FeatureScreen()
        val arguments = InstrumentationRegistry.getArguments()
        val session = arguments.getString("audioOutputSession")
        require(session == null || session.matches(Regex("[a-f0-9]{32}")))
        val blocked = arguments.getString("audioBlockPlayback") == "true"
        val loadingOrder = arguments.getString("audioLoadingOrder") == "true"
        require(!loadingOrder || session != null)
        val decodeGate = CountDownLatch(if (loadingOrder) 1 else 0)
        val loadingKeySound = "1 1 1 pcm.wav\n1 1 1 left.wav\n"
        val packArchive = arguments.getString("audioPack")?.let { File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, it) }
        require(packArchive == null || (session != null && !loadingOrder && !blocked && packArchive.isFile))
        val plays = CopyOnWriteArrayList<JSONObject>()
        // Deliberate fault for the detector's negative run: keep the real output stream
        // and decoder, but suppress play requests. This exists only in the test APK.
        val engine = object : SoundRunner.Engine by SoundRunner.OboeEngine {
            override fun decode(file: File, interrupted: () -> Boolean): DecodedAudio? {
                check(decodeGate.await(90, TimeUnit.SECONDS)) { "Host did not release the loading gate" }
                return SoundRunner.OboeEngine.decode(file, interrupted)
            }
            override fun play(soundId: Int, volumeL: Float, volumeR: Float, loop: Int): Int {
                plays += JSONObject().put("epoch_ms", System.currentTimeMillis()).put("volume_l", volumeL.toDouble())
                    .put("volume_r", volumeR.toDouble()).put("loop", loop)
                return if (blocked) 0 else SoundRunner.OboeEngine.play(soundId, volumeL, volumeR, loop)
            }
        }
        val binding = module { single<SoundRunner.Engine> { engine } }
        val fingers = Fingers(screen)
        loadKoinModules(binding)
        try {
            screen.assertDedicatedWorkspace()
            screen.cleanPacks()
            val pack = screen.pack().apply { mkdirs() }
            if (packArchive != null) unpack(packArchive, pack) else {
                val assets = screen.instrumentation.context.assets
                for (name in listOf("info", "keySound")) {
                    assets.open("audio-output/$name").use { input -> File(pack, name).outputStream().use(input::copyTo) }
                }
                File(pack, "sounds").mkdirs()
                assets.list("audio-output")!!.filter { it != "info" && it != "keySound" }.forEach { name ->
                    assets.open("audio-output/$name").use { input -> File(pack, "sounds/$name").outputStream().use(input::copyTo) }
                }
            }
            if (loadingOrder) {
                File(pack, "keySound").writeText(loadingKeySound)
                screen.launch(PlayActivity::class.java) { putExtra("path", pack.path) }
                screen.await("Controller was not ready during audio loading") {
                    screen.onMain { screen.vm().uiLoaded && screen.vm().soundLoadingActive && screen.vm().soundRunner != null }
                }
            } else if (packArchive != null) {
                // Real packs can take longer to load than the fixture's ten-second readiness wait.
                screen.launch(PlayActivity::class.java) { putExtra("path", pack.path) }
                val loadDeadline = SystemClock.elapsedRealtime() + PACK_LOAD_LIMIT_MS
                while (!screen.onMain { !screen.vm().unipackLoading && !screen.vm().soundLoadingActive && screen.vm().uiLoaded }) {
                    check(SystemClock.elapsedRealtime() < loadDeadline) { "Pack did not finish loading within $PACK_LOAD_LIMIT_MS ms" }
                    SystemClock.sleep(50)
                }
                // A pack with a non-blocking problem (a malformed LED line) shows a warning over the
                // pads; close it as a person would before any measured press.
                if (screen.onMain { screen.vm().unipack.errorDetail != null }) {
                    val accept = By.text(screen.text(R.string.accept))
                    screen.node(accept).click()
                    screen.await("The pack warning stayed open") { !screen.has(accept) }
                }
            } else screen.openPlay(pack)
            fun perform(command: JSONObject): JSONObject {
                if (command.has("chain")) {
                    // Chain selection is preparation, kept out of the measured press and its baseline.
                    val chain = command.getInt("chain")
                    require(packArchive != null && chain >= 1)
                    screen.onMain { screen.vm().selectChain(chain - 1) }
                    screen.await("Chain $chain was not selected") { screen.onMain { screen.vm().chain.value == chain - 1 } }
                    SystemClock.sleep(CHAIN_SETTLE_MS)
                }
                val padCount = if (packArchive == null) 64 else screen.onMain { screen.vm().unipack.let { it.buttonX * it.buttonY } }
                val pads = screen.padBounds()
                assertTrue("Expected $padCount screen pads", pads.size == padCount)
                val inputs = command.getJSONArray("pads")
                val indices = (0 until inputs.length()).map { inputs.getInt(it) }
                require(indices.distinct().size == indices.size && indices.all { it in pads.indices })
                val holdMs = command.getLong("hold_ms")
                require(holdMs in 0..(if (packArchive == null) 2000 else PACK_HOLD_LIMIT_MS))
                val firstPlay = plays.size
                val event = JSONObject().put("input", command).put("blocked", blocked)
                    .put("pressed_epoch_ms", System.currentTimeMillis())
                val ids = indices.map { index ->
                    val pad = pads[index]
                    fingers.down(Point(pad.centerX(), pad.centerY()))
                }
                event.put("pressed_end_epoch_ms", System.currentTimeMillis())
                SystemClock.sleep(holdMs)
                event.put("released_epoch_ms", System.currentTimeMillis())
                ids.asReversed().forEach(fingers::up)
                event.put("released_end_epoch_ms", System.currentTimeMillis())
                return event.put("finished_epoch_ms", System.currentTimeMillis())
                    .put("plays", JSONArray(plays.drop(firstPlay)))
            }
            if (session == null) {
                // Ordinary connected suite checks fixture loading and actual screen input.
                // It makes no claim about external sound without the host recorder.
                perform(JSONObject("""{"pads":[0],"hold_ms":40}"""))
                return
            }
            val exchange = File(screen.context.filesDir, "audio-output/$session").apply { mkdirs() }
            File(exchange, "ready").writeText("ready")
            var number = 0
            var prepared = false
            var deadline = SystemClock.elapsedRealtime() + 180000
            while (SystemClock.elapsedRealtime() < deadline) {
                val preparation = File(exchange, "prepare-$number")
                if (loadingOrder && !prepared && preparation.exists()) {
                    require(preparation.readText().trim() == "loading")
                    val event = JSONObject().put("runtime_key_sound", File(pack, "keySound").readText())
                        .put("loading_before", screen.onMain { screen.vm().soundLoadingActive })
                    assertTrue(event.getBoolean("loading_before"))
                    screen.onMain {
                        val controller = PlayActivity::class.java.getDeclaredField("midiController")
                            .apply { isAccessible = true }.get(screen.resumed()) as MidiController
                        controller.onPadTouch(0, 0, true, 127)
                        controller.onPadTouch(0, 0, false, 0)
                    }
                    event.put("silent_press_count", 1)
                    decodeGate.countDown()
                    screen.await("Audio did not finish loading") { screen.onMain { !screen.vm().soundLoadingActive } }
                    event.put("loading_after", screen.onMain { screen.vm().soundLoadingActive })
                        .put("next_sound", screen.onMain { screen.vm().unipack.soundGet(0, 0, 0)?.file?.name })
                    val temp = File(exchange, "prepared-$number.tmp")
                    temp.writeText(event.toString())
                    assertTrue(temp.renameTo(File(exchange, "prepared-$number.json")))
                    prepared = true
                }
                val command = File(exchange, "command-$number")
                if (!command.exists()) { SystemClock.sleep(10); continue }
                val input = command.readText().trim()
                if (input == "finish") return
                check(!loadingOrder || prepared) { "Sound input arrived before loading preparation" }
                val event = perform(JSONObject(input))
                // Publish atomically: the host never reads a half-written event.
                val temp = File(exchange, "event-$number.tmp")
                temp.writeText(event.toString())
                assertTrue(temp.renameTo(File(exchange, "event-$number.json")))
                number++
                deadline = SystemClock.elapsedRealtime() + 180000
            }
            throw AssertionError("Host stopped sending output-test commands")
        } finally {
            decodeGate.countDown()
            try { fingers.cancelRemaining(); screen.close() } finally { unloadKoinModules(binding) }
        }
    }

    /** Unpacks a UniPack archive whose `info` lies at its root or inside one wrapping folder. */
    private fun unpack(archive: File, into: File) {
        ZipFile(archive).use { zip ->
            val info = zip.entries().asSequence().map { it.name }
                .filter { it == "info" || it.endsWith("/info") }.minByOrNull { name -> name.count { it == '/' } }
            val prefix = requireNotNull(info) { "Pack archive has no info file" }.removeSuffix("info")
            for (entry in zip.entries()) {
                if (!entry.name.startsWith(prefix) || entry.name == prefix) continue
                val target = File(into, entry.name.removePrefix(prefix)).canonicalFile
                require(target.path.startsWith(into.canonicalPath + File.separator)) { "Archive entry leaves the pack: ${entry.name}" }
                if (entry.isDirectory) { target.mkdirs(); continue }
                target.parentFile!!.mkdirs()
                zip.getInputStream(entry).use { input -> target.outputStream().use(input::copyTo) }
            }
        }
        require(File(into, "info").isFile && File(into, "keySound").isFile) { "Pack archive has no info or keySound at its root" }
    }

    private companion object {
        const val PACK_HOLD_LIMIT_MS = 30_000L
        const val PACK_LOAD_LIMIT_MS = 50_000L
        const val CHAIN_SETTLE_MS = 1_000L
    }
}

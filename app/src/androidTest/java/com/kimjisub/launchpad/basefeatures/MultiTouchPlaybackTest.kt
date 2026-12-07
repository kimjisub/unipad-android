package com.kimjisub.launchpad.basefeatures

import android.graphics.Point
import android.graphics.Rect
import android.os.SystemClock
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import com.kimjisub.design.view.ChainView
import com.kimjisub.design.view.PadView
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.manager.ChannelManager.Channel
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.launchpad.restore
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before

/**
 * Several fingers on the play screen, injected as real touchscreen events, judged by the sound
 * requests the runner made and the PRESSED light channel. Runs once per pad input mode: a finger
 * bound to the pad it first pressed (Slide Mode off, the first-install default) and Slide Mode.
 * Cases shared by both modes live here; drags differ by design and live in each subclass. Each
 * subclass declares every test itself, so the `@Test` count in the sources matches the tests the
 * runner discovers (scripts/check_connected_results.py).
 */
abstract class MultiTouchPlaybackTest(private val slideMode: Boolean) : PlaybackScreenTest() {
    protected data class Cell(val x: Int, val y: Int)

    protected lateinit var fingers: Fingers
    protected lateinit var play: ActivityScenario<PlayActivity>
    private lateinit var prefs: PreferenceManager
    private var savedSlideMode = false

    @Before fun setSlideMode() {
        prefs = PreferenceManager(screen.context)
        savedSlideMode = prefs.slideMode
        prefs.slideMode = slideMode
    }

    @After fun restoreSlideMode() {
        try {
            if (this::fingers.isInitialized) fingers.cancelRemaining()
        } finally {
            if (this::prefs.isInitialized) prefs.restore(PreferenceManager::slideMode, savedSlideMode)
        }
    }

    /** Opens the pack with the press light on. [slide] overrides the class's pad input mode for one test. */
    protected fun start(slide: Boolean = slideMode) {
        play = openPlayWithPressLight(prefs, slide)
        fingers = Fingers(screen)
    }

    /** The pad's position in [FeatureScreen.padBounds]. */
    private fun index(cell: Cell) = cell.x * GRID + cell.y

    protected fun center(cell: Cell): Point = screen.padBounds()[index(cell)].let { Point(it.centerX(), it.centerY()) }

    protected fun awaitLights(message: String, lit: Set<Cell>) {
        var last = emptySet<Cell>()
        screen.await({ "$message (expected lit: $lit, lit: $last)" }) { litCells().also { last = it } == lit }
    }

    /** Pads lit by a press. Pass [vm] while the play screen is not the resumed activity. */
    protected fun litCells(vm: PlayActivityViewModel = screen.vm()): Set<Cell> = screen.onMain {
        val channels = vm.channelManager
        (0 until GRID).flatMap { x -> (0 until GRID).map { y -> Cell(x, y) } }
            .filter { channels.get(it.x, it.y)?.channel == Channel.PRESSED }
            .toSet()
    }

    protected fun awaitPlays(message: String, count: Int) {
        var last = 0
        screen.await({ "$message (expected $count, got $last)" }) { audio.plays.size.also { last = it } == count }
    }

    /** For checks that something did NOT happen: lets queued input and runner work finish first. */
    protected fun settle() {
        screen.instrumentation.waitForIdleSync()
        SystemClock.sleep(SETTLE_MS)
        screen.instrumentation.waitForIdleSync()
    }

    protected fun assertStill(message: String, plays: Int, lit: Set<Cell>) {
        settle()
        assertEquals("$message: sound requests", plays, audio.plays.size)
        assertEquals("$message: pressed lights", lit, litCells())
    }

    /** B: a five-finger chord plays every pad and lights each one, all five shown on screen at once. */
    protected fun fiveFingerChord() {
        start()
        val cells = listOf(Cell(2, 1), Cell(2, 3), Cell(3, 5), Cell(5, 2), Cell(6, 6))
        val ids = cells.map { fingers.down(center(it)) }
        awaitPlays("Not every finger requested its sound", cells.size)
        awaitLights("Not every pressed pad lit", cells.toSet())
        val capture = if (slideMode) "five-fingers-slide" else "five-fingers"
        screen.capturePads(capture, cells.map(::index).toSet())
        for (i in listOf(2, 0, 4, 1, 3)) fingers.up(ids[i])
        awaitLights("Released pads stayed lit", emptySet())
        screen.capturePads("$capture-released", emptySet())
        assertStill("After releasing the chord", cells.size, emptySet())
    }

    /** C: one finger holds a pad while another taps a second pad three times. */
    protected fun holdAndTap() {
        start()
        val held = Cell(3, 3)
        val tapped = Cell(3, 5)
        val holder = fingers.down(center(held))
        awaitPlays("Held pad did not play", 1)
        awaitLights("Held pad did not light", setOf(held))
        repeat(3) { tap ->
            val tapper = fingers.down(center(tapped))
            awaitPlays("Tap ${tap + 1} did not play", tap + 2)
            awaitLights("Tap ${tap + 1} did not light beside the held pad", setOf(held, tapped))
            fingers.up(tapper)
            awaitLights("Tap ${tap + 1} release turned off the wrong pad", setOf(held))
        }
        fingers.up(holder)
        awaitLights("Held pad stayed lit after release", emptySet())
        assertStill("After releasing the held pad", 4, emptySet())
    }

    /** F: of two held pads, lifting the first finger releases only its pad. */
    protected fun liftOneOfTwo() {
        start()
        val first = Cell(2, 2)
        val second = Cell(5, 5)
        val a = fingers.down(center(first))
        val b = fingers.down(center(second))
        awaitPlays("Both fingers did not play", 2)
        awaitLights("Both pads did not light", setOf(first, second))
        fingers.up(a)
        awaitLights("Lifting the first finger did not release only its pad", setOf(second))
        assertStill("While the second finger is still down", 2, setOf(second))
        fingers.up(b)
        awaitLights("Second pad stayed lit after release", emptySet())
        assertStill("After both fingers lifted", 2, emptySet())
    }

    /** I: a palm landing on the screen margin while a pad is held plays nothing and blocks no pad. */
    protected fun palmOnEdgeWhilePlaying() {
        start()
        val held = Cell(2, 2)
        val holder = fingers.down(center(held))
        awaitPlays("Held pad did not play", 1)
        val edge = edgeBesidePads()
        val palm = fingers.down(edge)
        assertStill("Touching the edge at $edge beside the pads", 1, setOf(held))
        val cell = Cell(4, 4)
        repeat(2) { tap ->
            val finger = fingers.down(center(cell))
            awaitPlays("Pad tap ${tap + 1} did not play while the edge at $edge was held", tap + 2)
            awaitLights("Pad tap ${tap + 1} did not light while the edge was held", setOf(held, cell))
            fingers.up(finger)
            awaitLights("Pad tap ${tap + 1} stayed lit after release", setOf(held))
        }
        fingers.up(palm)
        assertStill("After lifting the edge touch", 3, setOf(held))
        fingers.up(holder)
        awaitLights("Held pad stayed lit after release", emptySet())
        assertStill("After lifting every finger", 3, emptySet())
    }

    /** I: a palm already resting on the screen margin beside the grid plays nothing and blocks no pad. */
    protected fun palmOnEdgeBeforePlaying() {
        start()
        val edge = edgeBesidePads()
        val palm = fingers.down(edge)
        assertStill("Touching the edge beside the pads", 0, emptySet())
        val cell = Cell(4, 4)
        repeat(2) { tap ->
            val finger = fingers.down(center(cell))
            awaitPlays("Pad tap ${tap + 1} did not play while the edge at $edge was held", tap + 1)
            awaitLights("Pad tap ${tap + 1} did not light while the edge was held", setOf(cell))
            fingers.up(finger)
            awaitLights("Pad tap ${tap + 1} stayed lit after release", emptySet())
        }
        fingers.up(palm)
        assertStill("After lifting the edge touch", 2, emptySet())
    }

    /** J: a palm resting on the margin beside the grid does not stop the chain buttons. */
    protected fun palmOnEdgeThenChain() {
        start()
        val palm = fingers.down(edgeBesidePads())
        assertStill("Touching the edge beside the pads", 0, emptySet())
        switchChainsWithAnotherFinger("while the edge was held")
        fingers.up(palm)
        assertStill("After lifting the edge touch", 0, emptySet())
    }

    /** K: a finger holding a pad does not stop the chain buttons. */
    protected fun padHeldThenChain() {
        start()
        val holder = fingers.down(center(Cell(2, 2)))
        awaitPlays("Held pad did not play", 1)
        switchChainsWithAnotherFinger("while a pad was held")
        fingers.up(holder)
        assertStill("After lifting the held pad", 1, emptySet())
    }

    /** Taps the second chain button, then the first, each with a new finger, requesting no sound. */
    private fun switchChainsWithAnotherFinger(context: String) {
        val plays = audio.plays.size
        assertEquals("Play must start on the first chain", 0, screen.onMain { screen.vm().chain.value })
        for (chain in listOf(1, 0)) {
            val finger = fingers.down(chainButton(chain))
            fingers.up(finger)
            screen.await("Chain button ${chain + 1} did not switch chain $context") { screen.onMain { screen.vm().chain.value == chain } }
        }
        assertEquals("Chain buttons requested a sound $context", plays, audio.plays.size)
    }

    /**
     * A point on the left margin between the system back-gesture zone and the leftmost pad or
     * chain button, vertically level with the grid: where a palm rests when holding a tablet.
     */
    private fun edgeBesidePads(): Point = screen.onMain {
        val root = screen.resumed().window.decorView
        val views = screen.views(root)
        val buttons = views.filter { it is PadView || it is ChainView }.map(screen::bounds)
        val pads = views.filterIsInstance<PadView>().map(screen::bounds)
        val grid = boundingBox(buttons)
        val margin = (MARGIN_DP * screen.context.resources.displayMetrics.density).toInt()
        // Insets are relative to the window; pad bounds are on screen coordinates.
        val gestures = checkNotNull(ViewCompat.getRootWindowInsets(root)) { "Play window has no insets yet" }
            .getInsets(WindowInsetsCompat.Type.systemGestures() or WindowInsetsCompat.Type.displayCutout())
        val from = screen.bounds(root).left + gestures.left + margin
        val to = grid.left - margin
        assertTrue("No screen margin beside the pads on this device (from $from to $to)", from < to)
        val point = Point((from + to) / 2, boundingBox(pads).centerY())
        assertTrue("Edge point $point lands on a pad or chain", buttons.none { it.contains(point.x, point.y) })
        point
    }

    private fun boundingBox(rects: List<Rect>) = Rect(rects.first()).apply { rects.forEach { union(it) } }

    private companion object {
        const val GRID = 8
        const val SETTLE_MS = 500L
        const val MARGIN_DP = 16
    }
}

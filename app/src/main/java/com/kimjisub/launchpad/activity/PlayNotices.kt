package com.kimjisub.launchpad.activity

import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.unit.IntRect
import com.google.android.material.snackbar.Snackbar

/** Keeps the existing Material notice, including its timeout and accessibility announcements. */
internal class PlayNotices(private val root: ViewGroup) {

    /**
     * Where the open menu leaves the pads in view, in the root's pixels.
     *
     * @param menuBelow a part of the menu lies below the pads, so a notice ends at their bottom
     */
    data class Room(val pads: IntRect, val menuBelow: Boolean)

    private var room: Room? = null
    private class Notice(val bar: Snackbar) {
        private val margins = bar.view.layoutParams as ViewGroup.MarginLayoutParams
        val originalMargins = Rect(margins.leftMargin, margins.topMargin, margins.rightMargin, margins.bottomMargin)
        val originalGravity = (margins as? FrameLayout.LayoutParams)?.gravity
        val originalMinimumWidth = bar.view.minimumWidth
        /** The margins Material was given last, without the insets it adds to them. */
        val givenMargins = Rect(originalMargins)
    }

    // A replacement is queued while the previous bar exits. Both must avoid a moving menu.
    private val notices = mutableListOf<Notice>()
    // Layout callbacks run inside a layout pass, where a margin change can be dropped instead of
    // laid out (a window that grew back kept the full-width notice). Apply it after the pass.
    private val postedUpdate = Runnable { update() }
    private val rootLayout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateAfterLayout() }

    init {
        root.addOnLayoutChangeListener(rootLayout)
    }

    /** Keeps the notices to [room] between the menu's parts, or in their usual place with null. */
    fun keepTo(room: Room?) {
        if (this.room == room) return
        this.room = room
        update()
    }

    /** [prepare] runs on the new bar before it is shown, so callers can follow where it sits. */
    fun show(message: CharSequence, prepare: (Snackbar) -> Unit = {}) {
        val next = Snackbar.make(root, message, Snackbar.LENGTH_SHORT)
        val text = next.view.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
        text.maxLines = Int.MAX_VALUE
        text.ellipsize = null
        val entry = Notice(next)
        notices += entry
        next.view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateAfterLayout()
        }
        next.addCallback(object : Snackbar.Callback() {
            override fun onShown(snackbar: Snackbar) {
                update()
            }

            override fun onDismissed(snackbar: Snackbar, event: Int) {
                notices.remove(entry)
                update()
            }
        })
        update()
        prepare(next)
        next.show()
        // Several rapid messages can replace a queued bar before it was ever displayed.
        notices.removeAll { !it.bar.isShownOrQueued }
        update()
    }

    private fun updateAfterLayout() {
        root.removeCallbacks(postedUpdate)
        root.post(postedUpdate)
    }

    private fun update() {
        // A wrapped notice still reads well at 240dp. Over narrower pads it would turn into a column,
        // so it keeps its usual place there and the menu ends above it.
        val configuration = root.resources.configuration
        val minimumWidth = (MINIMUM_WIDTH_DP * root.resources.displayMetrics.density * configuration.fontScale.coerceAtLeast(1f)).toInt()
        val room = room?.takeIf { it.pads.width >= minimumWidth }
        for (entry in notices) {
            val view = entry.bar.view
            val params = view.layoutParams as ViewGroup.MarginLayoutParams
            val given = entry.givenMargins
            val margins = Rect(entry.originalMargins)
            if (room != null) {
                // Use the insets actually delivered to Material. Older, fitted windows have already
                // removed system bars from this root, although rootWindowInsets still reports them.
                val leftInset = (params.leftMargin - given.left).coerceAtLeast(0)
                val rightInset = (params.rightMargin - given.right).coerceAtLeast(0)
                val bottomInset = (params.bottomMargin - given.bottom).coerceAtLeast(0)
                margins.left = (room.pads.left - leftInset).coerceAtLeast(0)
                margins.right = (root.width - room.pads.right - rightInset).coerceAtLeast(0)
                if (room.menuBelow) margins.bottom = (root.height - room.pads.bottom - bottomInset).coerceAtLeast(0)
            }
            // On tablets a notice is centred on the window with a least width of its own; the pads may be neither.
            val least = if (room != null) minOf(entry.originalMinimumWidth, room.pads.width) else entry.originalMinimumWidth
            if (view.minimumWidth != least) view.minimumWidth = least
            val gravity = if (room != null) Gravity.BOTTOM or Gravity.START else entry.originalGravity
            val frame = params as? FrameLayout.LayoutParams
            if (given != margins || (frame != null && gravity != null && frame.gravity != gravity)) {
                // Material remembers these as the original margins, then adds the system insets.
                // Reusing the already inset margins would add those insets again on each resize.
                params.setMargins(margins.left, margins.top, margins.right, margins.bottom)
                given.set(margins)
                if (frame != null && gravity != null) frame.gravity = gravity
                view.layoutParams = params
            }
        }
    }

    private companion object {
        const val MINIMUM_WIDTH_DP = 240
    }

    fun close() {
        root.removeOnLayoutChangeListener(rootLayout)
        root.removeCallbacks(postedUpdate)
        notices.forEach { it.bar.dismiss() }
        notices.clear()
    }
}

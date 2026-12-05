package com.kimjisub.launchpad.activity

import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.google.android.material.snackbar.Snackbar

/** Keeps the existing Material notice, including its timeout and accessibility announcements. */
internal class PlayNotices(private val root: ViewGroup) {

    var menuBottomPadding by mutableIntStateOf(0)
        private set

    private var menuWidth = 0
    private var menuBottomInset = 0
    private class Notice(val bar: Snackbar) {
        private val margins = bar.view.layoutParams as ViewGroup.MarginLayoutParams
        val originalMargins = Rect(margins.leftMargin, margins.topMargin, margins.rightMargin, margins.bottomMargin)
        val originalGravity = (margins as? FrameLayout.LayoutParams)?.gravity
        var appliedMenuWidth = 0
        var appliedOnLeft = false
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

    fun setMenuWidth(width: Int) {
        if (menuWidth == width) return
        menuWidth = width
        update()
    }

    fun setMenuBottomInset(inset: Int) {
        if (menuBottomInset == inset) return
        menuBottomInset = inset
        update()
    }

    fun show(message: CharSequence) {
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
        val metrics = root.resources.displayMetrics
        // A wrapped notice still reads well at 240dp. A 640x360dp phone with three-button
        // navigation and a cutout leaves about 273dp beside the 280dp menu, so a wider minimum
        // would push that common screen into the narrow fallback, which hides the menu's last rows.
        val minimumWidth = (MINIMUM_WIDTH_DP * metrics.density * root.resources.configuration.fontScale.coerceAtLeast(1f)).toInt()
        val onLeft = root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        var bottomPadding = 0
        for (entry in notices) {
            val originalMargins = entry.originalMargins
            val view = entry.bar.view
            val params = view.layoutParams as ViewGroup.MarginLayoutParams
            // Use the insets actually delivered to Material. Older, fitted windows have already
            // removed system bars from this root, although rootWindowInsets still reports them.
            val leftInset = (params.leftMargin - originalMargins.left - if (entry.appliedOnLeft) entry.appliedMenuWidth else 0).coerceAtLeast(0)
            val rightInset = (params.rightMargin - originalMargins.right - if (entry.appliedOnLeft) 0 else entry.appliedMenuWidth).coerceAtLeast(0)
            val otherInset = if (onLeft) rightInset else leftInset
            val available = root.width - menuWidth - otherInset - originalMargins.left - originalMargins.right
            val besideMenu = menuWidth > 0 && available >= minimumWidth
            // The measured panel includes its safe end inset; Material already adds that inset.
            val reserved = if (besideMenu) (menuWidth - if (onLeft) leftInset else rightInset).coerceAtLeast(0) else 0
            val gravity = if (besideMenu) Gravity.BOTTOM or Gravity.START else entry.originalGravity
            val frame = params as? FrameLayout.LayoutParams
            if (entry.appliedMenuWidth != reserved || entry.appliedOnLeft != onLeft ||
                (frame != null && gravity != null && frame.gravity != gravity)) {
                // Material remembers these as the original margins, then adds the system insets.
                // Reusing the already inset margins would add those insets again on each resize.
                params.setMargins(
                    originalMargins.left + if (onLeft) reserved else 0,
                    originalMargins.top,
                    originalMargins.right + if (onLeft) 0 else reserved,
                    originalMargins.bottom,
                )
                entry.appliedMenuWidth = reserved
                entry.appliedOnLeft = onLeft
                if (frame != null && gravity != null) frame.gravity = gravity
                view.layoutParams = params
            }
            // The panel already keeps clear of system bars. Reserving the full notice height (and
            // its bottom margin) also keeps the last scrollable row above a multi-line notice.
            if (menuWidth > 0 && !besideMenu) {
                bottomPadding = maxOf(bottomPadding, view.height + params.bottomMargin - menuBottomInset)
            }
        }
        menuBottomPadding = bottomPadding
    }

    private companion object {
        const val MINIMUM_WIDTH_DP = 240
    }

    fun close() {
        root.removeOnLayoutChangeListener(rootLayout)
        root.removeCallbacks(postedUpdate)
        notices.forEach { it.bar.dismiss() }
        notices.clear()
        menuBottomPadding = 0
    }
}

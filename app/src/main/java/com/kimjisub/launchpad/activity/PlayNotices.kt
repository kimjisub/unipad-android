package com.kimjisub.launchpad.activity

import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.snackbar.Snackbar
import com.kimjisub.launchpad.ui.compose.PressOverlayIndication
import kotlin.math.roundToInt

/** Keeps the existing Material notice, including its timeout and accessibility announcements. */
internal class PlayNotices(private val root: ViewGroup) {

    private var menuWidth = 0
    private var menuOpen = false
    private class Notice(val bar: Snackbar, val overMenu: Boolean) {
        private val margins = bar.view.layoutParams as ViewGroup.MarginLayoutParams
        val originalMargins = Rect(margins.leftMargin, margins.topMargin, margins.rightMargin, margins.bottomMargin)
        val originalGravity = (margins as? FrameLayout.LayoutParams)?.gravity
        // What this class added to each side, on top of the original margins.
        var appliedLeft = 0
        var appliedRight = 0
        // Left with the menu: it keeps where it was until it is gone.
        var leaving = false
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
        if (width == 0) leaveMenu()
        update()
    }

    /**
     * The menu starts sliding away as soon as it is closed, uncovering the pads under it, and its width
     * only goes once it has gone.
     */
    fun setMenuOpen(open: Boolean) {
        menuOpen = open
        if (!open) leaveMenu()
    }

    /** A notice over the menu belongs to it; left behind, or sliding out, it would lie over the pads. */
    private fun leaveMenu() {
        for (entry in notices) {
            if (!entry.overMenu || entry.leaving) continue
            entry.leaving = true
            // Material sets a bar's visibility itself as it slides in, but not its alpha.
            entry.bar.view.alpha = 0f
            takeAway(entry)
        }
    }

    /**
     * Material ends a bar that leaves the window, without sliding it out. Dismissing is not enough: Material reports
     * a bar still queued behind another as dismissed, yet shows it once the other has gone. That one is taken away
     * as it enters the window. Posted, because this can run while the window's views are being gone through.
     */
    private fun takeAway(entry: Notice) {
        root.post { (entry.bar.view.parent as? ViewGroup)?.removeView(entry.bar.view) }
    }

    /**
     * [prepare] runs on the new bar before it is shown, so callers can follow where it sits.
     * With [overMenu] the notice lies over the bottom of the open menu instead of beside it, so it covers
     * no pad left visible; the menu makes room for it below its rows. With the menu closed or closing it is
     * an ordinary notice.
     */
    fun show(message: CharSequence, overMenu: Boolean = false, prepare: (Snackbar) -> Unit = {}) {
        val next = Snackbar.make(root, message, Snackbar.LENGTH_SHORT)
        val text = next.view.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
        text.maxLines = Int.MAX_VALUE
        text.ellipsize = null
        useFlatPressFeedback(next.view.findViewById(com.google.android.material.R.id.snackbar_action))
        // A tablet's notice is wider than the menu by default.
        val overOpenMenu = overMenu && menuOpen
        if (overOpenMenu) next.view.minimumWidth = 0
        val entry = Notice(next, overOpenMenu)
        notices += entry
        next.view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateAfterLayout()
        }
        next.view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                if (entry.leaving) takeAway(entry)
            }

            override fun onViewDetachedFromWindow(view: View) = Unit
        })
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

    /**
     * A platform button's background is a RippleDrawable, which the play screen keeps out (see [PressOverlayIndication]).
     * This one draws the overlay of the screen's other controls, in the shape the ripple had. The ripple also
     * showed the keyboard's focus.
     */
    private fun useFlatPressFeedback(button: TextView) {
        val density = button.resources.displayMetrics.density
        val insetX = (ACTION_INSET_X_DP * density).roundToInt()
        val insetY = (ACTION_INSET_Y_DP * density).roundToInt()
        // One for each state: fading out the state that was left would fade a shared one out of the new state too.
        fun overlay(): Drawable = InsetDrawable(GradientDrawable().apply {
            cornerRadius = ACTION_CORNER_DP * density
            setColor(ColorUtils.setAlphaComponent(button.currentTextColor, (PressOverlayIndication.PRESSED_ALPHA * 255).roundToInt()))
        }, insetX, insetY, insetX, insetY)
        val background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), overlay())
            addState(intArrayOf(android.R.attr.state_focused), overlay())
            setExitFadeDuration(PressOverlayIndication.FADE_OUT_MS)
        }
        // A background's insets replace the view's padding, and with it the button's size.
        val padding = Rect(button.paddingLeft, button.paddingTop, button.paddingRight, button.paddingBottom)
        button.background = background
        button.setPadding(padding.left, padding.top, padding.right, padding.bottom)
    }

    private fun updateAfterLayout() {
        root.removeCallbacks(postedUpdate)
        root.post(postedUpdate)
    }

    private fun update() {
        val metrics = root.resources.displayMetrics
        // A wrapped notice still reads well at 240dp. A 640x360dp phone with three-button
        // navigation and a cutout leaves about 273dp beside the 280dp menu, so a wider minimum
        // would put that common screen's notice back over the menu.
        val minimumWidth = (MINIMUM_WIDTH_DP * metrics.density * root.resources.configuration.fontScale.coerceAtLeast(1f)).toInt()
        val onLeft = root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        for (entry in notices) {
            // Placed for the menu, it would widen over the pads as the menu's width goes.
            if (entry.leaving) continue
            val originalMargins = entry.originalMargins
            val view = entry.bar.view
            val params = view.layoutParams as ViewGroup.MarginLayoutParams
            // Use the insets actually delivered to Material. Older, fitted windows have already
            // removed system bars from this root, although rootWindowInsets still reports them.
            val leftInset = (params.leftMargin - originalMargins.left - entry.appliedLeft).coerceAtLeast(0)
            val rightInset = (params.rightMargin - originalMargins.right - entry.appliedRight).coerceAtLeast(0)
            val otherInset = if (onLeft) rightInset else leftInset
            val addLeft: Int
            val addRight: Int
            val gravity: Int?
            if (entry.overMenu && menuWidth > 0) {
                // Everything outside the menu is kept clear: the notice spans the menu, from its edge to Material's inset.
                val outside = (root.width - menuWidth - otherInset).coerceAtLeast(0)
                addLeft = if (onLeft) 0 else outside
                addRight = if (onLeft) outside else 0
                gravity = Gravity.BOTTOM or Gravity.END
            } else {
                val available = root.width - menuWidth - otherInset - originalMargins.left - originalMargins.right
                // On tablets the notice has a minimum width of its own, so it needs at least that much room as well.
                val besideMenu = menuWidth > 0 && available >= maxOf(minimumWidth, view.minimumWidth)
                // The measured panel includes its safe end inset; Material already adds that inset.
                val reserved = if (besideMenu) (menuWidth - if (onLeft) leftInset else rightInset).coerceAtLeast(0) else 0
                addLeft = if (onLeft) reserved else 0
                addRight = if (onLeft) 0 else reserved
                gravity = if (besideMenu) Gravity.BOTTOM or Gravity.START else entry.originalGravity
            }
            val frame = params as? FrameLayout.LayoutParams
            if (entry.appliedLeft != addLeft || entry.appliedRight != addRight ||
                (frame != null && gravity != null && frame.gravity != gravity)) {
                // Material remembers these as the original margins, then adds the system insets.
                // Reusing the already inset margins would add those insets again on each resize.
                params.setMargins(
                    originalMargins.left + addLeft,
                    originalMargins.top,
                    originalMargins.right + addRight,
                    originalMargins.bottom,
                )
                entry.appliedLeft = addLeft
                entry.appliedRight = addRight
                if (frame != null && gravity != null) frame.gravity = gravity
                view.layoutParams = params
            }
        }
    }

    private companion object {
        const val MINIMUM_WIDTH_DP = 240

        // The platform's borderless button shape.
        const val ACTION_INSET_X_DP = 4
        const val ACTION_INSET_Y_DP = 6
        const val ACTION_CORNER_DP = 2
    }

    fun close() {
        root.removeOnLayoutChangeListener(rootLayout)
        root.removeCallbacks(postedUpdate)
        notices.forEach { it.bar.dismiss() }
        notices.clear()
    }
}

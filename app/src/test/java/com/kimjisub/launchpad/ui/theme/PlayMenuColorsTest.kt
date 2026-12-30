package com.kimjisub.launchpad.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The play menu's colours for the app's own look and for what a skin may set. */
class PlayMenuColorsTest {

	@Test
	fun withoutSkinColoursTheMenuIsTheDarkOneAsDesigned() {
		val colors = PlayPalette.menuColors(PlayPalette.panelBackground, PlayPalette.menuAccent)
		assertEquals(Color(0xFF161E2B), colors.board)
		assertEquals(Color(0xFF283446), colors.fill)
		assertEquals(Color(0xFF00B8D4), colors.accent)
		assertEquals(Color.White, colors.on)
		assertEquals(Color(0xFF161E2B), colors.onIcon)
		assertEquals(Color(0xFFA6B4C9), colors.muted)
		assertReadable("app", PlayPalette.panelBackground, PlayPalette.menuAccent)
	}

	@Test
	fun aSkinsColoursReplaceTheBoardAndTheAccent() {
		val colors = PlayPalette.menuColors(Color.White, Color(0xFF1A3A5C))
		assertEquals(Color.White.copy(alpha = PlayPalette.SKIN_PANEL_ALPHA), colors.board)
		assertEquals(Color(0xFF1A3A5C), colors.accent)
		assertEquals(Color(0xFF1A3A5C), colors.on)
		assertEquals(PlayPalette.panelContentOnLight, colors.text)
		assertNotEquals("Cyan is too light on white", PlayPalette.menuAccent, PlayPalette.menuColors(Color.White, PlayPalette.menuAccent).accent)
	}

	/** Around #767676 to #7B7B7B no colour reaches 4.5:1 over every play screen; the text there is the best there is. */
	@Test
	fun everyGreyAndCommonSkinColourStaysReadable() {
		val greys = (0..255 step 5).filter { it !in 0x74..0x7D }.map { Color(it, it, it) }
		val boards = greys + listOf(Color(0xFFFF9800), Color(0xFF4283E6), Color(0xFF1A3A5C), Color(0xFFC8D6E5))
		val accents = listOf(PlayPalette.menuAccent, Color(0xFF414F66), Color.White, Color.Black, Color(0xFFFFEB3B))
		for (board in boards) for (accent in accents) assertReadable("$board with $accent", board, accent)
	}

	private fun assertReadable(name: String, optionWindow: Color, checkbox: Color) {
		val colors = PlayPalette.menuColors(optionWindow, checkbox)
		val own = colors.board.alpha == 1f
		val boards = if (own) listOf(colors.board) else PlayPalette.optionPanelBackdrops(colors.board)
		val fills = if (own) listOf(colors.fill) else PlayPalette.optionPanelFillBackdrops(colors.board, colors.fill.alpha)
		fun check(what: String, color: Color, behind: List<Color>, min: Float) {
			val ratio = PlayPalette.worstContrast(color, behind)
			assertTrue("$name: $what has $ratio, needs $min", ratio >= min - 0.01f)
		}
		check("text", colors.text, boards, PlayPalette.MIN_TEXT_CONTRAST)
		check("muted text", colors.muted, boards, PlayPalette.MIN_TEXT_CONTRAST)
		check("action", colors.accentText, boards, PlayPalette.MIN_TEXT_CONTRAST)
		check("problem group", colors.problemGroup, boards, PlayPalette.MIN_TEXT_CONTRAST)
		check("chosen mode", colors.onFill, fills, PlayPalette.MIN_TEXT_CONTRAST)
		check("chosen mode's icon", colors.accent, fills, PlayPalette.MIN_GRAPHIC_CONTRAST)
		check("icon of a switch that is off", colors.onFillMuted, fills, PlayPalette.MIN_GRAPHIC_CONTRAST)
		check("switch that is on", colors.on, boards, PlayPalette.MIN_GRAPHIC_CONTRAST)
		check("its icon", colors.onIcon, listOf(colors.on), PlayPalette.MIN_GRAPHIC_CONTRAST)
	}
}

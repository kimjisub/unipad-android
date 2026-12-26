package com.kimjisub.launchpad.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/**
 * Centralized Play screen UI tokens. Previously these hex values were scattered across
 * PlayActivity composables (OptionPanel, ChromeColumn, mode buttons). Consolidating them
 * keeps the color story consistent and avoids CLAUDE.md's "no hardcoded colors" guidance
 * being violated at the view layer.
 *
 * These are UI chrome tokens, distinct from per-unipack ThemeResources which remain
 * user-customizable via theme packs.
 */
object PlayPalette {
	/** Problem-group headings and line numbers on a light skin's menu. */
	val problemGroupOnLight = Color(0xFF4B5260)

	/** Primary accent for the Play screen (progress, active state highlights). */
	val accent = Color(0xFFE8A44A)

	/** The play menu's background where the skin sets none: the stage's own navy, so only what is on it stands out. */
	val panelBackground = Background1

	/** The play menu's accent where the skin sets none: the chosen mode's bar and icon. */
	val menuAccent = PadCyan

	/** Option panel text/icon colour on light skin backgrounds (a skin's option_window). */
	val panelContentOnLight = Background1

	/** Option panel text/icon colour on dark skin backgrounds. */
	val panelContentOnDark = White

	/**
	 * Picks whichever panel content colour contrasts more with [background], so the option panel
	 * stays readable whatever option_window colour a skin supplies. Alpha is ignored: the panel is
	 * drawn nearly opaque.
	 */
	fun panelContentOn(background: Color): Color {
		val opaque = background.copy(alpha = 1f)
		return if (contrastRatio(panelContentOnLight, opaque) >= contrastRatio(panelContentOnDark, opaque))
			panelContentOnLight
		else
			panelContentOnDark
	}

	/** WCAG 2 contrast ratio between two opaque colours (1..21). */
	fun contrastRatio(a: Color, b: Color): Float {
		val la = a.luminance()
		val lb = b.luminance()
		return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
	}

	/** WCAG AA contrast for body text. */
	const val MIN_TEXT_CONTRAST = 4.5f

	/** WCAG AA contrast for icons and marks that stand for a control. */
	const val MIN_GRAPHIC_CONTRAST = 3f

	/** The first-pad tip's outline and its "No sound?" link: the guide sky blue that guided pads use. */
	val firstPlayGuide = Color(0xFF4FC3F7)

	/** The tip's step marks (the logo cyan). */
	val firstPlayStep = Color(0xFF00B8D4)

	/** The tip's close link and other secondary text on the dark play screen. */
	val firstPlayMuted = Gray1

	/** Behind the tip's text, which has no box of its own, so a light skin background keeps it readable. */
	val firstPlayTextShadow = Color.Black.copy(alpha = 0.85f)

	/** Under a skin's slightly translucent menu background, so a bright play screen does not show through it. */
	val optionScrim = Color.Black.copy(alpha = 0.5f)

	/**
	 * What the (slightly translucent) option panel can look like on screen: [panelBackground] over the
	 * scrim, over the darkest and the lightest play screen a skin can put behind it.
	 */
	fun optionPanelBackdrops(panelBackground: Color): List<Color> =
		listOf(Color.Black, Color.White).map { panelBackground.compositeOver(optionScrim.compositeOver(it)) }

	/**
	 * Keeps [color] when it already reaches [minRatio] on every one of [backgrounds]. Otherwise moves it
	 * toward [towards], or else black or white, whichever the backgrounds contrast with more, only as far
	 * as needed. Only lightness changes, so a skin's accent or the red Quit tint keeps its hue.
	 */
	fun worstContrast(color: Color, backgrounds: List<Color>): Float =
		backgrounds.minOf { contrastRatio(color.compositeOver(it), it) }

	fun readableOn(color: Color, backgrounds: List<Color>, minRatio: Float, towards: Color? = null): Color {
		if (worstContrast(color, backgrounds) >= minRatio) return color

		val target = towards ?: listOf(Color.Black, Color.White).maxBy { worstContrast(it, backgrounds) }
		val drawn = color.compositeOver(backgrounds.first())
		return (1..READABLE_STEPS)
			.map { lerp(drawn, target, it.toFloat() / READABLE_STEPS) }
			.firstOrNull { worstContrast(it, backgrounds) >= minRatio }
			?: target
	}

	private const val READABLE_STEPS = 50

	data class OptionPanelText(val primary: Color, val secondary: Color)

	const val SECONDARY_TEXT_ALPHA = 0.65f

	/** The chosen mode's row and the switches that are off, over a skin's menu background. */
	const val PLAY_MODE_FILL_ALPHA = 0.08f

	/** A skin's option_window is drawn this opaque. */
	const val SKIN_PANEL_ALPHA = 0.94f

	/**
	 * Text colours for the option panel, or for a [fillAlpha] tint of the content colour laid on it.
	 * Picking between the dark and the white content colour is not enough on mid greys (#808080 left
	 * both below 4.5:1), so each is pulled towards black or white until it reads on every backdrop.
	 * Text on a fill keeps the panel text's direction so one menu never mixes dark and light text.
	 * Where no colour gets there (panels #767676–#7B7B7B, and the fills on greys around
	 * #6A6A6A–#838383 such as #808080) the result is black or white.
	 */
	fun optionPanelText(panelBackground: Color, fillAlpha: Float = 0f): OptionPanelText {
		val onPanel = readableOn(panelContentOn(panelBackground), optionPanelBackdrops(panelBackground), MIN_TEXT_CONTRAST)
		val towards = textDirection(onPanel)
		val backdrops = optionPanelFillBackdrops(panelBackground, fillAlpha)
		val primary = readableOn(onPanel, backdrops, MIN_TEXT_CONTRAST, towards)
		val secondary = readableOn(primary.copy(alpha = SECONDARY_TEXT_ALPHA), backdrops, MIN_TEXT_CONTRAST, towards)
		return OptionPanelText(primary, secondary)
	}

	/** Backdrops behind text on a fill of the panel's content tint at [fillAlpha]. */
	fun optionPanelFillBackdrops(panelBackground: Color, fillAlpha: Float): List<Color> {
		val fill = panelContentOn(panelBackground).copy(alpha = fillAlpha)
		return optionPanelBackdrops(panelBackground).map { fill.compositeOver(it) }
	}

	private fun textDirection(text: Color): Color = if (text.luminance() < 0.5f) Color.Black else Color.White

	data class OptionPanelFill(val alpha: Float, val text: OptionPanelText)

	/**
	 * A tinted card on the option panel. On mid greys the tint pulls the card towards the text colour,
	 * so the fill is thinned just enough for text to reach 4.5:1 over every backdrop. Panels where even
	 * no fill falls short (around #767676–#7B7B7B) keep [nominalAlpha]; thinning cannot fix those.
	 */
	fun optionPanelFill(panelBackground: Color, nominalAlpha: Float): OptionPanelFill {
		val towards = textDirection(optionPanelText(panelBackground).primary)
		val alpha = (0..FILL_STEPS)
			.map { nominalAlpha * (FILL_STEPS - it) / FILL_STEPS }
			.firstOrNull { worstContrast(towards, optionPanelFillBackdrops(panelBackground, it)) >= MIN_TEXT_CONTRAST }
			?: nominalAlpha
		return OptionPanelFill(alpha, optionPanelText(panelBackground, alpha))
	}

	private const val FILL_STEPS = 24

	/**
	 * The play menu's colours. [accent] marks the chosen mode, [on] is a switch that is on with [onIcon]
	 * on it; [fill] lies under the chosen mode and the switches that are off.
	 */
	data class MenuColors(
		val board: Color,
		val text: Color,
		val muted: Color,
		val accent: Color,
		val accentText: Color,
		val fill: Color,
		val onFill: Color,
		val onFillMuted: Color,
		val on: Color,
		val onIcon: Color,
		val problemGroup: Color,
	)

	/**
	 * The play menu's colours for a skin's [optionWindow] and [checkbox]. Where both are the app's own
	 * ([panelBackground], [menuAccent]) it is the dark menu as designed. A skin's background replaces the
	 * board and what is written on it follows, kept readable; its checkbox colour takes the place of the
	 * accent and of the white of a switch that is on.
	 */
	fun menuColors(optionWindow: Color, checkbox: Color): MenuColors {
		val ownBoard = optionWindow.copy(alpha = 1f) == panelBackground
		val board = if (ownBoard) panelBackground else optionWindow.copy(alpha = SKIN_PANEL_ALPHA)
		val text = if (ownBoard) OptionPanelText(White, Gray1) else optionPanelText(board)
		val skinFill = optionPanelFill(board, PLAY_MODE_FILL_ALPHA)
		val fill = if (ownBoard) DarkSurfaceHighest else panelContentOn(board).copy(alpha = skinFill.alpha)
		val onFill = if (ownBoard) OptionPanelText(White, Gray1) else skinFill.text
		val backdrops = if (ownBoard) listOf(board) else optionPanelBackdrops(board)
		val fillBackdrops = if (ownBoard) listOf(fill) else optionPanelFillBackdrops(board, skinFill.alpha)
		val on = if (checkbox == menuAccent) text.primary else readableOn(checkbox, backdrops, MIN_GRAPHIC_CONTRAST)
		return MenuColors(
			board = board,
			text = text.primary,
			muted = text.secondary,
			accent = readableOn(checkbox, fillBackdrops, MIN_GRAPHIC_CONTRAST),
			accentText = readableOn(checkbox, backdrops, MIN_TEXT_CONTRAST),
			fill = fill,
			onFill = onFill.primary,
			onFillMuted = onFill.secondary,
			on = on,
			onIcon = panelContentOn(on),
			problemGroup = if (ownBoard) Gray1 else readableOn(problemGroupOnLight, backdrops, MIN_TEXT_CONTRAST),
		)
	}
}

package com.kimjisub.launchpad.ui.compose

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.Background1
import com.kimjisub.launchpad.ui.theme.Gray1
import com.kimjisub.launchpad.ui.theme.SkyBlue

/** The first-play guide's three steps, in the order a new player goes through them. */
enum class FirstPlayStep(@StringRes val label: Int) {
	GET(R.string.first_play_step_get),
	OPEN(R.string.first_play_step_open),
	TAP(R.string.first_play_step_tap),
}

/** Colours of [FirstPlayStepRail] for the surface it sits on. */
data class StepRailColors(
	val mark: Color,
	val onMark: Color,
	val pending: Color,
	val label: Color,
	val currentLabel: Color,
) {
	companion object {
		/** On the Store's white pack card: a darker cyan keeps the marks readable on white. */
		val OnLight = StepRailColors(
			mark = Color(0xFF00838F),
			onMark = Color.White,
			pending = Color(0xFF6B7280),
			label = Color(0xFF3D4450),
			currentLabel = Color(0xFF1A1A1A),
		)

		/** On the app's dark panels. */
		val OnDark = StepRailColors(
			mark = SkyBlue,
			onMark = Background1,
			pending = Gray1,
			label = Gray1,
			currentLabel = Color.White,
		)
	}
}

private val DOT_TEXT = 18.sp
private val NUMBER_TEXT = 11.sp
private val LABEL_GAP = 4.dp
private val ITEM_GAP = 6.dp
private val CONNECTOR = 12.dp

/**
 * Done steps are checked, [current] is filled and later steps are outlined. Where every name does
 * not fit on one line, only [current] keeps its name (the 640x360 form); with very large text the
 * row wraps rather than cutting a name.
 */
@Composable
fun FirstPlayStepRail(current: FirstPlayStep, colors: StepRailColors, modifier: Modifier = Modifier, textScale: Float = 1f) {
	val labelStyle = TextStyle(fontSize = (12 * textScale).sp, lineHeight = (16 * textScale).sp)
	val currentLabelStyle = labelStyle.copy(fontWeight = FontWeight.Bold)
	BoxWithConstraints(modifier) {
		val labels = FirstPlayStep.entries.map { stringResource(it.label) }
		val measurer = rememberTextMeasurer()
		val density = LocalDensity.current
		val width = constraints.maxWidth
		val namesOnlyForCurrent = remember(labels, width, density, current, textScale) {
			with(density) {
				val dots = ((DOT_TEXT * textScale).toDp() + LABEL_GAP) * FirstPlayStep.entries.size
				val connectors = (CONNECTOR + ITEM_GAP * 2) * (FirstPlayStep.entries.size - 1)
				val names = labels.withIndex().sumOf { (index, label) ->
					val style = if (index == current.ordinal) currentLabelStyle else labelStyle
					measurer.measure(label, style, softWrap = false).size.width
				}
				(dots + connectors).roundToPx() + names > width
			}
		}
		FlowRow(
			horizontalArrangement = Arrangement.spacedBy(ITEM_GAP),
			verticalArrangement = Arrangement.spacedBy(4.dp),
			itemVerticalAlignment = Alignment.CenterVertically,
		) {
			FirstPlayStep.entries.forEach { step ->
				if (step.ordinal > 0) Box(Modifier.width(CONNECTOR).height(1.5.dp).background(colors.label))
				val named = !namesOnlyForCurrent || step == current
				Row(verticalAlignment = Alignment.CenterVertically) {
					StepMark(step, current, colors, with(LocalDensity.current) { (DOT_TEXT * textScale).toDp() }, textScale)
					if (named) Text(
						text = labels[step.ordinal],
						style = if (step == current) currentLabelStyle else labelStyle,
						color = if (step == current) colors.currentLabel else colors.label,
						modifier = Modifier.padding(start = LABEL_GAP),
					)
				}
			}
		}
	}
}

@Composable
private fun StepMark(step: FirstPlayStep, current: FirstPlayStep, colors: StepRailColors, size: Dp, textScale: Float) {
	val number = (step.ordinal + 1).toString()
	when {
		step.ordinal < current.ordinal -> Box(
			Modifier.size(size).border(1.5.dp, colors.mark, CircleShape),
			contentAlignment = Alignment.Center,
		) {
			Icon(Icons.Filled.Check, contentDescription = null, tint = colors.mark, modifier = Modifier.size(size * 0.62f))
		}
		step == current -> Box(Modifier.size(size).background(colors.mark, CircleShape), contentAlignment = Alignment.Center) {
			Text(number, color = colors.onMark, fontSize = NUMBER_TEXT * textScale, lineHeight = NUMBER_TEXT * textScale, fontWeight = FontWeight.Bold)
		}
		else -> Box(Modifier.size(size).border(1.dp, colors.pending, CircleShape), contentAlignment = Alignment.Center) {
			Text(number, color = colors.pending, fontSize = NUMBER_TEXT * textScale, lineHeight = NUMBER_TEXT * textScale)
		}
	}
}

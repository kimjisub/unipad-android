package com.kimjisub.launchpad.ui.compose.edit

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.compose.AppAlertDialog
import com.kimjisub.launchpad.ui.compose.MainTouchSize
import com.kimjisub.launchpad.ui.compose.NamedOnLongPress
import com.kimjisub.launchpad.ui.compose.focusRing
import com.kimjisub.launchpad.ui.theme.PadCyan

/** The editor's buttons and fields; its list lines are lower still. */
internal val EditTouch = PackEditLayout.TOUCH.dp
internal const val DisabledAlpha = 0.35f
internal val RowShape = RoundedCornerShape(8.dp)

/** Puts a part where [PackEditLayout] says. */
internal fun Modifier.place(rect: EditRect): Modifier = offset(rect.x.dp, rect.y.dp).size(rect.width.dp, rect.height.dp)

/** An icon with a full touch area, its name for a screen reader and on long press. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditIconButton(
	@DrawableRes icon: Int,
	label: String,
	tag: String,
	modifier: Modifier = Modifier,
	enabled: Boolean = true,
	tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
	iconSize: Dp = 22.dp,
	height: Dp = EditTouch,
	onClick: () -> Unit,
) {
	val interaction = remember { MutableInteractionSource() }
	val pressed by interaction.collectIsPressedAsState()
	NamedOnLongPress(label, TooltipAnchorPosition.Above) { showName ->
		Box(
			modifier
				.size(EditTouch, height)
				.focusRing(CircleShape)
				.clip(CircleShape)
				.background(if (pressed) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
				.alpha(if (enabled) 1f else DisabledAlpha)
				.combinedClickable(
					interactionSource = interaction,
					indication = ripple(color = MaterialTheme.colorScheme.onSurface),
					enabled = enabled,
					role = Role.Button,
					onLongClick = showName,
					onClick = onClick,
				)
				.semantics { contentDescription = label }
				.testTag(tag),
			contentAlignment = Alignment.Center,
		) { Icon(painterResource(icon), null, Modifier.size(iconSize), tint = tint) }
	}
}

/** One line of text with its name, and what is wrong with it, above. */
@Composable
internal fun EditField(
	value: TextFieldValue,
	onValueChange: (TextFieldValue) -> Unit,
	label: String,
	tag: String,
	modifier: Modifier = Modifier,
	error: String? = null,
	keyboardType: KeyboardType = KeyboardType.Text,
	imeAction: ImeAction = ImeAction.Done,
	onDone: (() -> Unit)? = null,
	/** The label stands before the field instead of over it. */
	beside: Boolean = false,
) {
	val interaction = remember { MutableInteractionSource() }
	val focused by interaction.collectIsFocusedAsState()
	val colors = MaterialTheme.colorScheme
	BasicTextField(
		value = value,
		onValueChange = onValueChange,
		singleLine = true,
		textStyle = TextStyle(color = colors.onSurface, fontSize = 14.sp),
		cursorBrush = SolidColor(PadCyan),
		interactionSource = interaction,
		keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
		keyboardActions = if (onDone == null) KeyboardActions.Default else KeyboardActions(onDone = { onDone() }),
		modifier = modifier
			.fillMaxWidth()
			.semantics {
				contentDescription = label
				if (error != null) error(error)
			}
			.testTag(tag),
		decorationBox = { field ->
			val name: @Composable (Modifier) -> Unit = { Text(label, fontSize = 12.sp, lineHeight = 14.sp, color = colors.onSurfaceVariant, modifier = it) }
			val input: @Composable (Modifier) -> Unit = { size ->
				Box(
					size
						.heightIn(min = EditTouch)
						.background(colors.surfaceContainerHighest, RowShape)
						.border(
							if (focused || error != null) 2.dp else 0.dp,
							if (error != null) colors.error else if (focused) colors.onSurface else Color.Transparent,
							RowShape,
						)
						.padding(horizontal = 10.dp, vertical = 6.dp),
					contentAlignment = Alignment.CenterStart,
				) { field() }
			}
			Column {
				// What is wrong stands above the field, where neither the keyboard nor the bottom row covers it.
				if (!beside || error != null) Row(Modifier.padding(bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					if (!beside) name(Modifier)
					if (error != null) Text(error, fontSize = 12.sp, color = colors.error)
				}
				if (beside) Row(verticalAlignment = Alignment.CenterVertically) {
					name(Modifier.width(72.dp).padding(end = 8.dp))
					input(Modifier.weight(1f))
				} else input(Modifier.fillMaxWidth())
			}
		},
	)
}

/** Asks for a whole number in [range]; [other] is a choice beside a number, taken at once. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun NumberDialog(
	title: String,
	initial: Long,
	range: LongRange,
	onDismiss: () -> Unit,
	other: Pair<String, () -> Unit>? = null,
	onChoose: (Long) -> Unit,
) {
	val written = initial.coerceIn(range).toString()
	var text by remember { mutableStateOf(TextFieldValue(written, TextRange(0, written.length))) }
	val number = text.text.toLongOrNull()?.takeIf { it in range }
	val focus = remember { FocusRequester() }
	val choose = {
		if (number != null) {
			onDismiss()
			onChoose(number)
		}
	}
	AppAlertDialog(
		onDismissRequest = onDismiss,
		modifier = Modifier.semantics { testTagsAsResourceId = true }, // A dialog is a window of its own.
		text = {
			// Here, inside the dialog's own window, the field exists once this runs.
			LaunchedEffect(Unit) { focus.requestFocus() }
			Column {
				EditField(
					value = text,
					onValueChange = { new -> if (new.text.length <= MaxDigits && new.text.all { it in '0'..'9' }) text = new },
					label = title,
					tag = "edit_number",
					keyboardType = KeyboardType.Number,
					onDone = choose,
					modifier = Modifier.focusRequester(focus),
				)
				if (other != null) TextButton(
					onClick = {
						onDismiss()
						other.second()
					},
					modifier = Modifier.padding(top = 4.dp).heightIn(min = MainTouchSize),
				) { Text(other.first, color = MaterialTheme.colorScheme.onSurface) }
			}
		},
		confirmButton = {
			TextButton(onClick = choose, enabled = number != null, modifier = Modifier.testTag("edit_number_apply")) {
				Text(stringResource(R.string.apply), color = if (number != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
			}
		},
		dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = MaterialTheme.colorScheme.onSurface) } },
		containerColor = MaterialTheme.colorScheme.surface,
	)
}

private const val MaxDigits = 7

/** A name on the left with its value on the right, the whole row to press. */
@Composable
internal fun ValueRow(@DrawableRes icon: Int, name: String, value: String, tag: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
	val colors = MaterialTheme.colorScheme
	Row(
		modifier
			.fillMaxWidth()
			.focusRing(RowShape)
			.clip(RowShape)
			.then(if (onClick != null) Modifier.combinedClickable(role = Role.Button, onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
			.heightIn(min = if (onClick != null) 36.dp else 28.dp)
			.testTag(tag),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(painterResource(icon), null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
		Text(name, fontSize = 14.sp, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
		Text(value, fontSize = 14.sp, color = colors.onSurface)
	}
}

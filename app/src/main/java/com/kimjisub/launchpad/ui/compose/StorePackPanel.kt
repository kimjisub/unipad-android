package com.kimjisub.launchpad.ui.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.Background1
import com.kimjisub.launchpad.ui.theme.Orange

/** Where a Store pack stands, shown at the bottom of its card. */
sealed interface StorePackStatus {
	data object NotDownloaded : StorePackStatus

	/** [percent] and [fraction] are null while the size is unknown; [received] and [total] are MB figures as shown. */
	data class Downloading(val percent: Int?, val fraction: Float?, val received: String, val total: String?) : StorePackStatus

	/** Received in full and being unpacked: the size no longer moves. */
	data object Unpacking : StorePackStatus

	/** [canPlay] is false while the app does not yet know where the pack was saved. */
	data class Downloaded(val canPlay: Boolean) : StorePackStatus

	data object Failed : StorePackStatus
}

class StorePackActions(
	val onDownload: () -> Unit,
	val onPlayNow: () -> Unit,
	val onMyPacks: () -> Unit,
	val onOpenFile: () -> Unit,
	val onYoutube: () -> Unit,
)

private val CardText = Color(0xFF1A1A1A)
private val CardSubtext = Color(0xFF555B66)
private val DownloadBlue = Color(0xFF4283E6)
private val DoneGreen = Color(0xFF2E7D32)
private val FailRed = Color(0xFFC62828)
private val BarFill = Color(0xFFB4C8EC)
private val BarTrack = Color(0xFFE6EDF8)
private val MinTouch = 48.dp

/**
 * The Store's pack card. The next action (download, play now, try again, or the progress bar in
 * its place) and how the pack stands stay at the bottom where they can always be seen; the details
 * scroll above them. With large text the status moves to the top and the second action to the end
 * of the scroll; on a tablet the card is only as tall as its content, so the action sits right below
 * the details, and on a short phone the details close up so that all of it fits without scrolling.
 * [guideStep] draws the first-play guide's steps on top while the guide brought the player here.
 */
@Composable
fun StorePackPanelContent(
	title: String,
	subtitle: String,
	downloadCount: String,
	isLED: Boolean,
	isAutoPlay: Boolean,
	status: StorePackStatus,
	guideStep: FirstPlayStep?,
	actions: StorePackActions,
	modifier: Modifier = Modifier,
) {
	val tablet = isTabletScreen()
	val largeText = isLargeText()
	val scroll = rememberScrollState()
	// With large text the result is at the top, where a reader who scrolled down meanwhile would miss it.
	val settled = status is StorePackStatus.Downloaded || status is StorePackStatus.Failed
	LaunchedEffect(settled) { if (settled) scroll.scrollTo(0) }
	ProvideTabletScale {
		Surface(
			modifier = modifier.then(if (tablet) Modifier.fillMaxWidth() else Modifier.fillMaxSize()),
			shape = RoundedCornerShape(8.dp),
			color = Color.White,
		) {
			BoxWithConstraints {
				val spacing = if (maxHeight < SHORT_CARD) CardSpacing.Short else CardSpacing.Regular
				Column(Modifier.padding(horizontal = 16.dp, vertical = spacing.edge)) {
					BoxWithConstraints(Modifier.weight(1f, fill = !tablet)) {
						Column(
							modifier = Modifier
								.verticalScroll(scroll)
								.heightIn(min = if (tablet) 0.dp else maxHeight),
							verticalArrangement = Arrangement.SpaceBetween,
						) {
							Column {
								if (largeText) StatusLine(status, spacing, Modifier.padding(bottom = spacing.gap))
								if (guideStep != null) {
									FirstPlayStepRail(guideStep, StepRailColors.OnLight, Modifier.fillMaxWidth())
									Spacer(Modifier.height(spacing.gap))
								}
								PackDetails(title, subtitle, downloadCount, isLED, isAutoPlay, largeText, spacing, actions.onYoutube)
							}
							if (largeText) Column(Modifier.padding(top = spacing.beforeStatus)) { SecondaryAction(status, actions) }
						}
					}
					if (!largeText) StatusLine(status, spacing, Modifier.padding(top = spacing.beforeStatus))
					Spacer(Modifier.height(spacing.beforeAction))
					PrimaryAction(status, actions)
					if (!largeText) SecondaryAction(status, actions)
				}
			}
		}
	}
}

@Composable
private fun isLargeText() = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE

/** From this text size the card scrolls, with the result on top and the next action pinned. */
private const val LARGE_TEXT_SCALE = 1.5f

/** A card shorter than this (a phone about 360 dp tall) uses [CardSpacing.Short]. */
private val SHORT_CARD = 340.dp

/** The card's vertical spacing; [tightLines] also takes the spare room out of single lines of text. */
private enum class CardSpacing(
	val edge: Dp,
	val gap: Dp,
	val beforeStatus: Dp,
	val beforeAction: Dp,
	val countPadding: PaddingValues,
	private val tightLines: Boolean,
) {
	Regular(16.dp, gap = 10.dp, beforeStatus = 12.dp, beforeAction = 8.dp, PaddingValues(12.dp, 8.dp), tightLines = false),
	Short(12.dp, gap = 6.dp, beforeStatus = 6.dp, beforeAction = 6.dp, PaddingValues(8.dp, 4.dp), tightLines = true);

	val line: TextUnit get() = if (tightLines) 1.25.em else TextUnit.Unspecified
	val letters: TextUnit get() = if (tightLines) 0.sp else TextUnit.Unspecified
}

@Composable
private fun PackDetails(
	title: String,
	subtitle: String,
	downloadCount: String,
	isLED: Boolean,
	isAutoPlay: Boolean,
	largeText: Boolean,
	spacing: CardSpacing,
	onYoutube: () -> Unit,
) {
	// A long title scrolls by on one line; with large text it wraps instead, so it can be read without waiting.
	Text(
		text = title,
		fontSize = 16.sp,
		lineHeight = spacing.line,
		fontWeight = FontWeight.Bold,
		maxLines = if (largeText) Int.MAX_VALUE else 1,
		overflow = TextOverflow.Clip,
		color = CardText,
		modifier = Modifier.fillMaxWidth().then(if (largeText) Modifier else Modifier.basicMarquee()),
	)

	// Store entries carry only their download address, no website.
	Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		Text(
			text = subtitle,
			fontSize = 12.sp,
			lineHeight = spacing.line,
			maxLines = if (largeText) Int.MAX_VALUE else 1,
			overflow = TextOverflow.Clip,
			color = Color(0xFF666666),
			modifier = Modifier.weight(1f).then(if (largeText) Modifier else Modifier.basicMarquee()),
		)
		IconButton(onClick = onYoutube, modifier = Modifier.size(32.dp)) {
			Icon(painterResource(R.drawable.ic_youtube_24dp), contentDescription = stringResource(R.string.cd_youtube), tint = Color(0xFF555555))
		}
	}

	Spacer(Modifier.height(spacing.gap))
	FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
		FeatureBadge(label = stringResource(R.string.led).uppercase(), enabled = isLED, line = spacing.line)
		FeatureBadge(label = stringResource(R.string.autoPlay).uppercase(), enabled = isAutoPlay, line = spacing.line)
	}
	Spacer(Modifier.height(spacing.gap))

	Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(4.dp), color = Color(0xFFF2F2F2)) {
		FlowRow(
			modifier = Modifier.padding(spacing.countPadding),
			horizontalArrangement = Arrangement.SpaceBetween,
			itemVerticalAlignment = Alignment.CenterVertically,
		) {
			Text(text = stringResource(R.string.SPP_downloadCount), fontSize = 12.sp, lineHeight = spacing.line, letterSpacing = spacing.letters, color = Color(0xFF6B6B6B))
			Text(text = downloadCount, fontSize = 14.sp, lineHeight = spacing.line, letterSpacing = spacing.letters, fontWeight = FontWeight.Bold, color = CardText)
		}
	}
}

/** "Downloaded" or "Couldn't download" with its reason; nothing for the other states. */
@Composable
private fun StatusLine(status: StorePackStatus, spacing: CardSpacing, modifier: Modifier = Modifier) {
	// Large text needs the width more than the mark does: "Downloaded" must not break inside the word.
	val largeText = isLargeText()
	val mark = textSized(if (largeText) 14.sp else 18.sp)
	val gap = if (largeText) 4.dp else 6.dp
	when (status) {
		is StorePackStatus.Downloaded -> Row(modifier, verticalAlignment = Alignment.CenterVertically) {
			Icon(Icons.Filled.Check, contentDescription = null, tint = DoneGreen, modifier = Modifier.size(mark))
			Spacer(Modifier.width(gap))
			WholeWordText(stringResource(R.string.store_done_label), color = DoneGreen, fontSize = 14.sp, lineHeight = spacing.line, letterSpacing = spacing.letters, fontWeight = FontWeight.Bold)
		}
		StorePackStatus.Failed -> Row(modifier) {
			Icon(
				Icons.Outlined.ErrorOutline,
				contentDescription = null,
				tint = FailRed,
				modifier = Modifier.padding(top = 1.dp).size(mark),
			)
			Spacer(Modifier.width(gap))
			Column {
				WholeWordText(stringResource(R.string.store_fail_title), color = FailRed, fontSize = 14.sp, lineHeight = spacing.line, letterSpacing = spacing.letters, fontWeight = FontWeight.Bold)
				Text(stringResource(R.string.store_fail_body), color = CardSubtext, fontSize = 12.sp, lineHeight = 1.4.em)
			}
		}
		else -> Unit
	}
}

@Composable
private fun PrimaryAction(status: StorePackStatus, actions: StorePackActions) {
	when (status) {
		StorePackStatus.NotDownloaded -> FilledAction(stringResource(R.string.download), DownloadBlue, Color.White, null, actions.onDownload)
		is StorePackStatus.Downloading -> ProgressBar(
			fraction = status.fraction,
			label = status.percent?.let { stringResource(R.string.store_download_progress, it) }
				?: stringResource(R.string.store_download_progress_unknown),
		)
		StorePackStatus.Unpacking -> ProgressBar(fraction = null, label = stringResource(R.string.importing))
		is StorePackStatus.Downloaded -> if (status.canPlay) {
			FilledAction(stringResource(R.string.importPlayNow), Orange, Background1, Icons.Filled.PlayArrow, actions.onPlayNow)
		}
		StorePackStatus.Failed -> FilledAction(stringResource(R.string.store_fail_retry), DownloadBlue, Color.White, null, actions.onDownload)
	}
}

@Composable
private fun SecondaryAction(status: StorePackStatus, actions: StorePackActions) {
	when (status) {
		is StorePackStatus.Downloading -> DownloadingNote(sizeText(status))
		StorePackStatus.Unpacking -> DownloadingNote(null)
		is StorePackStatus.Downloaded -> TextAction(stringResource(R.string.store_done_list), null, actions.onMyPacks)
		StorePackStatus.Failed -> TextAction(stringResource(R.string.store_fail_file), Icons.Outlined.Description, actions.onOpenFile)
		StorePackStatus.NotDownloaded -> Unit
	}
}

@Composable
private fun sizeText(status: StorePackStatus.Downloading): String =
	if (status.total != null) stringResource(R.string.download_size_format, status.received, status.total) else "${status.received} MB"

/** The amount received, then that leaving the screen would stop the download (it already cannot be left). */
@Composable
private fun DownloadingNote(size: String?) {
	val stay = stringResource(R.string.store_download_stay)
	Text(
		text = if (size != null) "$size · $stay" else stay,
		fontSize = 12.sp,
		lineHeight = 1.4.em,
		color = CardSubtext,
		modifier = Modifier.padding(top = 6.dp).testTag("store_download_note"),
	)
}

/** The bar takes the download button's place, so the next action never jumps when the download ends. */
@Composable
private fun ProgressBar(fraction: Float?, label: String) {
	Box(
		modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch).clip(RoundedCornerShape(8.dp)),
		contentAlignment = Alignment.Center,
	) {
		val bar = Modifier.matchParentSize().testTag("store_download_progress")
		if (fraction == null) {
			LinearProgressIndicator(modifier = bar, color = BarFill, trackColor = BarTrack, strokeCap = StrokeCap.Butt, gapSize = 0.dp)
		} else {
			val animated by animateFloatAsState(targetValue = fraction, animationSpec = tween(300), label = "downloadProgress")
			LinearProgressIndicator(
				progress = { animated },
				modifier = bar,
				color = BarFill,
				trackColor = BarTrack,
				strokeCap = StrokeCap.Butt,
				gapSize = 0.dp,
				drawStopIndicator = {},
			)
		}
		Box(Modifier.padding(horizontal = if (isLargeText()) 4.dp else 12.dp, vertical = 8.dp)) {
			WholeWordText(
				text = label,
				color = CardText,
				fontSize = 15.sp,
				fontWeight = FontWeight.Bold,
				textAlign = TextAlign.Center,
				modifier = Modifier.testTag("store_download_status"),
			)
		}
	}
}

/** Text that wraps between words only: where its longest word is wider than the room, it is drawn just small enough to fit. */
@Composable
private fun WholeWordText(
	text: String,
	color: Color,
	fontSize: TextUnit,
	modifier: Modifier = Modifier,
	lineHeight: TextUnit = TextUnit.Unspecified,
	letterSpacing: TextUnit = TextUnit.Unspecified,
	fontWeight: FontWeight? = null,
	textAlign: TextAlign? = null,
) {
	val style = LocalTextStyle.current.merge(
		color = color,
		fontSize = fontSize,
		lineHeight = lineHeight,
		letterSpacing = letterSpacing,
		fontWeight = fontWeight,
		textAlign = textAlign ?: TextAlign.Unspecified,
	)
	val measurer = rememberTextMeasurer()
	// These languages normally wrap within unspaced text; keep their existing line-breaking rules.
	val preserveWords = LocalConfiguration.current.locales[0].language !in setOf("ja", "zh", "th", "my")
	BoxWithConstraints {
		// Text is not drawn smaller in exact proportion to its size, so it is measured again a step down until it fits.
		val fitted = remember(text, style, constraints.maxWidth, LocalDensity.current, preserveWords) {
			var candidate = style
			fun splitsWord(): Boolean {
				if (!preserveWords) return measurer.measure(text, candidate).multiParagraph.minIntrinsicWidth > constraints.maxWidth
				val layout = measurer.measure(text, candidate, constraints = Constraints(maxWidth = constraints.maxWidth))
				return (0 until layout.lineCount - 1).any { line ->
					val end = layout.getLineEnd(line)
					end > 0 && !text[end - 1].isWhitespace() && text[end - 1] != '-'
				}
			}
			// Intrinsic width allows a break after a hyphen that Android 16's real layout may refuse.
			while (candidate.fontSize > MIN_WHOLE_WORD_SIZE && splitsWord()) {
				candidate = candidate.copy(fontSize = candidate.fontSize * WHOLE_WORD_STEP)
			}
			candidate
		}
		Text(text = text, style = fitted, modifier = modifier)
	}
}

private val MIN_WHOLE_WORD_SIZE = 9.sp
private const val WHOLE_WORD_STEP = 0.95f

@Composable
private fun FilledAction(label: String, container: Color, content: Color, icon: ImageVector?, onClick: () -> Unit) {
	Button(
		onClick = onClick,
		modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch).focusRing(),
		shape = RoundedCornerShape(8.dp),
		colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
		// Large text needs the button's own side padding to stay on one line.
		contentPadding = if (isLargeText()) PaddingValues(4.dp, 8.dp) else ButtonDefaults.ContentPadding,
	) {
		if (icon != null) {
			Icon(icon, contentDescription = null, modifier = Modifier.size(textSized(18.sp)))
			Spacer(Modifier.width(if (isLargeText()) 2.dp else 6.dp))
		}
		WholeWordText(text = label, color = content, fontSize = 15.sp, lineHeight = 1.25.em, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
	}
}

@Composable
private fun TextAction(label: String, icon: ImageVector?, onClick: () -> Unit) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.heightIn(min = MinTouch)
			.focusRing()
			.clickable(role = Role.Button, onClick = onClick)
			.padding(horizontal = 8.dp, vertical = 6.dp),
		horizontalArrangement = Arrangement.Center,
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (icon != null) {
			Icon(icon, contentDescription = null, tint = CardSubtext, modifier = Modifier.size(textSized(16.sp)))
			Spacer(Modifier.width(6.dp))
		}
		Text(text = label, fontSize = 13.sp, lineHeight = 1.25.em, color = Color(0xFF333333), textAlign = TextAlign.Center)
	}
}

@Composable
private fun FeatureBadge(label: String, enabled: Boolean, line: TextUnit) {
	val bgColor = if (enabled) Color(0xFFE8F5E9) else Color(0xFFFCE4EC)
	val dotColor = if (enabled) Color(0xFF4CAF50) else Color(0xFFE91E63)
	val textColor = if (enabled) Color(0xFF388E3C) else Color(0xFFC2185B)

	Surface(
		shape = RoundedCornerShape(4.dp),
		color = bgColor,
	) {
		Row(
			modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Box(
				modifier = Modifier
					.size(6.dp)
					.clip(CircleShape)
					.background(dotColor),
			)
			Spacer(Modifier.width(4.dp))
			Text(
				text = label,
				fontSize = 10.sp,
				lineHeight = line,
				fontWeight = FontWeight.Medium,
				color = textColor,
			)
		}
	}
}

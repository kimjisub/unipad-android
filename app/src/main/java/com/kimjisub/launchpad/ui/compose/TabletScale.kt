package com.kimjisub.launchpad.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

private const val TABLET_SCALE = 1.25f
private const val TABLET_MIN_WIDTH_DP = 600

/** A screen whose shorter side is a tablet's: the first-play guide is drawn larger there. */
@Composable
fun isTabletScreen(): Boolean = LocalConfiguration.current.smallestScreenWidthDp >= TABLET_MIN_WIDTH_DP

/** Draws [content] a quarter larger on a tablet, as the empty pack list does; text keeps the reader's own size setting on top. */
@Composable
fun ProvideTabletScale(content: @Composable () -> Unit) {
	val base = LocalDensity.current
	val scale = if (isTabletScreen()) TABLET_SCALE else 1f
	CompositionLocalProvider(LocalDensity provides Density(base.density * scale, base.fontScale), content = content)
}

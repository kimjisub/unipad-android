package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.*

/** The pack stays here until its next action is chosen; no diagnostic is displayed. */
@Composable
fun PackFailureContent(title: Int, cannotOpen: Boolean, onList: () -> Unit, onRetry: () -> Unit, onDelete: () -> Unit) {
	Box(Modifier.fillMaxSize().background(Background1).safeDrawingPadding(), contentAlignment = Alignment.Center) {
		Column(
			Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.spacedBy(16.dp),
		) {
			Icon(Icons.Default.Error, null, tint = Red, modifier = Modifier.size(48.dp))
			Text(stringResource(title), color = White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
				textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
			FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
				PackProblemAction(if (cannotOpen) R.string.pack_problem_list else R.string.pack_problem_open_again, true,
					if (cannotOpen) onList else onRetry, "pack_problem_primary")
				PackProblemAction(if (cannotOpen) R.string.delete else R.string.pack_problem_list, false,
					if (cannotOpen) onDelete else onList, "pack_problem_secondary")
			}
		}
	}
}

@Composable
fun PackProblemAction(
	label: Int, primary: Boolean, onClick: () -> Unit, tag: String, modifier: Modifier = Modifier,
	backgroundColor: Color = if (primary) BrandOrange else Background2,
	contentColor: Color = if (primary) OnBrandOrange else White,
) {
	Box(
		modifier.heightIn(min = 48.dp).background(backgroundColor, RoundedCornerShape(8.dp))
			.focusRing(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick)
			.testTag(tag).semantics { testTagsAsResourceId = true }.padding(horizontal = 20.dp, vertical = 12.dp),
		contentAlignment = Alignment.Center,
	) {
		Text(stringResource(label), color = contentColor, fontSize = 14.sp, fontWeight = FontWeight.Medium)
	}
}

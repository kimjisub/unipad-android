package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.Gray1

/** The Store's list is still on its way. */
@Composable
fun StoreListLoading(modifier: Modifier = Modifier) {
	Box(modifier.fillMaxSize().testTag("store_list_loading"), contentAlignment = Alignment.Center) {
		CircularProgressIndicator(color = Gray1)
	}
}

/**
 * The Store's list did not arrive: a title that does not guess the cause, what to check, trying
 * again, and opening a pack file instead. With large text it scrolls.
 */
@Composable
fun StoreListFailure(onRetry: () -> Unit, onOpenFile: () -> Unit, modifier: Modifier = Modifier) {
	BoxWithConstraints(modifier.fillMaxSize().testTag("store_list_failure")) {
		Column(
			modifier = Modifier
				.verticalScroll(rememberScrollState())
				.fillMaxWidth()
				.heightIn(min = maxHeight)
				.padding(horizontal = 24.dp, vertical = 16.dp),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.Center,
		) {
			Icon(Icons.Outlined.WifiOff, contentDescription = null, tint = Gray1, modifier = Modifier.size(40.dp))
			Spacer(Modifier.height(12.dp))
			Text(
				text = stringResource(R.string.store_listfail_title),
				color = Color.White,
				fontSize = 16.sp,
				fontWeight = FontWeight.Bold,
				textAlign = TextAlign.Center,
				modifier = Modifier.semantics { heading() },
			)
			Spacer(Modifier.height(4.dp))
			Text(
				text = stringResource(R.string.store_listfail_body),
				color = Gray1,
				fontSize = 13.sp,
				lineHeight = 1.4.em,
				textAlign = TextAlign.Center,
			)
			Spacer(Modifier.height(16.dp))
			Button(
				onClick = onRetry,
				modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 120.dp).focusRing(),
				shape = RoundedCornerShape(8.dp),
				colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4283E6), contentColor = Color.White),
			) {
				Text(stringResource(R.string.store_listfail_retry), fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
			}
			Spacer(Modifier.height(4.dp))
			Row(
				modifier = Modifier
					.heightIn(min = 48.dp)
					.focusRing()
					.clickable(role = Role.Button, onClick = onOpenFile)
					.padding(horizontal = 12.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Icon(Icons.Outlined.Description, contentDescription = null, tint = Color.White, modifier = Modifier.size(textSized(16.sp)))
				Spacer(Modifier.size(6.dp))
				Text(stringResource(R.string.store_fail_file), color = Color.White, fontSize = 13.sp)
			}
		}
	}
}

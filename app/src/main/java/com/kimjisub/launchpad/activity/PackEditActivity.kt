package com.kimjisub.launchpad.activity

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.tool.tryLaunch
import com.kimjisub.launchpad.ui.compose.configureSearchWindowInsets
import com.kimjisub.launchpad.ui.compose.edit.PackEditScreen
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import com.kimjisub.launchpad.viewmodel.PackEditViewModel
import com.kimjisub.launchpad.viewmodel.PackEditViewModel.Message
import kotlinx.coroutines.launch
import java.io.File

/** Edits the pack in the folder [EXTRA_PATH]. The pack changes only when the person saves. */
class PackEditActivity : BaseActivity() {
	companion object {
		const val EXTRA_PATH = "path"

		/** Ogg files are named `application/ogg` by some providers, and unknown sounds a plain stream. */
		private val SOUND_TYPES = arrayOf("audio/*", "application/ogg", "application/octet-stream")

		fun intent(context: Context, path: String): Intent = Intent(context, PackEditActivity::class.java).putExtra(EXTRA_PATH, path)
	}

	private lateinit var vm: PackEditViewModel

	private val soundPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
		if (::vm.isInitialized) vm.addSounds(uris.map(::source))
	}

	private val replacementPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
		if (::vm.isInitialized) vm.structure.replaceSound(uri?.let(::source))
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		val path = intent.getStringExtra(EXTRA_PATH)
		if (path == null) {
			finish()
			return
		}
		configureSearchWindowInsets(window)
		hideNavigationBar()
		vm = ViewModelProvider(this, PackEditViewModel.Factory(applicationContext, File(path)))[PackEditViewModel::class.java]
		setContent {
			UniPadTheme {
				BackHandler { back() }
				PackEditScreen(vm, onBack = ::back, onClose = ::finish, onPickSounds = ::pickSounds, onPickReplacement = ::pickReplacement)
			}
		}
		lifecycleScope.launch {
			repeatOnLifecycle(Lifecycle.State.STARTED) {
				vm.messages.collect { Toast.makeText(this@PackEditActivity, text(it), Toast.LENGTH_LONG).show() }
			}
		}
	}

	/** Editing takes the whole window; a swipe from the edge shows the system's buttons for a moment. */
	private fun hideNavigationBar() {
		val controller = WindowCompat.getInsetsController(window, window.decorView)
		controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
		controller.hide(WindowInsetsCompat.Type.navigationBars())
	}

	/** The sound picker, a dialog and the keyboard can bring the bar back. */
	override fun onWindowFocusChanged(hasFocus: Boolean) {
		super.onWindowFocusChanged(hasFocus)
		if (hasFocus) hideNavigationBar()
	}

	override fun onStart() {
		super.onStart()
		if (::vm.isInitialized) vm.shown()
	}

	override fun onStop() {
		if (::vm.isInitialized) vm.hidden()
		super.onStop()
	}

	private fun back() {
		if (vm.leave()) finish()
	}

	private fun pickSounds() {
		vm.pickerOpened()
		if (!soundPicker.tryLaunch(SOUND_TYPES)) Toast.makeText(this, R.string.picker_unavailable, Toast.LENGTH_LONG).show()
	}

	private fun pickReplacement() {
		vm.structure.replacementPickerOpened()
		if (!replacementPicker.tryLaunch(SOUND_TYPES)) Toast.makeText(this, R.string.picker_unavailable, Toast.LENGTH_LONG).show()
	}

	private fun source(uri: Uri) = PackEditViewModel.SoundSource(
		name = { displayName(uri) ?: uri.lastPathSegment.orEmpty() },
		open = { contentResolver.openInputStream(uri) },
	)

	private fun displayName(uri: Uri): String? = try {
		contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
	} catch (e: RuntimeException) {
		Log.err("The sound's name could not be read", e)
		null
	}

	private fun text(message: Message): Int = when (message) {
		Message.SAVED -> R.string.pack_edit_saved
		Message.READ_ONLY -> R.string.pack_edit_read_only
		Message.NO_SPACE, Message.SOUND_NO_SPACE -> R.string.pack_edit_no_space
		Message.CHANGED_OUTSIDE -> R.string.pack_edit_changed_outside
		Message.SAVE_FAILED -> R.string.pack_edit_save_failed
		Message.SOUND_UNREADABLE -> R.string.import_cannot_open
	}
}

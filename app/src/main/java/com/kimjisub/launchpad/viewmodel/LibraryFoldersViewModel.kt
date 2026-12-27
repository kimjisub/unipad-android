package com.kimjisub.launchpad.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.kimjisub.launchpad.folders.FolderNames
import com.kimjisub.launchpad.folders.Organization
import com.kimjisub.launchpad.folders.PackFolder
import com.kimjisub.launchpad.folders.PackFolderStore
import com.kimjisub.launchpad.folders.PackFolderStore.Outcome
import com.kimjisub.launchpad.folders.PackInstall
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The library's folders as one screen shows them: which list is open, the packs being picked, the open
 * dialog with what was typed or chosen in it, and the notice under the list. What is in which folder
 * is read from [store] only; packs are named by their path.
 */
class LibraryFoldersViewModel(
	private val store: PackFolderStore,
	private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

	/** The list that is open. */
	sealed interface Place {
		/** The folders themselves. */
		data object Overview : Place
		data object All : Place
		data object Unfiled : Place
		data class Folder(val id: String) : Place
	}

	/**
	 * Packs being picked, each as it was when it was picked. [into] is the folder picking started from
	 * when that folder was empty: it is offered as the destination and shown again afterwards.
	 */
	data class Picking(val packs: Map<String, PackInstall> = emptyMap(), val into: String? = null)

	/** Where packs are to go; a null [folderId] takes them out of their folder. */
	data class Destination(val folderId: String?)

	sealed interface Dialog {
		/** [folder] is null for a new folder; [thenMove] is the move the new folder is made for. */
		data class Name(val folder: PackFolder?, val text: String, val taken: Boolean = false, val thenMove: Move? = null) : Dialog
		data class FolderMenu(val folder: PackFolder) : Dialog
		data class PackMenu(val path: String, val title: String) : Dialog
		/** [title] names the pack when it is only one and was not picked from a list. */
		data class Move(val packs: List<PackInstall>, val title: String?, val to: Destination?) : Dialog
		data class Delete(val folder: PackFolder, val members: List<PackInstall>, val count: Int) : Dialog
		/** [retry] does the same again; closing goes back to [back] with everything still in it. */
		class WriteFailed(val back: Dialog?, val isUndo: Boolean, val retry: () -> Unit) : Dialog
		data object Unreadable : Dialog
		data class ListChanged(val picking: Boolean) : Dialog
	}

	/** The line under the list. Those with an [undo] offer it for [NOTICE_MS] and only while this list stays open. */
	sealed interface Notice {
		val undo: PackFolderStore.Undo? get() = null

		class Moved(val count: Int, val folder: String?, override val undo: PackFolderStore.Undo) : Notice
		class Deleted(val count: Int, override val undo: PackFolderStore.Undo) : Notice
		class Restored(val restored: Int, val kept: Int) : Notice
		class Imported(val path: String, val title: String) : Notice
		/** Stays until the person answers it or opens another list, also over a restart: these packs lost their folder. */
		data class Unverified(val count: Int) : Notice
	}

	/** Null until the record has been read, and while it cannot be. */
	var organization by mutableStateOf<Organization?>(null)
		private set
	var unreadable by mutableStateOf(false)
		private set
	var place by mutableStateOf<Place>(Place.All)
		private set
	var picking by mutableStateOf<Picking?>(null)
		private set
	var dialog by mutableStateOf<Dialog?>(null)
		private set
	// Those that go away by themselves. One of them only covers the question about lost folders for its time.
	private var passing by mutableStateOf<Notice?>(null)
	val notice: Notice? get() = passing ?: lostFolders().size.takeIf { it > 0 }?.let(Notice::Unverified)

	/** The packs the library lists now. */
	private var present by mutableStateOf<Set<String>>(emptySet())

	// Answered on this screen, whether or not that could be written.
	private var answered by mutableStateOf<Set<String>>(emptySet())

	// Back from All packs returns to the folders only once another list was open; at the start it leaves the app.
	private var wentAround by mutableStateOf(false)
	private var busy = false
	private var noticeTimer: Job? = null

	/** Told when another list is opened. */
	var onPlaceChange: () -> Unit = {}

	/** Told when picking starts, which leaves no pack chosen. */
	var onPickingStart: () -> Unit = {}

	/** Told when the library should be read again because it is not what was shown. */
	var onStale: () -> Unit = {}

	/** Whether the open list is packs to choose and play, which is all a controller may act on. */
	val browsing: Boolean get() = picking == null && place != Place.Overview
	/** Whether Back stays in the library; the header shows its arrow exactly then. */
	val canGoBack: Boolean get() = picking != null || place is Place.Folder || place == Place.Unfiled || place == Place.All && wentAround
	val currentFolder: PackFolder? get() = (place as? Place.Folder)?.let { organization?.folder(it.id) }
	val hasFolders: Boolean get() = organization?.folders?.isNotEmpty() == true

	init {
		viewModelScope.launch { store.state.collect(::show) }
	}

	// Reading

	/** Registers the packs just read from the storage. For an IO thread. */
	fun register(paths: List<String>) = store.sync(paths)

	/** The library now shows [paths], which [register] has seen. */
	fun onLibraryRead(paths: List<String>) {
		present = paths.toSet()
		show(store.state.value)
	}

	/** The packs listed now that lost their folder, until the person has answered. */
	private fun lostFolders() = organization?.installs.orEmpty().filter { it.lostFolder && it.path in present && it.id !in answered }

	private fun show(state: PackFolderStore.State) {
		when (state) {
			PackFolderStore.State.Loading -> return
			PackFolderStore.State.Unreadable -> {
				unreadable = true
				organization = null
				// Listing, playing and deleting packs works without folders; everything else has nothing to show.
				val needsFolders = place != Place.All || picking != null || dialog != null && dialog !is Dialog.PackMenu
				if (needsFolders) dialog = Dialog.Unreadable
			}
			is PackFolderStore.State.Ready -> {
				unreadable = false
				organization = state.organization
				if (dialog == Dialog.Unreadable) dialog = null
				// The open folder was deleted elsewhere. An open dialog or choice finds that out by itself.
				if (place is Place.Folder && currentFolder == null && dialog == null && !busy) goTo(Place.Overview)
			}
		}
	}

	fun folderOf(path: String): PackFolder? = organization?.let { now -> now.folder(now.installAt(path)?.folderId) }

	/** Whether the open list has the pack at [path]. While folders are unreadable only All packs has any. */
	fun shows(path: String): Boolean = when (val place = place) {
		Place.All -> true
		Place.Overview -> false
		Place.Unfiled -> organization != null && folderOf(path) == null
		is Place.Folder -> folderOf(path)?.id == place.id
	}

	val countAll: Int get() = present.size

	/** How many of the packs listed now are in the folder [id], or unfiled when it is null. */
	fun count(id: String?): Int = present.count { organization?.installAt(it)?.folderId == id }

	/** Reads the record again after it could not be read. */
	fun readAgain() {
		if (busy) return
		busy = true
		viewModelScope.launch {
			val paths = present
			withContext(io) { store.sync(paths) }
			busy = false
			onLibraryRead(paths.toList())
			if (unreadable) dialog = Dialog.Unreadable
		}
	}

	// Going around

	/** The person opens [place], which also answers the question about lost folders when they could see it. */
	fun open(place: Place) {
		if (notice is Notice.Unverified) {
			val seen = lostFolders()
			answered = answered + seen.map { it.id }
			viewModelScope.launch(io) { store.answered(seen) }
		}
		goTo(place)
	}

	private fun goTo(place: Place) {
		if (this.place != Place.All || place != Place.All) wentAround = true
		picking = null
		dismissNotice()
		if (this.place != place) {
			this.place = place
			onPlaceChange()
		}
		if (unreadable && place != Place.All) dialog = Dialog.Unreadable
	}

	/** Opens the list [saved] by an earlier screen, once there is an organization to find it in. */
	fun restore(saved: String?) {
		place = when {
			saved == null || saved == "all" -> Place.All
			saved == "overview" -> Place.Overview
			saved == "unfiled" -> Place.Unfiled
			else -> Place.Folder(saved.removePrefix("folder:"))
		}
	}

	fun saved(): String = when (val place = place) {
		Place.All -> "all"
		Place.Overview -> "overview"
		Place.Unfiled -> "unfiled"
		is Place.Folder -> "folder:${place.id}"
	}

	fun back() {
		if (picking != null) stopPicking() else if (canGoBack) open(Place.Overview)
	}

	/** The screen is left: an undo does not wait for the person to come back. */
	fun leave() {
		if (notice?.undo != null) dismissNotice()
		if ((dialog as? Dialog.WriteFailed)?.isUndo == true) dialog = null
	}

	// Notices

	private fun post(next: Notice) {
		noticeTimer?.cancel()
		passing = next
		noticeTimer = viewModelScope.launch {
			delay(NOTICE_MS)
			passing = null
		}
	}

	fun dismissNotice() {
		noticeTimer?.cancel()
		passing = null
	}

	/** A pack has just been imported: it is unfiled, so a folder's list would not show it. */
	fun showImported(path: String, title: String) {
		if (organization == null) return
		if (!shows(path)) goTo(Place.Unfiled)
		picking = null
		post(Notice.Imported(path, title))
	}

	/** Makes sure the pack at [path] is in the open list. */
	fun reveal(path: String) {
		if (picking != null || !shows(path)) goTo(Place.All)
	}

	// Picking packs

	fun startPicking(path: String? = null) {
		val now = organization ?: return
		dialog = null
		picking = Picking(listOfNotNull(path?.let(now::installAt)).associateBy { it.path })
		onPickingStart()
	}

	/** Picks packs for the empty folder that is open, from all packs. */
	fun startPickingInto(folder: PackFolder) {
		goTo(Place.All)
		picking = Picking(into = folder.id)
	}

	fun togglePick(path: String) {
		val current = picking ?: return
		val packs = if (path in current.packs) current.packs - path
		else current.packs + (path to (organization?.installAt(path) ?: return))
		picking = current.copy(packs = packs)
	}

	fun stopPicking() {
		val into = picking?.into
		picking = null
		if (into != null) goTo(if (organization?.folder(into) != null) Place.Folder(into) else Place.Overview)
	}

	fun movePicked() {
		val current = picking ?: return
		if (current.packs.isEmpty()) return
		val into = current.into?.takeIf { organization?.folder(it) != null }
		dialog = Dialog.Move(current.packs.values.toList(), title = null, to = into?.let(::Destination))
	}

	// Dialogs

	fun closeDialog() {
		val open = dialog
		dialog = when (open) {
			is Dialog.WriteFailed -> open.back
			is Dialog.Name -> open.thenMove
			else -> null
		}
		// Without folders to show, only All packs is left.
		if (open == Dialog.Unreadable && unreadable) goTo(Place.All)
		if (open is Dialog.ListChanged) {
			if (picking != null) stopPicking()
			if (place is Place.Folder && currentFolder == null) goTo(Place.Overview)
		}
	}

	fun showPackMenu(path: String, title: String) {
		dialog = Dialog.PackMenu(path, title)
	}

	fun showFolderMenu() {
		dialog = Dialog.FolderMenu(currentFolder ?: return)
	}

	fun askNewFolder() {
		dialog = Dialog.Name(null, "", thenMove = dialog as? Dialog.Move)
	}

	fun askRename(folder: PackFolder) {
		dialog = Dialog.Name(folder, folder.name)
	}

	fun askDelete(folder: PackFolder) {
		val members = organization?.members(folder.id) ?: return
		dialog = Dialog.Delete(folder, members, count(folder.id))
	}

	fun askMove(path: String, title: String) {
		val pack = organization?.installAt(path) ?: return
		// An undo goes on being offered: this move may be cancelled.
		if (notice is Notice.Imported) dismissNotice()
		dialog = Dialog.Move(listOf(pack), title, to = null)
	}

	fun type(text: String) {
		val open = dialog as? Dialog.Name ?: return
		val kept = FolderNames.typed(text)
		// A closing keyboard hands the same text in again; the name is still taken then.
		if (kept != open.text) dialog = open.copy(text = kept, taken = false)
	}

	fun choose(destination: Destination) {
		val open = dialog as? Dialog.Move ?: return
		dialog = open.copy(to = destination)
	}

	// Changes

	fun confirmName() {
		val open = dialog as? Dialog.Name ?: return
		if (FolderNames.check(open.text) == FolderNames.Checked.Invalid(FolderNames.Problem.EMPTY)) return
		change(open, { if (open.folder == null) store.create(open.text) else store.rename(open.folder, open.text) }) { folder ->
			when {
				open.thenMove != null -> dialog = open.thenMove.copy(to = Destination(folder.id))
				open.folder == null -> {
					dialog = null
					goTo(Place.Folder(folder.id))
				}
				else -> dialog = null
			}
		}
	}

	fun confirmMove() {
		val open = dialog as? Dialog.Move ?: return
		val to = open.to ?: return
		change(open, { store.move(open.packs, to.folderId) }) { moved ->
			dialog = null
			val into = picking?.into
			picking = null
			if (into != null) goTo(if (organization?.folder(into) != null) Place.Folder(into) else Place.Overview)
			if (moved.undo != null) post(Notice.Moved(moved.count, organization?.folder(to.folderId)?.name, moved.undo))
		}
	}

	fun confirmDelete() {
		val open = dialog as? Dialog.Delete ?: return
		change(open, { store.delete(open.folder, open.members) }) { undo ->
			dialog = null
			goTo(Place.Unfiled)
			post(Notice.Deleted(open.count, undo))
		}
	}

	fun undo() {
		val undo = notice?.undo ?: return
		if (busy) return
		dismissNotice()
		change(null, { store.undo(undo) }, isUndo = true) { undone ->
			dialog = null
			undone.folder?.let { goTo(Place.Folder(it.id)) }
			if (undone.restored + undone.kept > 0) post(Notice.Restored(undone.restored, undone.kept))
		}
	}

	fun retry() {
		(dialog as? Dialog.WriteFailed)?.retry?.invoke()
	}

	/** After the list turned out to have changed: shows it as it is now, with nothing chosen. */
	fun pickAgain() {
		val open = dialog as? Dialog.ListChanged ?: return
		dialog = null
		if (place is Place.Folder && currentFolder == null) goTo(Place.Overview)
		if (!open.picking) return
		if (place == Place.Overview) goTo(Place.All)
		picking = Picking(into = picking?.into?.takeIf { organization?.folder(it) != null })
		onPickingStart()
	}

	/** Runs one change of the record; one at a time, so a double press does not do it twice. */
	private fun <T> change(from: Dialog?, block: () -> Outcome<T>, isUndo: Boolean = false, done: (T) -> Unit) {
		if (busy) return
		busy = true
		viewModelScope.launch {
			val outcome = withContext(io) { block() }
			show(store.state.value)
			busy = false
			when (outcome) {
				is Outcome.Done -> done(outcome.value)
				Outcome.NameTaken -> dialog = (from as Dialog.Name).copy(taken = true)
				Outcome.Changed -> {
					dialog = Dialog.ListChanged(picking = from is Dialog.Move)
					// However the dialog is left, the next choice is made from the list as it is.
					onStale()
				}
				Outcome.WriteFailed -> dialog = Dialog.WriteFailed(from, isUndo) { change(from, block, isUndo, done) }
				Outcome.Unreadable -> dialog = Dialog.Unreadable
			}
		}
	}

	companion object {
		/** How long a move or a folder deletion can be taken back. */
		const val NOTICE_MS = 10_000L
	}

	class Factory(private val store: PackFolderStore) : ViewModelProvider.Factory {
		@Suppress("UNCHECKED_CAST")
		override fun <T : ViewModel> create(modelClass: Class<T>): T = LibraryFoldersViewModel(store) as T
	}
}

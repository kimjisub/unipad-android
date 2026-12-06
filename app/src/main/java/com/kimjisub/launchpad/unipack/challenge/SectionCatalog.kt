package com.kimjisub.launchpad.unipack.challenge

import com.kimjisub.launchpad.unipack.UniPack
import java.io.IOException

/** A section somebody chose after checking it: where it is in the pack, its size and its content. */
data class ListedSection(
	/** Shown to the person as the section's number within its pack. */
	val number: Int,
	val chain: Int,
	val start: Int,
	val end: Int,
	val targets: Int,
	val fingerprint: SectionFingerprint,
)

/** A listed section found, unchanged, in an opened pack. */
data class FoundSection(val listing: ListedSection, val section: Section)

/**
 * The sections "Section challenge" offers. Only a listed section whose content in the opened pack
 * is exactly what was listed, and which still passes [SectionInspector], is offered; every other
 * pack shows no entry. The list holds no music and changes no pack.
 */
class SectionCatalog(private val listed: List<ListedSection>) {
	/** The first listed section of [pack]. Reads the section's sound files, so call it off the main thread. */
	fun find(pack: UniPack): FoundSection? {
		if (!pack.squareButton) return null
		return listed.firstNotNullOfOrNull { match(pack, it) }
	}

	private fun match(pack: UniPack, listing: ListedSection): FoundSection? {
		val found = matchLayout(pack, listing) ?: return null
		return try {
			found.takeIf { SectionFingerprint.sounds(pack, found.section) == listing.fingerprint.sounds }
		} catch (_: IOException) {
			null
		}
	}

	companion object {
		/** [listing] in [pack] with everything but the sound files' bytes checked. */
		fun matchLayout(pack: UniPack, listing: ListedSection): FoundSection? {
			val result = SectionInspector.inspect(pack, listing.start, listing.end) as? SectionInspector.Result.Accepted ?: return null
			val section = result.section
			if (section.chain != listing.chain || section.targets.size != listing.targets) return null
			if (SectionFingerprint.layout(pack, section) != listing.fingerprint.layout) return null
			return FoundSection(listing, section)
		}
	}
}

/** The app's section list. Positions count the presses, waits and releases of the pack's own auto play. */
object ListedSections {
	val all: List<ListedSection> = listOf(
		// Alan Walker - Faded
		ListedSection(
			number = 1, chain = 1, start = 147, end = 234, targets = 30,
			fingerprint = SectionFingerprint(
				layout = "e538c778cc9ea4c1a0953c4846f1ae0f1942dfbfa29ca2565589f54bfd3fd712",
				sounds = "ba6d4492aeb697a40a7ce2e37a7184b71ee81949d3711058396c7a2b6d03dffe",
			),
		),
		// Alan Walker - Spectre
		ListedSection(
			number = 1, chain = 0, start = 2, end = 98, targets = 25,
			fingerprint = SectionFingerprint(
				layout = "3ad12963480d9e93cc890dd4193175da3f96196e85fb249e47efeeeba476e6d1",
				sounds = "c988ebcc7fe97b42865e3bd9d44ff30b68d699b42ff8842ad01a5afb17ef16a7",
			),
		),
	)
}

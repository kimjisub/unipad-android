package com.kimjisub.launchpad

import com.kimjisub.launchpad.ui.compose.endsInConsonant
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The folder words: the agreed Korean and English ones exactly, and a word for each in every language. */
class PackFolderStringsTest {

	private val resDir = File("src/main/res")

	private fun strings(folder: String): Map<String, String> = listOf("strings.xml", "pack_folders.xml").flatMap { file ->
		val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(resDir, "$folder/$file"))
		val singles = document.getElementsByTagName("string").let { nodes -> (0 until nodes.length).map(nodes::item) }
			.map { it.attributes.getNamedItem("name").nodeValue to it.textContent }
		val plurals = document.getElementsByTagName("item").let { nodes -> (0 until nodes.length).map(nodes::item) }
			.map { "${it.parentNode.attributes.getNamedItem("name").nodeValue}.${it.attributes.getNamedItem("quantity").nodeValue}" to it.textContent }
		singles + plurals
	}.associate { (name, text) -> name to text.replace("\\'", "'") }

	@Test
	fun koreanAndEnglishAreTheAgreedWords() {
		val korean = strings("values-ko")
		val english = strings("values")
		AGREED.forEach { (key, words) ->
			assertEquals(key, words.first, korean[key] ?: korean["${key.substringBefore('.')}.other"])
			assertEquals(key, words.second, english[key] ?: english["$key.other"])
		}
	}

	@Test
	fun everyLanguageHasEveryFolderWord() {
		val languages = resDir.listFiles { file -> file.name.startsWith("values") && File(file, "strings.xml").exists() }!!.map { it.name }
		assertEquals(18, languages.size)
		fun words(folder: String) = strings(folder).filterKeys { it.startsWith("folders_") || it == "pack_files_deleted" }
		val expected = words("values")
		val placeholders = Regex("%\\d\\$[sd]")
		languages.forEach { language ->
			val local = words(language)
			assertEquals(language, expected.keys.map { it.substringBefore('.') }.toSet(), local.keys.map { it.substringBefore('.') }.toSet())
			local.forEach { (key, text) ->
				val english = expected[key] ?: expected.getValue(key.substringBefore('.') + ".other")
				assertEquals("$language $key", placeholders.findAll(english).map { it.value }.toSet(), placeholders.findAll(text).map { it.value }.toSet())
			}
		}
	}

	@Test
	fun koreanEndingsFollowTheFolderName() {
		val names = mapOf("미분류" to false, "공연" to true, "연습" to true, "새 곡" to true, "서울" to false, "연습 (2)" to false, "연습 (3)" to true, "Live" to false)
		names.forEach { (name, closed) -> assertEquals(name, closed, endsInConsonant(name)) }
	}

	private companion object {
		val AGREED = mapOf(
			"folders_title" to ("팩" to "Packs"),
			"folders_all" to ("전체" to "All packs"),
			"folders_unfiled" to ("미분류" to "Unfiled"),
			"folders_section" to ("폴더" to "Folders"),
			"folders_create" to ("폴더 만들기" to "Create folder"),
			"folders_back" to ("폴더 모음" to "Folders"),
			"folders_empty" to ("아직 팩이 없어요" to "No packs yet"),
			"folders_choose_packs" to ("팩 고르기" to "Choose packs"),
			"folders_select_packs" to ("팩 선택" to "Select packs"),
			"folders_menu" to ("폴더 메뉴" to "Folder menu"),
			"cd_more" to ("팩 메뉴" to "Pack menu"),
			"cd_delete" to ("팩 삭제" to "Delete pack"),
			"pack_files_deleted" to ("팩 파일이 삭제돼요" to "The pack files will be deleted"),
			"delete" to ("삭제" to "Delete"),
			"cancel" to ("취소" to "Cancel"),
			"folders_move" to ("폴더로 옮기기" to "Move to folder"),
			"folders_selected" to ("%1\$d개 선택" to "%1\$d selected"),
			"folders_selected_packs" to ("선택한 팩 %1\$d개" to "%1\$d selected packs"),
			"folders_count" to ("%1\$d개" to "%1\$d packs"),
			"folders_packs" to ("팩 %1\$d개" to "%1\$d packs"),
			"folders_rename" to ("이름 바꾸기" to "Rename folder"),
			"folders_name" to ("폴더 이름" to "Folder name"),
			"folders_save" to ("저장" to "Save"),
			"folders_create_confirm" to ("만들기" to "Create"),
			"folders_name_taken" to ("이미 있는 이름이에요. 다른 이름을 써 주세요." to "This name is taken. Choose another name."),
			"folders_current" to ("현재 위치" to "Current folder"),
			"folders_move_confirm" to ("옮기기" to "Move"),
			"folders_moved" to ("팩 %1\$d개를 %2\$s 옮겼어요" to "Moved %1\$d packs to %2\$s"),
			"folders_destination" to ("%1\$s로" to "%1\$s"),
			"folders_undo" to ("되돌리기" to "Undo"),
			"folders_delete_only" to ("폴더만 삭제" to "Delete folder only"),
			"folders_packs_kept" to ("팩은 그대로 남아요" to "Your packs are kept"),
			"folders_deleted" to ("폴더 삭제됨 · 팩 %1\$d개는 미분류에 있어요" to "Folder deleted · %1\$d packs kept in Unfiled"),
			"folders_imported" to ("%1\$s 가져옴" to "Imported %1\$s"),
			"folders_restored" to ("팩 %1\$d개 복원됨" to "Restored %1\$d packs"),
			"folders_kept.one" to ("따로 옮긴 %1\$d개는 현재 폴더에 남음" to "%1\$d moved pack kept in its current folder"),
			"folders_dismiss" to ("닫기" to "Dismiss"),
			"folders_write_failed" to ("폴더 정보를 저장하지 못했어요" to "Couldn't save folder changes"),
			"folders_write_failed_text" to ("팩과 현재 분류는 그대로예요." to "Your packs and current organization are unchanged."),
			"update_retry" to ("다시 시도" to "Try again"),
			"update_close" to ("닫기" to "Close"),
			"folders_read_failed" to ("폴더 정보를 읽을 수 없어요" to "Can't read folder organization"),
			"folders_read_failed_text" to ("팩은 전체 목록에서 열 수 있어요." to "You can still open packs from All packs."),
			"folders_show_all" to ("전체 보기" to "Show all packs"),
			"folders_read_again" to ("폴더 정보 다시 읽기" to "Retry folder organization"),
			"folders_changed" to ("목록이 바뀌었어요" to "The list has changed"),
			"folders_changed_text" to ("팩과 폴더를 다시 골라 주세요." to "Choose the packs and folder again."),
			"folders_select_again" to ("다시 선택" to "Select again"),
			"folders_unverified" to ("팩 %1\$d개의 폴더를 다시 골라 주세요" to "Choose folders again for %1\$d packs"),
			"folders_show_unfiled" to ("미분류 보기" to "Show Unfiled"),
		)
	}
}

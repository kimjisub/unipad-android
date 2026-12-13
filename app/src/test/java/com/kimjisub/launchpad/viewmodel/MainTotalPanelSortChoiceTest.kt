package com.kimjisub.launchpad.viewmodel

import android.app.Application
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.manager.PreferenceManager
import io.mockk.every
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module

/**
 * The sort menu turns the direction around when the choice already in use is picked again, so
 * changing direction takes no extra control and no more taps than picking a choice.
 */
class MainTotalPanelSortChoiceTest {

	private val preferences = mockk<PreferenceManager>(relaxed = true)

	@Before
	fun setUp() {
		startKoin { modules(module { single { mockk<UnipackRepository>(relaxed = true) } }) }
		every { preferences.sortMethod } returns 0
		every { preferences.sortOrder } returns false
	}

	@After
	fun tearDown() {
		stopKoin()
	}

	private fun viewModel() = MainTotalPanelViewModel(mockk<Application>(relaxed = true), preferences, mockk(relaxed = true))

	@Test
	fun choosingTheSortInUseTurnsItsDirectionAround() {
		val vm = viewModel()
		val sorts = mutableListOf<Pair<Int, Boolean>>()
		vm.onSortChanged = { sort, order -> sorts += vm.sortMethodTitleResList.indexOf(sort.nameRes) to order }

		vm.chooseSort(0)
		vm.chooseSort(0)

		assertEquals(0, vm.sortMethod)
		assertEquals(listOf(0 to false, 0 to true, 0 to false), sorts)
	}

	@Test
	fun choosingAnotherSortUsesItsUsualDirection() {
		val vm = viewModel()
		vm.chooseSort(0) // descending title order, before moving on

		vm.chooseSort(2)
		assertEquals(2, vm.sortMethod)
		assertEquals("the download date's own direction", true, vm.sortOrder)

		vm.chooseSort(1)
		assertEquals(1, vm.sortMethod)
		assertEquals(false, vm.sortOrder)
	}
}

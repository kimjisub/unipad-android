package com.kimjisub.launchpad.midi

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.os.Bundle
import com.kimjisub.launchpad.midi.controller.MidiController
import com.kimjisub.launchpad.midi.driver.DriverRef
import com.kimjisub.launchpad.midi.driver.LaunchpadCoreFW
import com.kimjisub.launchpad.midi.driver.LaunchpadX
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lifecycle races around MidiConnection's USB/MIDI API init and its receive loop - the two
 * paths behind the Play Vitals NullPointerException clusters (ReceiveTask.doInBackground on
 * builds 89-103, initMidiApiDevice on build 109). Every scenario must end without an
 * exception escaping to a thread's uncaught handler, which is what crashes the app.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MidiConnectionLifecycleTest {

	private lateinit var mainDispatcher: ExecutorCoroutineDispatcher
	private val uncaught: MutableList<Throwable> = Collections.synchronizedList(mutableListOf())
	private var previousUncaughtHandler: Thread.UncaughtExceptionHandler? = null

	private lateinit var usbManager: UsbManager
	private lateinit var midiManager: MidiManager
	private lateinit var context: Context

	@Before
	fun setUp() {
		mainDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
		Dispatchers.setMain(mainDispatcher)
		previousUncaughtHandler = Thread.getDefaultUncaughtExceptionHandler()
		Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.add(e) }

		usbManager = mockk(relaxed = true)
		every { usbManager.hasPermission(any<UsbDevice>()) } returns true
		every { usbManager.deviceList } returns HashMap()
		midiManager = mockk(relaxed = true)
		context = mockk(relaxed = true)
		every { context.applicationContext } returns context
		every { context.getSystemService(Context.MIDI_SERVICE) } returns midiManager

		// A launch-path call with nothing attached wires the cycle/signal listeners up front,
		// so each test's attach does not race initConnection() finishing that wiring.
		MidiConnection.initConnection(intent(action = null, device = null), usbManager, context)
	}

	@After
	fun tearDown() {
		MidiConnection.controller = null
		MidiConnection.connectionObserver = null
		MidiConnection.listener = null
		Thread.setDefaultUncaughtExceptionHandler(previousUncaughtHandler)
		Dispatchers.resetMain()
		mainDispatcher.close()
	}

    @Test
    fun status_isolatesTwoUsbDevicesAndKeepsAnnouncedNameAndDetectionFacts() {
        // Empty preferences must honour the getter's default, unlike a relaxed mock.
        every { context.getSharedPreferences(any(), any()).getBoolean(any(), any()) } answers { secondArg<Boolean>() }
        val oldDualMode = MidiConnection.dualPadModeEnabled
        MidiConnection.dualPadModeEnabled = true
        val (first, firstConnection) = launchpad(31)
        val (second, secondConnection) = launchpad(32)
        every { first.productId } returns 0x0036
        every { first.productName } returns "First Mini"
        every { second.productId } returns 0x7777
        every { second.productName } returns "Unrecognised USB Piano"
        val infos = arrayOf(midiDeviceInfo(first), midiDeviceInfo(second))
        midiManager.stubDeviceList() returns infos
        val callbacks = mutableListOf<MidiManager.OnDeviceOpenedListener>()
        every { midiManager.openDevice(any(), capture(callbacks), any()) } returns Unit
        try {
            assertTrue("Dual pad mode must stay enabled in this fixture", MidiConnection.dualPadModeEnabled)
            attach(first)
            attach(second)
            val firstDriver = requireNotNull(MidiConnection.driverForSession(31))
            firstDriver.getSignal(15, 0xf8, 0, 0)
            firstDriver.getSignal(4, 0xf0, 0x7e, 0)
            assertEquals(MidiConnectionStatus.Phase.WAITING, MidiConnection.connectionStatus(31).phase)
            firstDriver.getSignal(9, 0x90, 0, 127)
            assertEquals(MidiConnectionStatus.Phase.INPUT, MidiConnection.connectionStatus(31).phase)
            val secondStatus = MidiConnection.connectionStatus(32)
            assertEquals(MidiConnectionStatus.Phase.WAITING, secondStatus.phase)
            assertEquals("Unrecognised USB Piano", secondStatus.deviceName)
            assertTrue(secondStatus.modelUnknown)
            MidiConnection.setDriverForSession(32, com.kimjisub.launchpad.midi.driver.LaunchpadPROCFW())
            assertTrue(MidiConnection.connectionStatus(32).manuallyChosen)
            assertEquals(null, MidiConnection.connectionStatus(32).firmware)
            assertEquals(false, MidiConnection.connectionStatus(31).manuallyChosen)
        } finally {
            // Let each held open request fall back to USB; the fixture's idle receive
            // failures then tear it down through the real path.
            callbacks.forEach { it.onDeviceOpened(null) }
            verify(timeout = TIMEOUT_MS) { firstConnection.close() }
            verify(timeout = TIMEOUT_MS) { secondConnection.close() }
            MidiConnection.dualPadModeEnabled = oldDualMode
        }
        assertNoCrash()
    }

	@Test fun status_modelAppliedByHandToAnUnknownUsbDeviceEndsTheKeyboardStateUntilPluggedInAgain() {
		every { context.getSharedPreferences(any(), any()).getBoolean(any(), any()) } answers { secondArg<Boolean>() }
		val oldDualMode = MidiConnection.dualPadModeEnabled
		MidiConnection.dualPadModeEnabled = false
		val (device, connection) = launchpad(33)
		every { device.productId } returns 0x7777
		every { device.productName } returns "USB Piano 42"
		midiManager.stubDeviceList() returns arrayOf(midiDeviceInfo(device))
		val callbacks = mutableListOf<MidiManager.OnDeviceOpenedListener>()
		every { midiManager.openDevice(any(), capture(callbacks), any()) } returns Unit
		try {
			attach(device)
			MidiConnection.connectionStatus(33).let {
				assertTrue(it.modelUnknown)
				assertEquals(false, it.manuallyChosen)
				assertEquals("USB Piano 42", it.deviceName)
			}

			// A single pad: the selection screen assigns the shared driver.
			MidiConnection.driver = com.kimjisub.launchpad.midi.driver.LaunchpadMiniMK3()
			MidiConnection.connectionStatus(33).let {
				assertEquals(false, it.modelUnknown)
				assertTrue(it.manuallyChosen)
				assertEquals("choosing a model does not claim firmware", null, it.firmware)
				assertEquals(MidiConnectionStatus.Phase.WAITING, it.phase)
				assertEquals("USB Piano 42", it.deviceName)
			}

			// Picking the keyboard fallback again returns to it.
			MidiConnection.driver = com.kimjisub.launchpad.midi.driver.MasterKeyboard()
			assertTrue(MidiConnection.connectionStatus(33).modelUnknown)

			// The per-device path used while several pads are connected follows the same rule.
			MidiConnection.setDriverForSession(33, LaunchpadX())
			assertEquals(false, MidiConnection.connectionStatus(33).modelUnknown)

			// Plugging it in again detects it afresh. Android numbers each enumeration anew, so
			// the same keyboard comes back under another device id; a repeated notice for id 33
			// itself is a duplicate and keeps the connection.
			val (again, _) = launchpad(34)
			every { again.productId } returns 0x7777
			every { again.productName } returns "USB Piano 42"
			midiManager.stubDeviceList() returns arrayOf(midiDeviceInfo(device), midiDeviceInfo(again))
			attach(again)
			verify(timeout = TIMEOUT_MS) { connection.close() }
			MidiConnection.connectionStatus(34).let {
				assertTrue(it.modelUnknown)
				assertEquals(false, it.manuallyChosen)
			}
		} finally {
			callbacks.forEach { it.onDeviceOpened(null) }
			// Plugging in again already closed the first connection, so a close() check would
			// pass before the second one is torn down; wait for the session itself to go.
			awaitNoSessions()
			MidiConnection.dualPadModeEnabled = oldDualMode
		}
		assertNoCrash()
	}

    @Test fun reconnectKeepsLiveSessionsAndOpensOnlyNewPermittedMidiDevices() {
        every { context.getSystemService(Context.USB_SERVICE) } returns usbManager
        every { context.getSharedPreferences(any(), any()).getBoolean(any(), any()) } answers { secondArg<Boolean>() }
        val oldMode = MidiConnection.dualPadModeEnabled
        MidiConnection.dualPadModeEnabled = true
        val (first, firstConnection) = launchpad(51)
        val (second, secondConnection) = launchpad(52)
        val (pending, _) = launchpad(53)
        every { usbManager.hasPermission(pending) } returns false
        every { usbManager.deviceList } returns hashMapOf("first" to first, "second" to second, "pending" to pending)
        midiManager.stubDeviceList() returns arrayOf(midiDeviceInfo(first), midiDeviceInfo(second))
        val callbacks = mutableListOf<MidiManager.OnDeviceOpenedListener>()
        every { midiManager.openDevice(any(), capture(callbacks), any()) } returns Unit
        try {
            attach(first)
            val driver = MidiConnection.driverForSession(51)
            MidiConnection.reconnect(context)
            org.junit.Assert.assertSame(driver, MidiConnection.driverForSession(51))
            assertEquals(setOf(51, 52), MidiConnection.connectedSessions.map { it.sessionId }.toSet())
            verify(exactly = 0) { firstConnection.close() }
            verify(exactly = 0) { usbManager.openDevice(pending) }
            verify(exactly = 0) { usbManager.requestPermission(any<UsbDevice>(), any<android.app.PendingIntent>()) }
            MidiConnection.reconnect(context)
            assertEquals("rescan must not open an already connected device", 2, callbacks.size)
        } finally {
            callbacks.forEach { it.onDeviceOpened(null) }
            verify(timeout = TIMEOUT_MS) { firstConnection.close() }
            verify(timeout = TIMEOUT_MS) { secondConnection.close() }
            MidiConnection.dualPadModeEnabled = oldMode
        }
        assertNoCrash()
    }

    @Test fun reconnectInSinglePadModeDoesNotReplaceTheExistingPad() {
        every { context.getSystemService(Context.USB_SERVICE) } returns usbManager
        every { context.getSharedPreferences(any(), any()).getBoolean(any(), any()) } answers { secondArg<Boolean>() }
        val oldMode = MidiConnection.dualPadModeEnabled
        MidiConnection.dualPadModeEnabled = false
        val (first, firstConnection) = launchpad(54)
        val (second, _) = launchpad(55)
        midiManager.stubDeviceList() returns arrayOf(midiDeviceInfo(first))
        val callbacks = mutableListOf<MidiManager.OnDeviceOpenedListener>()
        every { midiManager.openDevice(any(), capture(callbacks), any()) } returns Unit
        try {
            attach(first)
            every { usbManager.deviceList } returns hashMapOf("second" to second)
            MidiConnection.reconnect(context)
            assertEquals(listOf(54), MidiConnection.connectedSessions.map { it.sessionId })
            verify(exactly = 0) { firstConnection.close() }
            verify(exactly = 0) { usbManager.openDevice(second) }
        } finally {
            callbacks.forEach { it.onDeviceOpened(null) }
            verify(timeout = TIMEOUT_MS) { firstConnection.close() }
            MidiConnection.dualPadModeEnabled = oldMode
        }
    }

    @Test fun reconnectWithNoDevicesPreservesTheStatusAndVirtualTransport() {
        every { context.getSystemService(Context.USB_SERVICE) } returns usbManager
        val before = MidiConnection.connectionStatus()
        MidiConnection.reconnect(context)
        assertEquals(before, MidiConnection.connectionStatus())
        val pad = LaunchpadX()
        MidiConnection.attachTransport("Virtual pad", pad, mockk(relaxed = true)).use {
            MidiConnection.reconnect(context)
            org.junit.Assert.assertSame(pad, MidiConnection.driver)
            assertTrue(MidiConnection.virtualTransportAttached)
        }
    }

	@Test fun virtualDriverPickCannotReplaceTheLiveTransportAndReconnectStillWorks() {
		val selected = com.kimjisub.launchpad.midi.driver.Matrix()
		val output = mockk<DriverRef.OnSendSignalListener>(relaxed = true)
		val attachment = MidiConnection.attachTransport("Virtual pads", selected, output)
		try {
			MidiConnection.driver = LaunchpadX()
			org.junit.Assert.assertSame(selected, MidiConnection.driver)
			MidiConnection.driver.sendPadLed(7, 0, 100)
			verify { output.onSend(9, 0x91.toByte(), 36, 100) }
		} finally { attachment.close() }
		org.junit.Assert.assertNull(MidiConnection.connectedDevice)
		MidiConnection.attachTransport("Virtual pads", selected, output).close()
		org.junit.Assert.assertNull(MidiConnection.connectedDevice)
	}

	@Test
	fun init_midiServiceEnumerationNpe_fallsBackToUsbClaim() {
		midiManager.stubDeviceList() throws NullPointerException("MidiManager.getDevices")
		val (device, connection) = launchpad(deviceId = 1)

		attach(device)

		verify(timeout = TIMEOUT_MS) { connection.claimInterface(any(), true) }
		assertNoCrash()
	}

	@Test
	fun init_midiServiceOpenDeviceNpe_fallsBackToUsbClaim() {
		val (device, connection) = launchpad(deviceId = 1)
		midiManager.stubDeviceList() returns arrayOf(midiDeviceInfo(device))
		every { midiManager.openDevice(any(), any(), any()) } throws NullPointerException("MidiManager.openDevice")

		attach(device)

		verify(timeout = TIMEOUT_MS) { connection.claimInterface(any(), true) }
		assertNoCrash()
	}

	@Test
	fun init_openDeviceCallbackAfterDeviceReplaced_releasesMidiDeviceWithoutOpeningPorts() {
		val (first, firstConnection) = launchpad(deviceId = 1)
		val (second, _) = launchpad(deviceId = 2)
		val info = midiDeviceInfo(first)
		midiManager.stubDeviceList() returns arrayOf(info)
		val callback = slot<MidiManager.OnDeviceOpenedListener>()
		every { midiManager.openDevice(info, capture(callback), any()) } returns Unit

		attach(first)
		val lateCallback = callback.captured
		// Single-pad mode: the second attach tears the first session down before the MIDI
		// service has answered the first openDevice().
		attach(second)
		verify(timeout = TIMEOUT_MS) { firstConnection.close() }

		val staleMidiDevice = mockk<MidiDevice>(relaxed = true)
		lateCallback.onDeviceOpened(staleMidiDevice)

		verify(timeout = TIMEOUT_MS) { staleMidiDevice.close() }
		verify(exactly = 0) { staleMidiDevice.openInputPort(any()) }
		verify(exactly = 0) { firstConnection.claimInterface(any(), any()) }
		assertNoCrash()
	}

	@Test
	fun receive_controllerThrowsOnAttach_tearsDownWithoutCrash() {
		midiManager.stubDeviceList() returns emptyArray()
		val controller = mockk<MidiController>(relaxed = true)
		every { controller.onAttach() } throws IllegalStateException("controller not ready")
		MidiConnection.controller = controller
		val (device, connection) = launchpad(deviceId = 1)

		attach(device)

		verify(timeout = TIMEOUT_MS) { connection.close() }
		assertNoCrash()
	}

	@Test
	fun receive_connectionReleasedMidTransfer_tearsDownWithoutCrash() {
		midiManager.stubDeviceList() returns emptyArray()
		val observer = mockk<MidiConnection.ConnectionObserver>(relaxed = true)
		MidiConnection.connectionObserver = observer
		val (device, connection) = launchpad(deviceId = 1)
		every { connection.bulkTransfer(any(), any(), any<Int>(), any<Int>()) } throws
			NullPointerException("UsbDeviceConnection released")

		attach(device)

		verify(timeout = TIMEOUT_MS) { connection.close() }
		verify(timeout = TIMEOUT_MS) { observer.onDisconnected() }
		assertNoCrash()
	}

	/** Mini MK2 input through the actual USB receive loop, rather than calling a driver directly. */
	@Test
	fun receive_miniChord_keepsEveryPressAndReleaseAcrossBatchedPackets() {
		midiManager.stubDeviceList() returns emptyArray()
		val events = Collections.synchronizedList(mutableListOf<String>())
		val controller = mockk<MidiController>(relaxed = true)
		every { controller.onPadTouch(any(), any(), any(), any()) } answers {
			events.add("${firstArg<Int>()},${secondArg<Int>()},${thirdArg<Boolean>()}")
		}
		MidiConnection.controller = controller
		val (device, connection) = launchpad(deviceId = 1)
		every { device.productId } returns 0x0036
		val packets = listOf(
			byteArrayOf(9, 0x90.toByte(), 0, 127, 9, 0x90.toByte(), 17, 127, 9, 0x90.toByte(), 119, 127),
			// A clock packet between release events must not drop either neighbouring event.
			byteArrayOf(9, 0x90.toByte(), 17, 0, 15, 0xF8.toByte(), 0, 0, 9, 0x90.toByte(), 0, 0, 9, 0x90.toByte(), 119, 0),
		)
		var nextPacket = 0
		every { connection.bulkTransfer(match { it.direction == UsbConstants.USB_DIR_IN }, any(), any<Int>(), any<Int>()) } answers {
			if (nextPacket < packets.size) {
				val packet = packets[nextPacket++]
				packet.copyInto(secondArg<ByteArray>())
				packet.size
			} else -1
		}

		attach(device)

		verify(timeout = TIMEOUT_MS) { controller.onPadTouch(7, 7, false, 0) }
		assertEquals(
			listOf("0,0,true", "1,1,true", "7,7,true", "1,1,false", "0,0,false", "7,7,false"),
			synchronized(events) { events.toList() },
		)
		verify(timeout = TIMEOUT_MS) { connection.close() }
		assertNoCrash()
	}

	@Test
	fun receive_originalLaunchpadReadsRawMidiAcrossUsbTransfers() {
		midiManager.stubDeviceList() returns emptyArray()
		val events = Collections.synchronizedList(mutableListOf<String>())
		val controller = mockk<MidiController>(relaxed = true)
		every { controller.onPadTouch(any(), any(), any(), any()) } answers {
			events.add("pad:${firstArg<Int>()},${secondArg<Int>()},${thirdArg<Boolean>()}")
		}
		every { controller.onChainTouch(any(), any()) } answers {
			events.add("chain:${firstArg<Int>()},${secondArg<Boolean>()}")
		}
		every { controller.onFunctionKeyTouch(any(), any()) } answers {
			events.add("function:${firstArg<Int>()},${secondArg<Boolean>()}")
		}
		MidiConnection.controller = controller
		val (device, connection) = originalLaunchpad()
		// Raw MIDI messages can straddle transfers; a real-time clock may interrupt one.
		val transfers = listOf(
			byteArrayOf(0x90.toByte(), 0, 127, 0x90.toByte(), 17),
			byteArrayOf(127, 0xf8.toByte(), 0x90.toByte(), 0, 0, 0xb0.toByte(), 104),
			byteArrayOf(127, 0x90.toByte(), 120, 127, 0x90.toByte(), 17, 0),
			byteArrayOf(0x80.toByte(), 120, 64, 0xb0.toByte(), 104, 0),
		)
		var next = 0
		every { connection.bulkTransfer(match { it.direction == UsbConstants.USB_DIR_IN }, any(), any<Int>(), any<Int>()) } answers {
			if (next < transfers.size) {
				val bytes = transfers[next++]
				bytes.copyInto(secondArg<ByteArray>())
				bytes.size
			} else -1
		}

		attach(device)

		verify(timeout = TIMEOUT_MS) { connection.close() }
		assertEquals(
			listOf("pad:0,0,true", "pad:1,1,true", "pad:0,0,false", "function:0,true",
				"chain:7,true", "function:15,true", "pad:1,1,false", "chain:7,false", "function:15,false", "function:0,false"),
			synchronized(events) { events.toList() },
		)
		assertNoCrash()
	}

	@Test
	fun send_originalLaunchpadWritesMidiWithoutUsbPacketHeaders() {
		midiManager.stubDeviceList() returns emptyArray()
		val sent = Collections.synchronizedList(mutableListOf<Int>())
		val written = CountDownLatch(1)
		val controller = mockk<MidiController>(relaxed = true)
		every { controller.onAttach() } answers { MidiConnection.driver.sendPadLed(3, 4, 6) }
		MidiConnection.controller = controller
		val (device, connection) = originalLaunchpad()
		every { connection.bulkTransfer(match { it.direction == UsbConstants.USB_DIR_OUT }, any(), any<Int>(), any<Int>()) } answers {
			val count = thirdArg<Int>()
			sent.addAll(secondArg<ByteArray>().take(count).map { it.toInt() and 0xff })
			written.countDown()
			count
		}
		every { connection.bulkTransfer(match { it.direction == UsbConstants.USB_DIR_IN }, any(), any<Int>(), any<Int>()) } answers {
			written.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
			-1
		}

		attach(device)

		verify(timeout = TIMEOUT_MS) { connection.close() }
		assertEquals(listOf(0x90, 52, 3), synchronized(sent) { sent.toList() })
		assertNoCrash()
	}

	private fun originalLaunchpad(): Pair<UsbDevice, UsbDeviceConnection> {
		val (device, connection) = launchpad(deviceId = 1)
		every { device.vendorId } returns 0x1235
		every { device.productId } returns 0x000e
		every { device.productName } returns "Launchpad"
		val usbInterface = device.getInterface(0)
		every { usbInterface.interfaceClass } returns UsbConstants.USB_CLASS_VENDOR_SPEC
		every { usbInterface.interfaceSubclass } returns 0
		val endpointIn = usbInterface.getEndpoint(0)
		every { endpointIn.maxPacketSize } returns 8
		assertEquals(UsbConstants.USB_DIR_IN, endpointIn.direction)
		return device to connection
	}

	@Test
	fun attach_otherVendorWithOriginalProductIdKeepsMasterKeyboard() {
		midiManager.stubDeviceList() returns emptyArray()
		val names = recordConnectedNames()
		val (device, connection) = originalLaunchpad()
		every { device.vendorId } returns 0x4321
		val usbInterface = device.getInterface(0)
		every { usbInterface.interfaceClass } returns UsbConstants.USB_CLASS_AUDIO
		every { usbInterface.interfaceSubclass } returns 3

		attach(device)

		verify(timeout = TIMEOUT_MS) { connection.close() }
		assertEquals(listOf("Master Keyboard"), names.toList())
		assertNoCrash()
	}

	@Test
	fun attach_coreFwSerialNumber_picksTheCoreFwDriver() {
		midiManager.stubDeviceList() returns emptyArray()
		val drivers = recordDrivers()
		val connectedNames = recordConnectedNames()
		val (device, _) = launchpad(deviceId = 1)
		every { device.serialNumber } returns "COREFW-LPX"

		attach(device)

		assertEquals(LaunchpadCoreFW::class, drivers.last()::class)
		assertEquals("Launchpad X (CoreFW)", connectedNames.last())
		assertNoCrash()
	}

	/** Without the USB permission the serial number throws; the device keeps its official driver. */
	@Test
	fun attach_unreadableSerialNumber_keepsTheOfficialDriver() {
		midiManager.stubDeviceList() returns emptyArray()
		val drivers = recordDrivers()
		val connectedNames = recordConnectedNames()
		val (device, connection) = launchpad(deviceId = 1)
		every { device.serialNumber } throws SecurityException("no permission for the serial number")

		attach(device)

		assertEquals(LaunchpadX::class, drivers.last()::class)
		assertEquals("Launchpad X", connectedNames.last())
		verify(timeout = TIMEOUT_MS) { connection.claimInterface(any(), true) }
		assertNoCrash()
	}


	@Test fun singlePadAttachOfANonMidiDeviceKeepsThePadThatIsStillStarting() {
		val oldMode = MidiConnection.dualPadModeEnabled
		MidiConnection.dualPadModeEnabled = false
		val (pad, padConnection) = launchpad(deviceId = 701)
		midiManager.stubDeviceList() returns arrayOf(midiDeviceInfo(pad))
		val callback = slot<MidiManager.OnDeviceOpenedListener>()
		every { midiManager.openDevice(any(), capture(callback), any()) } returns Unit
		val noInterfaces = mockk<UsbDevice>(relaxed = true)
		every { noInterfaces.deviceId } returns 702
		every { noInterfaces.productId } returns 0x7777
		every { noInterfaces.interfaceCount } returns 0
		var answered = false
		try {
			attach(pad)
			attach(noInterfaces)
			assertEquals(listOf(701), MidiConnection.connectedSessions.map { it.sessionId })
			verify(exactly = 0) { padConnection.close() }
			// The MIDI service's late answer for the kept pad still starts that pad.
			callback.captured.onDeviceOpened(null)
			answered = true
			verify(timeout = TIMEOUT_MS) { padConnection.claimInterface(any(), true) }
		} finally {
			if (!answered && callback.isCaptured) callback.captured.onDeviceOpened(null)
			awaitNoSessions()
			MidiConnection.dualPadModeEnabled = oldMode
		}
		assertNoCrash()
	}

	@Test fun singlePadAttachThatCannotBeOpenedKeepsTheRunningPad() {
		val oldMode = MidiConnection.dualPadModeEnabled
		MidiConnection.dualPadModeEnabled = false
		midiManager.stubDeviceList() returns emptyArray()
		val (pad, padConnection) = launchpad(deviceId = 711)
		// An idle pad: every read times out empty, so the receive loop keeps running.
		val padUnplugged = AtomicBoolean(false)
		every { padConnection.bulkTransfer(any(), any(), any<Int>(), any<Int>()) } answers {
			Thread.sleep(5)
			if (padUnplugged.get()) -1 else 0
		}
		val connected = CountDownLatch(1)
		val controller = mockk<MidiController>(relaxed = true)
		every { controller.onAttach() } answers { connected.countDown() }
		MidiConnection.controller = controller

		val headset = mockk<UsbDevice>(relaxed = true)
		val streaming = mockk<UsbInterface>(relaxed = true)
		val streamingIn = mockk<UsbEndpoint>(relaxed = true)
		every { streamingIn.direction } returns UsbConstants.USB_DIR_IN
		every { streaming.interfaceClass } returns UsbConstants.USB_CLASS_AUDIO
		every { streaming.interfaceSubclass } returns 2
		every { streaming.endpointCount } returns 1
		every { streaming.getEndpoint(0) } returns streamingIn
		every { headset.deviceId } returns 712
		every { headset.productId } returns 0x7777
		every { headset.interfaceCount } returns 1
		every { headset.getInterface(0) } returns streaming
		val (notPermitted, _) = launchpad(deviceId = 713)
		every { usbManager.hasPermission(notPermitted) } returns false
		val (openFails, _) = launchpad(deviceId = 714)
		every { usbManager.openDevice(openFails) } returns null
		val (openThrows, _) = launchpad(deviceId = 715)
		every { usbManager.openDevice(openThrows) } throws SecurityException("not granted")
		val (noEndpoints, _) = launchpad(deviceId = 716)
		val noEndpointsInterface = noEndpoints.getInterface(0)
		every { noEndpointsInterface.endpointCount } returns 0
		val (outOnly, _) = launchpad(deviceId = 717)
		val outOnlyInterface = outOnly.getInterface(0)
		val outEndpoint = outOnlyInterface.getEndpoint(1)
		every { outOnlyInterface.endpointCount } returns 1
		every { outOnlyInterface.getEndpoint(0) } returns outEndpoint
		try {
			attach(pad)
			assertTrue("pad never started", connected.await(TIMEOUT_MS, TimeUnit.MILLISECONDS))
			val padDriver = MidiConnection.driverForSession(711)
			for (device in listOf(pad, headset, notPermitted, openFails, openThrows, noEndpoints, outOnly)) {
				attach(device)
				assertEquals("after attaching ${device.deviceId}", listOf(711), MidiConnection.connectedSessions.map { it.sessionId })
			}
			org.junit.Assert.assertSame(padDriver, MidiConnection.driverForSession(711))
			verify(exactly = 0) { padConnection.close() }
			verify(exactly = 0) { usbManager.openDevice(headset) }
			verify(exactly = 0) { usbManager.openDevice(notPermitted) }
			verify(exactly = 0) { controller.onDetach() }
			// Still the same live connection: it keeps reading from the pad.
			verify(timeout = TIMEOUT_MS, atLeast = 3) { padConnection.bulkTransfer(any(), any(), any<Int>(), any<Int>()) }
		} finally {
			padUnplugged.set(true)
			awaitNoSessions()
			MidiConnection.dualPadModeEnabled = oldMode
		}
		assertNoCrash()
	}

	@Test fun usbAttachCannotOpenWhileAVirtualConnectionIsPending() {
		val lease = requireNotNull(MidiConnection.transportGate.acquireVirtual())
		try {
			val (device, _) = launchpad(deviceId = 1)
			attach(device)
			verify(exactly = 0) { usbManager.openDevice(any()) }
		} finally { lease.close() }
	}

	@Test fun usbAttachCannotOpenWhileAComputerConnectionHoldsTheTransport() {
		val lease = requireNotNull(MidiConnection.transportGate.acquirePeripheral())
		try {
			val (device, _) = launchpad(deviceId = 1)
			attach(device)
			verify(exactly = 0) { usbManager.openDevice(any()) }
		} finally { lease.close() }
	}

	@Test fun pendingUsbMidiInitializationPreventsVirtualOpen() {
		val (device, connection) = launchpad(deviceId = 1)
		midiManager.stubDeviceList() returns arrayOf(midiDeviceInfo(device))
		val callback = slot<MidiManager.OnDeviceOpenedListener>()
		every { midiManager.openDevice(any(), capture(callback), any()) } returns Unit
		attach(device)
		org.junit.Assert.assertNull(MidiConnection.transportGate.acquireVirtual())
		callback.captured.onDeviceOpened(null)
		verify(timeout = TIMEOUT_MS) { connection.close() }
		assertNoCrash()
		MidiConnection.transportGate.acquireVirtual()!!.close()
	}

	private fun recordDrivers(): List<DriverRef> {
		val drivers = Collections.synchronizedList(mutableListOf<DriverRef>())
		val listener = mockk<MidiConnection.Listener>(relaxed = true)
		every { listener.onChangeDriver(any()) } answers { drivers.add(firstArg()) }
		MidiConnection.listener = listener
		return drivers
	}

	/**
	 * The fake receive loop ends at once and the session clears `connectedDevice` on another
	 * thread, so the name is read from the connect callback rather than from that field.
	 */
	private fun recordConnectedNames(): List<String> {
		val names = Collections.synchronizedList(mutableListOf<String>())
		val observer = mockk<MidiConnection.ConnectionObserver>(relaxed = true)
		every { observer.onConnected(any()) } answers { names.add(firstArg<MidiConnection.ConnectedDeviceSnapshot>().name) }
		MidiConnection.connectionObserver = observer
		return names
	}

	private fun attach(device: UsbDevice) {
		MidiConnection.initConnection(intent(UsbManager.ACTION_USB_DEVICE_ATTACHED, device), usbManager, context)
	}

	private fun intent(action: String?, device: UsbDevice?): Intent {
		val intent = mockk<Intent>(relaxed = true)
		every { intent.action } returns action
		@Suppress("DEPRECATION")
		every { intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE) } returns device
		return intent
	}

	// Launchpad X (PID 0x0103) with a single MIDI streaming interface. The receive loop's
	// bulkTransfer fails fast by default, so the loop ends and the session tears itself down.
	private fun launchpad(deviceId: Int): Pair<UsbDevice, UsbDeviceConnection> {
		val endpointIn = mockk<UsbEndpoint>(relaxed = true)
		every { endpointIn.direction } returns UsbConstants.USB_DIR_IN
		every { endpointIn.maxPacketSize } returns 64
		val endpointOut = mockk<UsbEndpoint>(relaxed = true)
		every { endpointOut.direction } returns UsbConstants.USB_DIR_OUT

		val usbInterface = mockk<UsbInterface>(relaxed = true)
		every { usbInterface.interfaceClass } returns UsbConstants.USB_CLASS_AUDIO
		every { usbInterface.interfaceSubclass } returns 3
		every { usbInterface.endpointCount } returns 2
		every { usbInterface.getEndpoint(0) } returns endpointIn
		every { usbInterface.getEndpoint(1) } returns endpointOut

		val device = mockk<UsbDevice>(relaxed = true)
		every { device.deviceId } returns deviceId
		every { device.productId } returns 0x0103
		every { device.productName } returns null
		every { device.interfaceCount } returns 1
		every { device.getInterface(0) } returns usbInterface

		val connection = mockk<UsbDeviceConnection>(relaxed = true)
		every { connection.claimInterface(any(), any()) } returns true
		every { connection.bulkTransfer(any(), any(), any<Int>(), any<Int>()) } returns -1
		every { usbManager.openDevice(device) } returns connection
		return device to connection
	}

	@Suppress("DEPRECATION")
	private fun midiDeviceInfo(device: UsbDevice): MidiDeviceInfo {
		val properties = mockk<Bundle>(relaxed = true)
		every { properties.getParcelable<UsbDevice>(MidiDeviceInfo.PROPERTY_USB_DEVICE) } returns device
		val port = mockk<MidiDeviceInfo.PortInfo>(relaxed = true)
		every { port.type } returns MidiDeviceInfo.PortInfo.TYPE_INPUT
		every { port.portNumber } returns 0
		val info = mockk<MidiDeviceInfo>(relaxed = true)
		every { info.properties } returns properties
		every { info.inputPortCount } returns 1
		every { info.ports } returns arrayOf(port)
		return info
	}

	private fun awaitNoSessions() {
		val deadline = System.currentTimeMillis() + TIMEOUT_MS
		while (MidiConnection.connectedSessions.isNotEmpty()) {
			check(System.currentTimeMillis() < deadline) {
				"sessions still open: ${MidiConnection.connectedSessions.map { it.sessionId }}"
			}
			Thread.sleep(20)
		}
	}

	private fun assertNoCrash() {
		// Give the IO/Main coroutines a moment to surface anything they would throw.
		Thread.sleep(300)
		assertTrue("uncaught: $uncaught", uncaught.isEmpty())
	}

	private companion object {
		const val TIMEOUT_MS = 3_000L
	}
}

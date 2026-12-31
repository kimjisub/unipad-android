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
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.edit
import com.kimjisub.launchpad.midi.controller.MidiController
import com.kimjisub.launchpad.midi.driver.DriverRef
import com.kimjisub.launchpad.midi.driver.LaunchpadCoreFW
import com.kimjisub.launchpad.midi.driver.LaunchpadMK2
import com.kimjisub.launchpad.midi.driver.LaunchpadMK3
import com.kimjisub.launchpad.midi.driver.LaunchpadMiniMK3
import com.kimjisub.launchpad.midi.driver.LaunchpadPRO
import com.kimjisub.launchpad.midi.driver.LaunchpadPROCFW
import com.kimjisub.launchpad.midi.driver.LaunchpadS
import com.kimjisub.launchpad.midi.driver.LaunchpadX
import com.kimjisub.launchpad.midi.driver.MasterKeyboard
import com.kimjisub.launchpad.midi.driver.Matrix
import com.kimjisub.launchpad.midi.driver.MidiFighter
import com.kimjisub.launchpad.midi.driver.Noting
import com.kimjisub.launchpad.tool.Log
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


object MidiConnection {

	internal val transportGate = MidiTransportGate()

	/** No automatic discovery or connection: the later device picker owns this instance. */
	internal fun virtualConnection(context: Context): VirtualMidiConnection = VirtualMidiConnection(
		AndroidVirtualMidiBackend(context), ioScope, Dispatchers.Main.immediate, Dispatchers.IO,
		transportGate, ::attachTransport,
	)


	internal data class DriverEntry(
		val name: String,
		val factory: () -> DriverRef,
		val interfaceNum: Int = 0,
		val productNameMatcher: ((String?) -> Boolean)? = null,
		// The same Launchpad running CoreFW, which keeps the official product id and name.
		val coreFwFactory: (() -> DriverRef)? = null,
	)

	private val driverRegistryByName: List<DriverEntry> = listOf(
		DriverEntry("Launchpad Pro MK2 (CFW)", ::LaunchpadPROCFW, productNameMatcher = {
			it?.contains("Launchpad Open", ignoreCase = true) == true
		})
	)

	private const val ORIGINAL_LAUNCHPAD_PID = 0x000e
	private fun isOriginalLaunchpad(device: UsbDevice): Boolean =
		device.vendorId == 0x1235 && device.productId == ORIGINAL_LAUNCHPAD_PID

	// Exact PID matches (non-Novation devices or single-PID devices)
	private val driverRegistryExact: Map<Int, DriverEntry> = mapOf(
		8 to DriverEntry("MidiFighter", ::MidiFighter),
		ORIGINAL_LAUNCHPAD_PID to DriverEntry("Launchpad", ::LaunchpadS),
		8211 to DriverEntry("LX 61 piano", ::MasterKeyboard),
		32822 to DriverEntry("Arduino Leonardo midi", ::LaunchpadPRO, interfaceNum = 3),
	)

	// Novation Launchpad PID ranges (Device ID 1~16 -> base PID + 0..15)
	private data class DriverRange(
		val pidStart: Int,
		val pidEnd: Int,
		val entry: DriverEntry,
	)

	private val driverRegistryRanges: List<DriverRange> = listOf(
		DriverRange(0x0020, 0x002F, DriverEntry("Launchpad S", ::LaunchpadS, coreFwFactory = ::coreFwTwoColour)),        // 32~47
		DriverRange(0x0036, 0x0036, DriverEntry("Launchpad Mini", ::LaunchpadS, coreFwFactory = ::coreFwTwoColour)),      // 54 (single)
		DriverRange(0x0051, 0x0060, DriverEntry("Launchpad Pro", ::LaunchpadPRO, coreFwFactory = ::coreFwRgb)),           // 81~96
		DriverRange(0x0069, 0x0078, DriverEntry("Launchpad MK2", ::LaunchpadMK2, coreFwFactory = ::coreFwRgb)),           // 105~120
		DriverRange(0x0103, 0x0112, DriverEntry("Launchpad X", ::LaunchpadX, coreFwFactory = ::coreFwRgb)),               // 259~274
		DriverRange(0x0113, 0x0122, DriverEntry("Launchpad Mini MK3", ::LaunchpadMiniMK3, coreFwFactory = ::coreFwRgb)), // 275~290
		DriverRange(0x0123, 0x0132, DriverEntry("Launchpad Pro MK3", ::LaunchpadMK3, coreFwFactory = ::coreFwRgb)),       // 291~306
	)

	private fun coreFwRgb(): DriverRef = LaunchpadCoreFW()
	private fun coreFwTwoColour(): DriverRef = LaunchpadCoreFW(LaunchpadS::sCode)

	/**
	 * The driver for a USB device: by product name, then exact product id, then Novation's id ranges.
	 * A Launchpad whose serial number marks it as running CoreFW gets the CoreFW driver instead; the
	 * serial number is read only for those models, and an unreadable one counts as official firmware.
	 */
	internal fun driverEntryFor(pid: Int, productName: String?, serialNumber: () -> String?): DriverEntry? {
		val entry = driverRegistryByName.firstOrNull { it.productNameMatcher?.invoke(productName) == true }
			?: driverRegistryExact[pid]
			?: driverRegistryRanges.firstOrNull { pid in it.pidStart..it.pidEnd }?.entry
			?: return null
		val coreFwFactory = entry.coreFwFactory ?: return entry
		if (!LaunchpadCoreFW.isCoreFwSerial(serialNumber())) return entry
		return DriverEntry("${entry.name} (CoreFW)", coreFwFactory, entry.interfaceNum)
	}

	// Android 10+ throws SecurityException without the device's USB permission.
	private fun readSerialNumber(device: UsbDevice): String? = try {
		device.serialNumber
	} catch (e: RuntimeException) {
		Log.midiDetail("USB serial number unreadable: $e")
		null
	}

	private const val MATRIX_PRODUCT_ID_MASK = 0xFFC0
	private const val MATRIX_PRODUCT_ID_BASE = 0x1040

	// USB/MIDI I/O races detach and the platform MIDI service; a failure in one of these
	// coroutines must end that session's work, never the app.
	private val ioExceptionHandler = CoroutineExceptionHandler { _, e ->
		Log.err("MIDI IO coroutine failed", e)
	}
	private var ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + ioExceptionHandler)

	private const val USB_MIDI_PACKET_SIZE = 4
	private const val USB_BATCH_SIZE = 64
	private const val USB_BULK_TIMEOUT_MS = 50

	// ---------------------------------------------------------------------
	// DeviceSession holds everything that used to be a single top-level var
	// (USB connection, endpoints, driver instance, send/receive loops, MIDI
	// API state). One instance per physically connected Launchpad-like device.
	// ---------------------------------------------------------------------
	private sealed interface UsbWrite {
		data class Packets(val bytes: ByteArray) : UsbWrite
		data class Mode(val messages: List<ByteArray>, val cable: Int) : UsbWrite
	}

	private class DeviceSession(val usbDevice: UsbDevice) {
		var transportLease: AutoCloseable? = null
		val rawMidi = isOriginalLaunchpad(usbDevice)
		var usbInterface: UsbInterface? = null
		var usbEndpointIn: UsbEndpoint? = null
		var usbEndpointOut: UsbEndpoint? = null
		@Volatile var usbDeviceConnection: UsbDeviceConnection? = null

		// Android MIDI API for SysEx delivery (used before USB interface claim)
		var midiDevice: MidiDevice? = null
		// Written from the init coroutine (IO) and closeMidiApi (main), read from
		// sendRawBuffer (IO) - ConcurrentHashMap for that cross-thread access.
		val midiInputPorts = ConcurrentHashMap<Int, MidiInputPort>()
		var pendingInitJob: Job? = null
		@Volatile var initSysExSent = false

		// Deferred USB claim - stored for later use after MIDI API SysEx
		var pendingUsbClaim: (() -> Unit)? = null

		var driver: DriverRef = Noting()

		// Notes, complete mode changes and settling share this session's USB writer.
		val sendChannel = Channel<UsbWrite>(Channel.UNLIMITED)
		@Volatile var sendJob: Job? = null
		@Volatile var receiveJob: Job? = null
		@Volatile var isRun = false

		var name: String = "Unknown"
		var announcedName: String = "Unknown"
		var manuallyChosen = false
		var detectedFirmware: String? = null
		var detectedAsKeyboard = false
		// Unknown only while the keyboard fallback chosen at detection is still in use; a model
		// applied by hand ends it for this connection, and plugging in again detects afresh.
		val modelUnknown: Boolean get() = detectedAsKeyboard && driver is MasterKeyboard
		val inputObservation = MidiInputObservation(SystemClock.elapsedRealtime())
	}

	// Keyed by UsbDevice.deviceId (stable while the device stays attached).
	// ConcurrentHashMap because sessions are mutated on the main thread (initDevice(),
	// disconnect cleanup) but iterated by onSendSignal/onSendRaw, which can run off-main
	// (e.g. LED animation loops) - a plain map here caused ConcurrentModificationException.
	private val sessions = ConcurrentHashMap<Int, DeviceSession>()
	@Volatile private var lastDisconnected = MidiConnectionStatus()
	private data class TransportObservation(val status: MidiConnectionStatus, val input: MidiInputObservation)
	@Volatile private var transportObservation: TransportObservation? = null
	private const val TRANSPORT_SESSION_ID = Int.MIN_VALUE

	/** A snapshot for the chosen device, including permission waiting and a recent detach. */
	fun connectionStatus(sessionId: Int? = null, permissionManager: UsbManager? = usbManager): MidiConnectionStatus {
		val target = (sessionId ?: primarySessionId)?.let { sessions[it] }
		if (target != null) return MidiConnectionStatus(
			target.usbDevice.deviceId, target.announcedName,
			target.inputObservation.phase(SystemClock.elapsedRealtime()), target.manuallyChosen,
			target.detectedFirmware, target.modelUnknown, target.inputObservation.active(SystemClock.elapsedRealtime()),
		)
		transportObservation?.let { return it.status.copy(phase = it.input.phase(SystemClock.elapsedRealtime()), padActive = it.input.active(SystemClock.elapsedRealtime())) }
		val pending = devicesNeedingPermission(permissionManager)
		val permissionDevice = pending.firstOrNull { it.deviceId == sessionId } ?: pending.firstOrNull()
		if (permissionDevice != null) return MidiConnectionStatus(
			permissionDevice.deviceId, usbProductName(permissionDevice), MidiConnectionStatus.Phase.PERMISSION,
		)
		return lastDisconnected
	}

	private fun usbProductName(device: UsbDevice): String = try {
		device.productName?.takeIf { it.isNotBlank() } ?: device.deviceName
	} catch (_: RuntimeException) { device.deviceName }

	private fun devicesNeedingPermission(manager: UsbManager?): List<UsbDevice> = try {
		manager?.deviceList?.values?.filter { looksLikeMidiDevice(it) && !manager.hasPermission(it) }.orEmpty()
	} catch (_: RuntimeException) { emptyList() }

	/** Only called by the explicit Allow button. Enumeration itself never requests permission. */
	fun requestUsbPermission(context: Context, sessionId: Int?) {
		val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return
		val device = devicesNeedingPermission(manager).firstOrNull { it.deviceId == sessionId } ?: return
		try {
			val intent = Intent(context, UsbMidiPermissionReceiver::class.java)
			val flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or
				if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) android.app.PendingIntent.FLAG_MUTABLE else 0
			val result = android.app.PendingIntent.getBroadcast(context, device.deviceId, intent, flags)
			manager.requestPermission(device, result)
		} catch (e: RuntimeException) { Log.err("USB permission request failed", e) }
	}

	private fun startSendLoop(session: DeviceSession) {
		if (session.sendJob?.isActive == true) return
		session.sendJob = ioScope.launch {
			// Batch buffer: maxPacketSize (64) fits 16 MIDI packets
			val batchBuffer = ByteArray(USB_BATCH_SIZE)
			var carried: UsbWrite? = null

			while (isActive) {
				val first = carried ?: session.sendChannel.receiveCatching().getOrNull() ?: break
				carried = null
				try {
					if (first is UsbWrite.Mode) {
						sendRawBuffer(session, first.messages, first.cable)
						// Do not redraw while the controller is still changing its layout.
						if (first.messages.isNotEmpty()) delay(500)
						continue
					}
					val bytes = (first as UsbWrite.Packets).bytes
					bytes.copyInto(batchBuffer, 0)
					var offset = bytes.size

					// An element is one packet or a whole SysEx; one that does not fit opens the
					// next transfer, so no other writer can land inside a SysEx.
					while (offset < batchBuffer.size) {
						val next = session.sendChannel.tryReceive().getOrNull() ?: break
						if (next !is UsbWrite.Packets || offset + next.bytes.size > batchBuffer.size) {
							carried = next
							break
						}
						next.bytes.copyInto(batchBuffer, offset)
						offset += next.bytes.size
					}

					// Read both fields once: teardownSession() nulls them in sequence from
					// another thread.
					val conn = session.usbDeviceConnection
					val ep = session.usbEndpointOut
					if (conn != null && ep != null) {
						val written = conn.bulkTransfer(ep, batchBuffer, offset, USB_BULK_TIMEOUT_MS)
						if (written < 0) Log.midiDetail("USB TX failed ($written) on ${session.name}, ${offset / USB_MIDI_PACKET_SIZE} packets dropped")
					}
				} catch (e: CancellationException) {
					throw e
				} catch (_: RuntimeException) {
					// Device may be disconnected
				}
			}
		}
	}

	private var usbManager: UsbManager? = null
	private var midiManager: MidiManager? = null
	// Cached for dualPadModeEnabled's persistence (see below) - set whenever initConnection()
	// is called with a real context, which happens on every USB attach and app launch.
	private var appContext: Context? = null

	private var onCycleListener: DriverRef.OnCycleListener? = null
	private var onReceiveSignalListener: DriverRef.OnReceiveSignalListener? = null
	private var onSendSignalListener: DriverRef.OnSendSignalListener? = null

	// deviceId of whichever session is currently "primary". Tracked explicitly (rather than
	// relying on identity against the public `driver` property) because once a second pad
	// connects, `driver` becomes a MultiplexDriver wrapper rather than a real per-device
	// driver instance - see below.
	@Volatile
	private var primarySessionId: Int? = null

	// Session-only (not persisted). Off: a second connected pad shows an exact copy of the
	// primary's grid. On: the second pad's grid is horizontally flipped (y -> 7 - y), both
	// for what lights up and for which logical pad a physical press maps to - so two units
	// facing each other show/feel like a mirror image instead of a duplicate.
	@Volatile
	var reflectedModeEnabled: Boolean = false

	// Which pad is "primary" (the unflipped reference side) is decided by connection order
	// (whichever connects first), which may not match how the pads are physically placed.
	// If Reflected feels backwards, flip this instead of the connection order.
	@Volatile
	var reflectedSwapSides: Boolean = false

	// Only while two pads are actually multiplexed. The LED flip lives in MultiplexDriver, so
	// tying the input flip to the same condition keeps presses and lights on the same axis; a
	// single pad left with the flags on used to play the mirrored pad's sound.
	private fun isFlippedForReflection(session: DeviceSession): Boolean {
		if (!reflectedModeEnabled || _driver !is MultiplexDriver) return false
		val isPrimary = session.usbDevice.deviceId == primarySessionId
		return if (reflectedSwapSides) isPrimary else !isPrimary
	}

	// One queue element per transfer-sized piece, so a SysEx of up to 16 packets stays whole.
	private fun enqueuePackets(session: DeviceSession, packets: ByteArray) {
		if (session.sendJob?.isActive != true) return
		for (start in packets.indices step USB_BATCH_SIZE)
			session.sendChannel.trySend(UsbWrite.Packets(packets.copyOfRange(start, minOf(start + USB_BATCH_SIZE, packets.size))))
	}

	private fun enqueueSignal(session: DeviceSession, cmd: Byte, sig: Byte, note: Byte, velocity: Byte) {
		// A newly published session can receive a multiplex redraw before USB is claimed.
		// Ignore that early redraw; onConnected draws again after init is queued and the
		// writer starts. The writer itself keeps those lights behind mode settling.
		if (session.sendJob?.isActive != true) return
		// The original model shares S's MIDI messages, but has no USB-MIDI packet header.
		val bytes = if (session.rawMidi) byteArrayOf(sig, note, velocity) else byteArrayOf(cmd, sig, note, velocity)
		session.sendChannel.trySend(UsbWrite.Packets(bytes))
	}

	private fun enqueueMode(session: DeviceSession, messages: List<ByteArray>, cableNumber: Int) {
		session.sendChannel.trySend(UsbWrite.Mode(messages.map { it.copyOf() }, cableNumber))
	}

	// Builds a send listener scoped to a single session - it only ever delivers that
	// session's own already-encoded output to that session's own USB/MIDI connection.
	// Fan-out across multiple connected pads is handled one level up, by MultiplexDriver
	// calling each session's own sendPadLed()/etc directly (with per-session coordinates) -
	// NOT by relaying raw bytes here, since raw bytes are already encoded for one specific
	// model and can't be corrected for a differently-encoding second device after the fact.
	private fun makeSendListener(originSession: DeviceSession): DriverRef.OnSendSignalListener =
		object : DriverRef.OnSendSignalListener {
			override fun onSend(cmd: Byte, sig: Byte, note: Byte, velocity: Byte) {
				if (originSession.usbDeviceConnection != null) {
					enqueueSignal(originSession, cmd, sig, note, velocity)
				}
			}

			override fun onSendRaw(messages: List<ByteArray>, cableNumber: Int) {
				if (originSession.usbDeviceConnection != null) {
					enqueueMode(originSession, messages, cableNumber)
				}
			}

			override fun onSendPackets(packets: ByteArray) {
				if (originSession.usbDeviceConnection != null) enqueuePackets(originSession, packets)
			}
		}

	// Builds a receive listener scoped to a single session. Pad touches from the primary
	// session pass straight through. Touches from a non-primary session get their y flipped
	// (7 - y) when reflectedModeEnabled is on, so pressing the pad that's visually lit on the
	// reflected device triggers the same logical pad the primary shows it at.
	private fun makeReceiveListener(session: DeviceSession): DriverRef.OnReceiveSignalListener =
		object : DriverRef.OnReceiveSignalListener {
			override fun onUnknownReceived(cmd: Int, sig: Int, note: Int, velocity: Int) {
				controller?.onUnknownEvent(cmd, sig, note, velocity)
			}

			override fun onPadTouch(x: Int, y: Int, upDown: Boolean, velocity: Int) {
				if (upDown) session.inputObservation.pad(x, y)
				val mappedY = if (isFlippedForReflection(session)) 7 - y else y
				controller?.onPadTouch(x, mappedY, upDown, velocity)
			}

			override fun onFunctionKeyTouch(f: Int, upDown: Boolean) {
				controller?.onFunctionKeyTouch(f, upDown)
			}

			override fun onChainTouch(c: Int, upDown: Boolean) {
				controller?.onChainTouch(c, upDown)
			}

			override fun onReceived(cmd: Int, sig: Int, note: Int, velocity: Int) {
				controller?.onUnknownEvent(cmd, sig, note, velocity)
			}
		}

	// Exposed as `driver` (see below) once a second pad connects. Fans each write out to
	// every connected session's OWN driver instance, so each device encodes correctly for
	// its own hardware - this is what makes mixed-model pairs (not just identical ones) work,
	// and it's the hook point for reflection (y gets flipped per-session, before encoding).
	private class MultiplexDriver : DriverRef() {
		override fun sendPadLed(x: Int, y: Int, velocity: Int) {
			for (session in sessions.values) {
				val localY = if (isFlippedForReflection(session)) 7 - y else y
				session.driver.sendPadLed(x, localY, velocity)
			}
		}

		override fun sendChainLed(c: Int, velocity: Int) {
			for (session in sessions.values) session.driver.sendChainLed(c, velocity)
		}

		override fun sendFunctionKeyLed(f: Int, velocity: Int) {
			for (session in sessions.values) session.driver.sendFunctionKeyLed(f, velocity)
		}

		override fun sendClearLed() {
			for (session in sessions.values) session.driver.sendClearLed()
		}
	}

	@Volatile
	var connectedDevice: ConnectedDeviceSnapshot? = null
		private set

	/** Full list of currently connected devices (e.g. for a "2 Launchpads connected" banner). */
	val connectedDevices: List<ConnectedDeviceSnapshot>
		get() = sessions.values.map { ConnectedDeviceSnapshot(it.name, 0L) }

	@Volatile
	var connectionObserver: ConnectionObserver? = null

	// Dual-pad support is opt-in. Off (default) preserves the original single-device
	// behavior exactly: only ever the first device found gets opened, matching pre-refactor
	// UniPad. On, additional devices connecting are accepted as extra mirrored sessions.
	// Flip this from wherever the user picks their devices, BEFORE plugging them in.
	//
	// Persisted via SharedPreferences (not just @Volatile in-memory) - a plain in-memory flag
	// silently reset on every cold start, which in practice happens on every USB attach event
	// (UsbMidiHandlerActivity can be the process's first Activity), making the toggle
	// effectively useless. Falls back to in-memory-only behavior if appContext isn't set yet
	// (e.g. dualPadModeEnabled is read/written before initConnection() has ever run).
	private const val PREFS_NAME = "midi_connection_prefs"
	private const val KEY_DUAL_PAD_MODE = "dual_pad_mode_enabled"
	private var dualPadModeEnabledFallback = false

	var dualPadModeEnabled: Boolean
		get() = appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
			?.getBoolean(KEY_DUAL_PAD_MODE, dualPadModeEnabledFallback)
			?: dualPadModeEnabledFallback
		set(value) {
			dualPadModeEnabledFallback = value
			appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
				?.edit { putBoolean(KEY_DUAL_PAD_MODE, value) }
		}

	// `driver` represents the PRIMARY (first-connected) device's driver. PlayActivity /
	// ChannelManager keep reading/writing this exactly as before (e.g. driver.sendPadLed(...)).
	// The mirroring happens underneath: onSendSignalListener broadcasts the resulting bytes to
	// every connected session, so a second (or third) Launchpad lights up in step automatically.
	@Volatile
	private var _driver: DriverRef = Noting()

	var driver: DriverRef
		get() = _driver
		set(value) {
			// A virtual connection owns its selected layout and sender until teardown.
			if (virtualTransportAttached) return

			// A manual pick from MidiSelectActivity while more than one pad is connected
			// must NOT replace the MultiplexDriver dispatcher (that's what was causing only
			// one pad to light up after picking a model). Route it to the primary session
			// specifically via setDriverForSession() instead, and leave the dispatcher in
			// place. To target the secondary pad specifically, call
			// setDriverForSession(sessionId, ...) directly with its session id.
			if (value !is MultiplexDriver && sessions.size > 1 && _driver is MultiplexDriver) {
				primarySessionId?.let { setDriverForSession(it, value) }
				return
			}

			val oldDriver = _driver
			oldDriver.sendClearLed()
			oldDriver.onDisconnected()

			// Write-through only applies to real per-device driver instances (a manual
			// override, or the very first primary assignment) - never to the internal
			// MultiplexDriver wrapper, which must never become a session's own `driver`
			// reference (that would break its receive loop's decoding).
			if (value !is MultiplexDriver) {
				for (session in sessions.values) {
					if (session.driver === oldDriver) {
						session.driver = value
						session.manuallyChosen = true
					}
				}
			}

			try {
				_driver = value
				// Cycle listener must be wired regardless of driver type - skipping it for
				// MultiplexDriver was the root cause of onConnected()/onDisconnected() (and
				// therefore controller?.onAttach()/onDetach(), which redraws LEDs) becoming
				// silent no-ops the moment a second pad connects.
				value.setOnCycleListener(onCycleListener)
				if (value !is MultiplexDriver) {
					val ownerSession = sessions.values.firstOrNull { it.driver === value }
					value.setOnGetSignalListener(ownerSession?.let { makeReceiveListener(it) } ?: transportReceiveListener())
					value.setOnSendSignalListener(ownerSession?.let { makeSendListener(it) } ?: onSendSignalListener)
				}
				value.initialize()
				if (sessions.isNotEmpty())
					value.onConnected()
			} catch (e: RuntimeException) {
				// initialize() sends the driver's init SysEx; a send failure must not take the
				// caller (MidiSelectActivity's click, UsbMidiHandlerActivity.onCreate) down with it.
				Log.err("Driver set failed", e)
			}

			listener?.onChangeDriver(value)
		}

	@Volatile
	var controller: MidiController? = null

	@Volatile
	internal var listener: Listener? = null
		set(value) {
			field = value
			if (field != null) {
				field?.onChangeDriver(driver)
			}
		}

	fun initConnection(intent: Intent, usbManager: UsbManager, context: Context? = null) {
		this.usbManager = usbManager

		// Initialize Android MIDI API for SysEx support
		if (context != null) {
			appContext = context.applicationContext
			midiManager = context.getSystemService(Context.MIDI_SERVICE) as? MidiManager
			Log.midiDetail("MidiManager available: ${midiManager != null}")
		}

		val usbDevice = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
		} else {
			@Suppress("DEPRECATION")
			intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
		}

		if ("android.hardware.usb.action.USB_DEVICE_ATTACHED" == intent.action) {
			initDevice(usbDevice)
		} else {
			// App-launch / manual scan path. Opens every attached, already-permitted device
			// that isn't already connected and looks like a MIDI controller, so both
			// Launchpads get picked up even if they were plugged in before app launch. Only a
			// device we already hold permission for is worth trying - the first entry of
			// deviceList used to be a hub or a mouse and ended up published as
			// "Master Keyboard" before this permission check existed.
			try {
				for (device in requireNotNull(usbManager).deviceList.values) {
					if (!sessions.containsKey(device.deviceId)
						&& usbManager.hasPermission(device)
						&& looksLikeMidiDevice(device)
					) {
						initDevice(device)
					}
				}
			} catch (e: RuntimeException) {
				Log.err("USB enumeration failed", e)
			}
		}

		installListeners()

		// Re-wire whichever session(s) were created above now that the listeners exist
		// (mirrors the original ordering, where setDriverListener() was called again at
		// the end of initConnection to finish wiring the driver created inside initDevice()).
		for (session in sessions.values) {
			setDriverListener(session.driver, makeSendListener(session), makeReceiveListener(session))
		}
	}

	/** Rescan attached USB devices without replacing a live USB or virtual connection. */
	fun reconnect(context: Context) {
		val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return
		usbManager = manager
		appContext = context.applicationContext
		midiManager = context.getSystemService(Context.MIDI_SERVICE) as? MidiManager
		installListeners()
		if (virtualTransportAttached) return
		try {
			for (device in manager.deviceList.values) {
				if (!dualPadModeEnabled && sessions.isNotEmpty()) break
				if (!sessions.containsKey(device.deviceId) && looksLikeMidiDevice(device) && manager.hasPermission(device)) {
					initDevice(device)
				}
			}
		} catch (e: RuntimeException) {
			Log.err("USB enumeration failed", e)
		}
	}

	/**
	 * The listeners between the drivers and the play screen's controller. A USB attach installs them
	 * through [initConnection]; a virtual connection installs them itself, so a phone that never had a
	 * USB device plugged in still delivers pads and lights without a USB scan.
	 */
	private fun installListeners() {
		if (onCycleListener != null) return
		onCycleListener = object : DriverRef.OnCycleListener {
			override fun onConnected() {
				controller?.onAttach()
			}

			override fun onDisconnected() {
				controller?.onDetach()
			}
		}

		onSendSignalListener = object : DriverRef.OnSendSignalListener {
			override fun onSend(cmd: Byte, sig: Byte, note: Byte, velocity: Byte) {
				// Fallback only - normal wiring uses makeSendListener(session) instead,
				// which is origin-aware and model-guarded. This just avoids a null listener
				// in edge cases (e.g. setDriverListener() called externally with defaults).
				// Matches by driver INSTANCE identity against the currently active _driver,
				// not by class - matching by class broke in two ways: it silently dropped
				// everything when _driver was a MultiplexDriver (no session's driver is ever
				// that class), and it double-sent when two identical-model pads were
				// connected (both sessions' drivers share the same class).
				val ownerSession = sessions.values.firstOrNull { it.driver === _driver }
				if (ownerSession?.usbDeviceConnection != null) {
					enqueueSignal(ownerSession, cmd, sig, note, velocity)
				}
			}

			override fun onSendRaw(messages: List<ByteArray>, cableNumber: Int) {
				val ownerSession = sessions.values.firstOrNull { it.driver === _driver }
				if (ownerSession?.usbDeviceConnection != null) {
					enqueueMode(ownerSession, messages, cableNumber)
				}
			}

			override fun onSendPackets(packets: ByteArray) {
				val ownerSession = sessions.values.firstOrNull { it.driver === _driver }
				if (ownerSession?.usbDeviceConnection != null) enqueuePackets(ownerSession, packets)
			}
		}

		onReceiveSignalListener = object : DriverRef.OnReceiveSignalListener {
			override fun onUnknownReceived(cmd: Int, sig: Int, note: Int, velocity: Int) {
				controller?.onUnknownEvent(cmd, sig, note, velocity)
			}

			override fun onPadTouch(x: Int, y: Int, upDown: Boolean, velocity: Int) {
				controller?.onPadTouch(x, y, upDown, velocity)
			}

			override fun onFunctionKeyTouch(f: Int, upDown: Boolean) {
				controller?.onFunctionKeyTouch(f, upDown)
			}

			override fun onChainTouch(c: Int, upDown: Boolean) {
				controller?.onChainTouch(c, upDown)
			}

			override fun onReceived(cmd: Int, sig: Int, note: Int, velocity: Int) {
				controller?.onUnknownEvent(cmd, sig, note, velocity)
			}
		}

	}

	// Used to filter both the app-launch scan loop above and to decide whether a freshly
	// attached device is worth ever calling initDevice() on.
	private fun looksLikeMidiDevice(device: UsbDevice): Boolean {
		val pid = device.productId
		if (driverRegistryExact.containsKey(pid) && (pid != ORIGINAL_LAUNCHPAD_PID || isOriginalLaunchpad(device))) return true
		if (driverRegistryRanges.any { pid in it.pidStart..it.pidEnd }) return true
		if (pid and MATRIX_PRODUCT_ID_MASK == MATRIX_PRODUCT_ID_BASE) return true
		for (i in 0 until device.interfaceCount) {
			val ui = device.getInterface(i)
			if (ui.interfaceClass == UsbConstants.USB_CLASS_AUDIO && ui.interfaceSubclass == 3) return true
		}
		return false
	}

	private fun looksLikeMidiDeviceSafely(device: UsbDevice): Boolean = try {
		looksLikeMidiDevice(device)
	} catch (e: RuntimeException) {
		Log.err("USB device check failed", e)
		false
	}

	private fun initDevice(device: UsbDevice?) {
		if (device == null) {
			Log.midiDetail("USB 에러 : device == null")
			return
		}
		if (virtualTransportAttached) {
			Log.midiDetail("Disconnect virtual MIDI before reconnecting USB")
			return
		}
		if (sessions.containsKey(device.deviceId)) {
			Log.midiDetail("Device ${device.deviceId} already connected, skipping")
			return
		}
		// The attach intent's filter also lets audio devices (headsets, hubs with sound) through.
		// While a pad is connected, only a device that looks like a MIDI controller may join or
		// replace it; with nothing connected the device is still tried, as before.
		if (sessions.isNotEmpty() && !looksLikeMidiDeviceSafely(device)) {
			Log.midiDetail("Device ${device.deviceId} is not a MIDI controller, keeping the connected pad")
			return
		}

		val session = DeviceSession(device)
		session.announcedName = usbProductName(device)
		var interfaceNum = 0

		try {
			Log.midiDetail("DeviceName : ${device.deviceName}")
			Log.midiDetail("DeviceClass : ${device.deviceClass}")
			Log.midiDetail("DeviceId : ${device.deviceId}")
			Log.midiDetail("DeviceProtocol : ${device.deviceProtocol}")
			Log.midiDetail("DeviceSubclass : ${device.deviceSubclass}")
			Log.midiDetail("InterfaceCount : ${device.interfaceCount}")
			Log.midiDetail("VendorId : ${device.vendorId}")
		} catch (e: SecurityException) {
			Log.err("USB device info read failed", e)
		}

		try {
			Log.midiDetail("ProductId : ${device.productId}")
			listener?.onUiLog("ProductId : ${device.productId}")

			val pid = device.productId
			val entry = if (pid == ORIGINAL_LAUNCHPAD_PID && !isOriginalLaunchpad(device)) null
				else driverEntryFor(pid, device.productName) { readSerialNumber(device) }

			if (entry != null) {
				val deviceId = driverRegistryRanges.firstOrNull { pid in it.pidStart..it.pidEnd }
					?.let { pid - it.pidStart + 1 }
				val idStr = if (deviceId != null) " (Device ID $deviceId)" else ""
				listener?.onUiLog("prediction : ${entry.name}$idStr")
				Log.midiDetail("Driver: ${entry.name}$idStr (PID=0x${"%04X".format(pid)})")
				interfaceNum = entry.interfaceNum
				session.driver = entry.factory()
				session.name = entry.name
			} else if (pid and MATRIX_PRODUCT_ID_MASK == MATRIX_PRODUCT_ID_BASE) {
				// Detection stays on the product id. The device renamed itself in
				// firmware (Matrix -> Mystrix) but the PID did not move, so only the
				// name shown to the user needs to follow. iOS and the web match on the
				// announced name and do have to carry both spellings.
				listener?.onUiLog("prediction : 203 Mystrix")
				session.driver = Matrix()
				session.name = "Mystrix"
			} else {
				listener?.onUiLog("prediction : unknown (PID=$pid)")
				session.driver = MasterKeyboard()
				session.name = "Master Keyboard"
			}
		} catch (e: SecurityException) {
			Log.err("USB driver selection failed", e)
		}

		session.detectedFirmware = detectedFirmwareOf(session.driver)
		session.detectedAsKeyboard = session.driver is MasterKeyboard

		// Log all interfaces
		for (i in 0 until device.interfaceCount) {
			val ui = device.getInterface(i)
			Log.midiDetail("Interface[$i]: class=${ui.interfaceClass}, subclass=${ui.interfaceSubclass}, endpoints=${ui.endpointCount}")
		}

		// Find MIDI Streaming interface (class=1, subclass=3)
		for (i in interfaceNum until device.interfaceCount) {
			val ui = device.getInterface(i)
			if (ui.endpointCount > 0 && ui.interfaceClass == UsbConstants.USB_CLASS_AUDIO && ui.interfaceSubclass == 3) {
				session.usbInterface = ui
				listener?.onUiLog("Interface MIDI : (${i + 1}/${device.interfaceCount})")
				break
			}
		}
		// Fallback: first interface with endpoints
		if (session.usbInterface == null) {
			for (i in interfaceNum until device.interfaceCount) {
				val ui = device.getInterface(i)
				if (ui.endpointCount > 0) {
					session.usbInterface = ui
					listener?.onUiLog("Interface : (${i + 1}/${device.interfaceCount})")
					break
				}
			}
		}
		val usbIf = session.usbInterface ?: run {
			Log.midiDetail("USB 에러 : usbInterface == null")
			return
		}
		for (i in 0 until usbIf.endpointCount) {
			val ep = usbIf.getEndpoint(i)
			val dir = if (ep.direction == UsbConstants.USB_DIR_IN) "IN" else "OUT"
			val info = "EP[$i] dir=$dir type=${ep.type} addr=0x${"%02X".format(ep.address)} maxPkt=${ep.maxPacketSize}"
			Log.midiDetail(info)
			listener?.onUiLog(info)
			when (ep.direction) {
				UsbConstants.USB_DIR_IN -> session.usbEndpointIn = ep
				UsbConstants.USB_DIR_OUT -> session.usbEndpointOut = ep
			}
		}
		session.usbEndpointIn ?: run {
			Log.midiDetail("USB 에러 : usbEndpointIn == null")
			return
		}
		val manager = usbManager ?: run {
			Log.midiDetail("USB 에러 : usbManager == null")
			return
		}
		// openDevice throws SecurityException for a device we were not granted (only the device
		// that fired the attach intent is auto-granted).
		val transportLease = transportGate.acquireUsb() ?: run {
			Log.midiDetail("USB device ignored: another MIDI connection holds the transport")
			return
		}
		val connection = try {
			if (manager.hasPermission(device)) manager.openDevice(device) else {
				Log.midiDetail("USB 에러 : no permission for ${device.deviceName}")
				null
			}
		} catch (e: RuntimeException) {
			Log.err("USB openDevice failed", e)
			null
		}
		if (connection == null) {
			transportLease.close()
			Log.midiDetail("USB 에러 : usbDeviceConnection == null")
			return
		}
		session.usbDeviceConnection = connection
		session.transportLease = transportLease

		if (!dualPadModeEnabled && sessions.isNotEmpty()) {
			// Single-pad mode: a new device replaces whatever is connected, but only once it is
			// open, so an attach that fails above leaves the connected pad playing.
			for (old in sessions.values.toList()) teardownSession(old, notify = true)
		}

		// Defer USB interface claim - MIDI API needs the interface first for SysEx
		session.pendingUsbClaim = {
			Log.midiDetail("USB: Claiming interface for MIDI communication (${session.name})")
			if (session.usbDeviceConnection !== connection) {
				Log.midiDetail("USB: device changed before the claim, skipping (${session.name})")
			} else if (!connection.claimInterface(usbIf, true)) {
				// Announcing "connected" while owning no interface left the UI streaming LEDs
				// to a device that never answered; report the disconnect instead.
				Log.midiDetail("USB 에러 : claimInterface failed (${session.name})")
				teardownSession(session, notify = true)
			}
		}

		sessions[device.deviceId] = session
		lastDisconnected = MidiConnectionStatus()
		setDriverListener(session.driver, makeSendListener(session), makeReceiveListener(session))

		// First device to connect becomes "primary". PlayActivity/ChannelManager keep
		// reading/writing `driver` exactly as before. With only one pad connected, `driver`
		// is that pad's own real driver instance - zero overhead/behavior change for the
		// vast majority of users who never use dual-pad mode. Once a second pad connects,
		// `driver` becomes a MultiplexDriver that fans writes out to every session's own
		// driver (each encoding correctly for its own hardware, flipping y per-session when
		// Reflected mode is on).
		if (sessions.size == 1) {
			primarySessionId = device.deviceId
			// Bypass the public `driver` setter here deliberately: it would call
			// initialize()/onConnected() before the connection is actually claimed and ready
			// - both happen properly once the MIDI API / bulk-transfer path below finishes.
			// listener?.onChangeDriver is re-added manually so the UI still updates.
			_driver = session.driver
			listener?.onChangeDriver(_driver)
		} else if (sessions.size == 2) {
			driver = MultiplexDriver()
		}
		// Every connecting device updates the banner now, not just the primary - previously a
		// second pad connecting left the banner still showing the first pad's name.
		publishConnectedDevice(session.name)

		listener?.onConnectedListener()
		connectedDevice?.let { connectionObserver?.onConnected(it) }

		// Try MIDI API for SysEx first, then claim USB interface
		initMidiApiDevice(session, device)
	}

	private fun initMidiApiDevice(session: DeviceSession, usbDevice: UsbDevice?) {
		val manager = midiManager
		if (manager == null || usbDevice == null) {
			Log.midiDetail("MIDI API not available, claiming USB interface directly (${session.name})")
			claimUsbAndStart(session)
			return
		}

		// Every call below is a binder round-trip into the MIDI service that produced the
		// Android 16 NullPointerExceptions (#41/#49); openDevice was guarded, enumeration was not.
		val targetInfo = try {
			@Suppress("DEPRECATION")
			val deviceInfos = manager.devices
			Log.midiDetail("MIDI API: ${deviceInfos.size} device(s) found")
			deviceInfos.firstOrNull { info ->
				val props = info.properties
				Log.midiDetail("MIDI API device: name=${props.getString(MidiDeviceInfo.PROPERTY_NAME)}, " +
					"manufacturer=${props.getString(MidiDeviceInfo.PROPERTY_MANUFACTURER)}, " +
					"product=${props.getString(MidiDeviceInfo.PROPERTY_PRODUCT)}, " +
					"inputPorts=${info.inputPortCount}, outputPorts=${info.outputPortCount}")
				// The service can list virtual devices and other pads before this USB device.
				@Suppress("DEPRECATION")
				val midiUsbDevice = props.getParcelable<UsbDevice>(MidiDeviceInfo.PROPERTY_USB_DEVICE)
				info.inputPortCount > 0 && midiUsbDevice == usbDevice
			}
		} catch (e: RuntimeException) {
			Log.err("MIDI API: enumeration failed, claiming USB interface directly", e)
			claimUsbAndStart(session)
			return
		}

		if (targetInfo == null) {
			Log.midiDetail("MIDI API: No matching MIDI device found, claiming USB interface directly")
			claimUsbAndStart(session)
			return
		}

		try {
			Log.midiDetail("MIDI API: Opening device (inputPorts=${targetInfo.inputPortCount}, outputPorts=${targetInfo.outputPortCount})")
			for (port in targetInfo.ports) {
				val dir = if (port.type == MidiDeviceInfo.PortInfo.TYPE_INPUT) "INPUT" else "OUTPUT"
				Log.midiDetail("  MIDI API Port[${port.portNumber}]: $dir name=${port.name}")
			}
			manager.openDevice(targetInfo, { device ->
				// Runs later on the main Handler, outside the try below: a framework exception here
				// (Crashlytics 9b99a871: SecurityException from openInputPort on Android 16) must fall
				// back the same way a null device does.
				try {
					onMidiApiDeviceOpened(session, device, targetInfo)
				} catch (e: RuntimeException) {
					Log.err("MIDI API: device callback failed, claiming USB interface directly", e)
					closeMidiApi(session)
					claimUsbAndStart(session)
				}
			}, Handler(Looper.getMainLooper()))
		} catch (e: RuntimeException) {
			Log.err("MIDI API: openDevice failed, claiming USB interface directly", e)
			claimUsbAndStart(session)
		}
	}

	private fun onMidiApiDeviceOpened(session: DeviceSession, device: MidiDevice?, targetInfo: MidiDeviceInfo) {
		if (device == null) {
			Log.midiDetail("MIDI API: Failed to open device, claiming USB interface directly (${session.name})")
			claimUsbAndStart(session)
			return
		}
		if (sessions[session.usbDevice.deviceId] !== session) {
			// The MIDI service answered after this device was unplugged or replaced; its
			// ports must not be opened for, or SysEx sent to, a session that no longer exists.
			Log.midiDetail("MIDI API: device gone before open completed, releasing (${session.name})")
			try {
				device.close()
			} catch (e: Exception) {
				Log.err("MIDI API: Failed to close device", e)
			}
			return
		}
		session.midiDevice = device
		Log.midiDetail("MIDI API: Device opened successfully (${session.name})")

		// Port opening and the SysEx sends (blocking port.send + 50 ms sleeps per message, per
		// port) used to run on the main thread inside the attach path; a Pro MK3 with several
		// ports froze the UI. The job is owned per-session so teardownSession() can cancel it
		// on an early unplug of that specific device.
		val connectionAtOpen = session.usbDeviceConnection
		session.pendingInitJob?.cancel()
		session.pendingInitJob = ioScope.launch {
			try {
				try {
					for (portInfo in targetInfo.ports) {
						if (portInfo.type == MidiDeviceInfo.PortInfo.TYPE_INPUT) {
							val port = device.openInputPort(portInfo.portNumber)
							if (port != null) {
								session.midiInputPorts[portInfo.portNumber] = port
								Log.midiDetail("MIDI API: Opened input port ${portInfo.portNumber} (${portInfo.name}) [${session.name}]")
							}
						}
					}

					// Send SysEx to ALL input ports (port names are empty, we don't know which is DAW)
					val initData = session.driver.getInitSysEx()
					if (initData != null && session.midiInputPorts.isNotEmpty()) {
						val (messages, _) = initData
						var sent = false
						for (portNum in session.midiInputPorts.keys) {
							Log.midiDetail("MIDI API: Sending init SysEx (${messages.size} messages) to port $portNum [${session.name}]")
							if (sendViaMidiApi(session, messages, portNum)) sent = true
						}
						if (sent) session.initSysExSent = true
					}
				} catch (e: RuntimeException) {
					// Crashlytics 9b99a871: SecurityException from openInputPort on Android 16.
					Log.err("MIDI API: init over MIDI API failed, falling back to USB (${session.name})", e)
				}
				// Let the SysEx flush before the ports are closed
				delay(500)
			} finally {
				withContext(NonCancellable + Dispatchers.Main) {
					closeMidiApi(session)
					// A device that was torn down while we slept must not have its stale
					// interface claimed for whatever is plugged in now.
					if (connectionAtOpen != null && session.usbDeviceConnection === connectionAtOpen) claimUsbAndStart(session)
				}
			}
		}
	}

	private fun closeMidiApi(session: DeviceSession) {
		Log.midiDetail("MIDI API: Closing ports and device (${session.name})")
		for ((portNum, port) in session.midiInputPorts) {
			try {
				port.close()
				Log.midiDetail("MIDI API: Closed input port $portNum")
			} catch (e: Exception) {
				Log.err("MIDI API: Failed to close port $portNum", e)
			}
		}
		session.midiInputPorts.clear()
		try {
			session.midiDevice?.close()
			session.midiDevice = null
			Log.midiDetail("MIDI API: Device closed (${session.name})")
		} catch (e: Exception) {
			Log.err("MIDI API: Failed to close device", e)
		}
	}

	private fun claimUsbAndStart(session: DeviceSession) {
		session.pendingUsbClaim?.invoke()
		session.pendingUsbClaim = null
		if (session.usbDeviceConnection == null) return
		if (!session.initSysExSent) {
			// The MIDI API path did not deliver the init SysEx (no MidiManager, no input port,
			// or the open failed). driver.initialize() at assignment time was dropped because
			// the connection did not exist yet, so without this the launchpad stays in its
			// default layout and every pad lands on the wrong coordinate. It now goes over the
			// bulk endpoint.
			Log.midiDetail("USB: sending init SysEx over bulk transfer (${session.name})")
			session.driver.initialize()
		}
		// Queue initialization before onConnected can redraw through the controller.
		startSendLoop(session)
		val connection = session.usbDeviceConnection ?: return
		val endpoint = session.usbEndpointIn ?: return
		startReceiveLoop(session, connection, endpoint)
	}

	private fun sendViaMidiApi(session: DeviceSession, messages: List<ByteArray>, cableNumber: Int): Boolean {
		val port = session.midiInputPorts[cableNumber] ?: return false
		try {
			for ((index, msg) in messages.withIndex()) {
				val hex = msg.joinToString(" ") { "%02X".format(it) }
				Log.midiDetail("MIDI API TX (port=$cableNumber): $hex")
				port.send(msg, 0, msg.size)
				// Delay between SysEx messages to allow device mode transitions
				if (index < messages.size - 1) {
					Thread.sleep(50)
				}
			}
			return true
		} catch (e: Exception) {
			Log.err("MIDI API send failed", e)
			return false
		}
	}

	private fun sendRawBuffer(session: DeviceSession, messages: List<ByteArray>, cableNumber: Int = 0) {
		// Try Android MIDI API first (handles SysEx properly)
		if (sendViaMidiApi(session, messages, cableNumber)) {
			Log.midiDetail("SysEx sent via MIDI API (port=$cableNumber) [${session.name}]")
			return
		}

		// Fallback: USB bulk transfer with manual SysEx encoding
		Log.midiDetail("MIDI API not available for port=$cableNumber, falling back to USB bulk transfer [${session.name}]")
		try {
			for ((index, msg) in messages.withIndex()) {
				val encoded = UsbMidiSysEx.encode(msg, cableNumber)
				Log.midiDetail("TX SysEx (USB): ${msg.joinToString(" ") { "%02X".format(it) }} (cable=$cableNumber) [${session.name}]")

				val conn = session.usbDeviceConnection
				val ep = session.usbEndpointOut
				if (conn == null || ep == null) {
					Log.midiDetail("TX SysEx (USB): no connection, message dropped [${session.name}]")
					return
				}
				var offset = 0
				while (offset < encoded.size) {
					val chunk = minOf(64, encoded.size - offset)
					val written = conn.bulkTransfer(ep, encoded, offset, chunk, USB_BULK_TIMEOUT_MS)
					if (written < 0) {
						Log.midiDetail("TX SysEx (USB): bulkTransfer failed ($written) at offset $offset [${session.name}]")
						return
					}
					offset += chunk
				}
				// Delay between SysEx messages to allow device mode transitions
				if (index < messages.size - 1) {
					Thread.sleep(50)
				}
			}
		} catch (e: RuntimeException) {
			Log.err("sendRawBuffer failed", e)
		}
	}

	private fun startReceiveLoop(session: DeviceSession, conn: UsbDeviceConnection, endpointIn: UsbEndpoint) {
		val previous = session.receiveJob
		session.receiveJob = ioScope.launch {
			// cancel() alone cannot interrupt a blocking bulkTransfer; wait for the old loop so
			// two loops never poll the same endpoint. The old loop sees a foreign connection in
			// its finally and stays silent, so the new device's "connected" is not followed by a
			// bogus "disconnected".
			previous?.cancelAndJoin()
			if (session.usbDeviceConnection !== conn) return@launch

			try {
				// Inside the try: onConnected() redraws through the controller, and a failure
				// there must tear this session down like any receive error.
				session.isRun = true
				withContext(Dispatchers.Main) {
					session.driver.onConnected()
				}
				Log.midiDetail("USB 시작 (${session.name})")

				val byteArray = ByteArray(endpointIn.maxPacketSize)
				// Flat int array: [cmd0,sig0,note0,vel0, cmd1,sig1,note1,vel1, ...]
				val eventBuf = IntArray(endpointIn.maxPacketSize)
				val rawInput = if (session.rawMidi) LaunchpadRawMidiInput() else null
				var fastFailures = 0

				while (isActive && session.usbDeviceConnection === conn) {
					val started = SystemClock.elapsedRealtime()
					val length = conn.bulkTransfer(
						endpointIn,
						byteArray,
						byteArray.size,
						1000
					)
					if (length >= 4 || (rawInput != null && length > 0)) {
						fastFailures = 0
						val snapshot = if (rawInput != null) {
							rawInput.decode(byteArray, length)
						} else {
							var eventCount = 0
							var i = 0
							// Whole 4-byte packets only: an interrupt endpoint with maxPacketSize 9
							// can return a length that is not a multiple of 4.
							while (i + 3 < length) {
								val b1 = byteArray[i + 1].toInt() and 0xFF
								if (b1 == 0xF8) { // Skip MIDI Clock
									i += 4
									continue
								}
								val base = eventCount * 4
								eventBuf[base] = byteArray[i].toInt()
								eventBuf[base + 1] = byteArray[i + 1].toInt()
								eventBuf[base + 2] = byteArray[i + 2].toInt()
								eventBuf[base + 3] = byteArray[i + 3].toInt()
								eventCount++
								i += 4
							}
							eventBuf.copyOf(eventCount * 4)
						}
						if (snapshot.isNotEmpty()) {
							// Copy to snapshot for safe Main thread dispatch.
							withContext(Dispatchers.Main) {
								for (base in snapshot.indices step 4) {
									session.driver.getSignal(snapshot[base], snapshot[base + 1], snapshot[base + 2], snapshot[base + 3])
								}
							}
						}
					} else if (length < 0) {
						// An idle device also returns -1, but only after the full 1000 ms
						// timeout; a detached device fails within a few milliseconds. Counting
						// only the fast failures tells the two apart without depending on the
						// same-millisecond coincidence the old heuristic needed (on ROMs where a
						// dead fd takes >= 1 ms to fail it never fired and the loop spun forever).
						if (SystemClock.elapsedRealtime() - started < 50) {
							if (++fastFailures > 10) break
						} else {
							fastFailures = 0
						}
					}
				}
			} catch (e: CancellationException) {
				throw e
			} catch (e: RuntimeException) {
				Log.err("MIDI receive loop error (${session.name})", e)
			} finally {
				Log.midiDetail("USB 끝 (${session.name})")
				withContext(NonCancellable + Dispatchers.Main) {
					// Only the loop that still owns the connection reports the disconnect;
					// a superseded loop's device has already been torn down by initDevice.
					if (session.usbDeviceConnection === conn) teardownSession(session, notify = true)
				}
			}
		}
	}

	private fun publishConnectedDevice(name: String) {
		connectedDevice = ConnectedDeviceSnapshot(
			name = name,
			eventId = SystemClock.elapsedRealtime()
		)
	}

	/**
	 * Releases everything one session was holding - MIDI API ports/device, USB interface
	 * claim, USB connection fd, and its send/init coroutines - then removes it from
	 * `sessions`. When notify is true (a real disconnect, not a superseded/replaced attempt),
	 * also demotes/promotes primary and MultiplexDriver state and fires the UI callbacks.
	 */
	private fun teardownSession(session: DeviceSession, notify: Boolean) {
		session.pendingInitJob?.cancel()
		session.pendingInitJob = null
		session.receiveJob?.cancel()
		session.pendingUsbClaim = null
		session.initSysExSent = false
		closeMidiApi(session)

		// Null the connection first: the receive loop and the send path compare against it.
		val conn = session.usbDeviceConnection
		session.usbDeviceConnection = null
		val iface = session.usbInterface
		session.usbInterface = null
		session.usbEndpointIn = null
		session.usbEndpointOut = null
		if (conn != null) {
			try {
				if (iface != null) conn.releaseInterface(iface)
			} catch (e: RuntimeException) {
				Log.err("USB releaseInterface failed (${session.name})", e)
			}
			try {
				conn.close()
			} catch (e: RuntimeException) {
				Log.err("USB close failed (${session.name})", e)
			}
		}
		session.transportLease?.close()
		session.transportLease = null
		session.sendJob?.cancel()
		session.sendChannel.close()

		session.isRun = false
		sessions.remove(session.usbDevice.deviceId)

		if (notify) {
			lastDisconnected = MidiConnectionStatus(session.usbDevice.deviceId, session.announcedName,
				MidiConnectionStatus.Phase.DISCONNECTED)
			session.driver.onDisconnected()

			val wasPrimary = session.usbDevice.deviceId == primarySessionId
			if (wasPrimary) {
				primarySessionId = sessions.values.firstOrNull()?.usbDevice?.deviceId
			}

			when {
				sessions.isEmpty() -> {
					_driver = Noting()
				}
				sessions.size == 1 && _driver is MultiplexDriver -> {
					// Back down to one pad - drop the multiplex wrapper and talk to
					// that pad's own driver directly again.
					_driver = sessions.values.first().driver
				}
				wasPrimary && _driver !is MultiplexDriver -> {
					// Single-pad mode, and the connected pad just disconnected -
					// promote whichever other pad is left, if any.
					_driver = sessions.values.firstOrNull()?.driver ?: Noting()
				}
				// else: MultiplexDriver stays in place (2+ pads still connected), or a
				// non-primary pad disconnected without affecting the primary - nothing
				// else to update.
			}

			connectedDevice = sessions.values.firstOrNull()?.let {
				ConnectedDeviceSnapshot(it.name, SystemClock.elapsedRealtime())
			}

			if (sessions.isEmpty()) {
				connectionObserver?.onDisconnected()
			}
		}
	}

	// Driver

	private fun transportReceiveListener(): DriverRef.OnReceiveSignalListener? {
		val receiver = onReceiveSignalListener ?: return null
		val input = transportObservation?.input ?: return receiver
		return object : DriverRef.OnReceiveSignalListener by receiver {
			override fun onPadTouch(x: Int, y: Int, upDown: Boolean, velocity: Int) {
				// A callback already in flight belongs to the connection that registered it.
				if (upDown && transportObservation?.input === input) input.pad(x, y)
				receiver.onPadTouch(x, y, upDown, velocity)
			}
		}
	}

	fun setDriverListener(
		target: DriverRef = driver,
		sendListener: DriverRef.OnSendSignalListener? = onSendSignalListener,
		receiveListener: DriverRef.OnReceiveSignalListener? = transportReceiveListener(),
	) {
		target.setOnCycleListener(onCycleListener)
		target.setOnGetSignalListener(receiveListener)
		target.setOnSendSignalListener(sendListener)
	}

	// Only firmware recognised at detection is reported; a later manual pick never claims it.
	private fun detectedFirmwareOf(driver: DriverRef): String? = when (driver) {
		is LaunchpadCoreFW -> "CoreFW"
		is LaunchpadPROCFW -> "Launchpad Open"
		else -> null
	}

	/** A virtual device (another app on this phone) owns the driver; read on the main thread. */
	internal var virtualTransportAttached = false
		private set

	/** Call on the main thread, after initConnection; closing also releases held controller input. */
	internal fun attachTransport(
		name: String,
		deviceDriver: DriverRef,
		output: DriverRef.OnSendSignalListener,
	): AutoCloseable {
		check(sessions.isEmpty() && connectedDevice == null && !virtualTransportAttached) { "A device is already connected" }
		installListeners()
		val previous = _driver
		previous.sendClearLed()
		previous.onDisconnected()
		virtualTransportAttached = true
		_driver = deviceDriver
		val observation = MidiInputObservation(SystemClock.elapsedRealtime())
		transportObservation = TransportObservation(MidiConnectionStatus(TRANSPORT_SESSION_ID, name,
			MidiConnectionStatus.Phase.WAITING, firmware = detectedFirmwareOf(deviceDriver),
			modelUnknown = deviceDriver is MasterKeyboard), observation)
		setDriverListener(deviceDriver, sendListener = output)
		var closed = false
		val attachment = AutoCloseable {
			if (!closed) {
				closed = true
				// Cleared first so the controller's detach callback already sees the device gone.
				virtualTransportAttached = false
				// Each cleanup is independent: a failed LED write must still release held sounds.
				runCatching { deviceDriver.sendClearLed() }
				runCatching { deviceDriver.onDisconnected() }
				transportObservation?.takeIf { it.input === observation }?.let {
					lastDisconnected = it.status.copy(phase = MidiConnectionStatus.Phase.DISCONNECTED)
					transportObservation = null
				}
				connectedDevice = null
				if (_driver === deviceDriver) {
					_driver = previous
					runCatching { listener?.onChangeDriver(previous) }
				}
				runCatching { connectionObserver?.onDisconnected() }
				deviceDriver.setOnGetSignalListener(null)
				deviceDriver.setOnSendSignalListener(null)
				deviceDriver.setOnCycleListener(null)
			}
		}
		try {
			deviceDriver.initialize()
			publishConnectedDevice(name)
			deviceDriver.onConnected()
			listener?.onChangeDriver(deviceDriver)
			listener?.onConnectedListener()
			connectedDevice?.let { connectionObserver?.onConnected(it) }
			return attachment
		} catch (e: Exception) {
			attachment.close()
			throw e
		}
	}

	// Read-only snapshot of every currently connected pad, for UI that wants to let the
	// person pick a model per physical device (rather than only ever targeting the primary).
	data class SessionSummary(
		val sessionId: Int,
		val deviceName: String,
		val driverClass: KClass<out DriverRef>,
		val isPrimary: Boolean,
	)

	val connectedSessions: List<SessionSummary>
		get() = sessions.values.map {
			SessionSummary(
				sessionId = it.usbDevice.deviceId,
				deviceName = it.name,
				driverClass = it.driver::class,
				isPrimary = it.usbDevice.deviceId == primarySessionId,
			)
		}

	fun driverForSession(sessionId: Int): DriverRef? = sessions[sessionId]?.driver

	// Sets the model/driver for one specific connected pad, identified by SessionSummary.sessionId.
	// Unlike assigning `driver` directly, this always targets exactly the requested physical
	// device and never disturbs the MultiplexDriver dispatcher other pads rely on - this is
	// the one to use from a per-device picker UI.
	fun setDriverForSession(sessionId: Int, value: DriverRef) {
		val target = sessions[sessionId] ?: return

		val oldTargetDriver = target.driver
		oldTargetDriver.sendClearLed()
		oldTargetDriver.onDisconnected()

		target.driver = value
		target.manuallyChosen = true
		setDriverListener(value, makeSendListener(target), makeReceiveListener(target))
		try {
			value.initialize()
			value.onConnected()
		} catch (e: RuntimeException) {
			// Matches the top-level `driver` setter: a bad SysEx send must not crash the
			// caller (MidiSelectActivity's click handler).
			Log.err("Driver set failed", e)
		}

		// Keep the public `driver` property in sync when there's only one pad connected
		// (no MultiplexDriver in play) and this is that pad.
		if (sessionId == primarySessionId && _driver !is MultiplexDriver) {
			_driver = value
		}

		listener?.onChangeDriver(value)
	}

	// Controller

	fun removeController(target: MidiController) {
		if (controller != null && controller === target)
			controller = null
	}

	interface Listener {
		fun onConnectedListener()

		fun onChangeDriver(driverRef: DriverRef)

		fun onUiLog(log: String)
	}

	interface ConnectionObserver {
		fun onConnected(snapshot: ConnectedDeviceSnapshot)
		fun onDisconnected()
	}

	data class ConnectedDeviceSnapshot(
		val name: String,
		val eventId: Long,
	)
}

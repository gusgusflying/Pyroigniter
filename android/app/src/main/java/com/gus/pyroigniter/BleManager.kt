package com.gus.pyroigniter

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Bluetooth LE hub: one scanner, any number of firing boxes connected at once.
 *
 * Each box gets its own [BoxLink] (its own GATT connection, write queue and 1 s
 * PING heartbeat), so one slow or lost box never holds up the others. The board
 * type (ESP32 or Arduino + HM-10) is detected from the advertisement and confirmed
 * from the GATT services after connecting.
 */
@SuppressLint("MissingPermission")
class BleManager(private val context: Context, private val scope: CoroutineScope) {

    companion object {
        private const val SCAN_MS = 15_000L
        private val BOX_NO = Regex("(\\d+)\\s*$")
        fun boxNumberFromName(name: String): Int? = BOX_NO.find(name)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..99 }
    }

    enum class Link { CONNECTING, PAIRING, READY, LOST }
    data class Found(val name: String, val address: String, val rssi: Int, val type: BoardType)
    /** [atNanos]: System.nanoTime() when the notification arrived (advanced-mode timing probes). */
    data class Msg(val address: String, val text: String, val atNanos: Long = System.nanoTime())
    data class LinkInfo(val address: String, val name: String, val link: Link, val type: BoardType?)

    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning
    private val _devices = MutableStateFlow<List<Found>>(emptyList())
    val devices: StateFlow<List<Found>> = _devices
    private val _links = MutableStateFlow<Map<String, LinkInfo>>(emptyMap())
    val links: StateFlow<Map<String, LinkInfo>> = _links
    private val _incoming = MutableSharedFlow<Msg>(extraBufferCapacity = 256)
    val incoming: SharedFlow<Msg> = _incoming
    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val errors: SharedFlow<String> = _errors

    private val boxes = mutableMapOf<String, BoxLink>()
    private var scanJob: Job? = null

    val isBluetoothOn: Boolean get() = adapter?.isEnabled == true

    // --------------------------------------------------------------- scanning
    private val scanCb = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, r: ScanResult) {
            val name = r.scanRecord?.deviceName ?: r.device.name ?: return
            val uuids = r.scanRecord?.serviceUuids?.map { it.uuid }.orEmpty()
            val type = when {
                BoardType.ESP32.serviceUuid in uuids -> BoardType.ESP32
                BoardType.ARDUINO_HM10.serviceUuid in uuids -> BoardType.ARDUINO_HM10
                BoardType.ARDUINO_HM10.namePrefixes.any { name.startsWith(it, ignoreCase = true) } -> BoardType.ARDUINO_HM10
                else -> return
            }
            if (r.device.address in boxes) return
            val f = Found(name, r.device.address, r.rssi, type)
            _devices.update { list -> (list.filterNot { it.address == f.address } + f).sortedBy { it.name } }
        }
        override fun onScanFailed(errorCode: Int) {
            _errors.tryEmit("Scan failed (code $errorCode)")
            _scanning.value = false
        }
    }

    fun startScan() {
        if (!isBluetoothOn) { _errors.tryEmit("Bluetooth is off"); return }
        if (_scanning.value) return
        _devices.value = emptyList()
        // HM-10 modules often don't advertise their service, so scan everything and filter above.
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        adapter?.bluetoothLeScanner?.startScan(null, settings, scanCb) ?: run {
            _errors.tryEmit("BLE scanner unavailable"); return
        }
        _scanning.value = true
        scanJob?.cancel()
        scanJob = scope.launch { delay(SCAN_MS); stopScan() }
    }

    fun stopScan() {
        scanJob?.cancel()
        runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCb) }
        _scanning.value = false
    }

    // ------------------------------------------------------------- connection
    fun connect(found: Found) {
        if (found.address in boxes) return
        val dev = adapter?.getRemoteDevice(found.address) ?: return
        _devices.update { l -> l.filterNot { it.address == found.address } }
        val box = BoxLink(dev, found.name, found.type)
        boxes[found.address] = box
        box.connect()
    }

    fun disconnect(address: String) {
        boxes.remove(address)?.close()
        _links.update { it - address }
    }

    fun disconnectAll() = boxes.keys.toList().forEach(::disconnect)

    /** Sends a command to one box. Returns true once the box acknowledged the write. */
    suspend fun send(address: String, cmd: String): Boolean = boxes[address]?.send(cmd) ?: false

    /** Like [send]; [onIssue] gets System.nanoTime() the moment the write is handed to the radio. */
    suspend fun sendTimed(address: String, cmd: String, onIssue: (Long) -> Unit): Boolean = boxes[address]?.send(cmd, onIssue) ?: false

    /** Advanced mode: ask every link for the shortest connection interval (lower, steadier latency). */
    @Volatile var highPriority = false
        set(v) { field = v; boxes.values.forEach { it.applyPriority() } }

    private fun publish(b: BoxLink) {
        if (boxes[b.dev.address] !== b) return
        _links.update { it + (b.dev.address to LinkInfo(b.dev.address, b.name, b.link, b.confirmedType)) }
    }

    // ================================================================ one box
    private inner class BoxLink(val dev: BluetoothDevice, val name: String, private val hint: BoardType) {
        @Volatile var link = Link.CONNECTING
        @Volatile var confirmedType: BoardType? = null
        private val board get() = confirmedType ?: hint
        private var gatt: BluetoothGatt? = null
        private var rx: BluetoothGattCharacteristic? = null
        private val opMutex = Mutex()
        @Volatile private var pendingOp: CompletableDeferred<Int>? = null
        @Volatile private var mtuWait: CompletableDeferred<Int>? = null
        private var heartbeatJob: Job? = null
        private var bondReceiverRegistered = false
        private val lineBuf = StringBuilder()
        @Volatile private var closed = false

        fun connect() {
            updateLink(Link.CONNECTING)
            gatt = dev.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
        }

        fun close() {
            closed = true
            heartbeatJob?.cancel()
            runCatching { gatt?.disconnect() }
            runCatching { gatt?.close() }
            gatt = null; rx = null
            pendingOp?.complete(-1)
            unregisterBondReceiver()
        }

        private fun updateLink(l: Link) { link = l; publish(this) }

        private fun lost(msg: String?) {
            if (closed) return
            msg?.let { _errors.tryEmit(it) }
            close()
            closed = false
            updateLink(Link.LOST)
            boxes.remove(dev.address)
            _links.update { it - dev.address }
        }

        private val bondReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val d: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
                    i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                else @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                if (d?.address != dev.address) return
                when (i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)) {
                    BluetoothDevice.BOND_BONDED -> { unregisterBondReceiver(); gatt?.discoverServices() }
                    BluetoothDevice.BOND_NONE -> lost("$name: pairing failed or was cancelled — check the passkey")
                }
            }
        }

        private fun registerBondReceiver() {
            if (bondReceiverRegistered) return
            val f = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(bondReceiver, f, Context.RECEIVER_EXPORTED)
            else context.registerReceiver(bondReceiver, f)
            bondReceiverRegistered = true
        }

        private fun unregisterBondReceiver() {
            if (!bondReceiverRegistered) return
            runCatching { context.unregisterReceiver(bondReceiver) }
            bondReceiverRegistered = false
        }

        private val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    if (g.device.bondState == BluetoothDevice.BOND_BONDED) {
                        g.discoverServices()
                    } else {
                        // The firmware requires an authenticated (passkey) link, so bond first.
                        updateLink(Link.PAIRING)
                        registerBondReceiver()
                        g.device.createBond()
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    val wasReady = link == Link.READY
                    lost(when {
                        wasReady -> "$name: connection lost — box has auto-disarmed"
                        status != BluetoothGatt.GATT_SUCCESS -> "$name: connect failed (status $status)"
                        else -> null
                    })
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                // Confirm the board type from the services actually present.
                val type = BoardType.entries.firstOrNull { g.getService(it.serviceUuid) != null }
                val svc = type?.let { g.getService(it.serviceUuid) }
                val tx = svc?.getCharacteristic(type.txUuid)
                rx = svc?.getCharacteristic(type.rxUuid)
                if (type == null || tx == null || rx == null) {
                    lost("$name: no firing-module service found"); return
                }
                confirmedType = type
                scope.launch {
                    if (type.requestMtu) {
                        val mtu = CompletableDeferred<Int>().also { mtuWait = it }
                        if (g.requestMtu(247)) withTimeoutOrNull(3000) { mtu.await() }
                        mtuWait = null
                    }
                    g.setCharacteristicNotification(tx, true)
                    val ok = writeDescriptor(g, tx.getDescriptor(CCCD), BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    if (!ok) { lost("$name: couldn't subscribe to status — re-pair the box"); return@launch }
                    updateLink(Link.READY)
                    applyPriority()
                    send("STATUS")
                    startHeartbeat()
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                mtuWait?.complete(mtu)
                if (board.requestMtu && mtu < 210) _errors.tryEmit("$name: low BLE MTU ($mtu)")
            }

            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
                pendingOp?.complete(status)
            }

            override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
                pendingOp?.complete(status)
            }

            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
                if (c.uuid == board.txUuid) deliver(value)
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION")
                if (c.uuid == board.txUuid) deliver(c.value ?: return)
            }
        }

        /** ESP32: one notification = one message. HM-10: reassemble '\n'-terminated lines. */
        private fun deliver(bytes: ByteArray) {
            val text = bytes.toString(Charsets.UTF_8)
            if (!board.lineFramed) { _incoming.tryEmit(Msg(dev.address, text)); return }
            synchronized(lineBuf) {
                lineBuf.append(text)
                while (true) {
                    val nl = lineBuf.indexOf("\n")
                    if (nl < 0) break
                    val line = lineBuf.substring(0, nl).trim()
                    lineBuf.delete(0, nl + 1)
                    if (line.isNotEmpty()) _incoming.tryEmit(Msg(dev.address, line))
                }
                if (lineBuf.length > 1024) lineBuf.setLength(0)
            }
        }

        private suspend fun writeDescriptor(g: BluetoothGatt, d: BluetoothGattDescriptor?, v: ByteArray): Boolean {
            d ?: return false
            return opMutex.withLock {
                val op = CompletableDeferred<Int>().also { pendingOp = it }
                val started = if (Build.VERSION.SDK_INT >= 33) {
                    g.writeDescriptor(d, v) == BluetoothGatt.GATT_SUCCESS
                } else {
                    @Suppress("DEPRECATION") run { d.value = v; g.writeDescriptor(d) }
                }
                started && withTimeoutOrNull(5000) { op.await() } == BluetoothGatt.GATT_SUCCESS
            }
        }

        @SuppressLint("MissingPermission")
        fun applyPriority() {
            runCatching { gatt?.requestConnectionPriority(if (highPriority) BluetoothGatt.CONNECTION_PRIORITY_HIGH else BluetoothGatt.CONNECTION_PRIORITY_BALANCED) }
        }

        suspend fun send(cmd: String, onIssue: ((Long) -> Unit)? = null): Boolean {
            val g = gatt ?: return false
            val c = rx ?: return false
            val payload = if (board.lineFramed) "$cmd\n" else cmd
            val chunks = payload.toByteArray(Charsets.UTF_8).toList().chunked(board.maxWriteBytes).map { it.toByteArray() }
            return opMutex.withLock {
                chunks.all { bytes ->
                    val op = CompletableDeferred<Int>().also { pendingOp = it }
                    val type = board.writeType
                    onIssue?.invoke(System.nanoTime())
                    val started = if (Build.VERSION.SDK_INT >= 33) {
                        g.writeCharacteristic(c, bytes, type) == BluetoothGatt.GATT_SUCCESS
                    } else {
                        @Suppress("DEPRECATION") run { c.writeType = type; c.value = bytes; g.writeCharacteristic(c) }
                    }
                    started && withTimeoutOrNull(3000) { op.await() } == BluetoothGatt.GATT_SUCCESS
                }
            }
        }

        private fun startHeartbeat() {
            heartbeatJob?.cancel()
            heartbeatJob = scope.launch {
                while (isActive && link == Link.READY) {
                    send("PING")
                    delay(1000)
                }
            }
        }
    }
}

private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

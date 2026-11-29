package com.gus.pyroigniter

import android.bluetooth.BluetoothGattCharacteristic
import java.util.UUID

/**
 * Which firing-module hardware the app talks to. Both speak the same text
 * protocol; they differ only in how Bluetooth carries it.
 */
enum class BoardType(
    val label: String,
    val detail: String,
    val serviceUuid: UUID,
    val rxUuid: UUID,               // phone -> board
    val txUuid: UUID,               // board -> phone (notify)
    val requestMtu: Boolean,        // ESP32 supports a large MTU; HM-10 is fixed at 23
    val writeType: Int,
    val lineFramed: Boolean,        // HM-10 splits data into 20-byte packets: messages end in '\n'
    val maxWriteBytes: Int,
    val staleMs: Long,              // no status for this long = link considered dead
    val namePrefixes: List<String>, // used where the module doesn't advertise its service
) {
    ESP32(
        label = "ESP32",
        detail = "Built-in Bluetooth",
        serviceUuid = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e"),
        rxUuid = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e"),
        txUuid = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e"),
        requestMtu = true,
        writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
        lineFramed = false,
        maxWriteBytes = 180,
        staleMs = 2000,
        namePrefixes = emptyList(),
    ),
    ARDUINO_HM10(
        label = "Arduino + HM-10",
        detail = "Uno / Nano with HM-10 module",
        serviceUuid = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb"),
        rxUuid = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb"),
        txUuid = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb"),
        requestMtu = false,
        writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE,
        lineFramed = true,
        maxWriteBytes = 20,
        staleMs = 3500,               // the Arduino sends status every 1 s over a slower link
        namePrefixes = listOf("PyroIgniter", "HMSoft", "BT05", "MLT-BT05"),
    );
}

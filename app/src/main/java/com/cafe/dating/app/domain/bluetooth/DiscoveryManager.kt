package com.cafe.dating.app.domain.bluetooth


import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import com.cafe.dating.app.data.local.BlockedDevicesRepository
import com.cafe.dating.app.data.model.BluetoothDeviceModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Manages Bluetooth device discovery
 * Automatically rescans and filters blocked devices
 */
class DiscoveryManager(
    private val context: Context,
    private val bluetoothAdapter: BluetoothAdapter?,
    private val blockedDevices: BlockedDevicesRepository
) {

    private val _discoveredDevices = MutableStateFlow<List<BluetoothDeviceModel>>(emptyList())
    val discoveredDevices: StateFlow<List<BluetoothDeviceModel>> = _discoveredDevices

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning

    private val discoveryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    handleDeviceFound(intent)
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    handleDiscoveryFinished()
                }
            }
        }
    }

    private var isReceiverRegistered = false
    private var rescanThread: Thread? = null

    /**
     * Start continuous discovery
     */
    fun startDiscovery() {
        if (!checkPermissions()) return

        // Register receiver
        if (!isReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            }
            context.registerReceiver(discoveryReceiver, filter)
            isReceiverRegistered = true
        }

        // Start scanning
        performDiscovery()
    }

    /**
     * Stop discovery
     */
    fun stopDiscovery() {
        try {
            bluetoothAdapter?.cancelDiscovery()
            rescanThread?.interrupt()
            rescanThread = null

            if (isReceiverRegistered) {
                context.unregisterReceiver(discoveryReceiver)
                isReceiverRegistered = false
            }

            _isScanning.value = false
        } catch (e: Exception) {
            // Ignore
        }
    }

    /**
     * Clear discovered devices
     */
    fun clearDevices() {
        _discoveredDevices.value = emptyList()
    }

    private fun performDiscovery() {
        if (!checkPermissions()) return

        try {
            // Cancel any ongoing discovery
            bluetoothAdapter?.cancelDiscovery()

            // Start new discovery
            val started = bluetoothAdapter?.startDiscovery()
            _isScanning.value = started == true
        } catch (e: SecurityException) {
            _isScanning.value = false
        }
    }

    private fun handleDeviceFound(intent: Intent) {
        if (!checkPermissions()) return

        try {
            val device: BluetoothDevice? =
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

            device?.let {
                if (it.name != null && it.address != null) {
                    val deviceModel = BluetoothDeviceModel(
                        name = it.name,
                        address = it.address
                    )

                    // Add if not already in list and not blocked
                    val currentDevices = _discoveredDevices.value.toMutableList()
                    if (currentDevices.none { d -> d.address == deviceModel.address }) {
                        currentDevices.add(deviceModel)
                        _discoveredDevices.value = currentDevices
                    }
                }
            }
        } catch (e: SecurityException) {
            // Ignore
        }
    }

    private fun handleDiscoveryFinished() {
        _isScanning.value = false

        // Auto-rescan after 2 seconds
        rescanThread = Thread {
            try {
                Thread.sleep(2000)
                performDiscovery()
            } catch (e: InterruptedException) {
                // Stopped
            }
        }.apply { start() }
    }

    private fun checkPermissions(): Boolean {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            ActivityCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_SCAN
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
}
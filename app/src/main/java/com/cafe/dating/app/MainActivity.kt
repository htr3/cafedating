package com.cafe.dating.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import com.cafe.dating.app.ui.theme.CafeDatingAppTheme
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

data class BtDevice(
    val name: String,
    val address: String
)

data class ChatMessage(
    val message: String,
    val isSent: Boolean
)

class MainActivity : ComponentActivity() {

    private val APP_UUID: UUID =
        UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private val discoveredDevices = mutableStateListOf<BtDevice>()
    private val chatMessages = mutableStateListOf<ChatMessage>()
    private val isConnected = mutableStateOf(false)
    private val connectedDeviceName = mutableStateOf("")

    private val bluetoothAdapter: BluetoothAdapter? =
        BluetoothAdapter.getDefaultAdapter()

    private var currentSocket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    private var isServerMode = false

    private val discoveryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device: BluetoothDevice? =
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

                    device?.let {
                        if (!hasBluetoothPermission()) return

                        try {
                            if (it.name != null &&
                                discoveredDevices.none { d -> d.address == it.address }
                            ) {
                                discoveredDevices.add(
                                    BtDevice(it.name, it.address)
                                )
                            }
                        } catch (e: SecurityException) {
                            // Handle permission error
                        }
                    }
                }
            }
        }
    }
    


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()

        checkBluetoothSupport()
        requestBluetoothPermissions()
        enableBluetooth()

        // Register broadcast receiver for device discovery
        val filter = IntentFilter(BluetoothDevice.ACTION_FOUND)
        registerReceiver(discoveryReceiver, filter)

        setContent {
            CafeDatingAppTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    if (isConnected.value) {
                        ChatScreen(
                            modifier = Modifier.padding(innerPadding),
                            messages = chatMessages,
                            connectedDeviceName = connectedDeviceName.value,
                            onSendMessage = { message -> sendMessage(message) },
                            onDisconnect = { disconnect() }
                        )
                    } else {
                        BluetoothScreen(
                            modifier = Modifier.padding(innerPadding),
                            devices = discoveredDevices,
                            onStartServer = { safeStartServer() },
                            onScan = { startDiscovery() },
                            onDeviceClick = { device -> connectToDevice(device) }
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        disconnect()
        try {
            unregisterReceiver(discoveryReceiver)
        } catch (e: IllegalArgumentException) {
            // Receiver was already unregistered
        }
    }

    private fun checkBluetoothSupport() {
        if (bluetoothAdapter == null) {
            Toast.makeText(
                this,
                "Bluetooth not supported on this device",
                Toast.LENGTH_LONG
            ).show()
            finish()
        }
    }

    private fun enableBluetooth() {
        if (!hasBluetoothPermission()) {
            Toast.makeText(
                this,
                "Bluetooth permission not granted",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        try {
            if (bluetoothAdapter?.isEnabled == false) {
                val intent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                startActivity(intent)
            }
        } catch (e: SecurityException) {
            Toast.makeText(
                this,
                "Cannot enable Bluetooth: ${e.message}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private val permissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { permissions ->
            val allGranted = permissions.values.all { it }
            if (allGranted) {
                Toast.makeText(
                    this,
                    "Bluetooth permissions granted",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(
                    this,
                    "Some permissions were denied. App may not work properly.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

    private fun requestBluetoothPermissions() {
        val permissionsNeeded = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ActivityCompat.checkSelfPermission(
                    this,
                    Manifest.permission.BLUETOOTH_CONNECT
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                permissionsNeeded.add(Manifest.permission.BLUETOOTH_CONNECT)
            }

            if (ActivityCompat.checkSelfPermission(
                    this,
                    Manifest.permission.BLUETOOTH_SCAN
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                permissionsNeeded.add(Manifest.permission.BLUETOOTH_SCAN)
            }

            if (ActivityCompat.checkSelfPermission(
                    this,
                    Manifest.permission.BLUETOOTH_ADVERTISE
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                permissionsNeeded.add(Manifest.permission.BLUETOOTH_ADVERTISE)
            }
        }

        // Location permission is REQUIRED for Bluetooth scanning on Android 10+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (ActivityCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                permissionsNeeded.add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }

        if (permissionsNeeded.isNotEmpty()) {
            permissionLauncher.launch(permissionsNeeded.toTypedArray())
        }
    }

    private fun makeDiscoverable() {
        if (!hasBluetoothPermission()) {
            Toast.makeText(
                this,
                "Bluetooth permission not granted",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        try {
            val discoverableIntent =
                Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
            discoverableIntent.putExtra(
                BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300
            )
            startActivity(discoverableIntent)
        } catch (e: SecurityException) {
            Toast.makeText(
                this,
                "Cannot make device discoverable: ${e.message}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun hasBluetoothPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED &&
                    ActivityCompat.checkSelfPermission(
                        this,
                        Manifest.permission.BLUETOOTH_ADVERTISE
                    ) == PackageManager.PERMISSION_GRANTED &&
                    ActivityCompat.checkSelfPermission(
                        this,
                        Manifest.permission.BLUETOOTH_SCAN
                    ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun safeStartServer() {
        if (!hasBluetoothPermission()) {
            Toast.makeText(
                this,
                "Requesting Bluetooth permissions...",
                Toast.LENGTH_SHORT
            ).show()
            requestBluetoothPermissions()
            return
        }

        if (bluetoothAdapter?.isEnabled == false) {
            Toast.makeText(
                this,
                "Please enable Bluetooth first",
                Toast.LENGTH_SHORT
            ).show()
            enableBluetooth()
            return
        }

        startServerInternal()
    }

    private fun startServerInternal() {
        makeDiscoverable()
        isServerMode = true

        Thread {
            try {
                val serverSocket =
                    bluetoothAdapter?.listenUsingRfcommWithServiceRecord(
                        "BT_CHAT", APP_UUID
                    )

                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Bluetooth server started. Waiting for connection...",
                        Toast.LENGTH_SHORT
                    ).show()
                }

                val socket = serverSocket?.accept() // BLOCKS until connection

                currentSocket = socket
                inputStream = socket?.inputStream
                outputStream = socket?.outputStream

                runOnUiThread {
                    isConnected.value = true
                    connectedDeviceName.value = "Connected Device"
                    chatMessages.clear()
                    Toast.makeText(
                        this,
                        "Device Connected!",
                        Toast.LENGTH_SHORT
                    ).show()
                }

                // Start listening for messages
                listenForMessages()

            } catch (e: SecurityException) {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Bluetooth permission denied",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Error starting server: ${e.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }.start()
    }

    private fun startDiscovery() {
        if (!hasBluetoothPermission()) {
            Toast.makeText(this, "Requesting permissions...", Toast.LENGTH_SHORT).show()
            requestBluetoothPermissions()
            return
        }

        // Check location permission for Android 10+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (ActivityCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                Toast.makeText(
                    this,
                    "Location permission required for Bluetooth scanning",
                    Toast.LENGTH_LONG
                ).show()
                requestBluetoothPermissions()
                return
            }
        }

        try {
            discoveredDevices.clear()

            // Cancel any ongoing discovery first
            if (bluetoothAdapter?.isDiscovering == true) {
                bluetoothAdapter?.cancelDiscovery()
            }

            val started = bluetoothAdapter?.startDiscovery()
            if (started == true) {
                Toast.makeText(this, "Scanning for devices... (12 seconds)", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "Failed to start scanning", Toast.LENGTH_SHORT).show()
            }
        } catch (e: SecurityException) {
            Toast.makeText(
                this,
                "Cannot start discovery: ${e.message}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun connectToDevice(device: BtDevice) {
        if (!hasBluetoothPermission()) {
            Toast.makeText(this, "Bluetooth permission denied", Toast.LENGTH_SHORT).show()
            return
        }

        isServerMode = false

        Thread {
            try {
                // Cancel discovery to improve connection speed
                bluetoothAdapter?.cancelDiscovery()

                val bluetoothDevice = bluetoothAdapter?.getRemoteDevice(device.address)
                val socket = bluetoothDevice?.createRfcommSocketToServiceRecord(APP_UUID)

                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Connecting to ${device.name}...",
                        Toast.LENGTH_SHORT
                    ).show()
                }

                socket?.connect()

                currentSocket = socket
                inputStream = socket?.inputStream
                outputStream = socket?.outputStream

                runOnUiThread {
                    isConnected.value = true
                    connectedDeviceName.value = device.name
                    chatMessages.clear()
                    Toast.makeText(
                        this,
                        "Device Connected!",
                        Toast.LENGTH_SHORT
                    ).show()
                }

                // Start listening for messages
                listenForMessages()

            } catch (e: SecurityException) {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Permission denied: ${e.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: IOException) {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Connection failed: ${e.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Error connecting: ${e.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }.start()
    }

    private fun listenForMessages() {
        Thread {
            val buffer = ByteArray(1024)
            var bytes: Int

            try {
                while (isConnected.value) {
                    bytes = inputStream?.read(buffer) ?: -1
                    if (bytes > 0) {
                        val message = String(buffer, 0, bytes)
                        runOnUiThread {
                            chatMessages.add(ChatMessage(message, false))
                        }
                    }
                }
            } catch (e: IOException) {
                runOnUiThread {
                    if (isConnected.value) {
                        Toast.makeText(
                            this,
                            "Connection lost",
                            Toast.LENGTH_SHORT
                        ).show()
                        disconnect()
                    }
                }
            }
        }.start()
    }

    private fun sendMessage(message: String) {
        if (message.isBlank()) return

        Thread {
            try {
                outputStream?.write(message.toByteArray())
                outputStream?.flush()

                runOnUiThread {
                    chatMessages.add(ChatMessage(message, true))
                }
            } catch (e: IOException) {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Failed to send message",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }.start()
    }

    private fun disconnect() {
        try {
            isConnected.value = false
            inputStream?.close()
            outputStream?.close()
            currentSocket?.close()
            inputStream = null
            outputStream = null
            currentSocket = null
        } catch (e: IOException) {
            // Ignore
        }
    }
}

@Composable
fun BluetoothScreen(
    modifier: Modifier = Modifier,
    devices: List<BtDevice>,
    onStartServer: () -> Unit,
    onScan: () -> Unit,
    onDeviceClick: (BtDevice) -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top
    ) {
        Text(
            text = "Café Dating App - Bluetooth",
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(bottom = 24.dp)
        )

        Button(
            onClick = onStartServer,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
        ) {
            Text("Start Bluetooth Server")
        }

        Button(
            onClick = onScan,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
        ) {
            Text("Scan Nearby Devices")
        }

        Divider(modifier = Modifier.padding(vertical = 8.dp))

        if (devices.isNotEmpty()) {
            Text(
                text = "Discovered Devices (Tap to Connect):",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(vertical = 8.dp)
            )

            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(devices) { device ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onDeviceClick(device) },
                        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            Text(
                                text = device.name,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = device.address,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        } else {
            Text(
                text = "No devices found yet.\nScan to discover nearby devices.",
                modifier = Modifier.padding(top = 16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun ChatScreen(
    modifier: Modifier = Modifier,
    messages: List<ChatMessage>,
    connectedDeviceName: String,
    onSendMessage: (String) -> Unit,
    onDisconnect: () -> Unit
) {
    var messageText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        // Header
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Connected to:",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = connectedDeviceName,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Button(onClick = onDisconnect) {
                    Text("Disconnect")
                }
            }
        }

        // Messages
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages) { message ->
                ChatBubble(message = message)
            }
        }

        // Input field
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = messageText,
                onValueChange = { messageText = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Type a message...") },
                maxLines = 3
            )
            Button(
                onClick = {
                    if (messageText.isNotBlank()) {
                        onSendMessage(messageText)
                        messageText = ""
                    }
                },
                modifier = Modifier.align(Alignment.CenterVertically)
            ) {
                Text("Send")
            }
        }
    }
}

@Composable
fun ChatBubble(message: ChatMessage) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.isSent) Arrangement.End else Arrangement.Start
    ) {
        Card(
            modifier = Modifier.widthIn(max = 280.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (message.isSent)
                    MaterialTheme.colorScheme.primary
                else
                    MaterialTheme.colorScheme.secondaryContainer
            )
        ) {
            Text(
                text = message.message,
                modifier = Modifier.padding(12.dp),
                color = if (message.isSent)
                    MaterialTheme.colorScheme.onPrimary
                else
                    MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}
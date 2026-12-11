package com.leoportilla.drivecore

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { DriveCoreScreen() }
    }
}

private val DriveBlack = Color(0xFF080808)
private val DrivePanel = Color(0xFF171717)
private val DriveLine = Color(0xFF303030)
private val DriveWhite = Color(0xFFF5F5F5)
private val DriveMuted = Color(0xFF9B9B9B)
private val DriveGreen = Color(0xFF80CBC4)

@Composable
private fun DriveCoreScreen() {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val bluetoothManager = remember { context.getSystemService(BluetoothManager::class.java) }
    val bluetoothAdapter = remember { bluetoothManager?.adapter }

    var hasPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.BLUETOOTH_CONNECT
                ) == PackageManager.PERMISSION_GRANTED
        )
    }
    var status by remember { mutableStateOf("Pronto para conectar") }
    var devices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    var showAllDevices by remember { mutableStateOf(false) }
    var uconnectMenuExpanded by remember { mutableStateOf(false) }
    var uconnectConnected by remember { mutableStateOf(false) }
    var uconnectStatus by remember { mutableStateOf("Aguardando conexão com o rádio") }
    var selectedUconnectAddress by remember {
        mutableStateOf(context.getSharedPreferences("drivecore", 0).getString("uconnect_address", null))
    }
    var reading by remember { mutableStateOf(ObdReading()) }
    var connected by remember { mutableStateOf(false) }
    var tripActive by remember { mutableStateOf(false) }
    var tripDistance by remember { mutableStateOf(0.0) }
    var tripStartMs by remember { mutableStateOf<Long?>(null) }
    var stoppedSinceMs by remember { mutableStateOf<Long?>(null) }
    var previousSampleMs by remember { mutableStateOf<Long?>(null) }
    var previousSpeed by remember { mutableStateOf<Int?>(null) }
    var manager by remember { mutableStateOf<Obd2Manager?>(null) }

    fun loadPairedDevices() {
        if (bluetoothAdapter == null) {
            status = "Este aparelho não possui Bluetooth."
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasPermission) {
            status = "Autorize o Bluetooth para localizar seus adaptadores pareados."
            return
        }
        try {
            devices = bluetoothAdapter.bondedDevices?.toList()?.sortedBy { it.name ?: it.address }
                ?: emptyList()
            status = if (devices.isEmpty()) {
                "Nenhum adaptador pareado. Pareie o ELM327 nas configurações Bluetooth do Android."
            } else {
                "${devices.size} dispositivo(s) pareado(s)."
            }
        } catch (_: SecurityException) {
            status = "Permissão Bluetooth necessária."
        }
    }

    DisposableEffect(selectedUconnectAddress, hasPermission) {
        if (selectedUconnectAddress == null || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasPermission)) {
            uconnectConnected = false
            uconnectStatus = if (selectedUconnectAddress == null) "Selecione o Uconnect" else "Permissão Bluetooth necessária"
            onDispose { }
        } else {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent?.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent?.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    if (device?.address == selectedUconnectAddress) {
                        when (intent?.action) {
                            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                                uconnectConnected = true
                                uconnectStatus = "Uconnect conectado"
                            }
                            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                                uconnectConnected = false
                                uconnectStatus = "Uconnect desconectado"
                            }
                        }
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(receiver, filter)
            }
            onDispose {
                try { context.unregisterReceiver(receiver) } catch (_: IllegalArgumentException) { }
            }
        }
    }

    val likelyObdDevices = devices.filter { device ->
        val name = try { device.name.orEmpty().uppercase(Locale.ROOT) } catch (_: SecurityException) { "" }
        listOf("OBD", "ELM", "V-LINK", "VGATE", "VIECAR", "OBDLINK", "KONNWEI", "CARISTA", "V-LINKER").any { name.contains(it) }
    }
    val displayedDevices = if (showAllDevices || likelyObdDevices.isEmpty()) devices else likelyObdDevices

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        if (granted) loadPairedDevices() else status = "Permissão Bluetooth negada."
    }

    fun requestBluetoothPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasPermission) {
            permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            loadPairedDevices()
        }
    }

    fun connectTo(device: BluetoothDevice) {
        manager?.disconnect()
        connected = false
        reading = ObdReading()
        manager = Obd2Manager(
            onStatus = { message ->
                activity.runOnUiThread {
                    status = message
                    connected = message.startsWith("OBD2 pronto")
                }
            },
            onReading = { sample ->
                activity.runOnUiThread {
                    reading = sample
                    val now = System.currentTimeMillis()
                    val speed = sample.speedKmh
                    if (speed != null) {
                        val lastTime = previousSampleMs
                        val lastSpeed = previousSpeed
                        if (tripActive && lastTime != null && lastSpeed != null) {
                            val hours = (now - lastTime).coerceAtMost(15000L) / 3600000.0
                            tripDistance += ((lastSpeed + speed) / 2.0) * hours
                        }
                        if (speed >= 5) {
                            if (!tripActive) {
                                tripActive = true
                                tripStartMs = now
                                tripDistance = 0.0
                            }
                            stoppedSinceMs = null
                        } else if (tripActive) {
                            if (stoppedSinceMs == null) stoppedSinceMs = now
                            if (now - (stoppedSinceMs ?: now) >= 180000L) {
                                tripActive = false
                                tripStartMs = null
                                stoppedSinceMs = null
                                previousSampleMs = null
                                previousSpeed = null
                                status = "Viagem encerrada automaticamente após 3 min parado."
                            }
                        }
                        previousSampleMs = now
                        previousSpeed = speed
                    }
                }
            }
        )
        manager?.connect(device)
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = DriveWhite,
            onPrimary = DriveBlack,
            secondary = DriveGreen,
            background = DriveBlack,
            onBackground = DriveWhite,
            surface = DrivePanel,
            onSurface = DriveWhite,
            surfaceVariant = Color(0xFF222222),
            onSurfaceVariant = DriveMuted,
            outline = DriveLine
        )
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = DriveBlack) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().background(DriveBlack).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("DRIVECORE", color = DriveWhite, fontSize = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                            Text("COMPUTADOR DE BORDO", color = DriveMuted, fontSize = 10.sp, letterSpacing = 2.sp)
                        }
                        Text(if (connected) "● ONLINE" else "● OFFLINE", color = if (connected) DriveGreen else DriveMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = DrivePanel),
                        shape = RoundedCornerShape(18.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, DriveLine)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("CONEXÃO OBD2", color = DriveMuted, fontSize = 11.sp, letterSpacing = 1.5.sp)
                            Text(status, color = DriveWhite, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { requestBluetoothPermission() }, colors = ButtonDefaults.buttonColors(containerColor = DriveWhite, contentColor = DriveBlack)) {
                                    Text("DISPOSITIVOS")
                                }
                                OutlinedButton(onClick = {
                                    manager?.disconnect()
                                    connected = false
                                }) { Text("DESCONECTAR", color = DriveWhite) }
                            }
                            Text("Mostramos dispositivos já pareados no Android. Se o adaptador não aparecer, pareie-o primeiro nas configurações Bluetooth do celular.", color = DriveMuted, fontSize = 11.sp, lineHeight = 16.sp)
                        }
                    }
                }
                if (devices.isNotEmpty()) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = DrivePanel),
                            shape = RoundedCornerShape(18.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, DriveLine)
                        ) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("CONEXÃO AUTOMÁTICA", color = DriveMuted, fontSize = 11.sp, letterSpacing = 1.5.sp)
                                Text("Bluetooth do veículo (Uconnect)", color = DriveWhite, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                val selectedDevice = devices.firstOrNull { it.address == selectedUconnectAddress }
                                Text(
                                    selectedDevice?.let { try { it.name ?: it.address } catch (_: SecurityException) { it.address } }
                                        ?: "Nenhum veículo selecionado",
                                    color = if (selectedDevice != null) DriveGreen else DriveMuted,
                                    fontSize = 13.sp
                                )
                                Text(
                                    if (uconnectConnected) "● UCONNECT CONECTADO" else "● ${uconnectStatus.uppercase(Locale.ROOT)}",
                                    color = if (uconnectConnected) DriveGreen else DriveMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                BoxForUconnectSelector(
                                    expanded = uconnectMenuExpanded,
                                    onExpandedChange = { uconnectMenuExpanded = it },
                                    devices = devices,
                                    selectedAddress = selectedUconnectAddress,
                                    onSelect = { device ->
                                        selectedUconnectAddress = device.address
                                        context.getSharedPreferences("drivecore", 0).edit()
                                            .putString("uconnect_address", device.address).apply()
                                        uconnectMenuExpanded = false
                                    }
                                )
                                Text("Selecione o Bluetooth do Jeep. Para testar, deixe o app aberto e reconecte o rádio; o estado aparecerá aqui.", color = DriveMuted, fontSize = 11.sp, lineHeight = 16.sp)
                            }
                        }
                    }
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(if (likelyObdDevices.isEmpty()) "DISPOSITIVOS PAREADOS" else "ADAPTADORES OBD2", color = DriveMuted, fontSize = 11.sp, letterSpacing = 1.5.sp)
                            Text(if (showAllDevices) "FILTRAR OBD2" else "VER TODOS", color = DriveGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(4.dp).then(Modifier))
                        }
                    }
                    item {
                        OutlinedButton(onClick = { showAllDevices = !showAllDevices }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (showAllDevices) "MOSTRAR SÓ OBD2" else "MOSTRAR TODOS OS DISPOSITIVOS")
                        }
                        if (likelyObdDevices.isEmpty()) {
                            Text("Não encontrei um nome típico de adaptador OBD2. Confira se o ELM327 está pareado e use a lista completa.", color = DriveMuted, fontSize = 11.sp)
                        }
                    }
                    items(displayedDevices) { device ->
                        PairedDeviceRow(device = device, onConnect = { connectTo(device) })
                    }
                }
                item {
                    Text("DADOS DO VEÍCULO", color = DriveMuted, fontSize = 11.sp, letterSpacing = 1.5.sp)
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LiveMetric("VELOCIDADE", reading.speedKmh?.let { "$it km/h" } ?: "--", Modifier.weight(1f))
                        LiveMetric("RPM", reading.rpm?.toString() ?: "--", Modifier.weight(1f))
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LiveMetric("ÁGUA", reading.coolantC?.let { "$it °C" } ?: "--", Modifier.weight(1f))
                        LiveMetric("CARGA", reading.engineLoadPercent?.let { "$it%" } ?: "--", Modifier.weight(1f))
                        LiveMetric("ACELERADOR", reading.throttlePercent?.let { "$it%" } ?: "--", Modifier.weight(1f))
                    }
                }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = DrivePanel), shape = RoundedCornerShape(18.dp), border = androidx.compose.foundation.BorderStroke(1.dp, DriveLine)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("VIAGEM AUTOMÁTICA", color = DriveMuted, fontSize = 11.sp, letterSpacing = 1.5.sp)
                            Text(if (tripActive) "VIAGEM EM ANDAMENTO" else "Aguardando movimento", color = if (tripActive) DriveGreen else DriveWhite, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Text(String.format(Locale.getDefault(), "%.2f km registrados nesta sessão", tripDistance), color = DriveWhite, fontSize = 14.sp)
                            Text("A detecção inicial usa velocidade OBD2. O encerramento ocorre após 3 minutos sem movimento; mantenha o app conectado durante o teste.", color = DriveMuted, fontSize = 11.sp, lineHeight = 16.sp)
                        }
                    }
                }
                item {
                    Text("Leituras dependem dos PIDs suportados pelo veículo e pelo adaptador. '--' significa que ainda não recebemos uma resposta válida.", color = DriveMuted, fontSize = 11.sp, lineHeight = 16.sp)
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

@Composable
private fun BoxForUconnectSelector(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    devices: List<BluetoothDevice>,
    selectedAddress: String?,
    onSelect: (BluetoothDevice) -> Unit
) {
    OutlinedButton(onClick = { onExpandedChange(true) }, modifier = Modifier.fillMaxWidth()) {
        Text("ESCOLHER DISPOSITIVO")
    }
    if (expanded) {
        AlertDialog(
            onDismissRequest = { onExpandedChange(false) },
            title = { Text("Escolha o Bluetooth do veículo") },
            text = {
                LazyColumn {
                    items(devices) { device ->
                        val name = try {
                            device.name?.takeIf { it.isNotBlank() } ?: device.address
                        } catch (_: SecurityException) {
                            device.address
                        }
                        TextButton(
                            onClick = { onSelect(device) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = (if (device.address == selectedAddress) "✓  " else "") + name,
                                color = if (device.address == selectedAddress) DriveGreen else DriveWhite
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onExpandedChange(false) }) { Text("FECHAR") }
            },
            containerColor = DrivePanel,
            titleContentColor = DriveWhite,
            textContentColor = DriveWhite
        )
    }
}

@Composable
private fun PairedDeviceRow(device: BluetoothDevice, onConnect: () -> Unit) {
    val label = try { device.name?.takeIf { it.isNotBlank() } ?: "Dispositivo Bluetooth" } catch (_: SecurityException) { "Dispositivo Bluetooth" }
    Card(colors = CardDefaults.cardColors(containerColor = DrivePanel), shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(label, color = DriveWhite, fontWeight = FontWeight.SemiBold)
                Text("Dispositivo pareado", color = DriveMuted, fontSize = 11.sp)
            }
            Button(onClick = onConnect, colors = ButtonDefaults.buttonColors(containerColor = DriveWhite, contentColor = DriveBlack)) {
                Text("CONECTAR")
            }
        }
    }
}

@Composable
private fun LiveMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier, colors = CardDefaults.cardColors(containerColor = DrivePanel), shape = RoundedCornerShape(15.dp), border = androidx.compose.foundation.BorderStroke(1.dp, DriveLine)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, color = DriveMuted, fontSize = 9.sp, letterSpacing = 1.sp)
            Text(value, color = DriveWhite, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }
    }
}

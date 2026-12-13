package com.leoportilla.drivecore

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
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

private val Black = Color(0xFF080808)
private val Panel = Color(0xFF171717)
private val Line = Color(0xFF303030)
private val White = Color(0xFFF5F5F5)
private val Muted = Color(0xFF9B9B9B)
private val Green = Color(0xFF80CBC4)
private val LightBg = Color(0xFFF3F4F6)
private val LightPanel = Color(0xFFFFFFFF)
private val LightText = Color(0xFF171717)
private val LightMuted = Color(0xFF686868)

private enum class AppPage { HOME, OBD, TRIPS, REPORTS, SETTINGS }
private enum class ThemeChoice { SYSTEM, LIGHT, DARK }

@Composable
private fun DriveCoreScreen() {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val prefs = remember { context.getSharedPreferences("drivecore", 0) }
    val bluetoothManager = remember { context.getSystemService(BluetoothManager::class.java) }
    val bluetoothAdapter = remember { bluetoothManager?.adapter }

    var themeChoice by remember {
        mutableStateOf(try { ThemeChoice.valueOf(prefs.getString("theme", "DARK") ?: "DARK") } catch (_: Exception) { ThemeChoice.DARK })
    }
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val dark = when (themeChoice) {
        ThemeChoice.DARK -> true
        ThemeChoice.LIGHT -> false
        ThemeChoice.SYSTEM -> systemDark
    }
    val bg = if (dark) Black else LightBg
    val panel = if (dark) Panel else LightPanel
    val fg = if (dark) White else LightText
    val muted = if (dark) Muted else LightMuted
    val line = if (dark) Line else Color(0xFFE0E0E0)

    var page by remember { mutableStateOf(AppPage.HOME) }
    var menuOpen by remember { mutableStateOf(false) }
    var hasPermission by remember {
        mutableStateOf(Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
    }
    var status by remember { mutableStateOf("Pronto para conectar") }
    var devices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    var showAllDevices by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(ObdReading()) }
    var connected by remember { mutableStateOf(false) }
    var tripActive by remember { mutableStateOf(false) }
    var tripDistance by remember { mutableStateOf(0.0) }
    var stoppedSinceMs by remember { mutableStateOf<Long?>(null) }
    var previousSampleMs by remember { mutableStateOf<Long?>(null) }
    var previousSpeed by remember { mutableStateOf<Int?>(null) }
    var manager by remember { mutableStateOf<Obd2Manager?>(null) }
    var routePermission by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) }
    var routeTrips by remember { mutableStateOf(TripStore(context).recentTrips()) }
    val routePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        routePermission = granted
        if (granted && connected) ContextCompat.startForegroundService(context, Intent(context, RouteRecordingService::class.java).setAction(RouteRecordingService.ACTION_START))
        else if (!granted) status = "Localização negada. O OBD2 funciona, mas a rota não será gravada."
    }
    fun startAutomaticRouteRecording() {
        if (routePermission) ContextCompat.startForegroundService(context, Intent(context, RouteRecordingService::class.java).setAction(RouteRecordingService.ACTION_START))
        else routePermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    fun stopAutomaticRouteRecording() {
        context.startService(Intent(context, RouteRecordingService::class.java).setAction(RouteRecordingService.ACTION_STOP))
    }
    LaunchedEffect(page) {
        if (page == AppPage.TRIPS) {
            while (true) {
                routeTrips = TripStore(context).recentTrips()
                delay(2000)
            }
        }
    }

    BackHandler(enabled = page != AppPage.HOME || menuOpen) {
        if (menuOpen) menuOpen = false else page = AppPage.HOME
    }

    fun loadPairedDevices() {
        if (bluetoothAdapter == null) { status = "Bluetooth indisponível neste aparelho."; return }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasPermission) {
            status = "Autorize o Bluetooth para localizar os adaptadores pareados."
            return
        }
        try {
            devices = bluetoothAdapter.bondedDevices?.toList()?.sortedBy { it.name ?: it.address } ?: emptyList()
            status = if (devices.isEmpty()) "Nenhum adaptador pareado. Pareie o OBD2 nas configurações Bluetooth do Android."
            else "${devices.size} dispositivo(s) pareado(s)."
        } catch (_: SecurityException) { status = "Permissão Bluetooth necessária." }
    }

    val likelyObdDevices = devices.filter { device ->
        val name = try { device.name.orEmpty().uppercase(Locale.ROOT) } catch (_: SecurityException) { "" }
        listOf("OBD", "ELM", "V-LINK", "VGATE", "VIECAR", "OBDLINK", "KONNWEI", "CARISTA", "V-LINKER").any { name.contains(it) }
    }
    val displayedDevices = if (showAllDevices || likelyObdDevices.isEmpty()) devices else likelyObdDevices

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        if (granted) loadPairedDevices() else status = "Permissão Bluetooth negada."
    }

    fun openDevicePicker() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasPermission) permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        else loadPairedDevices()
    }

    fun connectTo(device: BluetoothDevice) {
        manager?.disconnect()
        connected = false
        reading = ObdReading()
        manager = Obd2Manager(
            onStatus = { message -> activity.runOnUiThread {
                status = message
                val wasConnected = connected
                connected = message.startsWith("OBD2 pronto")
                if (connected && !wasConnected) startAutomaticRouteRecording()
                if (message == "Desconectado") stopAutomaticRouteRecording()
            } },
            onReading = { sample -> activity.runOnUiThread {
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
                        if (!tripActive) { tripActive = true; tripDistance = 0.0 }
                        stoppedSinceMs = null
                    } else if (tripActive) {
                        if (stoppedSinceMs == null) stoppedSinceMs = now
                        if (now - (stoppedSinceMs ?: now) >= 180000L) {
                            tripActive = false
                            stoppedSinceMs = null
                            previousSampleMs = null
                            previousSpeed = null
                            status = "Viagem encerrada após 3 minutos parado."
                        }
                    }
                    previousSampleMs = now
                    previousSpeed = speed
                }
            } }
        )
        manager?.connect(device)
    }

    MaterialTheme(colorScheme = if (dark) darkColorScheme(
        primary = White, onPrimary = Black, secondary = Green, background = Black,
        onBackground = White, surface = Panel, onSurface = White, outline = Line
    ) else lightColorScheme(
        primary = Color(0xFF202020), onPrimary = White, secondary = Color(0xFF167C72),
        background = LightBg, onBackground = LightText, surface = LightPanel,
        onSurface = LightText, outline = Color(0xFFE0E0E0)
    )) {
        Surface(Modifier.fillMaxSize(), color = bg) {
            Column(Modifier.fillMaxSize().background(bg)) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 28.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                        Surface(modifier = Modifier.size(42.dp), shape = RoundedCornerShape(13.dp), color = if (dark) Color(0xFF202B2A) else Color(0xFFE0F0ED), border = BorderStroke(1.dp, if (dark) Color(0xFF42645F) else Color(0xFFB5D8D1)) ) {
                            Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                                Text("D", color = if (dark) Green else Color(0xFF167C72), fontSize = 25.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                        Column {
                        Text("DRIVECORE", color = fg, fontSize = 23.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                        Text(when (page) {
                            AppPage.HOME -> "COMPUTADOR DE BORDO"
                            AppPage.OBD -> "CONEXÃO E SENSORES"
                            AppPage.TRIPS -> "VIAGENS"
                            AppPage.REPORTS -> "RELATÓRIOS"
                            AppPage.SETTINGS -> "CONFIGURAÇÕES"
                        }, color = muted, fontSize = 10.sp, letterSpacing = 1.5.sp)
                        }
                    }
                    Box {
                        TextButton(onClick = { menuOpen = true }) {
                            Text("☰", color = fg, fontSize = 27.sp)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            listOf(
                                AppPage.HOME to "Início",
                                AppPage.OBD to "OBD2 e sensores",
                                AppPage.TRIPS to "Viagens",
                                AppPage.REPORTS to "Relatórios",
                                AppPage.SETTINGS to "Configurações"
                            ).forEach { (target, label) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = { page = target; menuOpen = false })
                            }
                        }
                    }
                }

                when (page) {
                    AppPage.HOME -> LazyColumn(
                        Modifier.fillMaxSize().padding(horizontal = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        item {
                            Card(colors = CardDefaults.cardColors(containerColor = panel), shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, line)) {
                                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("STATUS DO OBD2", color = muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
                                    Text(if (connected) "● CONECTADO" else "● DESCONECTADO", color = if (connected) Green else muted, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                    Text(if (connected) status else "Conecte seu adaptador para acompanhar os dados do veículo.", color = fg, fontSize = 13.sp)
                                    OutlinedButton(onClick = { page = AppPage.OBD }, modifier = Modifier.fillMaxWidth()) { Text("ABRIR OBD2") }
                                }
                            }
                        }
                        item {
                            Card(colors = CardDefaults.cardColors(containerColor = panel), shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, line)) {
                                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("VIAGEM ATUAL", color = muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
                                    Text(if (tripActive) "Em andamento" else "Aguardando movimento", color = fg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                                    Text(String.format(Locale.getDefault(), "%.2f km nesta sessão", tripDistance), color = fg, fontSize = 14.sp)
                                }
                            }
                        }
                        item {
                            Card(colors = CardDefaults.cardColors(containerColor = panel), shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, line)) {
                                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("DADOS DO VEÍCULO", color = muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Metric("VELOCIDADE", reading.speedKmh?.let { "$it km/h" } ?: "--", Modifier.weight(1f), fg, muted, panel, line)
                                        Metric("RPM", reading.rpm?.toString() ?: "--", Modifier.weight(1f), fg, muted, panel, line)
                                    }
                                }
                            }
                        }
                    }
                    AppPage.OBD -> LazyColumn(
                        Modifier.fillMaxSize().padding(horizontal = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            Card(colors = CardDefaults.cardColors(containerColor = panel), shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, line)) {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("ADAPTADOR OBD2", color = muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
                                    Text(status, color = fg, fontSize = 14.sp)
                                    Button(onClick = { openDevicePicker() }, modifier = Modifier.fillMaxWidth()) { Text("BUSCAR DISPOSITIVOS PAREADOS") }
                                    OutlinedButton(onClick = { manager?.disconnect(); connected = false; stopAutomaticRouteRecording() }, modifier = Modifier.fillMaxWidth()) { Text("DESCONECTAR") }
                                    Text("O adaptador precisa estar pareado nas configurações Bluetooth do Android.", color = muted, fontSize = 11.sp)
                                }
                            }
                        }
                        if (devices.isNotEmpty()) {
                            item {
                                OutlinedButton(onClick = { showAllDevices = !showAllDevices }, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (showAllDevices) "MOSTRAR SÓ OBD2" else "MOSTRAR TODOS OS PAREADOS")
                                }
                            }
                            items(displayedDevices) { device -> DeviceRow(device, fg, muted, panel) { connectTo(device) } }
                        }
                        item { Text("LEITURAS EM TEMPO REAL", color = muted, fontSize = 11.sp, letterSpacing = 1.5.sp) }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Metric("VELOCIDADE", reading.speedKmh?.let { "$it km/h" } ?: "--", Modifier.weight(1f), fg, muted, panel, line)
                                Metric("RPM", reading.rpm?.toString() ?: "--", Modifier.weight(1f), fg, muted, panel, line)
                            }
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Metric("TEMPERATURA", reading.coolantC?.let { "$it °C" } ?: "--", Modifier.weight(1f), fg, muted, panel, line)
                                Metric("CARGA", reading.engineLoadPercent?.let { "$it%" } ?: "--", Modifier.weight(1f), fg, muted, panel, line)
                                Metric("ACELERADOR", reading.throttlePercent?.let { "$it%" } ?: "--", Modifier.weight(1f), fg, muted, panel, line)
                            }
                        }
                    }
                    AppPage.SETTINGS -> Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, line)) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("APARÊNCIA", color = muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
                                Text("Tema do aplicativo", color = fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                ThemeChoice.entries.forEach { choice ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(when (choice) {
                                            ThemeChoice.SYSTEM -> "Automático (seguir o celular)"
                                            ThemeChoice.LIGHT -> "Claro"
                                            ThemeChoice.DARK -> "Escuro"
                                        }, color = fg)
                                        RadioButton(selected = themeChoice == choice, onClick = {
                                            themeChoice = choice
                                            prefs.edit().putString("theme", choice.name).apply()
                                        })
                                    }
                                }
                            }
                        }
                        Text("As preferências ficam salvas neste aparelho.", color = muted, fontSize = 12.sp)
                    }
                    AppPage.TRIPS -> TripPage(trips = routeTrips, active = routeTrips.firstOrNull { it.ended == null }, fg = fg, muted = muted, panel = panel, line = line, obdConnected = connected)
                    AppPage.REPORTS -> InfoPage("RELATÓRIOS", "Os relatórios serão liberados depois que as viagens e os pontos GPS estiverem sendo salvos.", fg, muted, panel, line)
                }
            }
        }
    }
}


@Composable
private fun TripPage(trips: List<TripSummary>, active: TripSummary?, fg: Color, muted: Color, panel: Color, line: Color, obdConnected: Boolean) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = panel), shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, line)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("GRAVAÇÃO AUTOMÁTICA", color = muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
                    Text(if (active != null) "● ROTA SENDO GRAVADA" else if (obdConnected) "Conectado • iniciando GPS" else "Aguardando conexão OBD2", color = if (active != null) Color(0xFF80CBC4) else fg, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text(if (active != null) String.format(Locale.getDefault(), "%.2f km • %d pontos GPS", active.distanceKm, active.points) else "A gravação começa automaticamente quando o DriveCore conectar ao adaptador OBD2 do veículo.", color = muted, fontSize = 13.sp)
                    Text("Ao desconectar o OBD2 pelo aplicativo, a viagem é encerrada e salva no histórico. Durante uma reconexão automática, a gravação continua.", color = muted, fontSize = 11.sp)
                }
            }
        }
        item { Text("VIAGENS SALVAS", color = muted, fontSize = 11.sp, letterSpacing = 1.5.sp) }
        if (trips.isEmpty()) item { Text("Nenhuma viagem registrada ainda. Conecte o OBD2 para começar.", color = muted, fontSize = 13.sp) }
        items(trips, key = { it.id }) { trip ->
            Card(colors = CardDefaults.cardColors(containerColor = panel), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, line)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(SimpleDateFormat("dd/MM/yyyy • HH:mm", Locale.getDefault()).format(Date(trip.started)), color = fg, fontWeight = FontWeight.SemiBold)
                    Text(String.format(Locale.getDefault(), "%.2f km • %d pontos GPS%s", trip.distanceKm, trip.points, if (trip.ended == null) " • em andamento" else ""), color = muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun Metric(label: String, value: String, modifier: Modifier, fg: Color, muted: Color, panel: Color, line: Color) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = panel), shape = RoundedCornerShape(15.dp), border = BorderStroke(1.dp, line)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, color = muted, fontSize = 9.sp, letterSpacing = 1.sp)
            Text(value, color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun DeviceRow(device: BluetoothDevice, fg: Color, muted: Color, panel: Color, onConnect: () -> Unit) {
    val label = try { device.name?.takeIf { it.isNotBlank() } ?: "Dispositivo Bluetooth" } catch (_: SecurityException) { "Dispositivo Bluetooth" }
    Card(colors = CardDefaults.cardColors(containerColor = panel), shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(label, color = fg, fontWeight = FontWeight.SemiBold)
                Text("Pareado", color = muted, fontSize = 11.sp)
            }
            Button(onClick = onConnect) { Text("CONECTAR") }
        }
    }
}

@Composable
private fun InfoPage(title: String, message: String, fg: Color, muted: Color, panel: Color, line: Color) {
    Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = panel), shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, line)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, color = muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
                Text(message, color = fg, fontSize = 14.sp)
            }
        }
    }
}

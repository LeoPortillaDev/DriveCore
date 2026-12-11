package com.leoportilla.drivecore

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread

data class ObdReading(
    val rpm: Int? = null,
    val speedKmh: Int? = null,
    val coolantC: Int? = null,
    val engineLoadPercent: Int? = null,
    val throttlePercent: Int? = null
)

class Obd2Manager(
    private val onStatus: (String) -> Unit,
    private val onReading: (ObdReading) -> Unit
) {
    companion object {
        private val SPP_UUID: UUID =
            UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }

    @Volatile private var running = false
    @Volatile private var socket: BluetoothSocket? = null

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        if (running) return
        thread(name = "DriveCore-OBD2") {
            try {
                onStatus("Conectando a ${device.name ?: "adaptador"}…")
                val connection = device.createRfcommSocketToServiceRecord(SPP_UUID)
                socket = connection
                connection.connect()
                connection.soTimeout = 2500
                onStatus("Adaptador conectado. Inicializando ELM327…")

                sendCommand("ATZ", 4500)
                sendCommand("ATE0")
                sendCommand("ATL0")
                sendCommand("ATS0")
                sendCommand("ATH0")
                sendCommand("ATSP0")
                val protocol = sendCommand("ATDP")
                if (protocol.contains("UNABLE", true) || protocol.contains("ERROR", true)) {
                    throw IOException("O adaptador conectou, mas não conseguiu identificar o protocolo OBD2.")
                }

                running = true
                onStatus("OBD2 pronto • ${protocol.trim().ifBlank { "protocolo automático" }}")
                var current = ObdReading()

                while (running && connection.isConnected) {
                    val rpm = parsePid(sendCommand("010C"), "410C")?.let {
                        if (it.size >= 2) ((it[0] * 256) + it[1]) / 4 else null
                    }
                    val speed = parsePid(sendCommand("010D"), "410D")?.firstOrNull()
                    val coolant = parsePid(sendCommand("0105"), "4105")?.firstOrNull()?.minus(40)
                    val load = parsePid(sendCommand("0104"), "4104")?.firstOrNull()
                        ?.let { (it * 100) / 255 }
                    val throttle = parsePid(sendCommand("0111"), "4111")?.firstOrNull()
                        ?.let { (it * 100) / 255 }

                    current = ObdReading(
                        rpm = rpm ?: current.rpm,
                        speedKmh = speed ?: current.speedKmh,
                        coolantC = coolant ?: current.coolantC,
                        engineLoadPercent = load ?: current.engineLoadPercent,
                        throttlePercent = throttle ?: current.throttlePercent
                    )
                    onReading(current)
                }
            } catch (e: SecurityException) {
                onStatus("Permissão Bluetooth não concedida.")
            } catch (e: Exception) {
                onStatus("Falha OBD2: ${e.message ?: "verifique o adaptador"}")
            } finally {
                running = false
                try { socket?.close() } catch (_: Exception) { }
                socket = null
            }
        }
    }

    private fun sendCommand(command: String, waitMs: Int = 1200): String {
        val activeSocket = socket ?: throw IOException("Socket Bluetooth fechado.")
        val output = activeSocket.outputStream
        val input = activeSocket.inputStream
        output.write((command + "\r").toByteArray(Charsets.US_ASCII))
        output.flush()

        val result = StringBuilder()
        val buffer = ByteArray(128)
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < waitMs) {
            try {
                val count = input.read(buffer)
                if (count < 0) break
                val part = String(buffer, 0, count, Charsets.US_ASCII)
                result.append(part)
                if (result.contains(">")) break
            } catch (_: java.net.SocketTimeoutException) {
                if (result.isNotEmpty()) break
            }
        }
        return result.toString().replace(">", "").trim()
    }

    private fun parsePid(response: String, header: String): List<Int>? {
        val clean = response.uppercase()
            .replace(Regex("[^0-9A-F]"), "")
        val index = clean.indexOf(header)
        if (index < 0) return null
        val payload = clean.substring(index + header.length)
        if (payload.length < 2 || payload.length % 2 != 0) return null
        return payload.chunked(2).mapNotNull { it.toIntOrNull(16) }
    }

    fun disconnect() {
        running = false
        try { socket?.close() } catch (_: Exception) { }
        socket = null
        onStatus("Desconectado")
    }
}

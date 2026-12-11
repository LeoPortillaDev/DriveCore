package com.leoportilla.drivecore

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.IOException
import java.net.SocketTimeoutException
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
    @Volatile private var userRequestedDisconnect = false
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var worker: Thread? = null

    @SuppressLint("MissingPermission")
    @Synchronized
    fun connect(device: BluetoothDevice) {
        if (running) return
        running = true
        userRequestedDisconnect = false
        worker = thread(name = "DriveCore-OBD2") {
            var attempt = 0
            while (running && !userRequestedDisconnect) {
                var connection: BluetoothSocket? = null
                try {
                    attempt++
                    onStatus(if (attempt == 1) "Conectando ao ELM327…" else "Reconectando ao ELM327 (tentativa $attempt)…")
                    try {
                        connection = device.createRfcommSocketToServiceRecord(SPP_UUID)
                        socket = connection
                        connection.connect()
                    } catch (secureError: Exception) {
                        try { connection?.close() } catch (_: Exception) { }
                        connection = device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
                        socket = connection
                        connection.connect()
                    }

                    onStatus("Bluetooth conectado. Aguardando o ELM327 iniciar…")
                    try { Thread.sleep(1200) } catch (_: InterruptedException) { throw IOException("Conexão interrompida.") }
                    initializeAdapter()
                    val protocol = command("ATDP", 1800)
                    if (protocol.contains("UNABLE", true) || protocol.contains("ERROR", true)) {
                        throw IOException("Não foi possível identificar o protocolo do veículo.")
                    }

                    attempt = 0
                    onStatus("OBD2 pronto • ${protocol.ifBlank { "protocolo automático" }}")
                    pollVehicle(connection)
                    if (running && !userRequestedDisconnect) {
                        throw IOException("A conexão Bluetooth foi interrompida.")
                    }
                } catch (e: SecurityException) {
                    running = false
                    onStatus("Permissão Bluetooth não concedida.")
                } catch (e: Exception) {
                    if (running && !userRequestedDisconnect) {
                        onStatus("Conexão perdida: ${e.message ?: "sem resposta do adaptador"}. Tentando novamente…")
                        try { Thread.sleep(reconnectDelay(attempt)) } catch (_: InterruptedException) { }
                    }
                } finally {
                    try { connection?.close() } catch (_: Exception) { }
                    if (socket === connection) socket = null
                }
            }
            running = false
            if (userRequestedDisconnect) onStatus("Desconectado")
        }
    }

    private fun reconnectDelay(attempt: Int): Long =
        when {
            attempt <= 1 -> 3000L
            attempt == 2 -> 5000L
            attempt == 3 -> 8000L
            else -> 12000L
        }

    private fun initializeAdapter() {
        command("ATZ", 6000)
        try { Thread.sleep(700) } catch (_: InterruptedException) { throw IOException("Inicialização interrompida.") }
        command("ATE0")
        command("ATL0")
        command("ATS0")
        command("ATH0")
        command("ATAT1")
        command("ATST32")
        command("ATSP0", 2500)
    }

    private fun pollVehicle(connection: BluetoothSocket) {
        var last = ObdReading()
        var consecutiveEmptyCycles = 0
        while (running && !userRequestedDisconnect && connection.isConnected) {
            val rpmBytes = pid("010C", "410C")
            val speedBytes = pid("010D", "410D")
            val coolantBytes = pid("0105", "4105")
            val loadBytes = pid("0104", "4104")
            val throttleBytes = pid("0111", "4111")

            val next = ObdReading(
                rpm = rpmBytes?.takeIf { it.size >= 2 }?.let { ((it[0] * 256) + it[1]) / 4 },
                speedKmh = speedBytes?.firstOrNull(),
                coolantC = coolantBytes?.firstOrNull()?.minus(40),
                engineLoadPercent = loadBytes?.firstOrNull()?.let { (it * 100) / 255 },
                throttlePercent = throttleBytes?.firstOrNull()?.let { (it * 100) / 255 }
            )

            val valid = listOf(next.rpm, next.speedKmh, next.coolantC, next.engineLoadPercent, next.throttlePercent).any { it != null }
            if (valid) {
                last = next
                consecutiveEmptyCycles = 0
                onReading(next)
            } else {
                consecutiveEmptyCycles++
                if (consecutiveEmptyCycles >= 3) {
                    throw IOException("O adaptador não respondeu aos comandos OBD2.")
                }
            }
        }
        if (running && !userRequestedDisconnect) throw IOException("Socket Bluetooth fechado.")
    }

    private fun pid(command: String, header: String): List<Int>? {
        val response = command(command, 1600)
        if (response.contains("UNABLE", true) || response.contains("STOPPED", true)) {
            throw IOException("O veículo não respondeu ao comando $command.")
        }
        return parsePid(response, header)
    }

    @Synchronized
    private fun command(command: String, waitMs: Int = 1400): String {
        val activeSocket = socket ?: throw IOException("Socket Bluetooth indisponível.")
        if (!activeSocket.isConnected) throw IOException("Bluetooth desconectado.")
        val input = activeSocket.inputStream
        val output = activeSocket.outputStream

        // Remove bytes left by a previous response before sending a new ELM command.
        try {
            val stale = ByteArray(256)
            while (input.available() > 0) {
                val available = input.available()
                if (available <= 0) break
                val count = input.read(stale, 0, minOf(stale.size, available))
                if (count <= 0) break
            }
        } catch (e: IOException) {
            throw IOException("Falha lendo o Bluetooth antes do comando: ${e.message ?: "socket fechado"}")
        }

        output.write((command + "\r").toByteArray(Charsets.US_ASCII))
        output.flush()

        val result = StringBuilder()
        val buffer = ByteArray(128)
        val started = System.currentTimeMillis()
        var lastByteAt = started
        while (running && System.currentTimeMillis() - started < waitMs) {
            val available = try { input.available() } catch (e: IOException) {
                throw IOException("Leitura Bluetooth falhou: ${e.message ?: "socket fechado"}")
            }
            if (available > 0) {
                val count = try { input.read(buffer, 0, minOf(buffer.size, available)) } catch (e: IOException) {
                    throw IOException("O adaptador encerrou a leitura Bluetooth: ${e.message ?: "conexão perdida"}")
                }
                if (count < 0) throw IOException("O adaptador encerrou a conexão.")
                if (count > 0) {
                    result.append(String(buffer, 0, count, Charsets.US_ASCII))
                    lastByteAt = System.currentTimeMillis()
                    if (result.contains(">")) break
                }
            } else {
                if (result.isNotEmpty() && System.currentTimeMillis() - lastByteAt > 250) break
                try { Thread.sleep(20) } catch (_: InterruptedException) {
                    throw IOException("Leitura Bluetooth interrompida.")
                }
            }
        }
        if (result.isEmpty()) throw IOException("Tempo esgotado aguardando resposta do ELM327.")
        return result.toString()
            .replace(">", "")
            .replace("\r", " ")
            .replace("\n", " ")
            .trim()
    }

    private fun parsePid(response: String, header: String): List<Int>? {
        val clean = response.uppercase().replace(Regex("[^0-9A-F]"), "")
        val index = clean.indexOf(header)
        if (index < 0) return null
        val payload = clean.substring(index + header.length)
        if (payload.length < 2 || payload.length % 2 != 0) return null
        return payload.chunked(2).mapNotNull { it.toIntOrNull(16) }
            .takeIf { it.isNotEmpty() }
    }

    @Synchronized
    fun disconnect() {
        userRequestedDisconnect = true
        running = false
        try { socket?.close() } catch (_: Exception) { }
        socket = null
        worker?.interrupt()
        onStatus("Desconectado")
    }
}

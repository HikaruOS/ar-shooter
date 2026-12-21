package com.hikari.arshooter

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections

/**
 * Соединение без сервера: один игрок хостит (TCP-сервер), остальные подключаются.
 * Топология звезда: хост пересылает сообщения между всеми.
 */
class Net(
    private val onMessage: (JSONObject) -> Unit,
    private val onStatus: (String) -> Unit
) {
    companion object {
        const val PORT = 8765
    }

    @Volatile var isHost = false
    @Volatile var myId = 0
    @Volatile private var running = false

    private var server: ServerSocket? = null
    private var socket: Socket? = null
    private var out: BufferedWriter? = null
    private val clients: MutableList<Client> = Collections.synchronizedList(ArrayList<Client>())
    private val main = Handler(Looper.getMainLooper())
    private var nextId = 1

    private class Client(val id: Int, val socket: Socket, var writer: BufferedWriter?)

    fun isRunning(): Boolean = running

    fun startHost(): Boolean {
        return try {
            server = ServerSocket(PORT)
            isHost = true
            myId = 0
            running = true
            Thread { acceptLoop() }.start()
            true
        } catch (e: Exception) {
            onStatus("Не открыть порт " + PORT + ": " + (e.message ?: ""))
            false
        }
    }

    private fun acceptLoop() {
        val srv = server ?: return
        while (running) {
            val s = try {
                srv.accept()
            } catch (e: Exception) {
                break
            }
            try {
                val client = Client(nextId, s, BufferedWriter(OutputStreamWriter(s.getOutputStream())))
                nextId++
                clients.add(client)
                val welcome = JSONObject()
                welcome.put("t", "welcome")
                welcome.put("id", client.id)
                writeTo(client, welcome)
                Thread { readLoop(client) }.start()
                val id = client.id
                main.post { onStatus("Игрок " + id + " подключился") }
            } catch (e: Exception) {
                try { s.close() } catch (ignored: Exception) {}
            }
        }
    }

    private fun readLoop(client: Client) {
        try {
            val reader = BufferedReader(InputStreamReader(client.socket.getInputStream()))
            while (running) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) continue
                val o = JSONObject(line)
                o.put("from", client.id)
                main.post { onMessage(o) }
            }
        } catch (e: Exception) {
            // соединение закрылось
        }
        clients.remove(client)
        val id = client.id
        main.post { onStatus("Игрок " + id + " отключился") }
    }

    fun join(ip: String): Boolean {
        return try {
            val s = Socket()
            s.connect(InetSocketAddress(ip.trim(), PORT), 5000)
            socket = s
            out = BufferedWriter(OutputStreamWriter(s.getOutputStream()))
            isHost = false
            running = true
            Thread {
                try {
                    val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                    while (running) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) continue
                        val o = JSONObject(line)
                        if (o.optString("t") == "welcome") myId = o.optInt("id", 1)
                        main.post { onMessage(o) }
                    }
                } catch (e: Exception) {
                    // соединение закрылось
                }
                main.post { onStatus("Соединение закрыто") }
            }.start()
            true
        } catch (e: Exception) {
            onStatus("Не подключиться: " + (e.message ?: ""))
            false
        }
    }

    fun send(o: JSONObject) {
        if (!running) return
        if (isHost) {
            broadcast(o, -1)
        } else {
            try {
                val w = out ?: return
                w.write(o.toString())
                w.write("\n")
                w.flush()
            } catch (e: Exception) {
                // отправить не удалось
            }
        }
    }

    fun broadcast(o: JSONObject, exceptId: Int) {
        val copy = ArrayList(clients)
        for (c in copy) {
            if (c.id == exceptId) continue
            writeTo(c, o)
        }
    }

    private fun writeTo(c: Client, o: JSONObject) {
        try {
            val w = c.writer ?: return
            w.write(o.toString())
            w.write("\n")
            w.flush()
        } catch (e: Exception) {
            // клиент отвалился
        }
    }

    fun stop() {
        running = false
        try { server?.close() } catch (e: Exception) {}
        try { socket?.close() } catch (e: Exception) {}
        server = null
        socket = null
        out = null
        clients.clear()
    }
}

/**
 * Поиск комнаты в локальной сети: хост рассылает широковещательный маяк,
 * клиент ловит его и получает IP без ручного ввода.
 */
object Discovery {
    const val PORT = 8766
    private const val MAGIC = "ARSTRIKE1"

    @Volatile private var beaconing = false
    private var beaconThread: Thread? = null

    fun startBeacon() {
        stopBeacon()
        beaconing = true
        beaconThread = Thread {
            var sock: java.net.DatagramSocket? = null
            try {
                sock = java.net.DatagramSocket()
                sock.broadcast = true
                val data = MAGIC.toByteArray()
                val addr = java.net.InetAddress.getByName("255.255.255.255")
                while (beaconing) {
                    sock.send(java.net.DatagramPacket(data, data.size, addr, PORT))
                    Thread.sleep(1200)
                }
            } catch (e: Exception) {
                // широковещание может быть запрещено роутером, остаётся ручной IP
            } finally {
                try { sock?.close() } catch (ignored: Exception) {}
            }
        }.also { it.isDaemon = true; it.start() }
    }

    fun stopBeacon() {
        beaconing = false
        beaconThread?.interrupt()
        beaconThread = null
    }

    fun scan(ms: Long, onFound: (String) -> Unit) {
        Thread {
            var sock: java.net.DatagramSocket? = null
            try {
                sock = java.net.DatagramSocket(null)
                sock.reuseAddress = true
                sock.bind(java.net.InetSocketAddress(PORT))
                sock.soTimeout = 350
                val buf = ByteArray(64)
                val deadline = System.currentTimeMillis() + ms
                val seen = HashSet<String>()
                while (System.currentTimeMillis() < deadline) {
                    val packet = java.net.DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(packet)
                        val text = String(packet.data, 0, packet.length)
                        if (text == MAGIC) {
                            val ip = packet.address?.hostAddress
                            if (ip != null && seen.add(ip)) onFound(ip)
                        }
                    } catch (e: java.net.SocketTimeoutException) {
                        // ждём дальше
                    }
                }
            } catch (e: Exception) {
                // порт занят или сеть недоступна
            } finally {
                try { sock?.close() } catch (ignored: Exception) {}
            }
        }.also { it.isDaemon = true; it.start() }
    }
}

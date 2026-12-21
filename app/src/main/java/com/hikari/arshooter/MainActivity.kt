package com.hikari.arshooter

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.Matrix
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var previewView: PreviewView
    private lateinit var overlay: OverlayView
    private lateinit var menuPanel: LinearLayout
    private lateinit var hostInfo: TextView
    private lateinit var ipInput: EditText
    private lateinit var statusText: TextView

    private val game = Game()
    private lateinit var net: Net
    private var sensorManager: SensorManager? = null

    private val rotMat = FloatArray(9)
    private val vecIn = floatArrayOf(0f, 0f, -1f, 0f)
    private val vecOut = FloatArray(4)

    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var lastTick = 0L
    private var lastState = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.cameraPreview)
        overlay = findViewById(R.id.overlay)
        menuPanel = findViewById(R.id.menuPanel)
        hostInfo = findViewById(R.id.hostInfo)
        ipInput = findViewById(R.id.ipInput)
        statusText = findViewById(R.id.statusText)

        net = Net(
            { msg -> handle(msg) },
            { text -> setStatus(text) }
        )

        overlay.game = game
        overlay.onExit = { stopGame() }

        game.send = { o -> net.send(o) }
        game.onShot = { to, dmg -> sendShot(to, dmg) }

        findViewById<Button>(R.id.hostBtn).setOnClickListener {
            if (net.isRunning()) net.stop()
            if (net.startHost()) {
                val ip = localIp()
                hostInfo.text = "Хост: " + ip + ":" + Net.PORT
                startGame(false)
                setStatus("Комната создана. IP для остальных: " + ip)
            }
        }

        findViewById<Button>(R.id.joinBtn).setOnClickListener {
            val ip = ipInput.text.toString().trim()
            if (ip.isEmpty()) {
                setStatus("Введи IP хоста")
                return@setOnClickListener
            }
            if (net.isRunning()) net.stop()
            if (net.join(ip)) {
                startGame(false)
                setStatus("Подключаюсь к " + ip + " ...")
            }
        }

        findViewById<Button>(R.id.soloBtn).setOnClickListener {
            startGame(true)
        }

        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        val rs = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rs != null) {
            sensorManager?.registerListener(this, rs, SensorManager.SENSOR_DELAY_GAME)
        } else {
            setStatus("Нет гироскопа: обзор будет ограничен")
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 7)
        } else {
            startCamera()
        }

        lastTick = System.currentTimeMillis()
        handler.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            var dt = (now - lastTick) / 1000f
            lastTick = now
            if (dt > 0.1f) dt = 0.1f
            if (dt <= 0f) dt = 0.016f
            if (running) {
                game.update(dt, now)
                if (game.firing) game.tryFire(now, overlay.width, overlay.height)
                if (now - lastState > 100L) {
                    lastState = now
                    game.sendState()
                }
                overlay.invalidate()
            }
            handler.postDelayed(this, 16L)
        }
    }

    private fun startGame(training: Boolean) {
        game.training = training
        game.reset()
        if (training) {
            game.players[99] = RemotePlayer(99, 0f, 2f, 100, true, "Тренажёр")
        }
        menuPanel.visibility = View.GONE
        overlay.active = true
        running = true
        lastTick = System.currentTimeMillis()
    }

    private fun stopGame() {
        running = false
        overlay.active = false
        game.firing = false
        net.stop()
        menuPanel.visibility = View.VISIBLE
        hostInfo.text = "Хост: не запущен"
        setStatus("Выход в меню")
    }

    private fun sendShot(to: Int, dmg: Int) {
        if (game.training) return
        if (net.isHost) {
            val target = game.players[to] ?: return
            game.applyDamage(to, dmg, game.myId)
            val o = JSONObject()
            o.put("t", "dmg")
            o.put("id", to)
            o.put("hp", target.hp)
            o.put("by", game.myId)
            net.broadcast(o, -1)
        } else {
            val o = JSONObject()
            o.put("t", "shoot")
            o.put("to", to)
            o.put("dmg", dmg)
            net.send(o)
        }
    }

    private fun handle(msg: JSONObject) {
        when (msg.optString("t")) {
            "welcome" -> {
                game.myId = msg.optInt("id", 1)
                game.reset()
                setStatus("Подключено. Ты игрок " + (game.myId + 1))
            }
            "st" -> {
                val id = msg.optInt("id", msg.optInt("from", -1))
                if (id < 0 || id == game.myId) return
                val p = game.players.getOrPut(id) { RemotePlayer(id, name = "Игрок " + (id + 1)) }
                p.x = msg.optDouble("x", 0.0).toFloat()
                p.z = msg.optDouble("z", 0.0).toFloat()
                p.hp = msg.optInt("hp", 100)
                p.alive = p.hp > 0
                if (net.isHost) net.broadcast(msg, id)
            }
            "shoot" -> {
                val to = msg.optInt("to", -1)
                val dmg = msg.optInt("dmg", 0)
                val from = msg.optInt("from", 0)
                if (net.isHost) {
                    val target = game.players[to] ?: return
                    game.applyDamage(to, dmg, from)
                    val o = JSONObject()
                    o.put("t", "dmg")
                    o.put("id", to)
                    o.put("hp", target.hp)
                    o.put("by", from)
                    net.broadcast(o, -1)
                }
            }
            "dmg" -> {
                val id = msg.optInt("id", -1)
                val hp = msg.optInt("hp", 0)
                val by = msg.optInt("by", -1)
                if (id >= 0) game.setHp(id, hp, by)
            }
        }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val preview = Preview.Builder().build()
                preview.setSurfaceProvider(previewView.surfaceProvider)
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview)
            } catch (e: Exception) {
                setStatus("Камера недоступна: " + (e.message ?: ""))
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            setStatus("Без камеры игра не сможет показывать мир")
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
        SensorManager.getRotationMatrixFromVector(rotMat, event.values)
        Matrix.multiplyMV(vecOut, 0, rotMat, 0, vecIn, 0)
        val newYaw = atan2(vecOut[0], vecOut[2])
        val newPitch = asin(vecOut[1].coerceIn(-1f, 1f))

        var diff = newYaw - game.yaw
        val twoPi = (2.0 * PI).toFloat()
        val piF = PI.toFloat()
        while (diff > piF) diff -= twoPi
        while (diff < -piF) diff += twoPi
        game.yaw += diff * 0.35f
        game.pitch += (newPitch - game.pitch) * 0.35f
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // не требуется
    }

    private fun localIp(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            for (nif in interfaces) {
                if (!nif.isUp || nif.isLoopback) continue
                for (addr in nif.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress
                        if (host != null) return host
                    }
                }
            }
        } catch (e: Exception) {
            // нет сети
        }
        return "0.0.0.0"
    }

    private fun setStatus(text: String) {
        runOnUiThread { statusText.text = text }
    }

    override fun onDestroy() {
        super.onDestroy()
        running = false
        handler.removeCallbacksAndMessages(null)
        net.stop()
        sensorManager?.unregisterListener(this)
    }
}

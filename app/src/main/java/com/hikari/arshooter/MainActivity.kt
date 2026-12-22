package com.hikari.arshooter

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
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
import kotlin.math.abs

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var previewView: PreviewView
    private lateinit var overlay: OverlayView
    private lateinit var menuPanel: FrameLayout
    private lateinit var ipInput: EditText
    private lateinit var statusText: TextView
    private lateinit var roomPanel: FrameLayout
    private lateinit var roomIp: TextView
    private lateinit var roomInfo: TextView

    private val game = Game()
    private var chosenWeapon = 0
    private lateinit var mqtt: MqttNet
    private var mqttMode = false
    private lateinit var weaponView: WeaponView
    private lateinit var audio: Audio
    private lateinit var net: Net
    private var sensorManager: SensorManager? = null

    // датчики ориентации
    private val rotMat = FloatArray(9)
    private val outMat = FloatArray(9)
    private val orientation = FloatArray(3)
    private val accel = FloatArray(3)
    private val mag = FloatArray(3)
    private var haveAccel = false
    private var haveMag = false
    private var sensorInit = false
    private var lastYaw = 0f
    private var lastPitch = 0f
    private var hasGyro = false

    private val weaponShots = intArrayOf(R.drawable.w_glock_show, R.drawable.w_m4_show, R.drawable.w_sniper_show)

    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var lastTick = 0L
    private var lastState = 0L
    private var lastFlash = 0L
    private var lastHit = 0L
    private var lastReloading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashGuard()
        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.previewView)
        overlay = findViewById(R.id.overlay)
        menuPanel = findViewById(R.id.menuPanel)
        ipInput = findViewById(R.id.ipInput)
        statusText = findViewById(R.id.statusText)
        roomPanel = findViewById(R.id.roomPanel)
        roomIp = findViewById(R.id.roomIp)
        roomInfo = findViewById(R.id.roomInfo)

        audio = Audio(this)
        overlay.loadWeaponArt()
        setupWeaponPicker()

        net = Net(
            { msg -> handle(msg) },
            { text -> setStatus(text) }
        )

        showLastCrash()

        overlay.game = game
        overlay.onExit = { stopGame() }

        weaponView = findViewById<WeaponView?>(R.id.weapon3d) ?: WeaponView(this)
        overlay.useSprite = !weaponView.ready
        mqtt = MqttNet({ msg -> handle(msg) }, { text -> setStatus(text) })
        overlay.onLook = { dx, dy -> game.look(dx, dy) }
        overlay.onFire = {
            if (game.ammo <= 0) audio.empty()
            game.tryFire(System.currentTimeMillis(), overlay.width, overlay.height)
        }
        overlay.onReload = { game.startReload(System.currentTimeMillis()) }
        overlay.onSwitchWeapon = {
            game.setWeapon((game.weaponIndex + 1) % Game.WEAPONS.size)
            chosenWeapon = game.weaponIndex
            updateWeaponCard()
        }

        game.send = { o -> publish(o) }
        game.onShot = { to, dmg ->
            val o = JSONObject()
            o.put("t", "shoot")
            o.put("id", game.myId)
            o.put("to", to)
            o.put("dmg", dmg)
            publish(o)
        }

        findViewById<Button>(R.id.hostBtn).setOnClickListener {
            if (net.isRunning()) net.stop()
            if (net.startHost()) {
                val ip = localIp()
                Discovery.startBeacon()
                roomIp.text = ip
                roomInfo.text = "Друзьям достаточно нажать НАЙТИ КОМНАТУ, либо ввести этот адрес вручную"
                roomPanel.visibility = View.VISIBLE
                setStatus("Комната создана: " + ip)
            }
        }

        findViewById<Button>(R.id.findBtn).setOnClickListener { findRoom() }

        findViewById<Button>(R.id.codeBtn).setOnClickListener {
            val field = findViewById<EditText>(R.id.codeInput)
            var code = field.text.toString().trim()
            if (code.isEmpty()) {
                code = (1000 + (Math.random() * 9000).toInt()).toString()
                field.setText(code)
            }
            if (mqtt.running) mqtt.stop()
            if (net.isRunning()) net.stop()
            Discovery.stopBeacon()
            if (mqtt.connect(code)) {
                mqttMode = true
                game.myId = 1 + (Math.random() * 4).toInt()
                game.reset()
                game.setWeapon(chosenWeapon)
                roomIp.text = code
                roomInfo.text = "Друзья вводят этот код и жмут ПО КОДУ. Работает через интернет, сеть не важна"
                roomPanel.visibility = View.VISIBLE
                setStatus("Комната " + code + " создана в интернете")
            }
        }

        findViewById<Button>(R.id.startBattleBtn).setOnClickListener {
            roomPanel.visibility = View.GONE
            startGame(false)
        }

        findViewById<Button>(R.id.cancelRoomBtn).setOnClickListener {
            Discovery.stopBeacon()
            net.stop()
            roomPanel.visibility = View.GONE
            setStatus("Комната закрыта")
        }

        findViewById<Button>(R.id.joinBtn).setOnClickListener {
            val ip = ipInput.text.toString().trim()
            if (ip.isEmpty()) {
                setStatus("Введи IP хоста")
                return@setOnClickListener
            }
            joinRoom(ip)
        }

        findViewById<Button>(R.id.soloBtn).setOnClickListener {
            startGame(true)
        }

        setupSensors()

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

    // ---------- оружие в меню ----------

    private fun findRoom() {
        setStatus("Ищу комнаты в сети...")
        val tried = ArrayList<String>()
        Discovery.scan(3200) { ip ->
            if (!tried.contains(ip)) {
                tried.add(ip)
                runOnUiThread {
                    ipInput.setText(ip)
                    joinRoom(ip)
                }
            }
        }
    }

    private fun joinRoom(ip: String) {
        if (net.isRunning()) net.stop()
        if (net.join(ip)) {
            startGame(false)
            setStatus("Подключаюсь к " + ip + " ...")
        }
    }

    private fun setupWeaponPicker() {
        updateWeaponCard()
        findViewById<Button>(R.id.prevWeapon).setOnClickListener {
            game.setWeapon((game.weaponIndex + Game.WEAPONS.size - 1) % Game.WEAPONS.size)
            updateWeaponCard()
        }
        findViewById<Button>(R.id.nextWeapon).setOnClickListener {
            game.setWeapon((game.weaponIndex + 1) % Game.WEAPONS.size)
            updateWeaponCard()
        }
    }

    private fun updateWeaponCard() {
        chosenWeapon = game.weaponIndex
        val w = Game.WEAPONS[game.weaponIndex]
        findViewById<ImageView>(R.id.weaponImage).setImageResource(weaponShots[game.weaponIndex])
        val name = findViewById<TextView>(R.id.weaponName)
        name.text = w.name
        name.setTextColor(w.color)

        val tint = ColorStateList.valueOf(w.color)
        val dmg = findViewById<ProgressBar>(R.id.statDamage)
        val rate = findViewById<ProgressBar>(R.id.statRate)
        val mag = findViewById<ProgressBar>(R.id.statMag)
        dmg.progressTintList = tint
        rate.progressTintList = tint
        mag.progressTintList = tint
        dmg.progress = (w.damage * 100 / 60).coerceIn(5, 100)
        rate.progress = ((1000f / w.intervalMs) * 10f).toInt().coerceIn(5, 100)
        mag.progress = (w.magSize * 100 / 30).coerceIn(5, 100)
    }

    // ---------- датчики ----------

    private fun setupSensors() {
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        val sm = sensorManager ?: return

        val rv = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rv != null) {
            sm.registerListener(this, rv, SensorManager.SENSOR_DELAY_GAME)
            hasGyro = true
            return
        }
        val grv = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        if (grv != null) {
            sm.registerListener(this, grv, SensorManager.SENSOR_DELAY_GAME)
            hasGyro = true
            return
        }
        val a = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val m = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        if (a != null && m != null) {
            sm.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME)
            sm.registerListener(this, m, SensorManager.SENSOR_DELAY_GAME)
            hasGyro = true
            return
        }
        hasGyro = false
        setStatus("Датчиков поворота нет: обзор свайпом по правой половине экрана")
    }

    private fun displayRotation(): Int {
        return if (Build.VERSION.SDK_INT >= 30) {
            display?.rotation ?: Surface.ROTATION_0
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }
    }

    private fun applyOrientation() {
        val rot = displayRotation()
        when (rot) {
            Surface.ROTATION_90 -> SensorManager.remapCoordinateSystem(
                rotMat, SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X, outMat
            )
            Surface.ROTATION_270 -> SensorManager.remapCoordinateSystem(
                rotMat, SensorManager.AXIS_MINUS_Y, SensorManager.AXIS_X, outMat
            )
            Surface.ROTATION_180 -> SensorManager.remapCoordinateSystem(
                rotMat, SensorManager.AXIS_MINUS_X, SensorManager.AXIS_MINUS_Y, outMat
            )
            else -> SensorManager.remapCoordinateSystem(
                rotMat, SensorManager.AXIS_X, SensorManager.AXIS_Y, outMat
            )
        }
        SensorManager.getOrientation(outMat, orientation)
        val yaw = orientation[0]
        val pitch = -orientation[1]

        if (!sensorInit) {
            lastYaw = yaw
            lastPitch = pitch
            sensorInit = true
            return
        }
        var dYaw = yaw - lastYaw
        val twoPi = (2.0 * PI).toFloat()
        while (dYaw > PI) dYaw -= twoPi
        while (dYaw < -PI) dYaw += twoPi
        val dPitch = pitch - lastPitch
        lastYaw = yaw
        lastPitch = pitch

        if (!running) return
        if (abs(dYaw) < 0.0012f && abs(dPitch) < 0.0012f) return
        game.turn(dYaw, dPitch)
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotMat, event.values)
                applyOrientation()
            }
            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, accel, 0, 3)
                haveAccel = true
                if (haveMag) fuseOrientation()
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                System.arraycopy(event.values, 0, mag, 0, 3)
                haveMag = true
                if (haveAccel) fuseOrientation()
            }
        }
    }

    private fun fuseOrientation() {
        if (SensorManager.getRotationMatrix(rotMat, null, accel, mag)) applyOrientation()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // не требуется
    }

    // ---------- игровой цикл ----------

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
                if (game.flashAt != lastFlash) {
                    lastFlash = game.flashAt
                    audio.shot(game.weaponIndex)
                }
                if (game.reloading && !lastReloading) audio.reload()
                lastReloading = game.reloading
                if (game.hitMarkerAt != lastHit) {
                    lastHit = game.hitMarkerAt
                    audio.hit()
                }
                if (now - lastState > 100L) {
                    lastState = now
                    game.sendState()
                }
                if (weaponView.ready) {
                    val rec = if (now - game.recoilAt < 160L) 1f - (now - game.recoilAt) / 160f else 0f
                    var rel = 0f
                    if (game.reloading) {
                        val total = (game.reloadEnd - game.reloadStart).toFloat().coerceAtLeast(1f)
                        val p = ((now - game.reloadStart) / total).coerceIn(0f, 1f)
                        rel = kotlin.math.sin(p * Math.PI).toFloat()
                    }
                    weaponView.setPose(rec, rel, game.joyX, game.joyY)
                }
                overlay.invalidate()
            }
            handler.postDelayed(this, 16L)
        }
    }

    private fun startGame(training: Boolean) {
        game.training = training
        game.reset()
        game.setWeapon(chosenWeapon)
        if (training) {
            game.players[99] = RemotePlayer(99, 0f, 2f, 100, true, "Тренажёр")
        }
        menuPanel.visibility = View.GONE
        overlay.active = true
        if (weaponView.ready) {
            weaponView.visibility = View.VISIBLE
            weaponView.setWeapon(chosenWeapon)
        }
        overlay.showHint(7000)
        running = true
        lastTick = System.currentTimeMillis()
        if (!hasGyro) setStatus("Обзор свайпом по правой части экрана")
    }

    private fun stopGame() {
        running = false
        overlay.active = false
        game.firing = false
        net.stop()
        mqtt.stop()
        mqttMode = false
        Discovery.stopBeacon()
        if (weaponView.ready) weaponView.visibility = View.GONE
        roomPanel.visibility = View.GONE
        menuPanel.visibility = View.VISIBLE
        setStatus("Выход в меню")
    }

    private fun publish(o: JSONObject) {
        if (mqttMode) mqtt.publish(o) else net.send(o)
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
                val from = msg.optInt("from", msg.optInt("id", -1))
                if (net.isHost) net.broadcast(msg, from)
                if (to == game.myId && dmg > 0) {
                    game.hurt(dmg, from, System.currentTimeMillis())
                    val o = JSONObject()
                    o.put("t", "hp")
                    o.put("id", game.myId)
                    o.put("hp", game.myHp)
                    o.put("by", from)
                    publish(o)
                }
            }
            "hp" -> {
                val id = msg.optInt("id", -1)
                val hp = msg.optInt("hp", 0)
                val by = msg.optInt("by", -1)
                if (id >= 0 && id != game.myId) game.setHp(id, hp, by)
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

    private fun localIp(): String {
        try {
            for (nif in NetworkInterface.getNetworkInterfaces()) {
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

    /** Пишем причину падения в файл, чтобы показать её на следующем запуске. */
    private fun installCrashGuard() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val file = java.io.File(filesDir, "last_crash.txt")
                file.writeText(error.toString() + "\n" + error.stackTraceToString())
            } catch (ignored: Throwable) {
                // файл не записался, ничего не поделать
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Показываем прошлое падение, если оно было. */
    private fun showLastCrash() {
        try {
            val file = java.io.File(filesDir, "last_crash.txt")
            if (!file.exists()) return
            val text = file.readText().trim()
            file.delete()
            if (text.isNotEmpty()) {
                statusText.text = "Прошлый запуск упал: " + text.take(220)
            }
        } catch (ignored: Throwable) {
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        running = false
        handler.removeCallbacksAndMessages(null)
        net.stop()
        mqtt.stop()
        if (weaponView.ready) weaponView.destroy()
        audio.release()
        sensorManager?.unregisterListener(this)
    }
}

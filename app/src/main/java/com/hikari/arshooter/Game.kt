package com.hikari.arshooter

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Оружие с разным балансом. */
class Weapon(
    val name: String,
    val damage: Int,
    val intervalMs: Long,
    val magSize: Int,
    val reloadMs: Long,
    val color: Int,
    val recoilScale: Float
)

class RemotePlayer(
    val id: Int,
    var x: Float = 0f,
    var z: Float = 0f,
    var hp: Int = 100,
    var alive: Boolean = true,
    var name: String = "Игрок"
)

/** Всплывающая цифра урона. */
class DamageMark(val sx: Float, val sy: Float, val text: String, val at: Long)

class Game {

    companion object {
        const val MAX_HP = 100
        const val FOV = 1.15f
        const val EYE = 1.5f
        const val BODY = 1.75f
        const val SPEED = 1.7f
        const val TWO_PI = 6.2831855f
        const val PI_F = 3.1415927f
        const val RESPAWN_MS = 3000L
        const val PITCH_LIMIT = 0.55f

        val WEAPONS = listOf(
            Weapon("GLOCK-17", 18, 300L, 12, 1200L, 0xFF00E5FF.toInt(), 1.0f),
            Weapon("M4A1", 11, 105L, 30, 2000L, 0xFFFF2D95.toInt(), 0.65f),
            Weapon("DMR-55", 55, 1150L, 5, 2500L, 0xFFB14CFF.toInt(), 1.9f)
        )

        val SPAWN = arrayOf(
            floatArrayOf(0f, -5f),
            floatArrayOf(5f, 0f),
            floatArrayOf(0f, 5f),
            floatArrayOf(-5f, 0f)
        )
    }

    var myId = 0
    var myHp = MAX_HP
    var myX = 0f
    var myZ = -5f
    var yaw = 0f
    var pitch = 0f
    var alive = true
    var kills = 0
    var deaths = 0

    var weaponIndex = 0
    var ammo = WEAPONS[0].magSize
    var reloading = false
    var reloadStart = 0L
    var reloadEnd = 0L
    var lastShot = 0L
    var respawnAt = 0L

    var camKick = 0f
    var hitMarkerAt = 0L
    var flashAt = 0L
    var hurtAt = 0L
    var recoilAt = 0L

    var firing = false
    var joyX = 0f
    var joyY = 0f
    var training = false

    /** Чувствительность обзора: свайп и гироскоп. */
    var swipeSens = 0.0032f
    var gyroSens = 1.0f

    val players = LinkedHashMap<Int, RemotePlayer>()
    val feed = ArrayList<Pair<String, Long>>()
    val marks = ArrayList<DamageMark>()

    var send: ((JSONObject) -> Unit)? = null
    var onShot: ((Int, Int) -> Unit)? = null

    val weapon: Weapon get() = WEAPONS[weaponIndex]

    /** Затухание отдачи 0..1. */
    fun recoilKick(now: Long): Float {
        val dt = now - recoilAt
        if (dt < 0L || dt > 190L) return 0f
        val k = 1f - dt / 190f
        return k * k
    }

    /** Обзор свайпом. */
    fun look(dx: Float, dy: Float) {
        yaw += dx * swipeSens
        pitch -= dy * swipeSens * 0.75f
        if (pitch > PITCH_LIMIT) pitch = PITCH_LIMIT
        if (pitch < -PITCH_LIMIT) pitch = -PITCH_LIMIT
        while (yaw > TWO_PI) yaw -= TWO_PI
        while (yaw < -TWO_PI) yaw += TWO_PI
    }

    /** Обзор гироскопом: приращение углов в радианах. */
    fun turn(dYaw: Float, dPitch: Float) {
        yaw += dYaw * gyroSens
        pitch += dPitch * gyroSens
        if (pitch > PITCH_LIMIT) pitch = PITCH_LIMIT
        if (pitch < -PITCH_LIMIT) pitch = -PITCH_LIMIT
        while (yaw > TWO_PI) yaw -= TWO_PI
        while (yaw < -TWO_PI) yaw += TWO_PI
    }

    fun reset() {
        myHp = MAX_HP
        alive = true
        val s = SPAWN[myId % SPAWN.size]
        myX = s[0]
        myZ = s[1]
        yaw = 0f
        pitch = 0f
        kills = 0
        deaths = 0
        ammo = weapon.magSize
        reloading = false
        respawnAt = 0L
        feed.clear()
        marks.clear()
        players.clear()
    }

    fun setWeapon(i: Int) {
        var n = i % WEAPONS.size
        if (n < 0) n += WEAPONS.size
        weaponIndex = n
        ammo = weapon.magSize
        reloading = false
    }

    fun startReload(now: Long) {
        if (reloading) return
        if (ammo >= weapon.magSize) return
        reloading = true
        reloadStart = now
        reloadEnd = now + weapon.reloadMs
    }

    fun update(dt: Float, now: Long) {
        if (reloading && now >= reloadEnd) {
            reloading = false
            ammo = weapon.magSize
        }
        if (!alive && respawnAt > 0L && now >= respawnAt) {
            alive = true
            myHp = MAX_HP
            respawnAt = 0L
            val s = SPAWN[myId % SPAWN.size]
            myX = s[0]
            myZ = s[1]
            sendState()
        }
        if (!alive) return

        if (abs(joyX) > 0.05f || abs(joyY) > 0.05f) {
            val fx = sin(yaw)
            val fz = cos(yaw)
            val rx = cos(yaw)
            val rz = -sin(yaw)
            myX += (fx * joyY + rx * joyX) * SPEED * dt
            myZ += (fz * joyY + rz * joyX) * SPEED * dt
            if (myX > 9f) myX = 9f
            if (myX < -9f) myX = -9f
            if (myZ > 9f) myZ = 9f
            if (myZ < -9f) myZ = -9f
        }

        camKick *= (1f - dt * 9f).coerceAtLeast(0f)
        if (training) updateBot(now)
    }

    private fun updateBot(now: Long) {
        val bot = players[99] ?: return
        if (!bot.alive) {
            if (bot.hp <= 0 && now - lastShot > 2500L) {
                bot.alive = true
                bot.hp = MAX_HP
            }
            return
        }
        val t = now / 1000f
        bot.x = sin(t * 0.6f) * 3.2f
        bot.z = cos(t * 0.45f) * 2.6f + 1.5f
    }

    fun sendState() {
        val o = JSONObject()
        o.put("t", "st")
        o.put("id", myId)
        o.put("x", myX.toDouble())
        o.put("z", myZ.toDouble())
        o.put("hp", myHp)
        send?.invoke(o)
    }

    /** Проекция цели на экран: [x, y, высота фигуры в px, дистанция]. */
    fun project(px: Float, pz: Float, vw: Int, vh: Int): FloatArray? {
        val dx = px - myX
        val dz = pz - myZ
        val dist = sqrt(dx * dx + dz * dz)
        if (dist < 0.4f) return null
        val bearing = atan2(dx, dz)
        var rel = bearing - yaw
        while (rel > PI_F) rel -= TWO_PI
        while (rel < -PI_F) rel += TWO_PI
        if (abs(rel) > FOV * 0.62f) return null

        val focal = (vw / 2f) / tan(FOV / 2f)
        val sx = vw / 2f + tan(rel) * focal
        val vert = atan2(BODY / 2f - EYE, dist)
        val sy = vh / 2f - tan(vert - pitch - camKick) * focal
        val h = focal * BODY / dist
        return floatArrayOf(sx, sy, h, dist)
    }

    fun tryFire(now: Long, vw: Int, vh: Int) {
        if (!alive || reloading) return
        if (now - lastShot < weapon.intervalMs) return
        if (ammo <= 0) {
            startReload(now)
            return
        }
        lastShot = now
        ammo--
        flashAt = now
        recoilAt = now
        camKick += 0.010f * weapon.recoilScale
        if (ammo <= 0) startReload(now)
        if (vw <= 0 || vh <= 0) return

        var best: RemotePlayer? = null
        var bestDist = 999f
        var bestX = 0f
        var bestY = 0f
        for (p in players.values) {
            if (!p.alive) continue
            val pr = project(p.x, p.z, vw, vh) ?: continue
            val halfW = pr[2] * 0.26f
            val halfH = pr[2] * 0.55f
            if (abs(pr[0] - vw / 2f) < halfW && abs(pr[1] - vh / 2f) < halfH && pr[3] < bestDist) {
                best = p
                bestDist = pr[3]
                bestX = pr[0]
                bestY = pr[1]
            }
        }
        val target = best ?: return
        hitMarkerAt = now
        marks.add(DamageMark(bestX, bestY - vh * 0.02f, "-" + weapon.damage, now))
        while (marks.size > 8) marks.removeAt(0)

        if (training) {
            applyDamage(target.id, weapon.damage, myId)
            return
        }
        onShot?.invoke(target.id, weapon.damage)
    }

    /** Урон на хосте. */
    fun applyDamage(id: Int, dmg: Int, byId: Int) {
        val p = players[id] ?: return
        if (!p.alive) return
        setHp(id, p.hp - dmg, byId)
    }

    /** Применить готовое HP (пришло по сети или посчитано на хосте). */
    /** Урон по себе: применяет жертва, поэтому урон идёт в обе стороны одновременно. */
    fun hurt(dmg: Int, byId: Int, now: Long) {
        if (!alive || dmg <= 0) return
        hurtAt = now
        myHp = (myHp - dmg).coerceAtLeast(0)
        if (myHp == 0) {
            alive = false
            deaths++
            respawnAt = now + RESPAWN_MS
            val k = players[byId]
            addFeed((if (k != null) k.name else "Враг") + " вальнул тебя")
        }
    }

    fun setHp(id: Int, hp: Int, byId: Int) {
        val p = players[id] ?: return
        val was = p.hp
        p.hp = hp
        if (hp <= 0) {
            p.hp = 0
            p.alive = false
        }
        if (hp <= 0 && was > 0) {
            if (byId == myId && id != myId) {
                kills++
                addFeed("Ты вальнул " + p.name)
            } else if (id == myId) {
                deaths++
                alive = false
                respawnAt = System.currentTimeMillis() + RESPAWN_MS
                val killer = players[byId]
                addFeed((if (killer != null) killer.name else "Враг") + " вальнул тебя")
            } else {
                val killer = players[byId]
                addFeed((if (killer != null) killer.name else "Кто-то") + " вальнул " + p.name)
            }
        }
        if (id == myId) {
            myHp = hp
            hurtAt = System.currentTimeMillis()
        }
    }

    fun addFeed(text: String) {
        feed.add(Pair(text, System.currentTimeMillis()))
        while (feed.size > 4) feed.removeAt(0)
    }
}

package com.hikari.arshooter

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

class OverlayView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    var game: Game? = null
    var active = false
    var onExit: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG)

    private var joyX = 0f
    private var joyY = 0f
    private var joyR = 100f
    private var fireX = 0f
    private var fireY = 0f
    private var fireR = 100f
    private var reloadX = 0f
    private var reloadY = 0f
    private var reloadR = 60f
    private val weaponRect = RectF()
    private val exitRect = RectF()

    private var joyPointer = -1
    private var firePointer = -1

    init {
        stroke.style = Paint.Style.STROKE
        stroke.strokeWidth = 2f * d
        label.typeface = Typeface.DEFAULT_BOLD
        label.textAlign = Paint.Align.CENTER
        label.color = Color.WHITE
        isClickable = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        joyX = w * 0.18f
        joyY = h * 0.80f
        joyR = w * 0.14f
        fireX = w * 0.84f
        fireY = h * 0.79f
        fireR = w * 0.13f
        reloadX = w * 0.62f
        reloadY = h * 0.88f
        reloadR = w * 0.075f
        weaponRect.set(w * 0.03f, h * 0.045f, w * 0.52f, h * 0.115f)
        exitRect.set(w * 0.80f, h * 0.045f, w * 0.97f, h * 0.115f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val g = game ?: return
        if (!active) return

        drawWorld(canvas, g)
        drawWeapon(canvas, g)
        drawHud(canvas, g)
    }

    private fun drawWorld(canvas: Canvas, g: Game) {
        val w = width.toFloat()
        val h = height.toFloat()
        for (p in g.players.values) {
            if (!p.alive) continue
            val pr = g.project(p.x, p.z, width, height) ?: continue
            drawFigure(canvas, pr[0], pr[1], pr[2], p, w, h)
        }
    }

    private fun drawFigure(canvas: Canvas, sx: Float, sy: Float, fh: Float, p: RemotePlayer, w: Float, h: Float) {
        if (fh < 8f) return
        val bw = fh * 0.42f
        val top = sy - fh / 2f

        fill.style = Paint.Style.FILL
        fill.color = if (p.id == 99) 0xCC4FA3FF.toInt() else 0xCC2BD98A.toInt()

        // голова
        canvas.drawCircle(sx, top + fh * 0.12f, fh * 0.105f, fill)
        // корпус
        canvas.drawRoundRect(
            sx - bw / 2f, top + fh * 0.22f, sx + bw / 2f, top + fh * 0.62f,
            bw * 0.22f, bw * 0.22f, fill
        )
        // руки
        canvas.drawRoundRect(
            sx - bw * 0.95f, top + fh * 0.28f, sx - bw * 0.42f, top + fh * 0.60f,
            bw * 0.18f, bw * 0.18f, fill
        )
        canvas.drawRoundRect(
            sx + bw * 0.42f, top + fh * 0.28f, sx + bw * 0.95f, top + fh * 0.60f,
            bw * 0.18f, bw * 0.18f, fill
        )
        // ноги
        canvas.drawRoundRect(
            sx - bw * 0.42f, top + fh * 0.60f, sx - bw * 0.08f, top + fh * 0.95f,
            bw * 0.15f, bw * 0.15f, fill
        )
        canvas.drawRoundRect(
            sx + bw * 0.08f, top + fh * 0.60f, sx + bw * 0.42f, top + fh * 0.95f,
            bw * 0.15f, bw * 0.15f, fill
        )

        // прицельная рамка
        stroke.color = 0xFFFF5252.toInt()
        stroke.strokeWidth = 1.5f * d
        canvas.drawRect(sx - bw * 0.75f, top, sx + bw * 0.75f, top + fh, stroke)

        // полоска здоровья
        val barW = min(bw * 1.4f, w * 0.35f)
        val barH = 5f * d
        val by = top - barH * 2.2f
        fill.color = 0x99000000.toInt()
        canvas.drawRect(sx - barW / 2f, by, sx + barW / 2f, by + barH, fill)
        fill.color = 0xFF42E07B.toInt()
        canvas.drawRect(sx - barW / 2f, by, sx - barW / 2f + barW * (p.hp / 100f), by + barH, fill)

        // имя и дистанция
        if (fh > 60f) {
            label.textSize = 12f * d
            label.color = 0xFFE8F6FF.toInt()
            val dist = hypot(p.x - game!!.myX, p.z - game!!.myZ)
            canvas.drawText(p.name + "  " + String.format("%.1f", dist) + " м", sx, by - barH, label)
        }
    }

    private fun drawWeapon(canvas: Canvas, g: Game) {
        val w = width.toFloat()
        val h = height.toFloat()
        val now = System.currentTimeMillis()
        val recoil = if (now - g.flashAt < 90L) 1f - (now - g.flashAt) / 90f else 0f
        val bx = w * 0.70f
        val by = h * 0.99f - recoil * 20f * d

        fill.style = Paint.Style.FILL
        fill.color = 0xE6232A31.toInt()

        if (g.weaponIndex == 0) {
            canvas.drawRoundRect(bx, by - h * 0.16f, bx + w * 0.15f, by - h * 0.10f, 6f * d, 6f * d, fill)
            canvas.drawRoundRect(bx + w * 0.03f, by - h * 0.11f, bx + w * 0.09f, by, 5f * d, 5f * d, fill)
        } else if (g.weaponIndex == 1) {
            canvas.drawRoundRect(bx - w * 0.06f, by - h * 0.15f, bx + w * 0.22f, by - h * 0.11f, 5f * d, 5f * d, fill)
            canvas.drawRoundRect(bx + w * 0.04f, by - h * 0.12f, bx + w * 0.12f, by + h * 0.01f, 5f * d, 5f * d, fill)
            canvas.drawRoundRect(bx + w * 0.14f, by - h * 0.13f, bx + w * 0.21f, by - h * 0.075f, 4f * d, 4f * d, fill)
        } else {
            canvas.drawRoundRect(bx - w * 0.10f, by - h * 0.15f, bx + w * 0.30f, by - h * 0.12f, 4f * d, 4f * d, fill)
            canvas.drawRoundRect(bx + w * 0.02f, by - h * 0.19f, bx + w * 0.16f, by - h * 0.155f, 4f * d, 4f * d, fill)
            canvas.drawRoundRect(bx + w * 0.06f, by - h * 0.12f, bx + w * 0.14f, by + h * 0.02f, 5f * d, 5f * d, fill)
        }

        if (recoil > 0f) {
            fill.color = Color.argb((230 * recoil).toInt(), 255, 220, 120)
            canvas.drawCircle(bx + w * 0.22f, by - h * 0.13f, 24f * d * recoil, fill)
        }
    }

    private fun drawHud(canvas: Canvas, g: Game) {
        val w = width.toFloat()
        val h = height.toFloat()
        val now = System.currentTimeMillis()

        // прицел
        stroke.color = 0xFFB9FFE0.toInt()
        stroke.strokeWidth = 1.6f * d
        canvas.drawCircle(w / 2f, h / 2f, 14f * d, stroke)
        canvas.drawLine(w / 2f - 26f * d, h / 2f, w / 2f - 10f * d, h / 2f, stroke)
        canvas.drawLine(w / 2f + 10f * d, h / 2f, w / 2f + 26f * d, h / 2f, stroke)
        canvas.drawLine(w / 2f, h / 2f - 26f * d, w / 2f, h / 2f - 10f * d, stroke)
        canvas.drawLine(w / 2f, h / 2f + 10f * d, w / 2f, h / 2f + 26f * d, stroke)

        // маркер попадания
        if (now - g.hitMarkerAt < 180L) {
            stroke.color = 0xFFFF5252.toInt()
            stroke.strokeWidth = 3f * d
            canvas.drawLine(w / 2f - 18f * d, h / 2f - 18f * d, w / 2f - 8f * d, h / 2f - 8f * d, stroke)
            canvas.drawLine(w / 2f + 8f * d, h / 2f - 8f * d, w / 2f + 18f * d, h / 2f - 18f * d, stroke)
            canvas.drawLine(w / 2f - 18f * d, h / 2f + 18f * d, w / 2f - 8f * d, h / 2f + 8f * d, stroke)
            canvas.drawLine(w / 2f + 8f * d, h / 2f + 8f * d, w / 2f + 18f * d, h / 2f + 18f * d, stroke)
        }

        // вспышка выстрела
        if (now - g.flashAt < 70L) {
            fill.style = Paint.Style.FILL
            fill.color = 0x33FFFFFF
            canvas.drawRect(0f, 0f, w, h, fill)
        }

        // красная рамка при получении урона
        if (now - g.hurtAt < 420L) {
            val k = 1f - (now - g.hurtAt) / 420f
            stroke.color = Color.argb((k * 160).toInt(), 255, 60, 60)
            stroke.strokeWidth = 18f * d
            canvas.drawRect(0f, 0f, w, h, stroke)
        }

        // джойстик
        stroke.color = 0x66FFFFFF
        stroke.strokeWidth = 2f * d
        canvas.drawCircle(joyX, joyY, joyR, stroke)
        fill.style = Paint.Style.FILL
        fill.color = 0x44FFFFFF
        canvas.drawCircle(joyX + g.joyX * joyR * 0.7f, joyY - g.joyY * joyR * 0.7f, joyR * 0.35f, fill)

        // кнопка огня
        fill.color = if (g.reloading) 0x33FFD166 else 0x552BD98A
        canvas.drawCircle(fireX, fireY, fireR, fill)
        stroke.color = if (g.reloading) 0xFFFFD166.toInt() else 0xFF7CF9C4.toInt()
        stroke.strokeWidth = 3f * d
        canvas.drawCircle(fireX, fireY, fireR, stroke)
        label.textSize = 15f * d
        label.color = Color.WHITE
        canvas.drawText("ОГОНЬ", fireX, fireY + 5f * d, label)

        // перезарядка
        fill.color = 0x44FFFFFF
        canvas.drawCircle(reloadX, reloadY, reloadR, fill)
        label.textSize = 12f * d
        canvas.drawText("ПЕРЕЗ.", reloadX, reloadY + 4f * d, label)

        // оружие
        fill.style = Paint.Style.FILL
        fill.color = 0xAA0B0F14.toInt()
        canvas.drawRoundRect(weaponRect, 10f * d, 10f * d, fill)
        stroke.color = g.weapon.color
        stroke.strokeWidth = 2f * d
        canvas.drawRoundRect(weaponRect, 10f * d, 10f * d, stroke)
        label.textAlign = Paint.Align.LEFT
        label.textSize = 13f * d
        label.color = g.weapon.color
        canvas.drawText(g.weapon.name, weaponRect.left + 12f * d, weaponRect.centerY() + 5f * d, label)
        label.textAlign = Paint.Align.RIGHT
        label.color = Color.WHITE
        canvas.drawText(if (g.reloading) "..." else g.ammo.toString() + "/" + g.weapon.magSize,
            weaponRect.right - 12f * d, weaponRect.centerY() + 5f * d, label)
        label.textAlign = Paint.Align.CENTER

        // выход
        fill.color = 0xAA0B0F14.toInt()
        canvas.drawRoundRect(exitRect, 10f * d, 10f * d, fill)
        label.textSize = 12f * d
        label.color = 0xFFB8C7D1.toInt()
        canvas.drawText("ВЫЙТИ", exitRect.centerX(), exitRect.centerY() + 4f * d, label)

        // здоровье
        val hpW = w * 0.42f
        val hpH = 12f * d
        val hpX = 16f * d
        val hpY = h - 30f * d
        fill.color = 0xAA000000.toInt()
        canvas.drawRect(hpX, hpY, hpX + hpW, hpY + hpH, fill)
        fill.color = if (g.myHp > 50) 0xFF42E07B.toInt() else if (g.myHp > 20) 0xFFFFD166.toInt() else 0xFFFF5252.toInt()
        canvas.drawRect(hpX, hpY, hpX + hpW * (g.myHp / 100f), hpY + hpH, fill)
        label.textAlign = Paint.Align.LEFT
        label.textSize = 12f * d
        label.color = Color.WHITE
        canvas.drawText("HP " + g.myHp, hpX, hpY - 6f * d, label)

        // счёт
        label.textAlign = Paint.Align.RIGHT
        label.textSize = 13f * d
        canvas.drawText("Убийств " + g.kills + "   Смертей " + g.deaths, w - 16f * d, h - 18f * d, label)
        label.textAlign = Paint.Align.CENTER

        // лента событий
        label.textSize = 12f * d
        var fy = h * 0.16f
        for (i in g.feed.indices.reversed()) {
            val pair = g.feed[i]
            val age = now - pair.second
            if (age > 5000L) continue
            label.color = Color.argb((255 - age * 255 / 5000L).toInt(), 255, 255, 255)
            canvas.drawText(pair.first, w / 2f, fy, label)
            fy += 16f * d
        }

        // мёртв
        if (!g.alive) {
            fill.color = 0x99000000.toInt()
            canvas.drawRect(0f, 0f, w, h, fill)
            label.textSize = 26f * d
            label.color = 0xFFFF5252.toInt()
            canvas.drawText("УБИТ", w / 2f, h / 2f - 10f * d, label)
            label.textSize = 16f * d
            label.color = Color.WHITE
            val left = (g.respawnAt - now) / 1000f
            canvas.drawText("Возрождение через " + String.format("%.1f", if (left > 0) left else 0f) + " с",
                w / 2f, h / 2f + 24f * d, label)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val g = game ?: return false
        if (!active) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val x = event.getX(idx)
                val y = event.getY(idx)
                val id = event.getPointerId(idx)
                if (dist(x, y, fireX, fireY) < fireR) {
                    firePointer = id
                    g.firing = true
                } else if (weaponRect.contains(x, y)) {
                    g.setWeapon(g.weaponIndex + 1)
                } else if (exitRect.contains(x, y)) {
                    onExit?.invoke()
                } else if (dist(x, y, reloadX, reloadY) < reloadR) {
                    g.startReload(System.currentTimeMillis())
                } else if (x < width * 0.55f && y > height * 0.5f) {
                    joyPointer = id
                    moveJoy(x, y)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val idx = event.findPointerIndex(joyPointer)
                if (idx >= 0) moveJoy(event.getX(idx), event.getY(idx))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val idx = event.actionIndex
                if (idx < 0 || idx >= event.pointerCount) return true
                val id = event.getPointerId(idx)
                if (id == firePointer) {
                    firePointer = -1
                    g.firing = false
                }
                if (id == joyPointer) {
                    joyPointer = -1
                    g.joyX = 0f
                    g.joyY = 0f
                }
            }
        }
        invalidate()
        return true
    }

    private fun moveJoy(x: Float, y: Float) {
        val g = game ?: return
        var dx = (x - joyX) / joyR
        var dy = (y - joyY) / joyR
        val len = hypot(dx, dy)
        if (len > 1f) {
            dx /= len
            dy /= len
        }
        g.joyX = dx
        g.joyY = -dy
    }

    private fun dist(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        return hypot(x1 - x2, y1 - y2)
    }
}

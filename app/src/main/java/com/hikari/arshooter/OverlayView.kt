package com.hikari.arshooter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Боевой слой: оружие от первого лица с анимациями, HUD и управление.
 * Слева динамический джойстик, справа свайп-обзор, внизу справа огонь и перезарядка.
 */
class OverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var game: Game? = null
    var onExit: (() -> Unit)? = null
    var onLook: ((Float, Float) -> Unit)? = null
    var onFire: (() -> Unit)? = null
    var onReload: (() -> Unit)? = null
    var onSwitchWeapon: (() -> Unit)? = null

    var active = false
    var useSprite = true

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gunPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dst = RectF()
    private val weaponArt = arrayOfNulls<Bitmap>(3)

    private var d = 1f
    private val density: Float get() = resources.displayMetrics.density

    // джойстик
    private var joyActive = false
    private var joyBaseX = 0f
    private var joyBaseY = 0f
    private var joyKnobX = 0f
    private var joyKnobY = 0f
    private var joyR = 0f
    private var joyPointer = -1

    // обзор свайпом
    private var lookPointer = -1
    private var lookLastX = 0f
    private var lookLastY = 0f

    // огонь
    private var firePointer = -1
    private var fireR = 0f
    private var fireX = 0f
    private var fireY = 0f
    private var reloadR = 0f
    private var reloadX = 0f
    private var reloadY = 0f
    private var exitRect = RectF()
    private var switchRect = RectF()
    private var hintUntil = 0L

    init {
        stroke.style = Paint.Style.STROKE
        fill.style = Paint.Style.FILL
        label.textAlign = Paint.Align.CENTER
        label.typeface = android.graphics.Typeface.MONOSPACE
    }

    fun loadWeaponArt() {
        val ids = intArrayOf(R.drawable.w_glock_hud, R.drawable.w_m4_hud, R.drawable.w_sniper_hud)
        for (i in ids.indices) {
            if (weaponArt[i] == null) weaponArt[i] = BitmapFactory.decodeResource(resources, ids[i])
        }
    }

    fun showHint(ms: Long) {
        hintUntil = System.currentTimeMillis() + ms
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        d = density
        joyR = 74f * d
        fireR = 52f * d
        fireX = w - 84f * d
        fireY = h - 84f * d
        reloadR = 36f * d
        reloadX = w - 200f * d
        reloadY = h - 84f * d
        exitRect.set(14f * d, 14f * d, 96f * d, 50f * d)
        switchRect.set(w - 260f * d, h - 218f * d, w - 10f * d, h - 130f * d)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val g = game ?: return
        if (!active) return
        val now = System.currentTimeMillis()

        drawWorld(canvas, g)
        drawWeapon(canvas, g, now)
        drawHud(canvas, g, now)
        drawControls(canvas, g)
    }

    // ---------- мир ----------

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
        val enemy = p.id != 99

        fill.style = Paint.Style.FILL
        fill.color = if (enemy) 0xB3FF2D95.toInt() else 0xB300E5FF.toInt()

        canvas.drawCircle(sx, top + fh * 0.12f, fh * 0.105f, fill)
        canvas.drawRoundRect(sx - bw / 2f, top + fh * 0.22f, sx + bw / 2f, top + fh * 0.62f,
            bw * 0.22f, bw * 0.22f, fill)
        canvas.drawRoundRect(sx - bw * 0.52f, top + fh * 0.24f, sx - bw * 0.30f, top + fh * 0.52f,
            bw * 0.12f, bw * 0.12f, fill)
        canvas.drawRoundRect(sx + bw * 0.30f, top + fh * 0.24f, sx + bw * 0.52f, top + fh * 0.52f,
            bw * 0.12f, bw * 0.12f, fill)
        canvas.drawRoundRect(sx - bw * 0.34f, top + fh * 0.62f, sx - bw * 0.04f, top + fh, bw * 0.1f, bw * 0.1f, fill)
        canvas.drawRoundRect(sx + bw * 0.04f, top + fh * 0.62f, sx + bw * 0.34f, top + fh, bw * 0.1f, bw * 0.1f, fill)

        // полоска здоровья
        val barW = fh * 0.55f
        val barY = top - fh * 0.10f
        fill.color = 0xAA000000.toInt()
        canvas.drawRoundRect(sx - barW / 2f, barY, sx + barW / 2f, barY + 4f * d, 2f * d, 2f * d, fill)
        fill.color = if (p.hp > 50) 0xFF00E5FF.toInt() else if (p.hp > 25) 0xFFFFC400.toInt() else 0xFFFF2D95.toInt()
        canvas.drawRoundRect(sx - barW / 2f, barY, sx - barW / 2f + barW * (p.hp / 100f), barY + 4f * d, 2f * d, 2f * d, fill)

        label.textSize = 10f * d
        label.color = 0xCCFFFFFF.toInt()
        label.textAlign = Paint.Align.CENTER
        canvas.drawText(p.name, sx, barY - 5f * d, label)
    }

    // ---------- оружие ----------

    private fun drawWeapon(canvas: Canvas, g: Game, now: Long) {
        if (!useSprite) return
        val w = width.toFloat()
        val h = height.toFloat()
        val bmp = weaponArt[g.weaponIndex % weaponArt.size] ?: return

        // масштаб по высоте экрана: у каждого оружия свой размер в кадре
        val heightShare = when (g.weaponIndex) {
            0 -> 0.50f
            1 -> 0.56f
            else -> 0.60f
        }
        val maxH = h * heightShare
        val maxW = w * 0.66f
        val scale = minOf(maxH / bmp.height, maxW / bmp.width)
        val dw = bmp.width * scale
        val dh = bmp.height * scale

        val moving = abs(g.joyX) > 0.15f || abs(g.joyY) > 0.15f
        val t = now / 1000f
        val amp = if (moving) 1f else 0.30f
        val speed = if (moving) 8.2f else 1.5f
        val bobX = sin(t * speed) * 8f * d * amp
        val bobY = abs(cos(t * speed)) * 7f * d * amp
        val idleRot = sin(t * 0.9f) * 0.8f * amp

        val kick = g.recoilKick(now)
        val recY = kick * 30f * d * g.weapon.recoilScale
        val recRot = kick * 4.0f * g.weapon.recoilScale

        var dropY = 0f
        var dropRot = 0f
        var dropX = 0f
        if (g.reloading) {
            val total = (g.reloadEnd - g.reloadStart).toFloat().coerceAtLeast(1f)
            val p = ((now - g.reloadStart) / total).coerceIn(0f, 1f)
            val curve = sin(p * Math.PI.toFloat())
            dropY = curve * h * 0.26f
            dropRot = curve * 30f
            dropX = curve * 22f * d
        }

        val pivotX = w * 0.74f
        val pivotY = h * 1.02f
        canvas.save()
        // ствол поднят на 9 градусов: оружие в руках, а не лежит плашмя
        canvas.rotate(idleRot + recRot + dropRot - 9f, pivotX, pivotY)
        val left = w - dw + w * 0.02f + bobX + dropX
        val top = h - dh + h * 0.04f + bobY + recY + dropY
        dst.set(left, top, left + dw, top + dh)
        canvas.drawBitmap(bmp, null, dst, gunPaint)

        // дульная вспышка у среза ствола
        if (now - g.flashAt < 70L) {
            val k = 1f - (now - g.flashAt) / 70f
            val mx = left + dw * 0.05f
            val my = top + dh * 0.36f
            fill.style = Paint.Style.FILL
            fill.color = Color.argb((170 * k).toInt(), 0, 229, 255)
            canvas.drawCircle(mx, my, 30f * d * k, fill)
            fill.color = Color.argb((230 * k).toInt(), 255, 255, 255)
            canvas.drawCircle(mx, my, 12f * d * k, fill)
            stroke.color = Color.argb((200 * k).toInt(), 120, 240, 255)
            stroke.strokeWidth = 3f * d
            for (i in 0 until 5) {
                val a = (i * 1.257f)
                canvas.drawLine(mx, my, mx + cos(a) * 44f * d * k, my + sin(a) * 44f * d * k, stroke)
            }
        }
        canvas.restore()
    }

    // ---------- HUD ----------

    private fun drawHud(canvas: Canvas, g: Game, now: Long) {
        val w = width.toFloat()
        val h = height.toFloat()

        // прицел
        val cx = w / 2f
        val cy = h / 2f
        val spread = 12f * d + g.recoilKick(now) * 10f * d
        stroke.color = 0xFF00E5FF.toInt()
        stroke.strokeWidth = 1.8f * d
        canvas.drawCircle(cx, cy, 2.5f * d, fill.also { it.color = 0xFF00E5FF.toInt() })
        canvas.drawLine(cx - spread - 10f * d, cy, cx - spread, cy, stroke)
        canvas.drawLine(cx + spread, cy, cx + spread + 10f * d, cy, stroke)
        canvas.drawLine(cx, cy - spread - 10f * d, cx, cy - spread, stroke)
        canvas.drawLine(cx, cy + spread, cx, cy + spread + 10f * d, stroke)

        // маркер попадания
        if (now - g.hitMarkerAt < 200L) {
            stroke.color = 0xFFFF2D95.toInt()
            stroke.strokeWidth = 3f * d
            canvas.drawLine(cx - 20f * d, cy - 20f * d, cx - 8f * d, cy - 8f * d, stroke)
            canvas.drawLine(cx + 8f * d, cy - 8f * d, cx + 20f * d, cy - 20f * d, stroke)
            canvas.drawLine(cx - 20f * d, cy + 20f * d, cx - 8f * d, cy + 8f * d, stroke)
            canvas.drawLine(cx + 8f * d, cy + 8f * d, cx + 20f * d, cy + 20f * d, stroke)
        }

        // урон цифрами
        val it = g.marks.iterator()
        while (it.hasNext()) {
            val m = it.next()
            val age = now - m.at
            if (age > 750L) { it.remove(); continue }
            val k = 1f - age / 750f
            label.textAlign = Paint.Align.CENTER
            label.textSize = (16f + 6f * (1f - k)) * d
            label.color = Color.argb((255 * k).toInt(), 255, 45, 149)
            canvas.drawText(m.text, m.sx, m.sy - (1f - k) * 46f * d, label)
        }

        // вспышка кадра
        if (now - g.flashAt < 60L) {
            fill.style = Paint.Style.FILL
            fill.color = 0x22FFFFFF
            canvas.drawRect(0f, 0f, w, h, fill)
        }

        // получение урона
        if (now - g.hurtAt < 450L) {
            val k = 1f - (now - g.hurtAt) / 450f
            stroke.color = Color.argb((k * 170).toInt(), 255, 45, 85)
            stroke.strokeWidth = 22f * d
            canvas.drawRect(0f, 0f, w, h, stroke)
        }

        // здоровье
        val hpW = w * 0.20f
        val hpH = 10f * d
        val hpX = 18f * d
        val hpY = h - 34f * d
        fill.color = 0x99000000.toInt()
        canvas.drawRoundRect(hpX, hpY, hpX + hpW, hpY + hpH, 5f * d, 5f * d, fill)
        fill.color = when {
            g.myHp > 60 -> 0xFF00E5FF.toInt()
            g.myHp > 30 -> 0xFFFFC400.toInt()
            else -> 0xFFFF2D95.toInt()
        }
        canvas.drawRoundRect(hpX, hpY, hpX + hpW * (g.myHp.coerceAtLeast(0) / 100f), hpY + hpH, 5f * d, 5f * d, fill)
        label.textAlign = Paint.Align.LEFT
        label.textSize = 11f * d
        label.color = 0xFFD9F7FF.toInt()
        canvas.drawText("HP " + g.myHp.coerceAtLeast(0), hpX, hpY - 6f * d, label)

        // счёт
        label.textSize = 12f * d
        canvas.drawText("УБИТО " + g.kills + "   СМЕРТЕЙ " + g.deaths, hpX, hpY - 26f * d, label)

        // оружие и патроны
        val wname = g.weapon.name
        label.textAlign = Paint.Align.RIGHT
        label.textSize = 15f * d
        label.color = g.weapon.color
        canvas.drawText(wname, w - 20f * d, h - 196f * d, label)
        label.textSize = 26f * d
        label.color = if (g.ammo == 0) 0xFFFF2D95.toInt() else 0xFFD9F7FF.toInt()
        canvas.drawText(g.ammo.toString(), w - 20f * d, h - 166f * d, label)
        label.textSize = 11f * d
        label.color = 0x9900E5FF.toInt()
        canvas.drawText("/ " + g.weapon.magSize, w - 20f * d, h - 152f * d, label)
        label.textSize = 9f * d
        label.color = 0x6600E5FF
        canvas.drawText("ТАП: СМЕНА ОРУЖИЯ", w - 20f * d, h - 138f * d, label)

        // прогресс перезарядки
        if (g.reloading) {
            val total = (g.reloadEnd - g.reloadStart).toFloat().coerceAtLeast(1f)
            val p = ((now - g.reloadStart) / total).coerceIn(0f, 1f)
            val barW = w * 0.22f
            val bx = w / 2f - barW / 2f
            val by = h * 0.72f
            fill.color = 0x99000000.toInt()
            canvas.drawRoundRect(bx, by, bx + barW, by + 6f * d, 3f * d, 3f * d, fill)
            fill.color = 0xFF00E5FF.toInt()
            canvas.drawRoundRect(bx, by, bx + barW * p, by + 6f * d, 3f * d, 3f * d, fill)
            label.textAlign = Paint.Align.CENTER
            label.textSize = 12f * d
            label.color = 0xCC00E5FF.toInt()
            canvas.drawText("ПЕРЕЗАРЯДКА", w / 2f, by - 8f * d, label)
        }

        // лента убийств
        label.textAlign = Paint.Align.RIGHT
        label.textSize = 11f * d
        var fy = 26f * d
        for (f in g.feed.reversed()) {
            val age = now - f.second
            if (age > 5000L) continue
            label.color = Color.argb((200 * (1f - age / 5000f)).toInt().coerceIn(40, 200), 217, 247, 255)
            canvas.drawText(f.first, w - 20f * d, fy, label)
            fy += 15f * d
        }

        // смерть
        if (!g.alive) {
            fill.color = 0xCC05070E.toInt()
            canvas.drawRect(0f, 0f, w, h, fill)
            label.textAlign = Paint.Align.CENTER
            label.textSize = 30f * d
            label.color = 0xFFFF2D95.toInt()
            canvas.drawText("ВАС УСТРАНИЛИ", w / 2f, h / 2f - 6f * d, label)
            val left = ((g.respawnAt - now) / 1000f).coerceAtLeast(0f)
            label.textSize = 15f * d
            label.color = 0xFF00E5FF.toInt()
            canvas.drawText("Возрождение через " + String.format("%.1f", left) + " c", w / 2f, h / 2f + 28f * d, label)
        }

        // подсказка управления
        if (now < hintUntil) {
            label.textAlign = Paint.Align.CENTER
            label.textSize = 12f * d
            label.color = 0xCC00E5FF.toInt()
            canvas.drawText("Слева джойстик, справа свайп для обзора", w / 2f, h * 0.20f, label)
        }
    }

    private fun drawControls(canvas: Canvas, g: Game) {
        val h = height.toFloat()

        // джойстик
        val bx = if (joyActive) joyBaseX else 110f * d
        val by = if (joyActive) joyBaseY else h - 110f * d
        val alpha = if (joyActive) 200 else 90
        stroke.color = Color.argb(alpha, 0, 229, 255)
        stroke.strokeWidth = 2f * d
        canvas.drawCircle(bx, by, joyR, stroke)
        fill.color = Color.argb(alpha / 3, 0, 229, 255)
        canvas.drawCircle(bx, by, joyR, fill)
        for (i in 0 until 4) {
            val a = i * (Math.PI / 2).toFloat()
            val x1 = bx + cos(a) * (joyR * 0.62f)
            val y1 = by + sin(a) * (joyR * 0.62f)
            val x2 = bx + cos(a) * (joyR * 0.86f)
            val y2 = by + sin(a) * (joyR * 0.86f)
            canvas.drawLine(x1, y1, x2, y2, stroke)
        }
        fill.color = Color.argb(alpha, 0, 229, 255)
        canvas.drawCircle(joyKnobX, joyKnobY, joyR * 0.34f, fill)
        if (!joyActive) {
            label.textAlign = Paint.Align.CENTER
            label.textSize = 9f * d
            label.color = Color.argb(alpha, 0, 229, 255)
            canvas.drawText("ДВИЖЕНИЕ", bx, by + joyR + 16f * d, label)
        }

        // огонь
        fill.color = if (g.reloading) 0x33FF2D95 else 0x55FF2D95
        canvas.drawCircle(fireX, fireY, fireR, fill)
        stroke.color = if (g.reloading) 0x66FF2D95 else 0xFFFF2D95.toInt()
        stroke.strokeWidth = 3f * d
        canvas.drawCircle(fireX, fireY, fireR, stroke)
        label.textAlign = Paint.Align.CENTER
        label.textSize = 14f * d
        label.color = Color.WHITE
        canvas.drawText("ОГОНЬ", fireX, fireY + 5f * d, label)

        // перезарядка
        fill.color = 0x4400E5FF
        canvas.drawCircle(reloadX, reloadY, reloadR, fill)
        stroke.color = 0xCC00E5FF.toInt()
        canvas.drawCircle(reloadX, reloadY, reloadR, stroke)
        label.textSize = 10f * d
        label.color = 0xFFD9F7FF.toInt()
        canvas.drawText("ПЕРЕЗ.", reloadX, reloadY + 4f * d, label)

        // выход
        fill.color = 0xAA05070E.toInt()
        canvas.drawRoundRect(exitRect, 8f * d, 8f * d, fill)
        stroke.color = 0x6600E5FF
        stroke.strokeWidth = 1.5f * d
        canvas.drawRoundRect(exitRect, 8f * d, 8f * d, stroke)
        label.textSize = 11f * d
        label.color = 0xFFD9F7FF.toInt()
        canvas.drawText("ВЫЙТИ", exitRect.centerX(), exitRect.centerY() + 4f * d, label)
    }

    // ---------- ввод ----------

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!active) return false
        val g = game ?: return false
        val x = e.x
        val y = e.y

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val i = e.actionIndex
                val px = e.getX(i)
                val py = e.getY(i)
                if (exitRect.contains(px, py)) {
                    onExit?.invoke()
                    return true
                }
                if (switchRect.contains(px, py)) {
                    onSwitchWeapon?.invoke()
                    return true
                }
                if (dist(px, py, fireX, fireY) < fireR * 1.25f) {
                    firePointer = e.getPointerId(i)
                    g.firing = true
                    onFire?.invoke()
                    return true
                }
                if (dist(px, py, reloadX, reloadY) < reloadR * 1.3f) {
                    onReload?.invoke()
                    return true
                }
                if (px < width * 0.45f) {
                    joyPointer = e.getPointerId(i)
                    joyActive = true
                    joyBaseX = px
                    joyBaseY = py
                    joyKnobX = px
                    joyKnobY = py
                    g.joyX = 0f
                    g.joyY = 0f
                } else {
                    lookPointer = e.getPointerId(i)
                    lookLastX = px
                    lookLastY = py
                }
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                val px = e.getX(i)
                val py = e.getY(i)
                if (dist(px, py, fireX, fireY) < fireR * 1.25f) {
                    firePointer = id
                    g.firing = true
                    onFire?.invoke()
                } else if (dist(px, py, reloadX, reloadY) < reloadR * 1.3f) {
                    onReload?.invoke()
                } else if (px < width * 0.45f && joyPointer < 0) {
                    joyPointer = id
                    joyActive = true
                    joyBaseX = px
                    joyBaseY = py
                    joyKnobX = px
                    joyKnobY = py
                } else if (lookPointer < 0) {
                    lookPointer = id
                    lookLastX = px
                    lookLastY = py
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val id = e.getPointerId(i)
                    val px = e.getX(i)
                    val py = e.getY(i)
                    if (id == joyPointer) {
                        var dx = px - joyBaseX
                        var dy = py - joyBaseY
                        val len = Math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
                        if (len > joyR) {
                            dx = dx / len * joyR
                            dy = dy / len * joyR
                        }
                        joyKnobX = joyBaseX + dx
                        joyKnobY = joyBaseY + dy
                        g.joyX = dx / joyR
                        g.joyY = -dy / joyR
                    } else if (id == lookPointer) {
                        val dx = px - lookLastX
                        val dy = py - lookLastY
                        lookLastX = px
                        lookLastY = py
                        onLook?.invoke(dx, dy)
                    }
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                if (id == firePointer) {
                    firePointer = -1
                    g.firing = false
                }
                if (id == joyPointer) {
                    joyPointer = -1
                    joyActive = false
                    g.joyX = 0f
                    g.joyY = 0f
                }
                if (id == lookPointer) lookPointer = -1
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                firePointer = -1
                joyPointer = -1
                lookPointer = -1
                g.firing = false
                joyActive = false
                g.joyX = 0f
                g.joyY = 0f
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    private fun dist(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2
        val dy = y1 - y2
        return Math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
    }
}

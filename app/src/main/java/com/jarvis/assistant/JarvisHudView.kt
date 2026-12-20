
package com.jarvis.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Build
import android.view.View
import android.view.animation.LinearInterpolator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class HudState(
    val label: String,
    val speed: Float,
    val glow: Float,
    val wave: Float,
    val pulseHz: Float
) {
    STANDBY("STANDBY", 0f, 0.55f, 0f, 0f),
    LISTENING("LISTENING", 0f, 0.55f, 0f, 0f),
    THINKING("PROCESSING", 0.28f, 0.75f, 0.12f, 0.45f),
    SPEAKING("SPEAKING", 1.1f, 1.0f, 1.0f, 1.2f)
}

/**
 * Golden holographic JARVIS sphere.
 * STANDBY and LISTENING remain still.
 * THINKING uses subtle motion.
 * SPEAKING uses the original sphere animation.
 */
class JarvisHudView(context: Context) : View(context) {

    private val dp = resources.displayMetrics.density

    private val cDeep = Color.parseColor("#FF8F00")
    private val cAmber = Color.parseColor("#FFB300")
    private val cGold = Color.parseColor("#FFD54F")
    private val cHot = Color.parseColor("#FFF1C1")

    private var state = HudState.STANDBY
    private var speedMul = 0f
    private var glow = HudState.STANDBY.glow
    private var waveAmp = 0f
    private var pulseHz = 0f

    private var yaw = 0f
    private var wobble = 0f
    private var pulse = 0f
    private var wavePhase = 0f
    private var flicker = 0f
    private val ringAng = FloatArray(6)

    private val timeFormat = SimpleDateFormat("HH:mm", Locale.US)
    private var timeText = "--:--"
    private var battery = -1
    private var infoTimer = 10f

    private val batteryManager =
        context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var cosYaw = 1f
    private var sinYaw = 0f
    private var cosPit = 1f
    private var sinPit = 0f
    private var px = 0f
    private var py = 0f
    private var pz = 0f

    private val oval = RectF()

    private val n = 1000
    private val ux = FloatArray(n)
    private val uy = FloatArray(n)
    private val uz = FloatArray(n)
    private val rf = FloatArray(n)
    private val b0 = FloatArray(n * 2)
    private val b1 = FloatArray(n * 2)
    private val b2 = FloatArray(n * 2)
    private val b3 = FloatArray(n * 2)

    private val fCount = 150
    private val fu = FloatArray(fCount * 3)
    private val ft = FloatArray(fCount * 3)
    private val fb = FloatArray(fCount * 3)
    private val frf = FloatArray(fCount)
    private val fl1 = FloatArray(fCount)
    private val fl2 = FloatArray(fCount)
    private val frag = FloatArray(fCount * 8)

    private val sCount = 14
    private val su = FloatArray(sCount * 3)
    private val sl = FloatArray(sCount)

    private val ringCount = 6
    private val segCount = 120

    private val ringRad =
        floatArrayOf(1.00f, 0.95f, 0.84f, 0.74f, 0.62f, 1.10f)

    private val ringTx =
        floatArrayOf(1.20f, 0.35f, 1.45f, 0.80f, 1.90f, 0.20f)

    private val ringTz =
        floatArrayOf(0.0f, 0.9f, 2.2f, -0.7f, 0.3f, 1.7f)

    private val ringSpd =
        floatArrayOf(18f, -24f, 14f, -33f, 40f, 9f)

    private val ringW =
        floatArrayOf(1.6f, 1.2f, 2.2f, 1.4f, 2.6f, 1.0f)

    private val ringPeriod =
        intArrayOf(14, 9, 20, 11, 16, 30)

    private val ringDash =
        intArrayOf(10, 6, 15, 7, 10, 24)

    private val ringFront = Array(6) { FloatArray(segCount * 4) }
    private val ringBack = Array(6) { FloatArray(segCount * 4) }
    private val ringFn = IntArray(6)
    private val ringBn = IntArray(6)

    private val tx = FloatArray(segCount + 1)
    private val ty = FloatArray(segCount + 1)
    private val tz = FloatArray(segCount + 1)

    private val bgPaint = Paint()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val ptPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
    }

    private var lastNanos = 0L

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()

        addUpdateListener {
            val now = System.nanoTime()

            val dt = min(
                0.05f,
                (now - lastNanos) / 1_000_000_000f
            )

            lastNanos = now

            update(dt)
            invalidate()
        }
    }

    init {

        if (Build.VERSION.SDK_INT >= 29) {
            ptPaint.blendMode = BlendMode.PLUS
            linePaint.blendMode = BlendMode.PLUS
            corePaint.blendMode = BlendMode.PLUS
        }

        val rnd = Random(7)
        val twoPi = 2f * PI.toFloat()

        for (i in 0 until n) {

            val z = rnd.nextFloat() * 2f - 1f
            val ph = rnd.nextFloat() * twoPi
            val s = sqrt(1f - z * z)

            ux[i] = s * cos(ph)
            uy[i] = s * sin(ph)
            uz[i] = z

            rf[i] = if (rnd.nextFloat() < 0.6f) {
                0.93f + rnd.nextFloat() * 0.07f
            } else {
                0.3f + rnd.nextFloat() * 0.63f
            }
        }

        for (i in 0 until fCount) {

            val z = rnd.nextFloat() * 2f - 1f
            val ph = rnd.nextFloat() * twoPi
            val s = sqrt(1f - z * z)

            val ax = s * cos(ph)
            val ay = s * sin(ph)
            val az = z

            var vx = rnd.nextFloat() - 0.5f
            var vy = rnd.nextFloat() - 0.5f
            var vz = rnd.nextFloat() - 0.5f

            val dot = vx * ax + vy * ay + vz * az

            vx -= dot * ax
            vy -= dot * ay
            vz -= dot * az

            val len = max(
                1e-4f,
                sqrt(vx * vx + vy * vy + vz * vz)
            )

            vx /= len
            vy /= len
            vz /= len

            fu[i * 3] = ax
            fu[i * 3 + 1] = ay
            fu[i * 3 + 2] = az

            ft[i * 3] = vx
            ft[i * 3 + 1] = vy
            ft[i * 3 + 2] = vz

            fb[i * 3] = ay * vz - az * vy
            fb[i * 3 + 1] = az * vx - ax * vz
            fb[i * 3 + 2] = ax * vy - ay * vx

            frf[i] = 0.7f + rnd.nextFloat() * 0.35f
            fl1[i] = 0.04f + rnd.nextFloat() * 0.10f
            fl2[i] = 0.02f + rnd.nextFloat() * 0.06f
        }

        for (i in 0 until sCount) {

            val z = rnd.nextFloat() * 2f - 1f
            val ph = rnd.nextFloat() * twoPi
            val s = sqrt(1f - z * z)

            su[i * 3] = s * cos(ph)
            su[i * 3 + 1] = s * sin(ph)
            su[i * 3 + 2] = z

            sl[i] = 0.75f + rnd.nextFloat() * 0.4f
        }
    }

    fun setHudState(newState: HudState) {

        if (state == newState) return

        state = newState

        if (
            newState == HudState.STANDBY ||
            newState == HudState.LISTENING
        ) {
            speedMul = 0f
            waveAmp = 0f
            pulseHz = 0f
        }

        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()

        lastNanos = System.nanoTime()

        if (!animator.isStarted) {
            animator.start()
        }
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(
        w: Int,
        h: Int,
        oldw: Int,
        oldh: Int
    ) {
        super.onSizeChanged(w, h, oldw, oldh)

        cx = w / 2f
        cy = h * 0.40f
        radius = min(w * 0.38f, h * 0.25f)

        bgPaint.shader = RadialGradient(
            cx,
            cy,
            max(w, h) * 0.8f,
            Color.parseColor("#17110A"),
            Color.parseColor("#030304"),
            Shader.TileMode.CLAMP
        )

        glowPaint.shader = RadialGradient(
            cx,
            cy,
            radius * 1.6f,
            Color.parseColor("#40FF8F00"),
            Color.parseColor("#00FF8F00"),
            Shader.TileMode.CLAMP
        )

        corePaint.shader = RadialGradient(
            cx,
            cy,
            radius * 0.36f,
            intArrayOf(
                cHot,
                Color.parseColor("#CCFFD54F"),
                Color.parseColor("#55FF8F00"),
                Color.parseColor("#00FF8F00")
            ),
            floatArrayOf(0f, 0.2f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun update(dt: Float) {

        // STANDBY and LISTENING: freeze all sphere animation.
        // THINKING and SPEAKING: animate the existing sphere.

        if (
            state == HudState.THINKING ||
            state == HudState.SPEAKING
        ) {

            val k = min(1f, dt * 3f)

            speedMul += (state.speed - speedMul) * k
            glow += (state.glow - glow) * k
            waveAmp += (state.wave - waveAmp) * k
            pulseHz += (state.pulseHz - pulseHz) * k

            yaw = (
                yaw + 0.35f * speedMul * dt
            ) % (2f * PI.toFloat())

            wobble = (
                wobble + 0.4f * dt
            ) % (2f * PI.toFloat())

            pulse = (
                pulse + 2f * PI.toFloat() * pulseHz * dt
            ) % (2f * PI.toFloat())

            wavePhase = (
                wavePhase + dt * (3f + 6f * waveAmp)
            ) % 6283f

            flicker = (
                flicker + dt * 4f
            ) % 6283f

            for (i in 0 until ringCount) {
                ringAng[i] = (
                    ringAng[i] + ringSpd[i] * speedMul * dt
                ) % 360f
            }
        }

        // Clock and battery information can still update while the sphere is still.

        infoTimer += dt

        if (infoTimer >= 1f) {

            infoTimer = 0f

            timeText = timeFormat.format(Date())

            battery = batteryManager?.getIntProperty(
                BatteryManager.BATTERY_PROPERTY_CAPACITY
            ) ?: -1
        }
    }

    private fun project(
        x: Float,
        y: Float,
        z: Float
    ) {

        val x1 = x * cosYaw + z * sinYaw
        val z1 = -x * sinYaw + z * cosYaw

        val y2 = y * cosPit - z1 * sinPit
        val z2 = y * sinPit + z1 * cosPit

        val f = 1f + 0.22f * z2

        px = cx + x1 * radius * f
        py = cy + y2 * radius * f
        pz = z2
    }

    private fun computeRings() {

        val breathe = 1f + 0.015f * sin(pulse)

        for (ri in 0 until ringCount) {

            val rr = ringRad[ri] * breathe

            val ct = cos(ringTx[ri])
            val st = sin(ringTx[ri])

            val cz = cos(ringTz[ri])
            val sz = sin(ringTz[ri])

            for (j in 0..segCount) {

                val a = (
                    j * 2.0 * PI / segCount
                ).toFloat()

                val lx = cos(a) * rr
                val ly = sin(a) * rr

                val y1 = ly * ct
                val z1 = ly * st

                val x2 = lx * cz - y1 * sz
                val y2 = lx * sz + y1 * cz

                project(x2, y2, z1)

                tx[j] = px
                ty[j] = py
                tz[j] = pz
            }

            val shift = (
                ringAng[ri] / 360f * segCount
            ).toInt()

            var fn = 0
            var bn = 0

            for (j in 0 until segCount) {

                val k = Math.floorMod(
                    j + shift,
                    ringPeriod[ri]
                )

                if (k >= ringDash[ri]) continue

                if (tz[j] + tz[j + 1] > 0f) {

                    val arr = ringFront[ri]

                    arr[fn] = tx[j]
                    arr[fn + 1] = ty[j]
                    arr[fn + 2] = tx[j + 1]
                    arr[fn + 3] = ty[j + 1]

                    fn += 4

                } else {

                    val arr = ringBack[ri]

                    arr[bn] = tx[j]
                    arr[bn + 1] = ty[j]
                    arr[bn + 2] = tx[j + 1]
                    arr[bn + 3] = ty[j + 1]

                    bn += 4
                }
            }

            ringFn[ri] = fn
            ringBn[ri] = bn
        }
    }

    private fun drawRings(
        c: Canvas,
        front: Boolean
    ) {

        for (ri in 0 until ringCount) {

            val arr = if (front) {
                ringFront[ri]
            } else {
                ringBack[ri]
            }

            val cnt = if (front) {
                ringFn[ri]
            } else {
                ringBn[ri]
            }

            if (cnt == 0) continue

            linePaint.color = if (front) cGold else cDeep

            linePaint.alpha = if (front) {
                (150 + 90 * glow).toInt()
            } else {
                (55 + 40 * glow).toInt()
            }

            linePaint.strokeWidth = ringW[ri] * dp * 0.7f

            c.drawLines(arr, 0, cnt, linePaint)
        }
    }

    private fun drawParticles(c: Canvas) {

        var n0 = 0
        var n1 = 0
        var n2 = 0
        var n3 = 0

        val breathe = 1f + 0.015f * sin(pulse)

        for (i in 0 until n) {

            val d = (
                breathe +
                    waveAmp * 0.07f *
                    sin(
                        wavePhase * 1.3f +
                            uy[i] * 6f +
                            ux[i] * 4f
                    )
                ) * rf[i]

            project(
                ux[i] * d,
                uy[i] * d,
                uz[i] * d
            )

            val t = (
                (pz + 1f) * 0.5f +
                    0.22f * sin(flicker + i * 1.7f)
                )

            when {

                t < 0.35f -> {
                    b0[n0++] = px
                    b0[n0++] = py
                }

                t < 0.65f -> {
                    b1[n1++] = px
                    b1[n1++] = py
                }

                else -> {
                    b2[n2++] = px
                    b2[n2++] = py
                }
            }

            if (i % 40 == 0) {
                b3[n3++] = px
                b3[n3++] = py
            }
        }

        val gm = 0.6f + 0.4f * glow

        ptPaint.color = cDeep
        ptPaint.alpha = (120 * gm).toInt()
        ptPaint.strokeWidth = 1.4f * dp
        c.drawPoints(b0, 0, n0, ptPaint)

        ptPaint.color = cAmber
        ptPaint.alpha = (175 * gm).toInt()
        ptPaint.strokeWidth = 2.2f * dp
        c.drawPoints(b1, 0, n1, ptPaint)

        ptPaint.color = cGold
        ptPaint.alpha = (235 * gm).toInt()
        ptPaint.strokeWidth = 3.4f * dp
        c.drawPoints(b2, 0, n2, ptPaint)

        ptPaint.color = cAmber
        ptPaint.alpha = (60 * gm).toInt()
        ptPaint.strokeWidth = 9f * dp
        c.drawPoints(b3, 0, n3, ptPaint)
    }

    private fun drawFragments(c: Canvas) {

        var cnt = 0

        for (i in 0 until fCount) {

            val r = frf[i]

            val ax = fu[i * 3] * r
            val ay = fu[i * 3 + 1] * r
            val az = fu[i * 3 + 2] * r

            project(ax, ay, az)

            val x0 = px
            val y0 = py

            val bx = ax + ft[i * 3] * fl1[i]
            val by = ay + ft[i * 3 + 1] * fl1[i]
            val bz = az + ft[i * 3 + 2] * fl1[i]

            project(bx, by, bz)

            val x1 = px
            val y1 = py

            val ex = bx + fb[i * 3] * fl2[i]
            val ey = by + fb[i * 3 + 1] * fl2[i]
            val ez = bz + fb[i * 3 + 2] * fl2[i]

            project(ex, ey, ez)

            frag[cnt++] = x0
            frag[cnt++] = y0
            frag[cnt++] = x1
            frag[cnt++] = y1

            frag[cnt++] = x1
            frag[cnt++] = y1
            frag[cnt++] = px
            frag[cnt++] = py
        }

        linePaint.color = cGold
        linePaint.alpha = (120 + 80 * glow).toInt()
        linePaint.strokeWidth = 1.1f * dp

        c.drawLines(frag, 0, cnt, linePaint)
    }

    private fun drawSpokes(c: Canvas) {

        linePaint.color = cAmber
        linePaint.strokeWidth = 1.1f * dp

        for (i in 0 until sCount) {

            val ex = su[i * 3] * sl[i]
            val ey = su[i * 3 + 1] * sl[i]
            val ez = su[i * 3 + 2] * sl[i]

            project(
                su[i * 3] * 0.1f,
                su[i * 3 + 1] * 0.1f,
                su[i * 3 + 2] * 0.1f
            )

            val x0 = px
            val y0 = py

            project(ex, ey, ez)

            val a = (
                70f +
                    150f *
                    abs(
                        sin(flicker * 0.8f + i * 2.1f)
                    ) *
                    (0.5f + 0.5f * glow)
                )

            linePaint.alpha = a.toInt().coerceIn(0, 255)

            c.drawLine(x0, y0, px, py, linePaint)
        }
    }

    private fun drawCore(c: Canvas) {

        val r = radius
        val s = 1f + 0.07f * sin(pulse)

        corePaint.alpha = (
            150 +
                105 * glow *
                (0.65f + 0.35f * sin(pulse))
            ).toInt().coerceIn(0, 255)

        c.save()
        c.scale(s, s, cx, cy)
        c.drawCircle(cx, cy, r * 0.36f, corePaint)
        c.restore()

        c.save()

        c.rotate(
            -18f + 6f * sin(wobble),
            cx,
            cy
        )

        linePaint.strokeCap = Paint.Cap.BUTT
        linePaint.style = Paint.Style.STROKE

        for (pass in 0 until 3) {

            val w = when (pass) {
                0 -> r * 0.05f
                1 -> r * 0.028f
                else -> r * 0.012f
            }

            val al = when (pass) {
                0 -> 60f * glow
                1 -> 130f * glow
                else -> 255f
            }

            linePaint.color = if (pass == 2) cHot else cGold
            linePaint.alpha = al.toInt().coerceIn(0, 255)
            linePaint.strokeWidth = w

            oval.set(
                cx - r * 0.12f * s,
                cy - r * 0.085f * s,
                cx + r * 0.12f * s,
                cy + r * 0.085f * s
            )

            c.drawOval(oval, linePaint)

            oval.set(
                cx - r * 0.07f * s,
                cy - r * 0.05f * s,
                cx + r * 0.07f * s,
                cy + r * 0.05f * s
            )

            c.drawOval(oval, linePaint)
        }

        linePaint.strokeCap = Paint.Cap.ROUND
        c.restore()
    }

    override fun onDraw(c: Canvas) {

        super.onDraw(c)

        if (width == 0 || height == 0) return

        cosYaw = cos(yaw)
        sinYaw = sin(yaw)

        val pit = 0.42f + 0.12f * sin(wobble)

        cosPit = cos(pit)
        sinPit = sin(pit)

        c.drawRect(
            0f,
            0f,
            width.toFloat(),
            height.toFloat(),
            bgPaint
        )

        glowPaint.alpha = (
            255 * (0.5f + 0.5f * glow)
            ).toInt().coerceIn(0, 255)

        c.drawCircle(
            cx,
            cy,
            radius * 1.6f,
            glowPaint
        )

        computeRings()
        drawRings(c, false)
        drawParticles(c)
        drawRings(c, true)
        drawFragments(c)
        drawSpokes(c)
        drawCore(c)
        drawTexts(c)
    }

    private fun drawTexts(c: Canvas) {

        val w = width.toFloat()
        val h = height.toFloat()
        val m = w * 0.06f

        text.color = cAmber
        text.alpha = 200
        text.letterSpacing = 0.1f
        text.textSize = 14f * dp
        text.textAlign = Paint.Align.LEFT

        c.drawText(
            timeText,
            m,
            m + 12f * dp,
            text
        )

        if (battery >= 0) {

            text.textAlign = Paint.Align.RIGHT

            c.drawText(
                "BAT $battery%",
                w - m,
                m + 12f * dp,
                text
            )
        }

        val titleY = cy + radius * 1.3f + h * 0.06f

        text.textAlign = Paint.Align.CENTER
        text.color = cGold
        text.alpha = 255
        text.letterSpacing = 0.3f
        text.textSize = w * 0.07f

        c.drawText(
            "J.A.R.V.I.S.",
            w / 2f,
            titleY,
            text
        )

        text.color = cAmber

        // Keep the label stable in STANDBY and LISTENING.
        text.alpha = if (
            state == HudState.STANDBY ||
            state == HudState.LISTENING
        ) {
            220
        } else {
            (150 + 90 * sin(pulse)).toInt().coerceIn(0, 255)
        }

        text.letterSpacing = 0.4f
        text.textSize = w * 0.032f

        c.drawText(
            state.label,
            w / 2f,
            titleY + w * 0.075f,
            text
        )
    }
}

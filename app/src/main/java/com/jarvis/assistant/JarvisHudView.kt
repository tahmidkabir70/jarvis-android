
package com.jarvis.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.BatteryManager
import android.view.View
import android.view.animation.LinearInterpolator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
import kotlin.math.*

enum class HudState(
    val label: String,
    val speed: Float,
    val glow: Float,
    val wave: Float,
    val pulseHz: Float
) {
    STANDBY("STANDBY", 0.45f, 0.65f, 0.12f, 0.35f),
    LISTENING("LISTENING", 1.15f, 0.95f, 0.55f, 0.9f),
    THINKING("PROCESSING", 2.5f, 1.0f, 0.8f, 1.7f),
    SPEAKING("SPEAKING", 1.35f, 1.0f, 1.0f, 1.25f)
}

class JarvisHudView(context: Context) : View(context) {

    private val dp = resources.displayMetrics.density

    private val deep = Color.rgb(160, 65, 5)
    private val amber = Color.rgb(255, 145, 15)
    private val gold = Color.rgb(255, 190, 55)
    private val hot = Color.rgb(255, 239, 180)

    private var state = HudState.STANDBY
    private var statusLabel = "INITIALIZING"

    private var speedMul = 0.45f
    private var glow = 0.65f
    private var waveAmp = 0.12f
    private var pulseHz = 0.35f

    private var yaw = 0f
    private var wobble = 0f
    private var pulse = 0f
    private var wavePhase = 0f
    private var flicker = 0f
    private var speechPulse = 0f
    private var scanAngle = 0f

    private val ringCount = 10
    private val ringAngles = FloatArray(ringCount)
    private val ringSpeeds = floatArrayOf(
        18f, -24f, 14f, -33f, 40f,
        9f, -17f, 28f, -12f, 35f
    )

    private val ringRadius = floatArrayOf(
        1.08f, 1.0f, 0.94f, 0.86f, 0.78f,
        0.69f, 0.59f, 0.48f, 0.38f, 1.16f
    )

    private val ringTilt = floatArrayOf(
        1.20f, 0.35f, 1.45f, 0.80f, 1.90f,
        0.20f, 1.65f, 0.95f, 0.55f, 1.35f
    )

    private val ringDepth = floatArrayOf(
        0f, 0.9f, 2.2f, -0.7f, 0.3f,
        1.7f, -1.1f, 2.7f, 0.5f, -0.4f
    )

    private val particleCount = 1900
    private val ux = FloatArray(particleCount)
    private val uy = FloatArray(particleCount)
    private val uz = FloatArray(particleCount)
    private val particleRadius = FloatArray(particleCount)
    private val particleSize = FloatArray(particleCount)

    private val fragmentCount = 340
    private val fx = FloatArray(fragmentCount)
    private val fy = FloatArray(fragmentCount)
    private val fz = FloatArray(fragmentCount)
    private val fl = FloatArray(fragmentCount)

    private val spokeCount = 26
    private val sx = FloatArray(spokeCount)
    private val sy = FloatArray(spokeCount)
    private val sz = FloatArray(spokeCount)

    private val random = Random(712)

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        letterSpacing = 0.12f
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val backgroundPaint = Paint()
    private val oval = RectF()
    private val arcRect = RectF()

    private var cx = 0f
    private var cy = 0f
    private var radius = 0f

    private var timeText = "--:--"
    private var battery = -1
    private var infoTimer = 0f
    private var lastFrame = 0L

    private val timeFormat =
        SimpleDateFormat("HH:mm", Locale.US)

    private val batteryManager =
        context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()

        addUpdateListener {
            val now = System.nanoTime()
            val dt = if (lastFrame == 0L) 0.016f else
                min(0.04f, (now - lastFrame) / 1_000_000_000f)

            lastFrame = now
            update(dt)
            invalidate()
        }
    }

    init {
        val twoPi = 2f * PI.toFloat()

        for (i in 0 until particleCount) {
            val z = random.nextFloat() * 2f - 1f
            val angle = random.nextFloat() * twoPi
            val s = sqrt(1f - z * z)

            ux[i] = s * cos(angle)
            uy[i] = s * sin(angle)
            uz[i] = z

            particleRadius[i] = when {
                random.nextFloat() < 0.68f ->
                    0.84f + random.nextFloat() * 0.16f
                else -> 0.25f + random.nextFloat() * 0.72f
            }

            particleSize[i] = 0.6f + random.nextFloat() * 1.8f
        }

        for (i in 0 until fragmentCount) {
            val z = random.nextFloat() * 2f - 1f
            val angle = random.nextFloat() * twoPi
            val s = sqrt(1f - z * z)

            fx[i] = s * cos(angle)
            fy[i] = s * sin(angle)
            fz[i] = z
            fl[i] = 0.025f + random.nextFloat() * 0.15f
        }

        for (i in 0 until spokeCount) {
            val z = random.nextFloat() * 2f - 1f
            val angle = random.nextFloat() * twoPi
            val s = sqrt(1f - z * z)

            sx[i] = s * cos(angle)
            sy[i] = s * sin(angle)
            sz[i] = z
        }
    }

    fun setHudState(newState: HudState) {
        state = newState
        statusLabel = newState.label
        if (newState == HudState.SPEAKING) {
            speechPulse = 1f
        }
        invalidate()
    }

    fun setStatusLabel(label: String) {
        statusLabel = label
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastFrame = System.nanoTime()
        if (!animator.isStarted) animator.start()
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
        cy = h * 0.425f
        radius = min(w * 0.43f, h * 0.275f)

        backgroundPaint.color = Color.BLACK

        glowPaint.shader = RadialGradient(
            cx, cy, radius * 1.8f,
            intArrayOf(
                Color.argb(55, 255, 130, 0),
                Color.argb(24, 255, 100, 0),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )

        corePaint.shader = RadialGradient(
            cx, cy, radius * 0.42f,
            intArrayOf(
                Color.WHITE,
                hot,
                gold,
                amber,
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.12f, 0.34f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun update(dt: Float) {
        val k = min(1f, dt * 2.8f)

        speedMul += (state.speed - speedMul) * k
        glow += (state.glow - glow) * k
        waveAmp += (state.wave - waveAmp) * k
        pulseHz += (state.pulseHz - pulseHz) * k

        val twoPi = 2f * PI.toFloat()

        yaw = (yaw + 0.42f * speedMul * dt) % twoPi
        wobble = (wobble + 0.32f * dt) % twoPi
        pulse = (pulse + twoPi * pulseHz * dt) % twoPi
        wavePhase = (wavePhase + dt * (3f + 7f * waveAmp)) % 6283f
        flicker = (flicker + dt * 4.5f) % 6283f
        scanAngle = (scanAngle + dt * 40f * speedMul) % 360f

        speechPulse = max(0f, speechPulse - dt * 1.5f)

        for (i in ringAngles.indices) {
            val thinkingBoost =
                if (state == HudState.THINKING) 1.65f else 1f

            ringAngles[i] =
                (ringAngles[i] +
                    ringSpeeds[i] * speedMul *
                    thinkingBoost * dt) % 360f
        }

        infoTimer += dt
        if (infoTimer >= 1f) {
            infoTimer = 0f
            timeText = timeFormat.format(Date())
            battery = batteryManager?.getIntProperty(
                BatteryManager.BATTERY_PROPERTY_CAPACITY
            ) ?: -1
        }
    }

    private fun project(x: Float, y: Float, z: Float): PointF {
        val cyaw = cos(yaw)
        val syaw = sin(yaw)
        val pitch = 0.40f + 0.13f * sin(wobble)
        val cp = cos(pitch)
        val sp = sin(pitch)

        val x1 = x * cyaw + z * syaw
        val z1 = -x * syaw + z * cyaw
        val y2 = y * cp - z1 * sp
        val z2 = y * sp + z1 * cp
        val factor = 1f + 0.22f * z2

        return PointF(
            cx + x1 * radius * factor,
            cy + y2 * radius * factor
        )
    }

    private fun drawOuterGlow(canvas: Canvas) {
        glowPaint.alpha = (190 * glow).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, radius * 1.8f, glowPaint)

        ringPaint.color = amber
        ringPaint.alpha = 35
        ringPaint.strokeWidth = 1f * dp

        canvas.drawCircle(cx, cy, radius * 1.22f, ringPaint)
        canvas.drawCircle(cx, cy, radius * 1.30f, ringPaint)
    }

    private fun drawMechanicalMarks(canvas: Canvas) {
        canvas.save()
        canvas.rotate(scanAngle * 0.25f, cx, cy)

        ringPaint.color = gold
        ringPaint.strokeWidth = 1.1f * dp

        for (i in 0 until 96) {
            val angle = i * 360f / 96f
            val longMark = i % 4 == 0
            val r1 = radius * 1.13f
            val r2 = r1 + if (longMark) 12f * dp else 5f * dp

            val a = Math.toRadians(angle.toDouble())
            val x1 = cx + cos(a).toFloat() * r1
            val y1 = cy + sin(a).toFloat() * r1
            val x2 = cx + cos(a).toFloat() * r2
            val y2 = cy + sin(a).toFloat() * r2

            ringPaint.alpha =
                if (longMark) 150 else 65

            canvas.drawLine(x1, y1, x2, y2, ringPaint)
        }

        canvas.restore()

        ringPaint.color = amber
        ringPaint.alpha = 110
        ringPaint.strokeWidth = 1.4f * dp

        arcRect.set(
            cx - radius * 1.20f,
            cy - radius * 1.20f,
            cx + radius * 1.20f,
            cy + radius * 1.20f
        )

        canvas.drawArc(arcRect, scanAngle, 72f, false, ringPaint)
        canvas.drawArc(arcRect, scanAngle + 145f, 38f, false, ringPaint)
        canvas.drawArc(arcRect, scanAngle + 260f, 54f, false, ringPaint)
    }

    private fun drawRings(canvas: Canvas) {
        for (ri in ringRadius.indices) {
            val path = Path()
            val rr = ringRadius[ri] *
                (1f + 0.018f * sin(pulse))

            val ct = cos(ringTilt[ri])
            val st = sin(ringTilt[ri])
            val cz = cos(ringDepth[ri] + ringAngles[ri] * 0.006f)
            val sz = sin(ringDepth[ri] + ringAngles[ri] * 0.006f)

            for (j in 0..150) {
                val a = j * 2f * PI.toFloat() / 150f
                val lx = cos(a) * rr
                val ly = sin(a) * rr

                val y1 = ly * ct
                val z1 = ly * st
                val x2 = lx * cz - y1 * sz
                val y2 = lx * sz + y1 * cz

                val p = project(x2, y2, z1)

                if (j == 0) path.moveTo(p.x, p.y)
                else path.lineTo(p.x, p.y)
            }

            ringPaint.color = if (ri % 2 == 0) gold else deep
            ringPaint.alpha =
                (75 + 145 * glow).toInt().coerceIn(0, 255)

            ringPaint.strokeWidth =
                (0.9f + ri * 0.12f) * dp

            canvas.drawPath(path, ringPaint)
        }
    }

    private fun drawParticles(canvas: Canvas) {
        for (i in 0 until particleCount) {
            val wave = waveAmp * 0.075f * sin(
                wavePhase * 1.2f +
                    uy[i] * 6f +
                    ux[i] * 4f
            )

            val d = (1f + wave) * particleRadius[i]
            val p = project(
                ux[i] * d,
                uy[i] * d,
                uz[i] * d
            )

            val depth = (uz[i] + 1f) * 0.5f

            particlePaint.color = when {
                depth < 0.30f -> deep
                depth < 0.62f -> amber
                else -> gold
            }

            val shimmer = abs(
                sin(flicker * 0.7f + i * 0.13f)
            )

            particlePaint.alpha = (
                (65 + 165 * depth) *
                    (0.55f + 0.45f * shimmer) *
                    glow
                ).toInt().coerceIn(25, 255)

            val size = particleSize[i] * dp *
                (0.7f + depth * 0.5f)

            canvas.drawCircle(p.x, p.y, size, particlePaint)
        }
    }

    private fun drawFragments(canvas: Canvas) {
        ringPaint.color = gold
        ringPaint.strokeWidth = 0.9f * dp

        for (i in 0 until fragmentCount) {
            val p1 = project(fx[i], fy[i], fz[i])

            val drift = sin(flicker + i * 0.2f) * fl[i]

            val p2 = project(
                fx[i] + drift,
                fy[i] + fl[i] * cos(flicker + i),
                fz[i] + fl[i] * 0.3f
            )

            ringPaint.alpha = (
                60 + 130 * abs(
                    sin(flicker * 0.6f + i)
                )
            ).toInt().coerceIn(30, 200)

            canvas.drawLine(p1.x, p1.y, p2.x, p2.y, ringPaint)
        }
    }

    private fun drawSpokes(canvas: Canvas) {
        ringPaint.color = amber
        ringPaint.strokeWidth = 0.9f * dp

        for (i in 0 until spokeCount) {
            val p1 = project(
                sx[i] * 0.12f,
                sy[i] * 0.12f,
                sz[i] * 0.12f
            )

            val p2 = project(sx[i], sy[i], sz[i])

            ringPaint.alpha = (
                55 + 155 * abs(
                    sin(flicker * 0.8f + i * 2.1f)
                )
            ).toInt().coerceIn(25, 220)

            canvas.drawLine(p1.x, p1.y, p2.x, p2.y, ringPaint)
        }
    }

    private fun drawCore(canvas: Canvas) {
        val speech = speechPulse * 0.13f
        val scale = 1f + 0.055f * sin(pulse) + speech

        canvas.save()
        canvas.scale(scale, scale, cx, cy)

        corePaint.alpha = (
            180 + 75 * glow
        ).toInt().coerceIn(0, 255)

        canvas.drawCircle(cx, cy, radius * 0.40f, corePaint)

        ringPaint.color = hot
        ringPaint.alpha = 190
        ringPaint.strokeWidth = radius * 0.018f

        canvas.drawCircle(cx, cy, radius * 0.16f, ringPaint)

        ringPaint.color = gold
        ringPaint.alpha = 220
        ringPaint.strokeWidth = radius * 0.010f

        canvas.drawCircle(cx, cy, radius * 0.23f, ringPaint)

        ringPaint.color = amber
        ringPaint.alpha = 150
        ringPaint.strokeWidth = radius * 0.008f

        canvas.drawCircle(cx, cy, radius * 0.31f, ringPaint)

        canvas.restore()
    }

    private fun drawHeader(canvas: Canvas) {
        val w = width.toFloat()
        val margin = w * 0.065f

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = gold
        textPaint.alpha = 210
        textPaint.textSize = 12f * dp
        canvas.drawText("J.A.R.V.I.S.", margin, 34f * dp, textPaint)

        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = amber
        textPaint.textSize = 9f * dp
        textPaint.alpha = 145

        canvas.drawText(
            "HOLOGRAPHIC SYSTEM",
            w - margin,
            34f * dp,
            textPaint
        )

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = amber
        textPaint.textSize = 9f * dp
        textPaint.alpha = 125

        canvas.drawText(
            timeText,
            margin,
            54f * dp,
            textPaint
        )

        if (battery >= 0) {
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(
                "BAT $battery%",
                w - margin,
                54f * dp,
                textPaint
            )
        }
    }

    private fun drawStatus(canvas: Canvas) {
        val statusY = cy + radius * 1.42f

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = gold
        textPaint.alpha = 235
        textPaint.textSize = 17f * dp

        canvas.drawText(
            statusLabel,
            cx,
            statusY,
            textPaint
        )

        textPaint.color = amber
        textPaint.alpha = 115
        textPaint.textSize = 8.5f * dp

        canvas.drawText(
            "J.A.R.V.I.S.  •  VOICE INTERFACE",
            cx,
            statusY + 23f * dp,
            textPaint
        )

        ringPaint.color = amber
        ringPaint.alpha = 100
        ringPaint.strokeWidth = 1f * dp

        val lineWidth = 34f * dp

        canvas.drawLine(
            cx - lineWidth,
            statusY + 34f * dp,
            cx + lineWidth,
            statusY + 34f * dp,
            ringPaint
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (width == 0 || height == 0) return

        canvas.drawColor(Color.BLACK)

        drawHeader(canvas)
        drawOuterGlow(canvas)
        drawMechanicalMarks(canvas)
        drawRings(canvas)
        drawParticles(canvas)
        drawFragments(canvas)
        drawSpokes(canvas)
        drawCore(canvas)
        drawStatus(canvas)
    }
}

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
    STANDBY("STANDBY", 0.45f, 0.55f, 0.0f, 0.35f),
    LISTENING("LISTENING", 1.0f, 0.9f, 0.55f, 0.9f),
    THINKING("PROCESSING", 2.4f, 1.0f, 0.15f, 1.6f),
    SPEAKING("SPEAKING", 1.1f, 1.0f, 1.0f, 1.2f)
}

class JarvisHudView(context: Context) : View(context) {

    private val dp = resources.displayMetrics.density

    private val deep = Color.parseColor("#FF8F00")
    private val amber = Color.parseColor("#FFB300")
    private val gold = Color.parseColor("#FFD54F")
    private val hot = Color.parseColor("#FFF1C1")

    private var state = HudState.STANDBY
    private var speedMul = 0.45f
    private var glow = 0.55f
    private var waveAmp = 0f
    private var pulseHz = 0.35f

    private var yaw = 0f
    private var wobble = 0f
    private var pulse = 0f
    private var wavePhase = 0f
    private var flicker = 0f
    private var speechPulse = 0f

    private val ringAngles = FloatArray(6)
    private val ringSpeeds = floatArrayOf(18f, -24f, 14f, -33f, 40f, 9f)

    private val particleCount = 1000
    private val ux = FloatArray(particleCount)
    private val uy = FloatArray(particleCount)
    private val uz = FloatArray(particleCount)
    private val particleRadius = FloatArray(particleCount)

    private val fragmentCount = 150
    private val fx = FloatArray(fragmentCount)
    private val fy = FloatArray(fragmentCount)
    private val fz = FloatArray(fragmentCount)
    private val fl = FloatArray(fragmentCount)

    private val spokeCount = 14
    private val sx = FloatArray(spokeCount)
    private val sy = FloatArray(spokeCount)
    private val sz = FloatArray(spokeCount)

    private val ringRadius =
        floatArrayOf(1f, 0.95f, 0.84f, 0.74f, 0.62f, 1.10f)

    private val ringTilt =
        floatArrayOf(1.20f, 0.35f, 1.45f, 0.80f, 1.90f, 0.20f)

    private val ringDepth =
        floatArrayOf(0f, 0.9f, 2.2f, -0.7f, 0.3f, 1.7f)

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
    }

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
    }

    private val backgroundPaint = Paint()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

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

    private val oval = RectF()

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()

        addUpdateListener {
            val now = System.nanoTime()
            val dt = if (lastFrame == 0L) 0.016f else
                min(0.05f, (now - lastFrame) / 1_000_000_000f)

            lastFrame = now
            update(dt)
            invalidate()
        }
    }

    init {
        val random = Random(7)
        val twoPi = 2f * PI.toFloat()

        for (i in 0 until particleCount) {
            val z = random.nextFloat() * 2f - 1f
            val angle = random.nextFloat() * twoPi
            val s = sqrt(1f - z * z)

            ux[i] = s * cos(angle)
            uy[i] = s * sin(angle)
            uz[i] = z
            particleRadius[i] =
                if (random.nextFloat() < 0.6f)
                    0.93f + random.nextFloat() * 0.07f
                else
                    0.3f + random.nextFloat() * 0.63f
        }

        for (i in 0 until fragmentCount) {
            val z = random.nextFloat() * 2f - 1f
            val angle = random.nextFloat() * twoPi
            val s = sqrt(1f - z * z)

            fx[i] = s * cos(angle)
            fy[i] = s * sin(angle)
            fz[i] = z
            fl[i] = 0.04f + random.nextFloat() * 0.12f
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
        if (state == newState) {
            if (newState == HudState.SPEAKING) {
                speechPulse = 1f
            }
            return
        }

        state = newState

        if (newState == HudState.SPEAKING) {
            speechPulse = 1f
        }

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

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)

        cx = w / 2f
        cy = h * 0.40f
        radius = min(w * 0.38f, h * 0.25f)

        backgroundPaint.shader = RadialGradient(
            cx, cy, max(w, h) * 0.8f,
            Color.parseColor("#17110A"),
            Color.parseColor("#030304"),
            Shader.TileMode.CLAMP
        )

        glowPaint.shader = RadialGradient(
            cx, cy, radius * 1.6f,
            Color.parseColor("#40FF8F00"),
            Color.parseColor("#00FF8F00"),
            Shader.TileMode.CLAMP
        )

        corePaint.shader = RadialGradient(
            cx, cy, radius * 0.36f,
            intArrayOf(hot, gold, deep, Color.TRANSPARENT),
            floatArrayOf(0f, 0.2f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun update(dt: Float) {
        val target = state

        val effectiveDt = if (state == HudState.STANDBY) {
            dt * 0.5f
        } else {
            dt
        }

        val k = min(1f, effectiveDt * 3f)
        speedMul += (target.speed - speedMul) * k
        glow += (target.glow - glow) * k
        waveAmp += (target.wave - waveAmp) * k
        pulseHz += (target.pulseHz - pulseHz) * k

        yaw = (yaw + 0.35f * speedMul * effectiveDt) % (2f * PI.toFloat())
        wobble = (wobble + 0.4f * effectiveDt) % (2f * PI.toFloat())
        pulse = (pulse + 2f * PI.toFloat() * pulseHz * effectiveDt) %
            (2f * PI.toFloat())

        wavePhase = (wavePhase + effectiveDt * (3f + 6f * waveAmp)) % 6283f
        flicker = (flicker + effectiveDt * 4f) % 6283f

        speechPulse = max(0f, speechPulse - effectiveDt * 1.8f)

        for (i in ringAngles.indices) {
            val thinkingBoost =
                if (state == HudState.THINKING) 1.65f else 1f

            ringAngles[i] =
                (ringAngles[i] + ringSpeeds[i] * speedMul *
                    thinkingBoost * effectiveDt) % 360f
        }

        infoTimer += effectiveDt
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
        val pitch = 0.42f + 0.12f * sin(wobble)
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

    private fun drawRings(canvas: Canvas) {
        for (ri in ringRadius.indices) {
            val points = Path()
            val rr = ringRadius[ri] * (1f + 0.015f * sin(pulse))
            val ct = cos(ringTilt[ri])
            val st = sin(ringTilt[ri])
            val cz = cos(ringDepth[ri])
            val sz = sin(ringDepth[ri])

            for (j in 0..120) {
                val a = j * 2f * PI.toFloat() / 120f
                val lx = cos(a) * rr
                val ly = sin(a) * rr
                val y1 = ly * ct
                val z1 = ly * st
                val x2 = lx * cz - y1 * sz
                val y2 = lx * sz + y1 * cz
                val p = project(x2, y2, z1)

                if (j == 0) points.moveTo(p.x, p.y)
                else points.lineTo(p.x, p.y)
            }

            ringPaint.color = if (ri % 2 == 0) gold else deep
            ringPaint.alpha = (90 + 130 * glow).toInt().coerceIn(0, 255)
            ringPaint.strokeWidth = (1.2f + ri * 0.18f) * dp
            canvas.drawPath(points, ringPaint)
        }
    }

    private fun drawParticles(canvas: Canvas) {
        for (i in 0 until particleCount) {
            val wave = waveAmp * 0.07f * sin(
                wavePhase * 1.3f + uy[i] * 6f + ux[i] * 4f
            )
            val d = (1f + wave) * particleRadius[i]
            val p = project(ux[i] * d, uy[i] * d, uz[i] * d)

            val depth = (uz[i] + 1f) * 0.5f
            particlePaint.color = when {
                depth < 0.35f -> deep
                depth < 0.65f -> amber
                else -> gold
            }

            particlePaint.alpha = (
                (110 + 130 * depth) * glow
            ).toInt().coerceIn(35, 255)

            particlePaint.strokeWidth =
                (1.2f + depth * 2.2f) * dp

            canvas.drawPoint(p.x, p.y, particlePaint)
        }
    }

    private fun drawFragments(canvas: Canvas) {
        ringPaint.color = gold
        ringPaint.alpha = (120 + 80 * glow).toInt()
        ringPaint.strokeWidth = 1.1f * dp

        for (i in 0 until fragmentCount) {
            val p1 = project(fx[i], fy[i], fz[i])
            val p2 = project(
                fx[i] + fl[i] * cos(flicker + i),
                fy[i] + fl[i] * sin(flicker + i),
                fz[i] + fl[i] * 0.3f
            )
            canvas.drawLine(p1.x, p1.y, p2.x, p2.y, ringPaint)
        }
    }

    private fun drawSpokes(canvas: Canvas) {
        ringPaint.color = amber
        ringPaint.strokeWidth = 1.1f * dp

        for (i in 0 until spokeCount) {
            val p1 = project(
                sx[i] * 0.1f, sy[i] * 0.1f, sz[i] * 0.1f
            )
            val p2 = project(sx[i], sy[i], sz[i])

            ringPaint.alpha = (
                70f + 150f * abs(sin(flicker * 0.8f + i * 2.1f)) *
                    (0.5f + 0.5f * glow)
            ).toInt().coerceIn(0, 255)

            canvas.drawLine(p1.x, p1.y, p2.x, p2.y, ringPaint)
        }
    }

    private fun drawCore(canvas: Canvas) {
        val speech = speechPulse * 0.09f
        val scale = 1f + 0.07f * sin(pulse) + speech

        corePaint.alpha = (
            150 + 105 * glow * (0.65f + 0.35f * sin(pulse))
        ).toInt().coerceIn(0, 255)

        canvas.save()
        canvas.scale(scale, scale, cx, cy)
        canvas.drawCircle(cx, cy, radius * 0.36f, corePaint)
        canvas.restore()

        ringPaint.color = gold
        ringPaint.alpha = (150 + speechPulse * 100).toInt()
        ringPaint.strokeWidth = radius * 0.025f

        oval.set(
            cx - radius * 0.12f,
            cy - radius * 0.085f,
            cx + radius * 0.12f,
            cy + radius * 0.085f
        )
        canvas.drawOval(oval, ringPaint)

        ringPaint.color = hot
        ringPaint.strokeWidth = radius * 0.012f
        oval.set(
            cx - radius * 0.07f,
            cy - radius * 0.05f,
            cx + radius * 0.07f,
            cy + radius * 0.05f
        )
        canvas.drawOval(oval, ringPaint)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return

        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), backgroundPaint)

        glowPaint.alpha = (255 * (0.5f + 0.5f * glow))
            .toInt().coerceIn(0, 255)

        canvas.drawCircle(cx, cy, radius * 1.6f, glowPaint)

        drawRings(canvas)
        drawParticles(canvas)
        drawFragments(canvas)
        drawSpokes(canvas)
        drawCore(canvas)
        drawTexts(canvas)
    }

    private fun drawTexts(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val margin = w * 0.06f

        textPaint.color = amber
        textPaint.alpha = 210
        textPaint.textSize = 14f * dp
        textPaint.textAlign = Paint.Align.LEFT

        canvas.drawText(timeText, margin, margin + 12f * dp, textPaint)

        if (battery >= 0) {
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(
                "BAT $battery%",
                w - margin,
                margin + 12f * dp,
                textPaint
            )
        }

        val titleY = cy + radius * 1.3f + h * 0.06f

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = gold
        textPaint.alpha = 255
        textPaint.textSize = w * 0.07f
        canvas.drawText("J.A.R.V.I.S.", w / 2f, titleY, textPaint)

        textPaint.color = amber
        textPaint.textSize = w * 0.032f
        textPaint.alpha = 220

        canvas.drawText(
            state.label,
            w / 2f,
            titleY + w * 0.075f,
            textPaint
        )
    }
}
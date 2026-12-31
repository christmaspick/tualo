package com.example.xvideodownloader

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.graphics.PathParser
import kotlin.math.sin

internal enum class Mood { REST, LOVE, SUCCESS, FAILURE, ANGRY }

internal class CatTaps {
    private var last = -1L
    private var count = 0

    fun tap(now: Long): Mood {
        if (last < 0 || now - last > 400) count = 0
        last = now
        return if (++count > 14) Mood.ANGRY else Mood.LOVE
    }
}

internal class CatView(context: Context, private val ink: Int) : AppCompatImageView(context) {
    private val taps = CatTaps()
    private var animationTime = 0f
    internal var mood = Mood.REST
        private set
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener {
            animationTime = it.animatedFraction
            if (animationTime >= 1f) mood = Mood.REST
            invalidate()
        }
    }
    init {
        contentDescription = tr("Pet the cat", "摸摸猫咪", "摸摸貓咪")
        setOnClickListener { react(taps.tap(SystemClock.uptimeMillis())) }
    }

    fun react(next: Mood) {
        if (next == Mood.ANGRY && mood == next && animator.isRunning) return
        animator.cancel()
        mood = next
        animationTime = 0f
        animator.duration = if (next == Mood.LOVE) 1100L else 1650L
        animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        mood = Mood.REST
        super.onDetachedFromWindow()
    }

    private fun shape(data: String) = requireNotNull(PathParser.createPathFromPathData(data))
    private val body = shape("M31 107C24 96 25 79 33 66L32 39Q32 31 39 35L62 49Q80 44 98 49L121 35Q128 31 128 39L127 66C135 79 136 96 129 107M72 48l2 9m8-10v8m10-7-2 8M18 80l18 5m-16 9 15-2m107-12-18 5m16 9-15-2")
    private val paws = shape("M42 108c0-13 24-13 24 0 0 10-24 10-24 0ZM94 108c0-13 24-13 24 0 0 10-24 10-24 0Z")
    private val toes = shape("M50 114v-4m7 4v-4m45 4v-4m7 4v-4")
    private val nose = shape("M77 84h6l-3 3z")
    private val neutral = shape("M80 87c0 6-7 7-10 3m10-3c0 6 7 7 10 3")
    private val happyEyes = shape("M51 79q7-11 14 0M95 79q7-11 14 0")
    private val sad = shape("M50 78l12-5m36 0 12 5M73 94q7-8 14 0")
    private val angry = shape("M49 70l15 7m32 0 15-7M72 94q8-9 16 0")
    private val heart = shape("M0 9C-20-3-8-15 0-7C8-15 20-3 0 9Z")
    private val sparkle = shape("M0-10Q1-1 9 0Q1 1 0 10Q-1 1-9 0Q-1-1 0-10Z")
    private val tear = shape("M0-6Q-8 5 0 6Q8 5 0-6Z")
    private val flare = shape("M-10-2Q-2-2-2-10M2-10Q2-2 10-2M-10 2Q-2 2-2 10M2 10Q2 2 10 2")

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.scale(width / 160f, height / 120f)
        fun stroke(path: android.graphics.Path, size: Float = 3.1f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = size
            paint.color = ink
            canvas.drawPath(path, paint)
        }
        stroke(body)
        paint.style = Paint.Style.FILL
        paint.color = context.getColor(R.color.cat_paws)
        canvas.drawPath(paws, paint)
        stroke(paws)
        stroke(toes, 2f)
        paint.style = Paint.Style.FILL_AND_STROKE
        paint.strokeWidth = 2f
        canvas.drawPath(nose, paint)
        if (mood == Mood.LOVE || mood == Mood.SUCCESS) {
            stroke(happyEyes)
            stroke(neutral)
            paint.style = Paint.Style.FILL
            paint.color = 0x99FF90AC.toInt()
            canvas.drawOval(42f,84f,56f,91f,paint)
            canvas.drawOval(104f,84f,118f,91f,paint)
        } else {
            paint.style = Paint.Style.FILL
            val y = if (mood == Mood.REST) 79f else 81f
            canvas.drawCircle(58f,y,3.5f,paint)
            canvas.drawCircle(102f,y,3.5f,paint)
            stroke(when (mood) { Mood.ANGRY -> angry; Mood.FAILURE -> sad; else -> neutral })
        }
        val t = animationTime
        val wave = sin(t * 4f * Math.PI).toFloat()
        val alpha = (minOf(t * 6, 1f, (1f-t) * 5) * 255).toInt().coerceIn(0,255)
        fun effect(path: android.graphics.Path, x: Float, y: Float, scale: Float, color: Int) {
            canvas.save()
            canvas.translate(x,y)
            canvas.scale(scale,scale)
            paint.style = if (path === flare) Paint.Style.STROKE else Paint.Style.FILL
            paint.color = color
            paint.alpha = alpha
            canvas.drawPath(path,paint)
            canvas.restore()
        }
        when (mood) {
            Mood.LOVE -> {
                effect(heart,79f+wave*2,34f-22*t,1f+wave*.08f,0xFFFF6498.toInt())
                effect(heart,99f,32f-24*t,.55f,0xFFFF9BBA.toInt())
            }
            Mood.SUCCESS -> {
                effect(sparkle,62f,24f,1f+wave*.23f,0xFFFFB000.toInt())
                effect(sparkle,96f,16f,.7f-wave*.2f,0xFFFFB000.toInt())
            }
            Mood.FAILURE -> effect(tear,104f,89f+8*t,.88f,0xFF65B9F6.toInt())
            Mood.ANGRY -> effect(flare,100f+wave*2,21f,1f+wave*.12f,0xFFEF5050.toInt())
            Mood.REST -> Unit
        }
        canvas.restore()
    }
}

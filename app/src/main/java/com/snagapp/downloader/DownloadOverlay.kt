package com.snagapp.downloader

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.min

/**
 * A floating download icon drawn over other apps (such as YouTube) while
 * downloads run.
 * - Running: download arrow with a ring showing the AVERAGE progress of all active downloads, and a
 *   badge with how many are in progress. Each download's progress covers its whole job: for MP4
 *   exports, downloading is the first half and converting the second. The ring turns amber when
 *   every active download is converting, and spins only while none has a number yet.
 * - Done: teal check. With one finished download, tap to share it; with several, tap to open the
 *   downloads sheet. Stays until tapped or dragged away.
 * - Failed (any download in the group failed): red "!"; tap to open the downloads sheet.
 * - Tap while running to open the downloads sheet. Drag to move (snaps to the nearest side); drag
 *   to the bottom of the screen to dismiss.
 *
 * Needs the "Display over other apps" permission (SYSTEM_ALERT_WINDOW). The app opens that
 * settings screen once; without the permission the overlay simply doesn't show.
 */
object DownloadOverlay {
    private const val TAG = "DownloadOverlay"

    private val context: Context
        get() = SnagApp.context

    private var bubble: BubbleView? = null
    private var params: WindowManager.LayoutParams? = null

    /** Downloads shown by the bubble since it appeared (cleared when dismissed). */
    private val batch = linkedSetOf<String>()

    /** Downloads the user dismissed; never shown again this session. */
    private val dismissed = mutableSetOf<String>()

    private val windowManager: WindowManager
        get() = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    /** Whether the floating icon can be shown (overlay permission granted). */
    fun canShow(): Boolean = canDraw()

    private fun canDraw(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    /** Called on the main thread whenever the download list changes. */
    fun update(items: List<DownloadItem>) {
        runCatching { updateImpl(items) }.onFailure { Log.e(TAG, "update failed", it) }
    }

    private fun updateImpl(items: List<DownloadItem>) {
        val active = items.filter { it.id !in dismissed && it.isActive }

        if (active.isNotEmpty()) {
            if (!canDraw()) {
                maybePromptForPermission()
                return
            }
            active.forEach { batch += it.id }
            val fractions = active.map { it.jobProgress }
            val allConverting = active.all { it.status is DownloadStatus.Converting }
            val average =
                if (fractions.all { it == null }) null
                else fractions.map { it ?: 0f }.average().toFloat()
            show().setRunning(average, allConverting, active.size)
            return
        }

        if (batch.isEmpty()) return hide()

        val results = batch.mapNotNull { id -> items.find { it.id == id }?.status }
        val completed = results.filterIsInstance<DownloadStatus.Completed>()
        val failed = results.count { it is DownloadStatus.Failed }
        if (completed.isEmpty() && failed == 0) {
            // Everything was canceled or removed.
            batch.clear()
            hide()
            return
        }
        if (!canDraw()) return
        if (failed > 0) show().setFailed(failed)
        else show().setDone(completed.singleOrNull()?.path, completed.size)
    }

    private fun maybePromptForPermission() {
        if (Prefs.overlayPrompted) return
        Prefs.overlayPrompted = true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        runCatching {
                Toast.makeText(
                        context,
                        "Allow \"Display over other apps\" to show the download icon",
                        Toast.LENGTH_LONG,
                    )
                    .show()
                context.startActivity(
                    Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}"),
                        )
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            .onFailure { Log.e(TAG, "could not open overlay settings", it) }
    }

    private fun dp(value: Float): Int = (value * context.resources.displayMetrics.density).toInt()

    private fun show(): BubbleView {
        bubble?.let {
            return it
        }
        // The window is a little larger than the 56dp circle to leave room for the count badge.
        val size = dp(64f)
        val metrics = context.resources.displayMetrics
        val lp =
            WindowManager.LayoutParams(
                    size,
                    size,
                    overlayWindowType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT,
                )
                .apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = metrics.widthPixels - size - dp(8f)
                    y = (metrics.heightPixels * 0.3f).toInt()
                }
        val view = BubbleView(context)
        view.setOnTouchListener(DragListener(lp))
        windowManager.addView(view, lp)
        bubble = view
        params = lp
        return view
    }

    @Suppress("DEPRECATION")
    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE

    private fun hide() {
        bubble?.let { view ->
            view.stopSpinning()
            runCatching { windowManager.removeView(view) }
        }
        bubble = null
        params = null
    }

    private fun dismiss() {
        dismissed += batch
        batch.clear()
        hide()
    }

    private fun onTap() {
        val view = bubble ?: return
        when (view.mode) {
            BubbleView.Mode.Done -> {
                val path = view.filePath
                if (view.count == 1 && path != null) share(path) else openDownloadsSheet()
                dismiss()
            }

            BubbleView.Mode.Failed -> {
                openDownloadsSheet()
                dismiss()
            }

            BubbleView.Mode.Running -> openDownloadsSheet()
        }
    }

    private fun share(path: String) {
        val chooser = DownloadManager.shareIntent(path) ?: return openDownloadsSheet()
        runCatching { context.startActivity(chooser) }.onFailure { Log.e(TAG, "share failed", it) }
    }

    /** Bottom sheet listing downloads and their progress, shown over the current app. */
    private fun openDownloadsSheet() {
        runCatching {
                context.startActivity(
                    Intent(context, DownloadsSheetActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            .onFailure { openApp() }
    }

    private fun openApp() {
        runCatching {
            context.startActivity(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private class DragListener(private val lp: WindowManager.LayoutParams) :
        View.OnTouchListener {
        private var startX = 0
        private var startY = 0
        private var touchX = 0f
        private var touchY = 0f
        private var moved = false

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            val slop = ViewConfiguration.get(v.context).scaledTouchSlop
            val metrics = v.resources.displayMetrics
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    if (!moved && (abs(dx) > slop || abs(dy) > slop)) moved = true
                    if (moved) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        runCatching {
                            (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
                                .updateViewLayout(v, lp)
                        }
                    }
                }

                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        onTap()
                    } else if (event.rawY > metrics.heightPixels * 0.88f) {
                        // Dropped near the bottom edge: dismiss.
                        dismiss()
                    } else {
                        // Snap to the nearest side.
                        val margin = (8 * metrics.density).toInt()
                        lp.x =
                            if (event.rawX < metrics.widthPixels / 2f) margin
                            else metrics.widthPixels - v.width - margin
                        runCatching {
                            (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
                                .updateViewLayout(v, lp)
                        }
                    }
                }
            }
            return true
        }
    }

    /** Round icon drawn with Canvas so it needs no layout or Compose lifecycle. */
    private class BubbleView(context: Context) : View(context) {
        enum class Mode {
            Running,
            Done,
            Failed,
        }

        var mode = Mode.Running
            private set

        /** Finished file to share when a single download completed. */
        var filePath: String? = null
            private set

        /** Downloads in progress (Running) or finished/failed (Done/Failed). */
        var count = 0
            private set

        private var progress = -1f
        private var spinAngle = 0f
        private var spinner: ValueAnimator? = null

        private val density = context.resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val track =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 4 * density
                color = 0x33FFFFFF
            }
        private val ring =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 4 * density
                strokeCap = Paint.Cap.ROUND
                color = TEAL
            }
        private val glyph =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f * density
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = 0xFFFFFFFF.toInt()
            }
        private val badgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        private val badgeBorder =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.5f * density
                color = 0xFF202124.toInt()
            }
        private val badgeText =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF202124.toInt()
                textAlign = Paint.Align.CENTER
                textSize = 11 * density
                typeface = Typeface.DEFAULT_BOLD
            }

        /** Same download arrow as the app icon. */
        private val appGlyph = context.getDrawable(R.drawable.ic_glyph)
        private val arcRect = RectF()
        private val path = Path()

        init {
            elevation = 6 * density
        }

        /**
         * [average] is the mean whole-job progress 0..1 of the active downloads, or null when none
         * has a number yet (then the ring spins).
         */
        fun setRunning(average: Float?, allConverting: Boolean, active: Int) {
            mode = Mode.Running
            count = active
            filePath = null
            progress = average ?: -1f
            if (average == null) startSpinning() else stopSpinning()
            ring.color = if (allConverting) AMBER else TEAL
            invalidate()
        }

        fun setDone(path: String?, finished: Int) {
            mode = Mode.Done
            filePath = path
            count = finished
            stopSpinning()
            invalidate()
        }

        fun setFailed(failed: Int) {
            mode = Mode.Failed
            filePath = null
            count = failed
            stopSpinning()
            invalidate()
        }

        private fun startSpinning() {
            if (spinner != null) return
            spinner =
                ValueAnimator.ofFloat(0f, 360f).apply {
                    duration = 1000
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        spinAngle = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
        }

        fun stopSpinning() {
            spinner?.cancel()
            spinner = null
        }

        override fun onDetachedFromWindow() {
            stopSpinning()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            // 56dp circle inside the 64dp window.
            val radius = 28 * density

            fill.color =
                when (mode) {
                    Mode.Running -> 0xE6202124.toInt()
                    Mode.Done -> 0xF00E8C75.toInt()
                    Mode.Failed -> 0xF0C62828.toInt()
                }
            canvas.drawCircle(cx, cy, radius, fill)

            val inset = 6 * density
            arcRect.set(cx - radius + inset, cy - radius + inset, cx + radius - inset, cy + radius - inset)
            if (mode == Mode.Running) {
                canvas.drawOval(arcRect, track)
                if (spinner != null) {
                    canvas.drawArc(arcRect, spinAngle - 90f, 90f, false, ring)
                } else {
                    canvas.drawArc(arcRect, -90f, 360f * progress.coerceIn(0f, 1f), false, ring)
                }
            }

            drawGlyph(canvas, cx, cy, radius)

            // Count badge: always while running; for finished/failed groups of more than one.
            if (count > 0 && (mode == Mode.Running || count > 1)) {
                val bx = cx + radius * 0.72f
                val by = cy - radius * 0.72f
                val br = 9 * density
                canvas.drawCircle(bx, by, br, badgeFill)
                canvas.drawCircle(bx, by, br, badgeBorder)
                val label = if (count > 99) "99+" else count.toString()
                val textY = by - (badgeText.descent() + badgeText.ascent()) / 2f
                canvas.drawText(label, bx, textY, badgeText)
            }
        }

        private fun drawGlyph(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
            if (mode == Mode.Running && appGlyph != null) {
                // The icon's glyph fills about half of its 108-unit canvas; scale it to the bubble.
                val half = radius.toInt()
                appGlyph.setBounds(
                    (cx - half).toInt(),
                    (cy - half).toInt(),
                    (cx + half).toInt(),
                    (cy + half).toInt(),
                )
                appGlyph.draw(canvas)
                return
            }

            val s = radius * 0.42f
            path.reset()
            when (mode) {
                Mode.Running -> {
                    // Fallback if the glyph drawable couldn't load: down arrow over a base line.
                    path.moveTo(cx, cy - s)
                    path.lineTo(cx, cy + s * 0.45f)
                    path.moveTo(cx - s * 0.55f, cy - s * 0.1f)
                    path.lineTo(cx, cy + s * 0.45f)
                    path.lineTo(cx + s * 0.55f, cy - s * 0.1f)
                    path.moveTo(cx - s * 0.75f, cy + s)
                    path.lineTo(cx + s * 0.75f, cy + s)
                }

                Mode.Done -> {
                    path.moveTo(cx - s * 0.7f, cy + s * 0.05f)
                    path.lineTo(cx - s * 0.15f, cy + s * 0.6f)
                    path.lineTo(cx + s * 0.75f, cy - s * 0.5f)
                }

                Mode.Failed -> {
                    path.moveTo(cx, cy - s * 0.75f)
                    path.lineTo(cx, cy + s * 0.25f)
                    path.moveTo(cx, cy + s * 0.75f)
                    path.lineTo(cx, cy + s * 0.76f)
                }
            }
            canvas.drawPath(path, glyph)
        }

        companion object {
            private val TEAL = 0xFF2DD4BF.toInt()
            private val AMBER = 0xFFFBBF24.toInt()
        }
    }
}

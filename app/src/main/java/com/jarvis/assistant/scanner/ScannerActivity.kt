package com.jarvis.assistant.scanner

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.jarvis.assistant.share.ShareReceiverActivity
import java.util.concurrent.Executors

/**
 * DEV STYLE - premium scanner: QR / barcode camera with a live animated scan frame,
 * instant vibration on detection and one-tap copy / share / open actions.
 */
class ScannerActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var statusText: TextView
    private lateinit var resultText: TextView
    private lateinit var typeChip: TextView
    private lateinit var scanOverlay: ScanOverlay
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private var scanning = true
    private var lastValue: String = ""

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera()
        else { statusText.text = "Camera permission denied. Grant it in Android Settings to scan."; showNoCameraState() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.jarvis.assistant.util.ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        buildUi()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else cameraPermission.launch(Manifest.permission.CAMERA)
    }

    private fun buildUi() {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(32), dp(22), dp(22))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF0A0D1B.toInt(), 0xFF121731.toInt(), 0xFF1D2650.toInt())
            )
        }

        val header = TextView(this).apply {
            text = "JARVIS SCAN"
            textSize = 22f
            setTextColor(0xFFF4F7FF.toInt())
            letterSpacing = 0.12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val subtitle = TextView(this).apply {
            text = "QR  •  Barcode  •  instant actions"
            textSize = 12.5f
            setTextColor(0xFF9AA7C7.toInt())
            setPadding(0, dp(2), 0, dp(16))
        }
        container.addView(header)
        container.addView(subtitle)

        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                bottomMargin = dp(16)
            }
        }
        previewView = PreviewView(this).apply {
            background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(0xFF070912.toInt()) }
            clipToOutline = true
        }
        frame.addView(previewView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        scanOverlay = ScanOverlay(this)
        frame.addView(scanOverlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        container.addView(frame)

        statusText = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFF9BE15D.toInt())
            text = "Point the camera at a QR code or barcode"
            setPadding(dp(4), 0, dp(4), dp(12))
        }
        container.addView(statusText)

        typeChip = TextView(this).apply {
            text = "READY"
            textSize = 11f
            setTextColor(0xFF16220D.toInt())
            background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(0xFF9BE15D.toInt()) }
            setPadding(dp(14), dp(6), dp(14), dp(6))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }
        container.addView(typeChip)

        val resultCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(0x1FFFFFFF) }
        }
        resultText = TextView(this).apply {
            textSize = 14.5f
            setTextIsSelectable(true)
            setTextColor(0xFFEDF1FF.toInt())
            minLines = 2
            text = "Scan a code and the result will appear here."
        }
        resultCard.addView(resultText)
        container.addView(resultCard)

        fun btn(label: String, primary: Boolean, action: () -> Unit) {
            val b = Button(this@ScannerActivity).apply {
                text = label
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(10)
                }
                if (primary) com.jarvis.assistant.util.PremiumUi.premiumButton(this)
                else com.jarvis.assistant.util.PremiumUi.secondaryButton(this)
                setOnClickListener { action() }
            }
            container.addView(b)
        }
        btn("COPY RESULT", true) { copyResult() }
        btn("SHARE TO JARVIS", true) { shareToJarvis() }
        btn("OPEN URL (IF SCANNED)", false) { openScannedUrl() }
        btn("CLOSE", false) { finish() }
        setContentView(container)
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { it.setAnalyzer(cameraExecutor, BarcodeAnalyzer { barcode -> runOnUiThread { handleBarcode(barcode) } }) }
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                statusText.text = "Could not start camera: " + e.message
                showNoCameraState()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun handleBarcode(barcode: Barcode) {
        if (!scanning) return
        scanning = false
        val value = barcode.rawValue ?: barcode.displayValue ?: ""
        val type = when (barcode.valueType) {
            Barcode.TYPE_URL -> "URL"
            Barcode.TYPE_WIFI -> "WiFi"
            Barcode.TYPE_CONTACT_INFO -> "Contact"
            Barcode.TYPE_EMAIL -> "Email"
            Barcode.TYPE_PHONE -> "Phone"
            Barcode.TYPE_SMS -> "SMS"
            Barcode.TYPE_GEO -> "Location"
            Barcode.TYPE_CALENDAR_EVENT -> "Calendar"
            else -> "Text"
        }
        lastValue = value
        vibrate()
        typeChip.text = type
        resultText.text = value.ifBlank { "(empty code)" }
        statusText.text = "Detected! Resuming scan shortly, or use the actions below."
        // Re-enable scanning after a brief pause
        previewView.postDelayed({ scanning = true }, 2000)
    }

    private fun vibrate() {
        runCatching {
            val vibrator = getSystemService(Vibrator::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION") vibrator.vibrate(60)
            }
        }
    }

    private fun copyResult() {
        val text = resultText.text.toString()
        if (lastValue.isBlank()) { Toast.makeText(this, "Nothing scanned yet.", Toast.LENGTH_SHORT).show(); return }
        val clip = android.content.ClipData.newPlainText("Jarvis scan", text)
        (getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(clip)
        Toast.makeText(this, "Copied.", Toast.LENGTH_SHORT).show()
    }

    private fun shareToJarvis() {
        if (lastValue.isBlank()) { Toast.makeText(this, "Nothing to share.", Toast.LENGTH_SHORT).show(); return }
        val intent = Intent(this, ShareReceiverActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, lastValue)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun openScannedUrl() {
        val url = lastValue.trim()
        if (url.startsWith("http://") || url.startsWith("https://")) {
            // Explicit user tap required — never auto-open.
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            Toast.makeText(this, "The scanned content is not a URL.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showNoCameraState() {
        previewView.setBackgroundResource(android.R.color.darker_gray)
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }

    /** Live premium scan frame: corner brackets + a moving scan line. */
    private class ScanOverlay(context: android.content.Context) : View(context) {
        var scanProgress: Float = 0f
            set(value) { field = value; invalidate() }

        private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF9BE15D.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 8f
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCB6F36A.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }

        init {
            ObjectAnimator.ofFloat(this, "scanProgress", 0f, 1f).apply {
                duration = 2200L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val inset = 0.06f
            val len = minOf(w, h) * 0.18f
            val l = w * inset; val t = h * inset
            val r = w * (1 - inset); val b = h * (1 - inset)
            canvas.drawLine(l, t, l + len, t, cornerPaint)
            canvas.drawLine(l, t, l, t + len, cornerPaint)
            canvas.drawLine(r - len, t, r, t, cornerPaint)
            canvas.drawLine(r, t, r, t + len, cornerPaint)
            canvas.drawLine(l, b, l + len, b, cornerPaint)
            canvas.drawLine(l, b - len, l, b, cornerPaint)
            canvas.drawLine(r - len, b, r, b, cornerPaint)
            canvas.drawLine(r, b - len, r, b, cornerPaint)
            val y = t + (b - t) * scanProgress
            canvas.drawLine(l + len * 0.3f, y, r - len * 0.3f, y, linePaint)
        }
    }
}
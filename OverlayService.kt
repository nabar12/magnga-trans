package com.example.mangatranslator

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import okhttp3.*
import org.json.JSONObject
import java.io.IOException

class OverlayService : Service() {

    private var googleApiKey: String = ""

    private lateinit var windowManager: WindowManager
    private lateinit var overlayContainer: FrameLayout
    private lateinit var floatingBtn: Button

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val recognizer = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    private val httpClient = OkHttpClient()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var screenWidth = 0
    private var screenHeight = 0
    private var screenDensity = 0
    private var isShowingTranslation = false
    private var isUiAdded = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        screenDensity = metrics.densityDpi

        setupOverlayUI()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()

        val resultCode = intent?.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED) ?: return START_NOT_STICKY
        val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra("DATA", Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra("DATA")
        } ?: return START_NOT_STICKY

        googleApiKey = intent.getStringExtra("API_KEY") ?: ""
        setupMediaProjection(resultCode, data)
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val channelId = "manga_translator_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "만화 번역기", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("만화 번역기 실행 중")
            .setContentText("플로팅 버튼: 클릭(번역/지우기) | 길게 누름(종료)")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, notification)
        }
    }

    private fun setupMediaProjection(resultCode: Int, data: Intent) {
        virtualDisplay?.release()
        mediaProjection?.stop()

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = manager.getMediaProjection(resultCode, data)
        mediaProjection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, mainHandler)

        imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "MangaCapture",
            screenWidth, screenHeight, screenDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, null
        )
    }

    private fun setupOverlayUI() {
        if (isUiAdded) return

        overlayContainer = FrameLayout(this)
        val containerParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(overlayContainer, containerParams)

        floatingBtn = Button(this).apply {
            text = "번역"
            alpha = 0.85f
            setOnClickListener {
                if (isShowingTranslation) {
                    clearTranslations()
                } else {
                    captureAndTranslate()
                }
            }
            setOnLongClickListener {
                Toast.makeText(this@OverlayService, "만화 번역기 종료함", Toast.LENGTH_SHORT).show()
                stopSelf()
                true
            }
        }
        val btnParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = 20
        }
        windowManager.addView(floatingBtn, btnParams)
        isUiAdded = true
    }

    private fun clearTranslations() {
        overlayContainer.removeAllViews()
        isShowingTranslation = false
        floatingBtn.text = "번역"
    }

    private fun captureAndTranslate() {
        val image = imageReader?.acquireLatestImage()
        if (image == null) {
            Toast.makeText(this, "화면을 살짝 스크롤하고 다시 눌러보셈", Toast.LENGTH_SHORT).show()
            return
        }

        val planes = image.planes
        val buffer = planes[0].buffer
        val pixelStride = planes[0].pixelStride
        val rowStride = planes[0].rowStride
        val rowPadding = rowStride - pixelStride * screenWidth

        val bitmap = Bitmap.createBitmap(
            screenWidth + rowPadding / pixelStride,
            screenHeight,
            Bitmap.Config.ARGB_8888
        )
        bitmap.copyPixelsFromBuffer(buffer)
        image.close()

        val croppedBitmap = Bitmap.createBitmap(bitmap, 0, 0, screenWidth, screenHeight)
        bitmap.recycle()

        isShowingTranslation = true
        floatingBtn.text = "지우기"

        val inputImage = InputImage.fromBitmap(croppedBitmap, 0)
        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                for (block in visionText.textBlocks) {
                    val jpText = block.text.replace("\n", "")
                    val box = block.boundingBox ?: continue
                    if (jpText.isBlank()) continue

                    translateWithGoogle(jpText) { krText ->
                        mainHandler.post { drawTranslatedBox(krText, box) }
                    }
                }
            }
            .addOnFailureListener {
                mainHandler.post {
                    Toast.makeText(this, "OCR 인식 실패함", Toast.LENGTH_SHORT).show()
                }
            }
    }

    private fun translateWithGoogle(text: String, onTranslated: (String) -> Unit) {
        val url = "https://translation.googleapis.com/language/translate/v2?key=$googleApiKey"
        val body = FormBody.Builder()
            .add("q", text)
            .add("source", "ja")
            .add("target", "ko")
            .add("format", "text")
            .build()

        val request = Request.Builder().url(url).post(body).build()
        httpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {}
            override fun onResponse(call: Call, response: Response) {
                val resStr = response.body?.string() ?: return
                try {
                    val translated = JSONObject(resStr)
                        .getJSONObject("data")
                        .getJSONArray("translations")
                        .getJSONObject(0)
                        .getString("translatedText")
                    onTranslated(translated)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        })
    }

    private fun drawTranslatedBox(text: String, box: Rect) {
        val tv = TextView(this).apply {
            this.text = text
            setTextColor(Color.BLACK)
            setBackgroundColor(Color.argb(235, 255, 255, 255))
            textSize = 12f
            setPadding(8, 4, 8, 4)
        }
        val params = FrameLayout.LayoutParams(
            box.width().coerceAtLeast(160),
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            leftMargin = box.left
            topMargin = box.top
        }
        overlayContainer.addView(tv, params)
    }

    override fun onDestroy() {
        super.onDestroy()
        virtualDisplay?.release()
        mediaProjection?.stop()
        if (isUiAdded) {
            try {
                windowManager.removeView(overlayContainer)
                windowManager.removeView(floatingBtn)
            } catch (_: Exception) {}
            isUiAdded = false
        }
    }
}

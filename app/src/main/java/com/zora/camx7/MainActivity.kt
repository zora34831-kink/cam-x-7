package com.zora.camx7

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.FallbackStrategy
import androidx.camera.core.DynamicRange
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import com.zora.camx7.databinding.ActivityMainBinding
import java.text.SimpleDateFormat
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var lensFacing = CameraSelector.LENS_FACING_BACK
    private var videoMode = false
    private var flashEnabled = false
    private var pinching = false
    private var exposureIndex = 0
    private val photoRatios = listOf("FULL", "4:3", "16:9", "1:1")
    private var photoRatioIndex = 1
    private var proIso = 0
    private var proWhiteBalance = CaptureRequest.CONTROL_AWB_MODE_AUTO

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val cameraGranted = grants[Manifest.permission.CAMERA] == true
        if (cameraGranted) startCamera() else {
            binding.statusText.text = "Izin kamera diperlukan"
            Toast.makeText(this, "Izinkan akses kamera untuk menggunakan CAM X-7", Toast.LENGTH_LONG).show()
        }
    }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        startVideoRecording(includeAudio = granted)
        if (!granted) {
            Toast.makeText(this, "Video direkam tanpa suara karena izin mikrofon tidak diberikan.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                pinching = true
                return true
            }
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val activeCamera = camera ?: return false
                val zoom = activeCamera.cameraInfo.zoomState.value ?: return false
                activeCamera.cameraControl.setZoomRatio(
                    (zoom.zoomRatio * detector.scaleFactor).coerceIn(zoom.minZoomRatio, zoom.maxZoomRatio)
                )
                return true
            }
            override fun onScaleEnd(detector: ScaleGestureDetector) {
                // Keep the gesture marked as a pinch until ACTION_UP is handled.
            }
        })
        binding.cameraPreview.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            if (event.action == MotionEvent.ACTION_UP) {
                if (event.pointerCount == 1 && !pinching) {
                    val point = binding.cameraPreview.meteringPointFactory.createPoint(event.x, event.y)
                    val focus = FocusMeteringAction.Builder(point)
                        .setAutoCancelDuration(3, java.util.concurrent.TimeUnit.SECONDS)
                        .build()
                    camera?.cameraControl?.startFocusAndMetering(focus)
                }
                pinching = false
            }
            if (event.action == MotionEvent.ACTION_CANCEL) pinching = false
            true
        }

        binding.inspectionButton.setOnClickListener {
            startActivity(android.content.Intent(this, HardwareInspectionActivity::class.java))
        }
        binding.flashToggle.setOnClickListener {
            flashEnabled = !flashEnabled
            applyFlashState()
        }

        binding.gridToggle.setOnClickListener {
            val showGrid = binding.cameraGrid.visibility != android.view.View.VISIBLE
            binding.cameraGrid.visibility = if (showGrid) android.view.View.VISIBLE else android.view.View.GONE
            binding.gridToggle.alpha = if (showGrid) 1f else 0.62f
            binding.statusText.text = if (showGrid) "Garis bantu komposisi aktif" else "Garis bantu komposisi mati"
        }

        binding.proToggle.setOnClickListener { showProMenu() }
        binding.exposureDown.setOnClickListener { adjustExposure(-1) }
        binding.exposureUp.setOnClickListener { adjustExposure(1) }

        binding.zoomWide.setOnClickListener { setZoomPreset(0.6f) }
        binding.zoomOne.setOnClickListener { setZoomPreset(1f) }
        binding.zoomTwo.setOnClickListener { setZoomPreset(2f) }

        binding.shutter.setOnClickListener {
            if (videoMode) toggleRecording() else takePhoto()
        }
        binding.toggleMode.setOnClickListener {
            if (recording != null) return@setOnClickListener
            videoMode = !videoMode
            applyFlashState()
            updateModeLabel()
            binding.toggleMode.text = if (videoMode) "FOTO" else "VIDEO"
            binding.statusText.text = if (videoMode) "Ketuk tombol untuk merekam" else "Siap mengambil foto"
            updateShutter()
        }
        binding.modeLabel.setOnClickListener {
            if (!videoMode) {
                photoRatioIndex = (photoRatioIndex + 1) % photoRatios.size
                updateModeLabel()
            }
        }
        binding.switchCamera.setOnClickListener {
            if (recording == null) {
                lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK)
                    CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
                startCamera()
            }
        }
        requestPermissionsIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        val prefs = getSharedPreferences("camx7_camera", MODE_PRIVATE)
        if (prefs.getBoolean("optimal_preset_requested", false)) {
            flashEnabled = false
            videoMode = false
            photoRatioIndex = 1
            camera?.cameraControl?.setZoomRatio(1f)
            camera?.cameraControl?.setExposureCompensationIndex(0)
            exposureIndex = 0
            applyFlashState()
            updateExposureUi()
            updateModeLabel()
            binding.toggleMode.text = "VIDEO"
            prefs.edit().putBoolean("optimal_preset_requested", false).apply()
        }
    }

    private fun setZoomPreset(requested: Float) {
        val activeCamera = camera ?: run {
            binding.statusText.text = "Kamera belum siap"
            return
        }
        val state = activeCamera.cameraInfo.zoomState.value ?: return
        val target = requested.coerceIn(state.minZoomRatio, state.maxZoomRatio)
        activeCamera.cameraControl.setZoomRatio(target).addListener({
            runOnUiThread {
                val actual = activeCamera.cameraInfo.zoomState.value?.zoomRatio ?: target
                binding.zoomWide.alpha = if (kotlin.math.abs(actual - 0.6f) < 0.12f) 1f else 0.62f
                binding.zoomOne.alpha = if (kotlin.math.abs(actual - 1f) < 0.12f) 1f else 0.62f
                binding.zoomTwo.alpha = if (kotlin.math.abs(actual - 2f) < 0.18f) 1f else 0.62f
                if (requested < state.minZoomRatio || requested > state.maxZoomRatio) {
                    binding.statusText.text = String.format(Locale.US, "Zoom disesuaikan ke %.1f×", target)
                }
            }
        }, ContextCompat.getMainExecutor(this))
    }


    private fun showProMenu() {
        val labels = arrayOf(
            "ISO: " + if (proIso == 0) "Otomatis" else proIso.toString(),
            "Keseimbangan putih: " + whiteBalanceLabel(proWhiteBalance),
            "Atur ulang pengaturan Pro",
            if (binding.horizonLevel.visibility == android.view.View.VISIBLE) "Sembunyikan waterpas" else "Tampilkan waterpas"
        )
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("KONTROL PRO")
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> showIsoChoices()
                    1 -> showWhiteBalanceChoices()
                    2 -> {
                        proIso = 0
                        proWhiteBalance = CaptureRequest.CONTROL_AWB_MODE_AUTO
                        applyProSettings()
                    }
                    3 -> {
                        val show = binding.horizonLevel.visibility != android.view.View.VISIBLE
                        binding.horizonLevel.visibility = if (show) android.view.View.VISIBLE else android.view.View.GONE
                        binding.statusText.text = if (show) "Waterpas aktif • ratakan posisi kamera" else "Waterpas dimatikan"
                    }
                }
            }
            .setNegativeButton("TUTUP", null)
            .show()
    }

    private fun showIsoChoices() {
        val values = intArrayOf(0, 100, 200, 400, 800)
        val labels = arrayOf("Otomatis", "ISO 100", "ISO 200", "ISO 400", "ISO 800")
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("PILIH ISO")
            .setItems(labels) { _, which ->
                val activeCamera = camera
                val cameraInfo2 = activeCamera?.let { Camera2CameraInfo.from(it.cameraInfo) }
                val range = cameraInfo2?.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                val exposureRange = cameraInfo2?.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
                if (values[which] != 0 && (range == null || exposureRange == null)) {
                    Toast.makeText(this, "ISO manual tidak didukung kamera ini", Toast.LENGTH_SHORT).show()
                    return@setItems
                }
                proIso = if (values[which] == 0) 0 else values[which].coerceIn(range!!.lower, range.upper)
                applyProSettings()
            }
            .setNegativeButton("BATAL", null)
            .show()
    }

    private fun showWhiteBalanceChoices() {
        val modes = intArrayOf(
            CaptureRequest.CONTROL_AWB_MODE_AUTO,
            CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
            CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
            CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT,
            CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT
        )
        val labels = arrayOf("Otomatis", "Siang hari", "Berawan", "Lampu pijar", "Lampu neon")
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("KESEIMBANGAN PUTIH")
            .setItems(labels) { _, which ->
                val available = camera?.let {
                    Camera2CameraInfo.from(it.cameraInfo)
                        .getCameraCharacteristic(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
                }
                if (available == null || modes[which] !in available) {
                    Toast.makeText(this, "Mode warna ini tidak didukung kamera", Toast.LENGTH_SHORT).show()
                    return@setItems
                }
                proWhiteBalance = modes[which]
                applyProSettings()
            }
            .setNegativeButton("BATAL", null)
            .show()
    }

    private fun whiteBalanceLabel(mode: Int): String = when (mode) {
        CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT -> "Siang hari"
        CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT -> "Berawan"
        CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT -> "Lampu pijar"
        CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT -> "Lampu neon"
        else -> "Otomatis"
    }

    private fun applyProSettings() {
        val activeCamera = camera ?: return
        val cameraControl = Camera2CameraControl.from(activeCamera.cameraControl)
        cameraControl.clearCaptureRequestOptions().addListener({
            val builder = CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, proWhiteBalance)
            if (proIso > 0) {
                val cameraInfo2 = Camera2CameraInfo.from(activeCamera.cameraInfo)
                val isoRange = cameraInfo2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                val exposureRange = cameraInfo2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
                if (isoRange == null || exposureRange == null) {
                    runOnUiThread {
                        Toast.makeText(this, "Kontrol eksposur manual tidak tersedia", Toast.LENGTH_SHORT).show()
                    }
                    return@addListener
                }
                val iso = proIso.coerceIn(isoRange.lower, isoRange.upper)
                val exposureNanos = 16_666_667L.coerceIn(exposureRange.lower, exposureRange.upper)
                builder
                    .setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                    .setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
                    .setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNanos)
            }
            cameraControl.setCaptureRequestOptions(builder.build()).addListener({
                runOnUiThread {
                    binding.statusText.text = "Pro aktif • ISO " +
                        if (proIso == 0) "Otomatis" else proIso.toString()
                    Toast.makeText(this, "Pengaturan Pro diterapkan", Toast.LENGTH_SHORT).show()
                }
            }, ContextCompat.getMainExecutor(this))
        }, ContextCompat.getMainExecutor(this))
    }

    private fun updateModeLabel() {
        binding.modeLabel.text = if (videoMode) "VIDEO" else "FOTO  •  ${photoRatios[photoRatioIndex]}"
    }

    private fun requestPermissionsIfNeeded() {
        val needed = arrayOf(Manifest.permission.CAMERA)
            .filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) startCamera() else permissionLauncher.launch(needed.toTypedArray())
    }

    private fun startCamera() {
        binding.statusText.text = "Menyiapkan kamera…"
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                var activeSelector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
                if (!provider.hasCamera(activeSelector)) {
                    lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK)
                        CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
                    activeSelector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
                    if (!provider.hasCamera(activeSelector)) {
                        binding.statusText.text = "Kamera tidak tersedia di perangkat"
                        return@addListener
                    }
                    binding.statusText.text = "Kamera pilihan tidak tersedia, memakai kamera lain"
                }
                val cameraInfo = provider.getCameraInfo(activeSelector)
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = binding.cameraPreview.surfaceProvider
                }
                val photoUseCase = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setFlashMode(if (flashEnabled) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF)
                    .build()
                imageCapture = photoUseCase
                val videoCapabilities = Recorder.getVideoCapabilities(cameraInfo)
                val supportedQualities = videoCapabilities.getSupportedQualities(DynamicRange.SDR)
                val qualitySelector = if (supportedQualities.isNotEmpty()) {
                    QualitySelector.fromOrderedList(
                        supportedQualities,
                        FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
                    )
                } else QualitySelector.from(Quality.SD)
                val recorder = Recorder.Builder().setQualitySelector(qualitySelector).build()
                val videoUseCase = VideoCapture.Builder(recorder)
                    .setVideoStabilizationEnabled(videoCapabilities.isStabilizationSupported)
                    .build()
                videoCapture = videoUseCase
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, activeSelector, preview, photoUseCase, videoUseCase)
                applyFlashState()
                exposureIndex = camera?.cameraInfo?.exposureState?.exposureCompensationIndex ?: 0
                updateExposureUi()
                binding.statusText.text = "Kamera siap • Cubit untuk zoom • Ketuk untuk fokus"
            } catch (e: Exception) {
                camera = null
                imageCapture = null
                videoCapture = null
                binding.statusText.text = "Kamera gagal dibuka. Tutup aplikasi lain yang memakai kamera."
                Toast.makeText(this, "Kamera tidak dapat dimulai: " + (e.localizedMessage ?: "kesalahan perangkat"), Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun adjustExposure(direction: Int) {
        val activeCamera = camera ?: return
        val state = activeCamera.cameraInfo.exposureState
        val range = state.exposureCompensationRange
        val next = (state.exposureCompensationIndex + direction).coerceIn(range.lower, range.upper)
        if (next == state.exposureCompensationIndex) return
        activeCamera.cameraControl.setExposureCompensationIndex(next).addListener({
            try {
                exposureIndex = state.exposureCompensationIndex
                updateExposureUi()
            } catch (_: Exception) {
                binding.statusText.text = "Pengaturan cahaya gagal diterapkan"
            }
        }, ContextCompat.getMainExecutor(this))
        exposureIndex = next
        updateExposureUi()
    }

    private fun updateExposureUi() {
        val state = camera?.cameraInfo?.exposureState
        if (state == null) {
            binding.exposureValue.text = "EV —"
            binding.exposureDown.isEnabled = false
            binding.exposureUp.isEnabled = false
            return
        }
        val range = state.exposureCompensationRange
        val step = state.exposureCompensationStep.toFloat()
        binding.exposureValue.text = String.format(Locale.US, "EV %+.1f", exposureIndex * step)
        binding.exposureDown.isEnabled = exposureIndex > range.lower
        binding.exposureUp.isEnabled = exposureIndex < range.upper
        binding.exposureDown.alpha = if (binding.exposureDown.isEnabled) 1f else 0.4f
        binding.exposureUp.alpha = if (binding.exposureUp.isEnabled) 1f else 0.4f
    }

    private fun applyFlashState() {
        val activeCamera = camera
        val available = activeCamera?.cameraInfo?.hasFlashUnit() == true
        binding.flashToggle.isEnabled = available
        binding.flashToggle.alpha = if (available) 1f else 0.45f
        binding.flashToggle.text = "ϟ"
        binding.flashToggle.alpha = when {
            !available -> 0.35f
            flashEnabled -> 1f
            else -> 0.72f
        }
        imageCapture?.flashMode = if (flashEnabled) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
        if (videoMode) activeCamera?.cameraControl?.enableTorch(flashEnabled)
        else activeCamera?.cameraControl?.enableTorch(false)
    }

    private fun takePhoto() {
        val capture = imageCapture ?: return
        val name = "CAMX7_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())
        val tempFile = java.io.File(cacheDir, "$name.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(tempFile).build()
        capture.takePicture(options, ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    var outputUri: android.net.Uri? = null
                    try {
                        val source = android.graphics.BitmapFactory.decodeFile(tempFile.absolutePath)
                            ?: throw IllegalStateException("Foto tidak dapat dibaca")
                        val exif = androidx.exifinterface.media.ExifInterface(tempFile.absolutePath)
                        val orientation = exif.getAttributeInt(
                            androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                            androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
                        )
                        val matrix = android.graphics.Matrix()
                        when (orientation) {
                            androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                            androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                            androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                            androidx.exifinterface.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
                            androidx.exifinterface.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
                        }
                        val oriented = if (!matrix.isIdentity) android.graphics.Bitmap.createBitmap(
                            source, 0, 0, source.width, source.height, matrix, true
                        ) else source
                        val targetRatio = when (photoRatios[photoRatioIndex]) {
                            "4:3" -> 4f / 3f
                            "16:9" -> 16f / 9f
                            "1:1" -> 1f
                            else -> oriented.width.toFloat() / oriented.height.toFloat()
                        }
                        val sourceRatio = oriented.width.toFloat() / oriented.height.toFloat()
                        val cropWidth: Int
                        val cropHeight: Int
                        if (sourceRatio > targetRatio) {
                            cropHeight = oriented.height
                            cropWidth = (cropHeight * targetRatio).toInt().coerceIn(1, oriented.width)
                        } else {
                            cropWidth = oriented.width
                            cropHeight = (cropWidth / targetRatio).toInt().coerceIn(1, oriented.height)
                        }
                        val cropLeft = (oriented.width - cropWidth) / 2
                        val cropTop = (oriented.height - cropHeight) / 2
                        val cropped = android.graphics.Bitmap.createBitmap(
                            oriented, cropLeft, cropTop, cropWidth, cropHeight
                        )
                        val outputBitmap = cropped.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                            ?: throw IllegalStateException("Foto tidak dapat diproses")
                        if (cropped !== oriented) cropped.recycle()
                        val canvas = android.graphics.Canvas(outputBitmap)
                        drawLiquidGlassWatermark(canvas, outputBitmap.width, outputBitmap.height)
                        val values = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.jpg")
                            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CAM X-7")
                        }
                        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                            ?: throw IllegalStateException("Tidak dapat menyimpan ke Galeri")
                        outputUri = uri
                        contentResolver.openOutputStream(uri)?.use { stream ->
                            if (!outputBitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, stream)) {
                                throw IllegalStateException("Gagal menulis foto")
                            }
                        } ?: throw IllegalStateException("Penyimpanan tidak tersedia")
                        if (oriented !== source) oriented.recycle()
                        outputBitmap.recycle()
                        source.recycle()
                        tempFile.delete()
                        binding.statusText.text = "Foto tersimpan dengan watermark"
                        Toast.makeText(this@MainActivity, "Foto CAM X-7 tersimpan di Galeri", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        outputUri?.let { runCatching { contentResolver.delete(it, null, null) } }
                        tempFile.delete()
                        binding.statusText.text = "Gagal memproses watermark"
                        Toast.makeText(this@MainActivity, "Foto gagal diproses: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
                override fun onError(exception: ImageCaptureException) {
                    tempFile.delete()
                    binding.statusText.text = "Gagal mengambil foto"
                }
            })
    }

    private fun drawLiquidGlassWatermark(canvas: android.graphics.Canvas, imageWidth: Int, imageHeight: Int) {
        val scale = (imageWidth / 1080f).coerceAtLeast(0.65f)
        val density = resources.displayMetrics.density
        val margin = 28f * scale
        val padX = 22f * scale
        val padY = 15f * scale
        val titleSize = 27f * scale
        val detailSize = 16f * scale
        val title = "CAM X-7"
        val detail = SimpleDateFormat("dd MMM yyyy  •  HH:mm", Locale("id", "ID"))
            .format(System.currentTimeMillis())
        val titlePaint = android.graphics.Paint( android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = titleSize
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
        val detailPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xD9FFFFFF.toInt()
            textSize = detailSize
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
        }
        val width = maxOf(titlePaint.measureText(title), detailPaint.measureText(detail)) + padX * 2
        val height = titleSize + detailSize + padY * 2 + 9f * scale
        val left = margin
        val top = imageHeight - margin - height
        val rect = android.graphics.RectF(left, top, left + width, top + height)
        val radius = 22f * scale
        val glassPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x66343A45
            setShadowLayer(18f * scale, 0f, 5f * scale, 0x55000000)
        }
        canvas.drawRoundRect(rect, radius, radius, glassPaint)
        val borderPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 1.5f * scale
            color = 0x88FFFFFF.toInt()
        }
        canvas.drawRoundRect(rect, radius, radius, borderPaint)
        val highlightPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.LinearGradient(
                left, top, left + width, top + height,
                intArrayOf(0x33FFFFFF, 0x08FFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.48f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, radius, radius, highlightPaint)
        val baseline = top + padY + titleSize
        canvas.drawText(title, left + padX, baseline, titlePaint)
        canvas.drawText(detail, left + padX, baseline + detailSize + 7f * scale, detailPaint)
    }

    private fun toggleRecording() {
        val active = recording
        if (active != null) {
            active.stop()
            recording = null
            updateShutter()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startVideoRecording(includeAudio = true)
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startVideoRecording(includeAudio: Boolean) {
        val capture = videoCapture ?: return
        val name = "CAMX7_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.mp4")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/CAM X-7")
        }
        val output = MediaStoreOutputOptions.Builder(
            contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(values).build()
        var pending = capture.output.prepareRecording(this, output)
        if (includeAudio) pending = pending.withAudioEnabled()
        recording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    binding.statusText.text = if (includeAudio) "Merekam video dengan suara" else "Merekam video tanpa suara"
                    applyFlashState()
                    updateShutter()
                }
                is VideoRecordEvent.Finalize -> {
                    recording = null
                    updateShutter()
                    binding.statusText.text = if (event.hasError()) "Rekaman gagal" else "Video tersimpan"
                    camera?.cameraControl?.enableTorch(false)
                }
            }
        }
        updateShutter()
    }

    private fun updateShutter() {
        binding.shutterInner.setBackgroundResource(
            if (videoMode && recording != null) android.R.drawable.presence_busy
            else R.drawable.shutter_inner
        )
    }

    override fun onDestroy() {
        recording?.stop()
        super.onDestroy()
    }
}

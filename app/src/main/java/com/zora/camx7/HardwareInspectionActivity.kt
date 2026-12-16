package com.zora.camx7

import android.app.ActivityManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaCodecList
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.GLES20
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.zora.camx7.databinding.ActivityHardwareInspectionBinding
import java.util.Locale
import kotlin.math.roundToInt

class HardwareInspectionActivity : AppCompatActivity() {
    private lateinit var binding: ActivityHardwareInspectionBinding
    private var detailReport = "Belum ada data teknis."

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHardwareInspectionBinding.inflate(layoutInflater)
        setContentView(binding.root)
        inspectDevice()
        binding.detailButton.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Detail Teknis CAM X-7")
                .setMessage(detailReport)
                .setPositiveButton("TUTUP", null)
                .show()
        }
        binding.presetButton.setOnClickListener {
            getSharedPreferences("camx7_camera", Context.MODE_PRIVATE)
                .edit().putBoolean("optimal_preset_requested", true).apply()
            Toast.makeText(this, "Preset optimal akan diterapkan saat kembali ke kamera.", Toast.LENGTH_LONG).show()
        }
        binding.backButton.setOnClickListener { finish() }
    }

    private fun inspectDevice() {
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        val hasMemoryInfo = runCatching {
            activityManager?.getMemoryInfo(memoryInfo)
            activityManager != null
        }.getOrDefault(false)
        val totalRam = if (hasMemoryInfo) memoryInfo.totalMem / (1024L * 1024L) else 0L
        val availableRam = if (hasMemoryInfo) memoryInfo.availMem / (1024L * 1024L) else 0L
        val cpuCores = Runtime.getRuntime().availableProcessors()
        val socModel = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else null
        val soc = listOf(socModel, Build.HARDWARE, Build.BOARD).firstOrNull { !it.isNullOrBlank() } ?: "Tidak diketahui"
        val gpu = readGpuRenderer()
        val sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        val gyro = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val cameraReport = inspectCameras()
        val encoderReport = inspectEncoders()
        val ramBadge = if (totalRam > 0) String.format(Locale.US, "%.1f GB RAM", totalRam / 1024f) else "RAM tidak terbaca"
        binding.deviceLine.text = "$soc • $cpuCores inti • Android ${Build.VERSION.RELEASE}"
        binding.inspectionRows.ramBadge.text = ramBadge
        binding.inspectionRows.gpuBadge.text = gpu.take(24)
        binding.inspectionRows.gpuLine.text = gpu
        binding.inspectionRows.gyroBadge.text = if (gyro != null) "GYRO AKTIF" else "TANPA GYRO"
        binding.inspectionRows.gyroLine.text = if (gyro != null) {
            val hz = if (gyro.minDelay > 0) (1_000_000f / gyro.minDelay).roundToInt() else 0
            "${gyro.name} • hingga ${hz}Hz (laporan sensor)"
        } else "Sensor giroskop tidak ditemukan"
        binding.inspectionRows.cameraBadge.text = cameraReport.first
        binding.inspectionRows.cameraLine.text = cameraReport.second
        binding.inspectionRows.adaptBadge.text = if (gyro != null && cameraReport.first != "KAMERA TIDAK TERSEDIA") "DIDUKUNG SEBAGIAN" else "TERBATAS"
        binding.inspectionRows.adaptLine.text = "Hanya fitur yang terdeteksi akan diaktifkan. Hasil akhir bergantung pada kamera dan sistem."
        detailReport = buildString {
            append("PERANGKAT\n")
            append("Model: ${Build.MANUFACTURER} ${Build.MODEL}\n")
            append("SoC / hardware: $soc\n")
            append("CPU: $cpuCores inti tersedia\n")
            append("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
            append("RAM total: ${totalRam} MB • tersedia saat inspeksi: ${availableRam} MB\n\n")
            append("GRAFIS\n$gpu\n\n")
            append("SENSOR\n")
            append(if (gyro == null) "Giroskop: tidak tersedia\n" else "Giroskop: ${gyro.name}\nVendor: ${gyro.vendor}\nResolusi: ${gyro.resolution}\nRentang: ${gyro.maximumRange}\n")
            append("\nKAMERA\n${cameraReport.second}\n\n")
            append("ENCODER\n$encoderReport\n\n")
            append("Catatan: nilai berasal dari API Android pada perangkat ini. Data yang tidak disediakan sistem tidak ditebak.")
        }
    }

    private fun readGpuRenderer(): String {
        var display = EGL14.EGL_NO_DISPLAY
        var context = EGL14.EGL_NO_CONTEXT
        var surface = EGL14.EGL_NO_SURFACE
        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return "GPU tidak dapat dibaca"
            val versions = IntArray(2)
            if (!EGL14.eglInitialize(display, versions, 0, versions, 1)) return "GPU tidak dapat dibaca"
            val configAttrs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val count = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttrs, 0, configs, 0, 1, count, 0) || count[0] == 0) {
                return "GPU tidak dapat dibaca"
            }
            val contextAttrs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, contextAttrs, 0)
            if (context == EGL14.EGL_NO_CONTEXT) return "GPU tidak dapat dibaca"
            val surfaceAttrs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfaceAttrs, 0)
            if (surface == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, surface, surface, context)) {
                return "GPU tidak dapat dibaca"
            }
            val renderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: "GPU tidak dilaporkan"
            val versionText = GLES20.glGetString(GLES20.GL_VERSION) ?: "OpenGL ES tidak diketahui"
            return "$renderer • $versionText"
        } catch (_: Exception) {
            return "GPU tidak dapat dibaca"
        } finally {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
        }
    }

    private fun inspectCameras(): Pair<String, String> {
        return try {
            val manager = getSystemService(CAMERA_SERVICE) as CameraManager
            val reports = manager.cameraIdList.mapNotNull { id ->
                val c = manager.getCameraCharacteristics(id)
                val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                    CameraCharacteristics.LENS_FACING_BACK -> "Belakang"
                    CameraCharacteristics.LENS_FACING_FRONT -> "Depan"
                    CameraCharacteristics.LENS_FACING_EXTERNAL -> "Eksternal"
                    else -> "Tidak diketahui"
                }
                val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val sizes = map?.getOutputSizes(android.graphics.ImageFormat.JPEG).orEmpty()
                val largest = sizes.maxByOrNull { it.width.toLong() * it.height }?.let { "${it.width}×${it.height}" } ?: "ukuran tidak dilaporkan"
                val hardware = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "Level 3"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                    else -> "Level tidak diketahui"
                }
                val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList().orEmpty()
                val raw = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
                val stabilization = c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
                    ?.contains(CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true
                "$facing: $hardware • foto maksimum $largest • RAW ${if (raw) "tersedia" else "tidak"} • EIS ${if (stabilization) "tersedia" else "tidak dilaporkan"}"
            }
            if (reports.isEmpty()) "KAMERA TIDAK TERSEDIA" to "Tidak ada kamera yang dapat dibaca oleh Camera2."
            else "${reports.size} Lensa Terdeteksi" to reports.joinToString("\n")
        } catch (e: Exception) {
            "PEMERIKSAAN GAGAL" to "Informasi kamera tidak dapat dibaca: ${e.message ?: "kesalahan sistem"}"
        }
    }

    private fun inspectEncoders(): String {
        return try {
            val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { it.isEncoder }
            val video = codecs.mapNotNull { info ->
                info.supportedTypes.firstOrNull { it.startsWith("video/", true) }?.let { type ->
                    val caps = info.getCapabilitiesForType(type)
                    val range = caps.videoCapabilities?.let { v ->
                        "${v.supportedWidths.lower}–${v.supportedWidths.upper} × ${v.supportedHeights.lower}–${v.supportedHeights.upper}"
                    } ?: "ukuran tidak dilaporkan"
                    "${info.name} ($type) • $range"
                }
            }.distinct()
            if (video.isEmpty()) "Encoder video tidak dilaporkan oleh sistem." else video.take(8).joinToString("\n")
        } catch (e: Exception) {
            "Informasi encoder tidak tersedia: ${e.message ?: "kesalahan sistem"}"
        }
    }
}

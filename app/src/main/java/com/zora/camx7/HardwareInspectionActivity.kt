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
        val ram = getSystemService(ActivityManager::class.java)?.memoryInfo
        val totalRam = ram?.let { it.totalMem / (1024L * 1024L) } ?: 0L
        val availableRam = ram?.let { it.availMem / (1024L * 1024L) } ?: 0L
        val cpuCores = Runtime.getRuntime().availableProcessors()
        val soc = listOf(Build.SOC_MODEL, Build.HARDWARE).firstOrNull { !it.isNullOrBlank() } ?: Build.BOARD
        val gpu = readGpuRenderer()
        val sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        val gyro = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val cameraReport = inspectCameras()
        val encoderReport = inspectEncoders()
        val ramBadge = if (totalRam > 0) String.format(Locale.US, "%.1f GB RAM", totalRam / 1024f) else "RAM tidak terbaca"
        binding.deviceLine.text = "$soc • $cpuCores inti • Android ${Build.VERSION.RELEASE}"
        binding.ramBadge.text = ramBadge
        binding.gpuBadge.text = gpu.take(24)
        binding.gpuLine.text = gpu
        binding.gyroBadge.text = if (gyro != null) "GYRO AKTIF" else "TANPA GYRO"
        binding.gyroLine.text = if (gyro != null) {
            val hz = if (gyro.minDelay > 0) (1_000_000f / gyro.minDelay).roundToInt() else 0
            "${gyro.name} • hingga ${hz}Hz (laporan sensor)"
        } else "Sensor giroskop tidak ditemukan"
        binding.cameraBadge.text = cameraReport.first
        binding.cameraLine.text = cameraReport.second
        binding.adaptBadge.text = if (gyro != null && cameraReport.first != "KAMERA TIDAK TERSEDIA") "DIDUKUNG SEBAGIAN" else "TERBATAS"
        binding.adaptLine.text = "Hanya fitur yang terdeteksi akan diaktifkan. Hasil akhir bergantung pada kamera dan sistem."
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
        return try {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, version, 0, version, 1)) return "GPU tidak dapat dibaca"
            val context = EGL14.eglCreateContext(display, EGL14.eglGetConfigsCompat(), 0, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            if (context == EGL14.EGL_NO_CONTEXT) {
                EGL14.eglTerminate(display)
                return "GPU tidak dapat dibaca"
            }
            val surfaceAttrs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val count = IntArray(1)
            val chooseAttrs = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE)
            EGL14.eglChooseConfig(display, chooseAttrs, 0, configs, 0, 1, count, 0)
            val config = configs[0]
            if (config == null) {
                EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
                return "GPU tidak dapat dibaca"
            }
            val surface = EGL14.eglCreatePbufferSurface(display, config, surfaceAttrs, 0)
            EGL14.eglMakeCurrent(display, surface, surface, context)
            val renderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: "GPU tidak dilaporkan"
            val versionText = GLES20.glGetString(GLES20.GL_VERSION) ?: "OpenGL ES tidak diketahui"
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
            "$renderer • $versionText"
        } catch (_: Exception) {
            "GPU tidak dapat dibaca"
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
                val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES).orEmpty()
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

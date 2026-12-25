package com.personal.retrocam

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.MediaActionSound
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import com.personal.retrocam.databinding.ActivityMainBinding
import java.io.File
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class MainActivity :
    AppCompatActivity(),
    CameraPickerDialogFragment.OnCameraPickedListener,
    InAppGalleryDialogFragment.OnGalleryChangedListener,
    SensorEventListener {

    private enum class CaptureMode {
        PHOTO,
        VIDEO
    }

    private enum class AspectRatioMode(
        val label: String,
        val portraitRatio: String?,
        val cropRatio: Float?,
        val strategy: AspectRatioStrategy
    ) {
        RATIO_4_3("4:3", "3:4", 3f / 4f, AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY),
        RATIO_16_9("16:9", "9:16", 9f / 16f, AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY),
        RATIO_1_1("1:1", "1:1", 1f, AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY),
        FULL("FULL", null, null, AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
    }

    private enum class FlashOption(val label: String, val mode: Int) {
        AUTO("FLASH:AUTO", ImageCapture.FLASH_MODE_AUTO),
        ON("FLASH:ON", ImageCapture.FLASH_MODE_ON),
        OFF("FLASH:OFF", ImageCapture.FLASH_MODE_OFF)
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var captureExecutor: ExecutorService
    private lateinit var processingExecutor: ExecutorService
    private lateinit var shutterSound: MediaActionSound

    private var sensorManager: SensorManager? = null
    private var accelerometer: Sensor? = null

    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var isRecording = false
    private var recordingStartTimeMs = 0L

    private var captureMode: CaptureMode = CaptureMode.PHOTO
    private var cameraSelector: CameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
    private val zoomSteps = listOf(1.0f, 2.0f, 3.0f)
    private var currentZoomStepIndex = 0
    private var currentRatioIndex = 0
    private var currentFlashIndex = 0
    private var currentStyle: CameraStyle = CameraStyles.all.first()
    private var dateStampEnabled = false
    private var gridEnabled = false
    private var levellerEnabled = false

    private val pendingSaves = AtomicInteger(0)
    private val maxPendingSaves = 4
    private var activeToast: Toast? = null

    private val timerHandler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (!isRecording) return
            val elapsedSec = ((System.currentTimeMillis() - recordingStartTimeMs) / 1000L).coerceAtLeast(0L)
            val mins = elapsedSec / 60L
            val secs = elapsedSec % 60L
            binding.txtRecordingTimer.text = String.format(Locale.US, "%02d:%02d", mins, secs)
            timerHandler.postDelayed(this, 500L)
        }
    }

    private val requestCameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                binding.permissionOverlay.visibility = View.GONE
                startCamera()
            } else {
                binding.permissionOverlay.visibility = View.VISIBLE
            }
        }

    private val requestAudioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                startVideoRecording()
            } else {
                showToast("Microphone permission is needed for video with sound")
            }
        }

    private val pickPhotoLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                applyStyleToExistingPhoto(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        captureExecutor = Executors.newSingleThreadExecutor()
        processingExecutor = Executors.newFixedThreadPool(2)
        shutterSound = MediaActionSound().apply {
            load(MediaActionSound.SHUTTER_CLICK)
            load(MediaActionSound.START_VIDEO_RECORDING)
            load(MediaActionSound.STOP_VIDEO_RECORDING)
        }

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        currentStyle = loadSavedStyle()
        gridEnabled = prefs.getBoolean(KEY_GRID_ENABLED, false)
        levellerEnabled = prefs.getBoolean(KEY_LEVELLER_ENABLED, false)

        setupControls()
        setupPinchToZoom()
        applyAspectRatioLayout()
        updateCameraPickerButton()
        updateModeUi()
        updateFlashUi()
        updateDateStampUi()
        updateGridUi()
        updateLevellerUi()
        refreshGalleryThumb()

        if (hasCameraPermission()) {
            startCamera()
        } else {
            requestCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onResume() {
        super.onResume()
        updateLevellerSensorState()
        refreshGalleryThumb()
    }

    override fun onPause() {
        super.onPause()
        sensorManager?.unregisterListener(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        timerHandler.removeCallbacks(timerRunnable)
        activeRecording?.stop()
        sensorManager?.unregisterListener(this)
        captureExecutor.shutdown()
        processingExecutor.shutdown()
        shutterSound.release()
    }

    override fun onCameraPicked(style: CameraStyle) {
        selectStyle(style)
    }

    override fun onGalleryChanged() {
        refreshGalleryThumb()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER || !levellerEnabled) return
        binding.viewfinderOverlay.updateAccelerometer(
            event.values[0],
            event.values[1],
            event.values[2]
        )
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun loadSavedStyle(): CameraStyle {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedId = prefs.getString(KEY_SELECTED_STYLE_ID, null)
        return savedId?.let { CameraCatalog.findStyle(it) } ?: CameraStyles.all.first()
    }

    private fun saveSelectedStyle(styleId: String) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SELECTED_STYLE_ID, styleId)
            .apply()
    }

    private fun showToast(message: String, duration: Int = Toast.LENGTH_SHORT) {
        activeToast?.cancel()
        activeToast = Toast.makeText(this, message, duration).also { it.show() }
    }

    private fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun setupControls() {
        binding.btnGrantPermission.setOnClickListener {
            requestCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }

        binding.btnFlash.setOnClickListener {
            currentFlashIndex = (currentFlashIndex + 1) % FlashOption.entries.size
            updateFlashUi()
        }

        binding.btnDateStamp.setOnClickListener {
            dateStampEnabled = !dateStampEnabled
            updateDateStampUi()
        }

        binding.btnGrid.setOnClickListener {
            gridEnabled = !gridEnabled
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_GRID_ENABLED, gridEnabled)
                .apply()
            updateGridUi()
        }

        binding.btnLeveller.setOnClickListener {
            levellerEnabled = !levellerEnabled
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_LEVELLER_ENABLED, levellerEnabled)
                .apply()
            updateLevellerUi()
            updateLevellerSensorState()
        }

        binding.btnRatio.setOnClickListener {
            if (isRecording) return@setOnClickListener
            currentRatioIndex = (currentRatioIndex + 1) % AspectRatioMode.entries.size
            applyAspectRatioLayout()
            startCamera()
        }

        binding.btnZoomCycle.setOnClickListener {
            val activeCamera = camera ?: return@setOnClickListener
            val zoomState = activeCamera.cameraInfo.zoomState.value ?: return@setOnClickListener

            currentZoomStepIndex = (currentZoomStepIndex + 1) % zoomSteps.size
            val maxZoom = minOf(zoomState.maxZoomRatio, 4.0f)
            val targetZoom = zoomSteps[currentZoomStepIndex].coerceIn(1.0f, maxZoom)
            activeCamera.cameraControl.setZoomRatio(targetZoom)
        }

        binding.btnCameraPicker.setOnClickListener {
            if (isRecording) return@setOnClickListener
            if (supportFragmentManager.findFragmentByTag(CameraPickerDialogFragment.TAG) == null) {
                CameraPickerDialogFragment.newInstance(currentStyle.id)
                    .show(supportFragmentManager, CameraPickerDialogFragment.TAG)
            }
        }

        binding.btnModePhoto.setOnClickListener {
            if (isRecording || captureMode == CaptureMode.PHOTO) return@setOnClickListener
            captureMode = CaptureMode.PHOTO
            updateModeUi()
            startCamera()
        }

        binding.btnModeVideo.setOnClickListener {
            if (isRecording || captureMode == CaptureMode.VIDEO) return@setOnClickListener
            captureMode = CaptureMode.VIDEO
            updateModeUi()
            startCamera()
        }

        binding.btnGallery.setOnClickListener {
            if (isRecording) return@setOnClickListener
            if (supportFragmentManager.findFragmentByTag(InAppGalleryDialogFragment.TAG) == null) {
                InAppGalleryDialogFragment.newInstance()
                    .show(supportFragmentManager, InAppGalleryDialogFragment.TAG)
            }
        }

        binding.btnImportPhoto.setOnClickListener {
            if (isRecording) return@setOnClickListener
            pickPhotoLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        binding.btnSwitchCamera.setOnClickListener {
            if (isRecording) return@setOnClickListener
            cameraSelector = if (cameraSelector == CameraSelector.DEFAULT_BACK_CAMERA) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }
            currentZoomStepIndex = 0
            startCamera()
        }

        binding.btnShutter.setOnClickListener {
            if (captureMode == CaptureMode.PHOTO) {
                capturePhoto()
            } else {
                toggleVideoRecording()
            }
        }
    }

    private fun selectStyle(style: CameraStyle) {
        currentStyle = style
        saveSelectedStyle(style.id)
        LiveStyleRenderer.applyToPreview(binding.viewFinder, currentStyle)
        updateCameraPickerButton()
    }

    private fun updateCameraPickerButton() {
        binding.txtCurrentCameraName.text = currentStyle.name
        val item = CameraCatalog.findItem(currentStyle.id)
        val resId = item?.let { CameraCatalog.resolveDrawableRes(this, it.imageName) } ?: 0
        if (resId != 0) {
            binding.imgCurrentCamera.setImageResource(resId)
        } else {
            binding.imgCurrentCamera.setImageResource(R.drawable.ic_camera_placeholder)
        }
    }

    private fun updateGridUi() {
        binding.viewfinderOverlay.showGrid = gridEnabled
        if (gridEnabled) {
            binding.btnGrid.setTextColor(Color.WHITE)
            binding.btnGrid.strokeColor = ColorStateList.valueOf(Color.WHITE)
        } else {
            binding.btnGrid.setTextColor(Color.parseColor("#666666"))
            binding.btnGrid.strokeColor = ColorStateList.valueOf(Color.parseColor("#333333"))
        }
    }

    private fun updateLevellerUi() {
        binding.viewfinderOverlay.showLeveller = levellerEnabled
        if (levellerEnabled) {
            binding.btnLeveller.setTextColor(Color.WHITE)
            binding.btnLeveller.strokeColor = ColorStateList.valueOf(Color.WHITE)
        } else {
            binding.btnLeveller.setTextColor(Color.parseColor("#666666"))
            binding.btnLeveller.strokeColor = ColorStateList.valueOf(Color.parseColor("#333333"))
        }
    }

    private fun updateLevellerSensorState() {
        sensorManager?.unregisterListener(this)
        if (levellerEnabled) {
            accelerometer?.let { sensor ->
                sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
            }
        }
    }

    private fun refreshGalleryThumb() {
        val appContext = applicationContext
        processingExecutor.execute {
            val latest = InAppGalleryDialogFragment.queryRetroMedia(appContext).firstOrNull()
            val thumb = latest?.let { InAppGalleryDialogFragment.loadThumbnail(appContext, it, 160) }
            runOnUiThread {
                if (thumb != null) {
                    binding.imgGalleryThumb.setImageBitmap(thumb)
                    binding.imgGalleryThumb.visibility = View.VISIBLE
                    binding.txtGalleryEmptyIcon.visibility = View.GONE
                } else {
                    binding.imgGalleryThumb.setImageBitmap(null)
                    binding.imgGalleryThumb.visibility = View.GONE
                    binding.txtGalleryEmptyIcon.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun updateModeUi() {
        val isVideo = captureMode == CaptureMode.VIDEO
        val nothingRed = Color.parseColor("#D71921")

        if (isVideo) {
            binding.btnModeVideo.backgroundTintList = ColorStateList.valueOf(Color.WHITE)
            binding.btnModeVideo.setTextColor(Color.BLACK)
            binding.btnModePhoto.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            binding.btnModePhoto.setTextColor(Color.parseColor("#777777"))

            binding.btnShutter.backgroundTintList = ColorStateList.valueOf(nothingRed)
            binding.btnShutter.cornerRadius = if (isRecording) dpToPx(16) else dpToPx(35)
        } else {
            binding.btnModePhoto.backgroundTintList = ColorStateList.valueOf(Color.WHITE)
            binding.btnModePhoto.setTextColor(Color.BLACK)
            binding.btnModeVideo.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            binding.btnModeVideo.setTextColor(Color.parseColor("#777777"))

            binding.btnShutter.backgroundTintList = ColorStateList.valueOf(Color.WHITE)
            binding.btnShutter.cornerRadius = dpToPx(35)
        }

        // Mute leveller haptics while recording video so the mic stays clean
        binding.viewfinderOverlay.hapticsEnabled = !isRecording

        val controlsAlpha = if (isRecording) 0.35f else 1f
        binding.btnCameraPicker.alpha = controlsAlpha
        binding.btnSwitchCamera.alpha = controlsAlpha
        binding.btnGallery.alpha = controlsAlpha
        binding.btnImportPhoto.alpha = controlsAlpha
        binding.btnRatio.alpha = controlsAlpha
        binding.modeSwitcherTrack.alpha = controlsAlpha
    }

    private fun updateFlashUi() {
        val option = FlashOption.entries[currentFlashIndex]
        binding.btnFlash.text = option.label
        imageCapture?.flashMode = option.mode

        if (captureMode == CaptureMode.VIDEO) {
            camera?.cameraControl?.enableTorch(option == FlashOption.ON)
        } else {
            camera?.cameraControl?.enableTorch(false)
        }
    }

    private fun updateDateStampUi() {
        if (dateStampEnabled) {
            val orange = Color.parseColor("#FF7A1A")
            binding.btnDateStamp.setTextColor(orange)
            binding.btnDateStamp.strokeColor = ColorStateList.valueOf(orange)
        } else {
            binding.btnDateStamp.setTextColor(Color.parseColor("#666666"))
            binding.btnDateStamp.strokeColor = ColorStateList.valueOf(Color.parseColor("#333333"))
        }
    }

    private fun applyAspectRatioLayout() {
        val mode = AspectRatioMode.entries[currentRatioIndex]
        binding.btnRatio.text = mode.label

        val params = binding.viewFinder.layoutParams as ConstraintLayout.LayoutParams
        params.dimensionRatio = mode.portraitRatio
        binding.viewFinder.layoutParams = params
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupPinchToZoom() {
        val scaleGestureDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val activeCamera = camera ?: return false
                    val zoomState = activeCamera.cameraInfo.zoomState.value ?: return false

                    val minZoom = maxOf(1.0f, zoomState.minZoomRatio)
                    val maxZoom = minOf(zoomState.maxZoomRatio, 4.0f)
                    val newRatio = (zoomState.zoomRatio * detector.scaleFactor)
                        .coerceIn(minZoom, maxZoom)

                    activeCamera.cameraControl.setZoomRatio(newRatio)
                    return true
                }
            }
        )

        binding.viewFinder.setOnTouchListener { _, event ->
            scaleGestureDetector.onTouchEvent(event)
            true
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val mode = AspectRatioMode.entries[currentRatioIndex]

            val resolutionSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(mode.strategy)
                .build()

            val preview = Preview.Builder()
                .setResolutionSelector(resolutionSelector)
                .build()
                .also {
                    it.surfaceProvider = binding.viewFinder.surfaceProvider
                }

            try {
                cameraProvider.unbindAll()

                if (captureMode == CaptureMode.PHOTO) {
                    videoCapture = null
                    imageCapture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .setFlashMode(FlashOption.entries[currentFlashIndex].mode)
                        .setResolutionSelector(resolutionSelector)
                        .build()

                    camera = cameraProvider.bindToLifecycle(
                        this,
                        cameraSelector,
                        preview,
                        imageCapture
                    )
                } else {
                    imageCapture = null
                    val recorder = Recorder.Builder()
                        .setQualitySelector(QualitySelector.from(Quality.HD))
                        .build()
                    videoCapture = VideoCapture.withOutput(recorder)

                    camera = cameraProvider.bindToLifecycle(
                        this,
                        cameraSelector,
                        preview,
                        videoCapture
                    )
                }

                LiveStyleRenderer.applyToPreview(binding.viewFinder, currentStyle)
                updateFlashUi()

                camera?.cameraControl?.setZoomRatio(1.0f)
                camera?.cameraInfo?.zoomState?.observe(this) { state ->
                    val label = String.format(Locale.US, "%.1fx", state.zoomRatio)
                    binding.btnZoomCycle.text = label
                }
            } catch (e: Exception) {
                showToast("Camera failed: ${e.message}", Toast.LENGTH_LONG)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun toggleVideoRecording() {
        if (isRecording) {
            activeRecording?.stop()
            activeRecording = null
            return
        }

        if (!hasAudioPermission()) {
            requestAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }

        startVideoRecording()
    }

    @SuppressLint("MissingPermission")
    private fun startVideoRecording() {
        val capture = videoCapture ?: return
        val styleSnapshot = currentStyle
        val rawFile = File(cacheDir, "raw_vid_${System.currentTimeMillis()}.mp4")
        val outputOptions = FileOutputOptions.Builder(rawFile).build()

        shutterSound.play(MediaActionSound.START_VIDEO_RECORDING)

        activeRecording = capture.output
            .prepareRecording(this, outputOptions)
            .withAudioEnabled()
            .start(ContextCompat.getMainExecutor(this)) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> {
                        isRecording = true
                        recordingStartTimeMs = System.currentTimeMillis()
                        binding.txtRecordingTimer.text = "00:00"
                        binding.recordingTimerPill.visibility = View.VISIBLE
                        timerHandler.post(timerRunnable)
                        updateModeUi()
                    }

                    is VideoRecordEvent.Finalize -> {
                        isRecording = false
                        activeRecording = null
                        timerHandler.removeCallbacks(timerRunnable)
                        binding.recordingTimerPill.visibility = View.GONE
                        shutterSound.play(MediaActionSound.STOP_VIDEO_RECORDING)
                        updateModeUi()

                        if (event.hasError()) {
                            rawFile.delete()
                            showToast("Recording error: ${event.error}", Toast.LENGTH_LONG)
                        } else {
                            showToast("Applying ${styleSnapshot.name} to video...")
                            VideoStyleProcessor.processAndSave(
                                context = applicationContext,
                                rawVideoFile = rawFile,
                                style = styleSnapshot
                            ) { savedUri ->
                                val msg = if (savedUri != null) {
                                    refreshGalleryThumb()
                                    "Video saved (${styleSnapshot.name})"
                                } else {
                                    "Video style export failed"
                                }
                                showToast(msg)
                            }
                        }
                    }
                }
            }
    }

    private fun capturePhoto() {
        val capture = imageCapture ?: return
        if (pendingSaves.get() >= maxPendingSaves) {
            showToast("Saving previous shots...")
            return
        }

        pendingSaves.incrementAndGet()
        shutterSound.play(MediaActionSound.SHUTTER_CLICK)

        binding.btnShutter.animate().cancel()
        binding.btnShutter.alpha = 0.5f
        binding.btnShutter.animate().alpha(1f).setDuration(120).start()

        binding.viewFinder.animate().cancel()
        binding.viewFinder.alpha = 0.35f
        binding.viewFinder.animate().alpha(1f).setDuration(110).start()

        val styleSnapshot = currentStyle
        val isFront = cameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA
        val cropRatio = AspectRatioMode.entries[currentRatioIndex].cropRatio
        val stampEnabled = dateStampEnabled
        val isFlashOn = FlashOption.entries[currentFlashIndex] == FlashOption.ON

        capture.takePicture(
            captureExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val rotation = image.imageInfo.rotationDegrees
                    val rawBitmap = try {
                        image.toBitmap()
                    } finally {
                        image.close()
                    }

                    processingExecutor.execute {
                        try {
                            val savedUri = DigicamProcessor.processAndSave(
                                context = applicationContext,
                                source = rawBitmap,
                                rotationDegrees = rotation,
                                isFrontCamera = isFront,
                                targetAspectRatio = cropRatio,
                                style = styleSnapshot,
                                includeDateStamp = stampEnabled,
                                flashOn = isFlashOn
                            )
                            runOnUiThread {
                                val msg = if (savedUri != null) {
                                    refreshGalleryThumb()
                                    "Saved (${styleSnapshot.name})"
                                } else {
                                    "Save failed"
                                }
                                showToast(msg)
                            }
                        } catch (e: Exception) {
                            runOnUiThread {
                                showToast("Error: ${e.message}", Toast.LENGTH_LONG)
                            }
                        } finally {
                            rawBitmap.recycle()
                            pendingSaves.decrementAndGet()
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    pendingSaves.decrementAndGet()
                    runOnUiThread {
                        showToast("Capture failed: ${exception.message}", Toast.LENGTH_LONG)
                    }
                }
            }
        )
    }

    private fun applyStyleToExistingPhoto(uri: Uri) {
        val styleSnapshot = currentStyle
        val stampEnabled = dateStampEnabled
        showToast("Applying ${styleSnapshot.name}...")

        processingExecutor.execute {
            val savedUri = DigicamProcessor.processExistingUriAndSave(
                context = applicationContext,
                sourceUri = uri,
                style = styleSnapshot,
                includeDateStamp = stampEnabled
            )
            runOnUiThread {
                val msg = if (savedUri != null) {
                    refreshGalleryThumb()
                    "Styled photo saved to Gallery"
                } else {
                    "Could not process photo"
                }
                showToast(msg)
            }
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    companion object {
        private const val PREFS_NAME = "retrocam_prefs"
        private const val KEY_SELECTED_STYLE_ID = "selected_style_id"
        private const val KEY_GRID_ENABLED = "grid_enabled"
        private const val KEY_LEVELLER_ENABLED = "leveller_enabled"
    }
}
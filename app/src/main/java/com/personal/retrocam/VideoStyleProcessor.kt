package com.personal.retrocam

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.RgbMatrix
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

@OptIn(UnstableApi::class)
object VideoStyleProcessor {

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Applies the CameraStyle color/tone pipeline to [rawVideoFile] on the GPU,
     * preserves audio, saves the final MP4 to Movies/RetroCam, and cleans up temp files.
     * Must be called from the main thread (or posts to main internally).
     */
    fun processAndSave(
        context: Context,
        rawVideoFile: File,
        style: CameraStyle,
        onComplete: (Uri?) -> Unit
    ) {
        val appContext = context.applicationContext
        val outputTempFile = File(
            appContext.cacheDir,
            "styled_${System.currentTimeMillis()}.mp4"
        )

        val styleMatrix = buildStyleRgbMatrix(style)
        val mediaItem = MediaItem.fromUri(Uri.fromFile(rawVideoFile))
        val editedMediaItem = EditedMediaItem.Builder(mediaItem)
            .setEffects(Effects(emptyList(), listOf(styleMatrix)))
            .build()

        mainHandler.post {
            val transformer = Transformer.Builder(appContext)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        ioExecutor.execute {
                            val savedUri = saveVideoToGallery(appContext, outputTempFile, style)
                            rawVideoFile.delete()
                            outputTempFile.delete()
                            mainHandler.post { onComplete(savedUri) }
                        }
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        ioExecutor.execute {
                            rawVideoFile.delete()
                            outputTempFile.delete()
                            mainHandler.post { onComplete(null) }
                        }
                    }
                })
                .build()

            transformer.start(editedMediaItem, outputTempFile.absolutePath)
        }
    }

    /**
     * Builds a 4x4 column-major RGB matrix matching CameraStyle's
     * warmth, tint, highlight clip, contrast, saturation, and black lift.
     */
    private fun buildStyleRgbMatrix(style: CameraStyle): RgbMatrix {
        val w = style.warmth / 100f
        val t = style.tint / 100f
        val redGain = 1f + w * 0.25f + t * 0.12f
        val greenGain = 1f + w * 0.05f - t * 0.18f
        val blueGain = 1f - w * 0.25f + t * 0.12f

        val sat = (1f + style.saturation / 100f).coerceAtLeast(0f)
        val con = (1f + (style.contrast / 100f) * 0.85f).coerceAtLeast(0.1f)
        val clipInv = 255f / style.highlightClip.coerceIn(128, 255).toFloat()
        val lift = style.blackLift.coerceIn(0, 60) / 255f
        val liftScale = 1f - lift

        val rScale = redGain * clipInv * con * liftScale
        val gScale = greenGain * clipInv * con * liftScale
        val bScale = blueGain * clipInv * con * liftScale

        val invSat = 1f - sat
        val lr = 0.299f * invSat
        val lg = 0.587f * invSat
        val lb = 0.114f * invSat

        val offset = lift + liftScale * 0.5f * (1f - con)

        // OpenGL / Media3 column-major 4x4 matrix
        val matrix = floatArrayOf(
            // Column 0 (R input)
            (lr + sat) * rScale, lr * rScale, lr * rScale, 0f,
            // Column 1 (G input)
            lg * gScale, (lg + sat) * gScale, lg * gScale, 0f,
            // Column 2 (B input)
            lb * bScale, lb * bScale, (lb + sat) * bScale, 0f,
            // Column 3 (Translation / offset)
            offset, offset, offset, 1f
        )

        return RgbMatrix { _, _ -> matrix }
    }

    private fun saveVideoToGallery(context: Context, videoFile: File, style: CameraStyle): Uri? {
        if (!videoFile.exists()) return null

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "RETRO_${style.id.uppercase(Locale.US)}_$timestamp.mp4"

        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/RetroCam")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null

        try {
            resolver.openOutputStream(uri)?.use { out ->
                videoFile.inputStream().use { input ->
                    input.copyTo(out)
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            return null
        }
    }
}
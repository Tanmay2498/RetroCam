package com.personal.retrocam

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

object DigicamProcessor {

    fun processAndSave(
        context: Context,
        source: Bitmap,
        rotationDegrees: Int,
        isFrontCamera: Boolean,
        targetAspectRatio: Float?,
        style: CameraStyle,
        includeDateStamp: Boolean,
        flashOn: Boolean = false
    ): Uri? {
        val oriented = orientBitmap(source, rotationDegrees, isFrontCamera)
        val cropped = if (targetAspectRatio != null) {
            cropToAspectRatio(oriented, targetAspectRatio)
        } else {
            oriented
        }
        val resized = downscale(cropped, style.maxLongEdgePx)
        val processed = applyDigicamLook(resized, style, flashOn)

        if (includeDateStamp) {
            drawOrangeDateStamp(processed)
        }

        if (oriented !== source) oriented.recycle()
        if (cropped !== oriented) cropped.recycle()
        if (resized !== cropped) resized.recycle()

        val savedUri = saveJpegToGallery(context, processed, style)
        processed.recycle()
        return savedUri
    }

    fun processExistingUriAndSave(
        context: Context,
        sourceUri: Uri,
        style: CameraStyle,
        includeDateStamp: Boolean
    ): Uri? {
        val decoded = decodeBitmapFromUri(context, sourceUri) ?: return null
        val resized = downscale(decoded, style.maxLongEdgePx)
        val processed = applyDigicamLook(resized, style, flashOn = false)

        if (includeDateStamp) {
            drawOrangeDateStamp(processed)
        }

        if (resized !== decoded) resized.recycle()
        decoded.recycle()

        val savedUri = saveJpegToGallery(context, processed, style)
        processed.recycle()
        return savedUri
    }

    private fun decodeBitmapFromUri(context: Context, uri: Uri): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = true
                }
            } else {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun orientBitmap(bitmap: Bitmap, rotationDegrees: Int, mirror: Boolean): Bitmap {
        if (rotationDegrees == 0 && !mirror) return bitmap
        val matrix = Matrix().apply {
            if (rotationDegrees != 0) postRotate(rotationDegrees.toFloat())
            if (mirror) postScale(-1f, 1f)
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun cropToAspectRatio(bitmap: Bitmap, targetRatio: Float): Bitmap {
        val srcWidth = bitmap.width
        val srcHeight = bitmap.height
        val srcRatio = srcWidth.toFloat() / srcHeight.toFloat()

        if (abs(srcRatio - targetRatio) < 0.01f) return bitmap

        val cropWidth: Int
        val cropHeight: Int
        if (srcRatio > targetRatio) {
            cropHeight = srcHeight
            cropWidth = (srcHeight * targetRatio).roundToInt().coerceAtMost(srcWidth)
        } else {
            cropWidth = srcWidth
            cropHeight = (srcWidth / targetRatio).roundToInt().coerceAtMost(srcHeight)
        }

        val x = (srcWidth - cropWidth) / 2
        val y = (srcHeight - cropHeight) / 2
        return Bitmap.createBitmap(bitmap, x, y, cropWidth, cropHeight)
    }

    private fun downscale(bitmap: Bitmap, maxLongEdge: Int): Bitmap {
        val longEdge = max(bitmap.width, bitmap.height)
        if (longEdge <= maxLongEdge) return bitmap.copy(Bitmap.Config.ARGB_8888, true)

        val scale = maxLongEdge.toFloat() / longEdge.toFloat()
        val newW = max(1, (bitmap.width * scale).roundToInt())
        val newH = max(1, (bitmap.height * scale).roundToInt())
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }

    fun applyDigicamLook(input: Bitmap, style: CameraStyle, flashOn: Boolean = false): Bitmap {
        val width = input.width
        val height = input.height
        val pixels = IntArray(width * height)
        input.getPixels(pixels, 0, width, 0, 0, width, height)

        // 1. Sharpness (-100..+100, 0 = unchanged)
        if (style.sharpness != 0) {
            val sharpAmount = (style.sharpness / 100f) * 1.4f
            applySharpenOrSoften(pixels, width, height, sharpAmount)
        }

        // 2. Convert config scales to multipliers
        val w = style.warmth / 100f
        val t = style.tint / 100f
        val redGain = 1f + w * 0.25f + t * 0.12f
        val greenGain = 1f + w * 0.05f - t * 0.18f
        val blueGain = 1f - w * 0.25f + t * 0.12f

        val sat = (1f + style.saturation / 100f).coerceAtLeast(0f)
        val con = (1f + (style.contrast / 100f) * 0.85f).coerceAtLeast(0.1f)
        val clipInv = 255f / style.highlightClip.coerceIn(128, 255).toFloat()
        val blackLiftNorm = style.blackLift.coerceIn(0, 60) / 255f

        val noiseNorm = style.noise.coerceIn(0, 100) / 100f
        val lumaNoiseScale = noiseNorm * 0.34f * 255f
        val chromaNoiseScale = noiseNorm * 0.13f * 255f

        val applyFlashLook = flashOn && style.flashLook != FlashLook.NONE
        val isHarshFlash = style.flashLook == FlashLook.HARSH
        val centerBoost = if (isHarshFlash) 1.46f else 1.36f  // ~+0.5 stop
        val edgeDim = if (isHarshFlash) 0.46f else 0.54f      // ~-1.0 stop
        val flashClipBoost = if (isHarshFlash) 1.10f else 1.05f

        val cx = width * 0.5f
        val cy = height * 0.5f
        val maxRadius = hypot(cx, cy).coerceAtLeast(1f)
        val rng = Random(System.currentTimeMillis())

        for (y in 0 until height) {
            val dy = y - cy
            val rowOffset = y * width
            for (x in 0 until width) {
                val idx = rowOffset + x
                val c = pixels[idx]
                var r = ((c shr 16) and 0xFF) / 255f
                var g = ((c shr 8) and 0xFF) / 255f
                var b = (c and 0xFF) / 255f

                // Flash look: brighten centre (~+0.5 stop), darken edges (~-1 stop), slight highlight clip
                if (applyFlashLook) {
                    val dist = (hypot(x - cx, dy) / maxRadius).coerceIn(0f, 1f)
                    val falloff = dist * dist * (3f - 2f * dist) // smoothstep
                    val flashGain = (centerBoost + (edgeDim - centerBoost) * falloff) *
                            (1f + (flashClipBoost - 1f) * (1f - falloff))
                    r *= flashGain
                    g *= flashGain
                    b *= flashGain
                }

                // Warmth & tint
                r *= redGain
                g *= greenGain
                b *= blueGain

                // Highlight clip (input brightness >= highlightClip becomes pure white)
                r *= clipInv
                g *= clipInv
                b *= clipInv

                // Contrast around midpoint
                r = (r - 0.5f) * con + 0.5f
                g = (g - 0.5f) * con + 0.5f
                b = (b - 0.5f) * con + 0.5f

                // Saturation
                val luma = 0.299f * r + 0.587f * g + 0.114f * b
                r = luma + (r - luma) * sat
                g = luma + (g - luma) * sat
                b = luma + (b - luma) * sat

                // Black lift
                if (blackLiftNorm > 0f) {
                    r = blackLiftNorm + r.coerceIn(0f, 1f) * (1f - blackLiftNorm)
                    g = blackLiftNorm + g.coerceIn(0f, 1f) * (1f - blackLiftNorm)
                    b = blackLiftNorm + b.coerceIn(0f, 1f) * (1f - blackLiftNorm)
                }

                // Fine grain, stronger in shadows, with slight colour speckles
                if (noiseNorm > 0f) {
                    val shadowWeight = 1.35f - luma.coerceIn(0f, 1f) * 0.85f
                    val nLuma = (rng.nextFloat() * 2f - 1f) * lumaNoiseScale * shadowWeight
                    val nR = (rng.nextFloat() * 2f - 1f) * chromaNoiseScale * shadowWeight
                    val nB = (rng.nextFloat() * 2f - 1f) * chromaNoiseScale * shadowWeight

                    val outR = (r * 255f + nLuma + nR).roundToInt().coerceIn(0, 255)
                    val outG = (g * 255f + nLuma).roundToInt().coerceIn(0, 255)
                    val outB = (b * 255f + nLuma + nB).roundToInt().coerceIn(0, 255)
                    pixels[idx] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
                } else {
                    val outR = (r * 255f).roundToInt().coerceIn(0, 255)
                    val outG = (g * 255f).roundToInt().coerceIn(0, 255)
                    val outB = (b * 255f).roundToInt().coerceIn(0, 255)
                    pixels[idx] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
                }
            }
        }

        val outBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        outBitmap.setPixels(pixels, 0, width, 0, 0, width, height)

        // 3. Glow (0..100)
        if (style.glow > 0) {
            applyHighlightGlow(outBitmap, (style.glow / 100f) * 0.45f)
        }

        // 4. Vignette (0..100)
        if (style.vignette > 0) {
            applyVignette(outBitmap, style.vignette / 100f)
        }

        return outBitmap
    }

    private fun drawOrangeDateStamp(bitmap: Bitmap) {
        val canvas = Canvas(bitmap)
        val dateText = SimpleDateFormat("''yy MM dd", Locale.US).format(Date())
        val textSizePx = max(bitmap.width, bitmap.height) * 0.036f
        val marginX = bitmap.width * 0.055f
        val marginY = bitmap.height * 0.055f

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF7A1A")
            textSize = textSizePx
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
            letterSpacing = 0.08f
            setShadowLayer(textSizePx * 0.18f, 0f, 0f, Color.argb(190, 255, 90, 0))
        }

        canvas.drawText(
            dateText,
            bitmap.width - marginX,
            bitmap.height - marginY,
            paint
        )
    }

    private fun applySharpenOrSoften(pixels: IntArray, w: Int, h: Int, amount: Float) {
        val copy = pixels.clone()
        val strength = amount.coerceIn(-0.8f, 1.5f)

        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val c = copy[idx]
                val up = copy[idx - w]
                val down = copy[idx + w]
                val left = copy[idx - 1]
                val right = copy[idx + 1]

                val cR = (c shr 16) and 0xFF
                val cG = (c shr 8) and 0xFF
                val cB = c and 0xFF

                val avgR = (((up shr 16) and 0xFF) + ((down shr 16) and 0xFF) +
                        ((left shr 16) and 0xFF) + ((right shr 16) and 0xFF)) / 4
                val avgG = (((up shr 8) and 0xFF) + ((down shr 8) and 0xFF) +
                        ((left shr 8) and 0xFF) + ((right shr 8) and 0xFF)) / 4
                val avgB = ((up and 0xFF) + (down and 0xFF) +
                        (left and 0xFF) + (right and 0xFF)) / 4

                val outR = (cR + (cR - avgR) * strength).roundToInt().coerceIn(0, 255)
                val outG = (cG + (cG - avgG) * strength).roundToInt().coerceIn(0, 255)
                val outB = (cB + (cB - avgB) * strength).roundToInt().coerceIn(0, 255)

                pixels[idx] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    private fun applyHighlightGlow(bitmap: Bitmap, strength: Float) {
        val smallW = max(1, bitmap.width / 10)
        val smallH = max(1, bitmap.height / 10)
        val blurred = Bitmap.createScaledBitmap(bitmap, smallW, smallH, true)
        val expanded = Bitmap.createScaledBitmap(blurred, bitmap.width, bitmap.height, true)
        blurred.recycle()

        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (strength.coerceIn(0f, 0.5f) * 255).roundToInt()
        }
        canvas.drawBitmap(expanded, 0f, 0f, paint)
        expanded.recycle()
    }

    private fun applyVignette(bitmap: Bitmap, strength: Float) {
        val canvas = Canvas(bitmap)
        val radius = max(bitmap.width, bitmap.height) * 0.72f
        val edgeAlpha = (strength.coerceIn(0f, 1f) * 200).roundToInt()

        val gradient = RadialGradient(
            bitmap.width / 2f,
            bitmap.height / 2f,
            radius,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(edgeAlpha, 0, 0, 0)),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        val paint = Paint().apply { shader = gradient }
        canvas.drawRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), paint)
    }

    private fun saveJpegToGallery(context: Context, bitmap: Bitmap, style: CameraStyle): Uri? {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "RETRO_${style.id.uppercase(Locale.US)}_$timestamp.jpg"

        val jpegBytes = ByteArrayOutputStream().use { stream ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, style.jpegQuality.coerceIn(15, 95), stream)
            stream.toByteArray()
        }

        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/RetroCam")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null

        resolver.openOutputStream(uri)?.use { out ->
            out.write(jpegBytes)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }

        return uri
    }
}
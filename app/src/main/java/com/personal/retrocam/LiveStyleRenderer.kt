package com.personal.retrocam

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.camera.view.PreviewView

/**
 * Applies the selected CameraStyle to the live PreviewView on the GPU.
 * Drops heavy per-pixel noise/glow on preview to keep framerates smooth.
 */
object LiveStyleRenderer {

    fun applyToPreview(previewView: PreviewView, style: CameraStyle) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return

        val sat = (1f + style.saturation / 100f).coerceAtLeast(0f)
        val satMatrix = ColorMatrix().apply { setSaturation(sat) }

        val w = style.warmth / 100f
        val t = style.tint / 100f
        val redGain = 1f + w * 0.25f + t * 0.12f
        val greenGain = 1f + w * 0.05f - t * 0.18f
        val blueGain = 1f - w * 0.25f + t * 0.12f

        val con = (1f + (style.contrast / 100f) * 0.85f).coerceAtLeast(0.1f)
        val clipInv = 255f / style.highlightClip.coerceIn(128, 255).toFloat()
        val lift = style.blackLift.coerceIn(0, 60).toFloat()
        val translate = 128f * (1f - con) + lift

        val rScale = redGain * clipInv * con
        val gScale = greenGain * clipInv * con
        val bScale = blueGain * clipInv * con

        val toneMatrix = ColorMatrix(
            floatArrayOf(
                rScale, 0f, 0f, 0f, translate,
                0f, gScale, 0f, 0f, translate,
                0f, 0f, bScale, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )

        val combined = ColorMatrix().apply {
            postConcat(satMatrix)
            postConcat(toneMatrix)
        }

        val colorEffect = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(combined))

        val finalEffect = if (style.sharpness < -2) {
            val blurRadius = (-style.sharpness / 100f * 4.5f).coerceIn(0.4f, 3.5f)
            val blurEffect = RenderEffect.createBlurEffect(
                blurRadius,
                blurRadius,
                Shader.TileMode.CLAMP
            )
            RenderEffect.createChainEffect(colorEffect, blurEffect)
        } else {
            colorEffect
        }

        previewView.setRenderEffect(finalEffect)
    }
}
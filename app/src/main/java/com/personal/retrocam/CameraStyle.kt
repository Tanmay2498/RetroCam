package com.personal.retrocam

enum class FlashLook {
    NONE,
    SOFT,   // IXUS 70, Fuji F31fd
    HARSH   // Sony T9, Sony W55
}

data class CameraStyle(
    val id: String,
    val name: String,
    val widthPx: Int,
    val heightPx: Int,
    val warmth: Int,
    val tint: Int,
    val saturation: Int,
    val contrast: Int,
    val sharpness: Int,
    val noise: Int,
    val vignette: Int,
    val glow: Int,
    val jpegQuality: Int,
    val highlightClip: Int,
    val blackLift: Int,
    val flashLook: FlashLook = FlashLook.NONE
) {
    val maxLongEdgePx: Int get() = maxOf(widthPx, heightPx)
}

object CameraStyles {

    val IXUS_70 = CameraStyle(
        id = "ixus_70",
        name = "IXUS 70",
        widthPx = 3072,
        heightPx = 2304,
        warmth = 18,
        tint = 5,
        saturation = 10,
        contrast = 8,
        sharpness = -5,
        noise = 12,
        vignette = 10,
        glow = 15,
        jpegQuality = 85,
        highlightClip = 245,
        blackLift = 6,
        flashLook = FlashLook.SOFT
    )

    val SONY_T9 = CameraStyle(
        id = "sony_t9",
        name = "Sony T9",
        widthPx = 2816,
        heightPx = 2112,
        warmth = -8,
        tint = 3,
        saturation = 15,
        contrast = 25,
        sharpness = 20,
        noise = 20,
        vignette = 18,
        glow = 8,
        jpegQuality = 80,
        highlightClip = 238,
        blackLift = 2,
        flashLook = FlashLook.HARSH
    )

    val FUJI_F31FD = CameraStyle(
        id = "fuji_f31fd",
        name = "Fuji F31fd",
        widthPx = 2848,
        heightPx = 2136,
        warmth = 8,
        tint = 0,
        saturation = 8,
        contrast = 5,
        sharpness = -8,
        noise = 10,
        vignette = 8,
        glow = 12,
        jpegQuality = 90,
        highlightClip = 250,
        blackLift = 8,
        flashLook = FlashLook.SOFT
    )

    val SONY_W55 = CameraStyle(
        id = "sony_w55",
        name = "Sony W55",
        widthPx = 3072,
        heightPx = 2304,
        warmth = -5,
        tint = 0,
        saturation = 18,
        contrast = 30,
        sharpness = 18,
        noise = 18,
        vignette = 15,
        glow = 8,
        jpegQuality = 82,
        highlightClip = 238,
        blackLift = 0,
        flashLook = FlashLook.HARSH
    )

    val SONY_P200 = CameraStyle(
        id = "sony_p200",
        name = "Sony P200",
        widthPx = 3072,
        heightPx = 2304,
        warmth = -10,
        tint = -3,
        saturation = 20,
        contrast = 22,
        sharpness = 15,
        noise = 15,
        vignette = 12,
        glow = 5,
        jpegQuality = 85,
        highlightClip = 240,
        blackLift = 3,
        flashLook = FlashLook.NONE
    )

    val IXUS_700 = CameraStyle(
        id = "ixus_700",
        name = "IXUS 700",
        widthPx = 3072,
        heightPx = 2304,
        warmth = 8,
        tint = 4,
        saturation = 18,
        contrast = 12,
        sharpness = 8,
        noise = 12,
        vignette = 10,
        glow = 8,
        jpegQuality = 87,
        highlightClip = 245,
        blackLift = 4,
        flashLook = FlashLook.NONE
    )

    val CANON_G2 = CameraStyle(
        id = "canon_g2",
        name = "Canon G2",
        widthPx = 2272,
        heightPx = 1704,
        warmth = 5,
        tint = 0,
        saturation = 5,
        contrast = 5,
        sharpness = -5,
        noise = 16,
        vignette = 12,
        glow = 5,
        jpegQuality = 90,
        highlightClip = 245,
        blackLift = 6,
        flashLook = FlashLook.NONE
    )

    val OLYMPUS_C750 = CameraStyle(
        id = "olympus_c750",
        name = "Olympus C-750",
        widthPx = 2288,
        heightPx = 1712,
        warmth = 3,
        tint = -5,
        saturation = 12,
        contrast = 15,
        sharpness = 10,
        noise = 22,
        vignette = 20,
        glow = 8,
        jpegQuality = 80,
        highlightClip = 240,
        blackLift = 5,
        flashLook = FlashLook.NONE
    )

    val all: List<CameraStyle> = listOf(
        IXUS_70,
        SONY_T9,
        FUJI_F31FD,
        SONY_W55,
        SONY_P200,
        IXUS_700,
        CANON_G2,
        OLYMPUS_C750
    )
}
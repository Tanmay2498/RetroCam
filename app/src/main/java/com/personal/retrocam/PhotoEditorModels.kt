package com.personal.retrocam

enum class EffectCategory(val title: String, val order: Int) {
    LIGHT("LIGHT", 1),
    COLOUR("COLOUR", 2),
    DAMAGE("DAMAGE", 3),
    EXTRAS("EXTRAS", 4)
}

enum class LightLeakPosition(val id: String, val label: String) {
    LEFT("left", "LEFT"),
    RIGHT("right", "RIGHT"),
    TOP("top", "TOP"),
    BOTTOM("bottom", "BTM"),
    TOP_LEFT("tl", "TL"),
    TOP_RIGHT("tr", "TR"),
    BOTTOM_LEFT("bl", "BL"),
    BOTTOM_RIGHT("br", "BR");

    companion object {
        fun fromId(id: String?): LightLeakPosition {
            return entries.firstOrNull { it.id == id } ?: LEFT
        }
    }
}

enum class EditorEffectType(
    val id: String,
    val label: String,
    val shortLabel: String,
    val category: EffectCategory,
    val defaultIntensity: Int = 40,
    val exclusiveGroup: String? = null
) {
    // Light
    FLASH_BOOST("flash_boost", "Flash Boost", "FLASH", EffectCategory.LIGHT),
    SOFT_GLOW("soft_glow", "Soft Glow", "GLOW", EffectCategory.LIGHT),
    LIGHT_LEAK("light_leak", "Light Leak", "LEAK", EffectCategory.LIGHT),
    RED_EYE("red_eye", "Red-Eye", "RED", EffectCategory.LIGHT),

    // Colour
    WARM_FADE("warm_fade", "Warm Fade", "WARM", EffectCategory.COLOUR),
    COOL_BLUE("cool_blue", "Cool Blue", "COOL", EffectCategory.COLOUR),
    FADED_PRINT("faded_print", "Faded Print", "FADE", EffectCategory.COLOUR),
    BLACK_AND_WHITE("bw", "B&W", "B&W", EffectCategory.COLOUR, exclusiveGroup = "mono"),
    SEPIA("sepia", "Sepia", "SEPIA", EffectCategory.COLOUR, exclusiveGroup = "mono"),

    // Damage
    FILM_GRAIN("film_grain", "Film Grain", "GRAIN", EffectCategory.DAMAGE),
    JPEG_CRUNCH("jpeg_crunch", "JPEG Crunch", "JPEG", EffectCategory.DAMAGE),
    LOW_RES("low_res", "Low Res", "LOW", EffectCategory.DAMAGE),
    COLOUR_FRINGING("colour_fringing", "Fringing", "FRNG", EffectCategory.DAMAGE),
    MOTION_BLUR("motion_blur", "Motion Blur", "BLUR", EffectCategory.DAMAGE),

    // Extras
    DATE_STAMP("date_stamp", "Date Stamp", "DATE", EffectCategory.EXTRAS),
    VIGNETTE("vignette", "Vignette", "VIG", EffectCategory.EXTRAS),
    OLD_BORDER("old_border", "Old Border", "BDR", EffectCategory.EXTRAS);

    companion object {
        fun fromId(id: String?): EditorEffectType? {
            return entries.firstOrNull { it.id == id }
        }
    }
}

data class ActiveEffect(
    val type: EditorEffectType,
    val intensity: Int = type.defaultIntensity,
    val enabled: Boolean = true,
    val lightLeakPosition: LightLeakPosition = LightLeakPosition.LEFT
)

data class EditorState(
    val cameraStyleId: String? = null,
    val cameraStyleIntensity: Int = 40,
    val cameraStyleEnabled: Boolean = true,
    val effects: List<ActiveEffect> = emptyList()
)

data class EditorPreset(
    val id: String,
    val name: String,
    val state: EditorState
)
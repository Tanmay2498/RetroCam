package com.personal.retrocam

import android.content.Context

data class CameraItem(
    val styleId: String,
    val name: String,
    val description: String,
    val imageName: String
)

data class CameraCategory(
    val id: String,
    val title: String,
    val cameraIds: List<String>
)

/**
 * Single config file for camera picker metadata and categories.
 * If a camera's styleId is not present in CameraStyles.all, the picker
 * automatically shows it greyed out with "Coming soon".
 */
object CameraCatalog {

    val items: List<CameraItem> = listOf(
        CameraItem(
            styleId = "ixus_70",
            name = "IXUS 70",
            description = "Warm nostalgic pocket glow",
            imageName = "ixus70"
        ),
        CameraItem(
            styleId = "sony_t9",
            name = "Sony T9",
            description = "Crisp punchy flash compact",
            imageName = "t9"
        ),
        CameraItem(
            styleId = "fuji_f31fd",
            name = "Fuji F31fd",
            description = "Soft natural candid tones",
            imageName = "f31fd"
        ),
        CameraItem(
            styleId = "sony_w55",
            name = "Sony W55",
            description = "High contrast party snap",
            imageName = "w55"
        ),
        CameraItem(
            styleId = "sony_p200",
            name = "Sony P200",
            description = "Cool vivid travel colors",
            imageName = "p200"
        ),
        CameraItem(
            styleId = "ixus_700",
            name = "IXUS 700",
            description = "Rich balanced everyday look",
            imageName = "ixus700"
        ),
        CameraItem(
            styleId = "canon_g2",
            name = "Canon G2",
            description = "Classic muted filmic digicam",
            imageName = "g2"
        ),
        CameraItem(
            styleId = "olympus_c750",
            name = "Olympus C-750",
            description = "Gritty textured vintage zoom",
            imageName = "c750"
        )
    )

    val categories: List<CameraCategory> = listOf(
        CameraCategory(
            id = "solo",
            title = "Solo",
            cameraIds = listOf("ixus_70", "fuji_f31fd")
        ),
        CameraCategory(
            id = "group",
            title = "Group",
            cameraIds = listOf("ixus_700", "fuji_f31fd")
        ),
        CameraCategory(
            id = "flash",
            title = "Flash",
            cameraIds = listOf("ixus_70", "sony_t9", "sony_w55")
        ),
        CameraCategory(
            id = "party",
            title = "Party",
            cameraIds = listOf("sony_t9", "sony_w55")
        ),
        CameraCategory(
            id = "candid",
            title = "Candid",
            cameraIds = listOf("fuji_f31fd", "ixus_70", "ixus_700")
        ),
        CameraCategory(
            id = "scenery",
            title = "Scenery",
            cameraIds = listOf("sony_p200", "ixus_700", "canon_g2", "olympus_c750")
        )
    )

    private val itemsById: Map<String, CameraItem> = items.associateBy { it.styleId }

    fun findItem(styleId: String): CameraItem? = itemsById[styleId]

    fun findStyle(styleId: String): CameraStyle? =
        CameraStyles.all.firstOrNull { it.id == styleId }

    fun itemsForCategory(category: CameraCategory): List<CameraItem> =
        category.cameraIds.mapNotNull { itemsById[it] }

    fun resolveDrawableRes(context: Context, imageName: String): Int {
        return context.resources.getIdentifier(imageName, "drawable", context.packageName)
    }
}
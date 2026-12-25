package com.personal.retrocam

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object EditorPresetStore {

    private const val PREFS_NAME = "retrocam_editor_presets"
    private const val KEY_PRESETS_JSON = "presets_json"
    private const val BUILTIN_PREFIX = "builtin_"

    val builtInPresets: List<EditorPreset> = listOf(
        EditorPreset(
            id = "${BUILTIN_PREFIX}night_2006",
            name = "Night 2006",
            state = EditorState(
                cameraStyleId = "sony_t9",
                cameraStyleIntensity = 65,
                cameraStyleEnabled = true,
                effects = listOf(
                    ActiveEffect(EditorEffectType.FLASH_BOOST, intensity = 55),
                    ActiveEffect(EditorEffectType.COOL_BLUE, intensity = 35),
                    ActiveEffect(EditorEffectType.FILM_GRAIN, intensity = 45),
                    ActiveEffect(EditorEffectType.DATE_STAMP, intensity = 80)
                )
            )
        ),
        EditorPreset(
            id = "${BUILTIN_PREFIX}warm_disposable",
            name = "Warm Disposable",
            state = EditorState(
                cameraStyleId = "ixus_70",
                cameraStyleIntensity = 70,
                cameraStyleEnabled = true,
                effects = listOf(
                    ActiveEffect(
                        EditorEffectType.LIGHT_LEAK,
                        intensity = 55,
                        lightLeakPosition = LightLeakPosition.LEFT
                    ),
                    ActiveEffect(EditorEffectType.WARM_FADE, intensity = 50),
                    ActiveEffect(EditorEffectType.FILM_GRAIN, intensity = 40),
                    ActiveEffect(EditorEffectType.VIGNETTE, intensity = 35)
                )
            )
        ),
        EditorPreset(
            id = "${BUILTIN_PREFIX}faded_polaroid",
            name = "Faded Polaroid",
            state = EditorState(
                cameraStyleId = "fuji_f31fd",
                cameraStyleIntensity = 60,
                cameraStyleEnabled = true,
                effects = listOf(
                    ActiveEffect(EditorEffectType.SOFT_GLOW, intensity = 40),
                    ActiveEffect(EditorEffectType.FADED_PRINT, intensity = 60),
                    ActiveEffect(EditorEffectType.OLD_BORDER, intensity = 55)
                )
            )
        ),
        EditorPreset(
            id = "${BUILTIN_PREFIX}lofi_digicam",
            name = "Lo-Fi Digicam",
            state = EditorState(
                cameraStyleId = "olympus_c750",
                cameraStyleIntensity = 75,
                cameraStyleEnabled = true,
                effects = listOf(
                    ActiveEffect(EditorEffectType.LOW_RES, intensity = 45),
                    ActiveEffect(EditorEffectType.JPEG_CRUNCH, intensity = 55),
                    ActiveEffect(EditorEffectType.COLOUR_FRINGING, intensity = 40),
                    ActiveEffect(EditorEffectType.DATE_STAMP, intensity = 75)
                )
            )
        ),
        EditorPreset(
            id = "${BUILTIN_PREFIX}noir_street",
            name = "Noir Street",
            state = EditorState(
                cameraStyleId = "canon_g2",
                cameraStyleIntensity = 50,
                cameraStyleEnabled = true,
                effects = listOf(
                    ActiveEffect(EditorEffectType.BLACK_AND_WHITE, intensity = 100),
                    ActiveEffect(EditorEffectType.FILM_GRAIN, intensity = 55),
                    ActiveEffect(EditorEffectType.VIGNETTE, intensity = 50)
                )
            )
        )
    )

    fun isBuiltIn(preset: EditorPreset): Boolean = preset.id.startsWith(BUILTIN_PREFIX)

    fun loadAll(context: Context): List<EditorPreset> {
        return loadUserPresets(context) + builtInPresets
    }

    private fun loadUserPresets(context: Context): List<EditorPreset> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PRESETS_JSON, null) ?: return emptyList()
        val result = mutableListOf<EditorPreset>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { UUID.randomUUID().toString() }
                val name = obj.optString("name").ifBlank { "Preset" }
                val stateObj = obj.optJSONObject("state") ?: JSONObject()

                val styleId = stateObj.optString("cameraStyleId").ifBlank { null }
                val styleIntensity = stateObj.optInt("cameraStyleIntensity", 40).coerceIn(0, 100)
                val styleEnabled = stateObj.optBoolean("cameraStyleEnabled", true)

                val effectsArr = stateObj.optJSONArray("effects") ?: JSONArray()
                val effects = mutableListOf<ActiveEffect>()
                for (j in 0 until effectsArr.length()) {
                    val eObj = effectsArr.optJSONObject(j) ?: continue
                    val type = EditorEffectType.fromId(eObj.optString("typeId")) ?: continue
                    val intensity = eObj.optInt("intensity", type.defaultIntensity).coerceIn(0, 100)
                    val enabled = eObj.optBoolean("enabled", true)
                    val leakPos = LightLeakPosition.fromId(eObj.optString("lightLeakPosition"))
                    effects.add(
                        ActiveEffect(
                            type = type,
                            intensity = intensity,
                            enabled = enabled,
                            lightLeakPosition = leakPos
                        )
                    )
                }

                result.add(
                    EditorPreset(
                        id = id,
                        name = name,
                        state = EditorState(
                            cameraStyleId = styleId,
                            cameraStyleIntensity = styleIntensity,
                            cameraStyleEnabled = styleEnabled,
                            effects = effects                        )
                    )
                )
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return result
    }

    fun savePreset(context: Context, name: String, state: EditorState): EditorPreset {
        val trimmed = name.trim().ifBlank { "Untitled" }
        val preset = EditorPreset(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            state = state
        )
        val updated = listOf(preset) + loadUserPresets(context)
        persist(context, updated)
        return preset
    }

    fun deletePreset(context: Context, presetId: String) {
        if (presetId.startsWith(BUILTIN_PREFIX)) return
        val updated = loadUserPresets(context).filterNot { it.id == presetId }
        persist(context, updated)
    }

    private fun persist(context: Context, presets: List<EditorPreset>) {
        val arr = JSONArray()
        for (preset in presets) {
            val stateObj = JSONObject().apply {
                put("cameraStyleId", preset.state.cameraStyleId ?: "")
                put("cameraStyleIntensity", preset.state.cameraStyleIntensity)
                put("cameraStyleEnabled", preset.state.cameraStyleEnabled)
                val effectsArr = JSONArray()
                for (effect in preset.state.effects) {
                    effectsArr.put(
                        JSONObject().apply {
                            put("typeId", effect.type.id)
                            put("intensity", effect.intensity)
                            put("enabled", effect.enabled)
                            put("lightLeakPosition", effect.lightLeakPosition.id)
                        }
                    )
                }
                put("effects", effectsArr)
            }
            arr.put(
                JSONObject().apply {
                    put("id", preset.id)
                    put("name", preset.name)
                    put("state", stateObj)
                }
            )
        }

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PRESETS_JSON, arr.toString())
            .apply()
    }
}
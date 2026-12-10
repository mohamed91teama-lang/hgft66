package com.teama.laserguide

import android.content.Context
import org.json.JSONObject
import java.io.File

data class LaserSettings(
    var sMin: Int = 170,
    var minArea: Int = 20,
    var aspectMin: Double = 0.45,
    var filterShape: Boolean = true,
    var roiRadius: Int = 330,
    var centerTol: Int = 5,
    var centerX: Int = 480,
    var centerY: Int = 360,
    var useWhiteCore: Boolean = true,
    var whiteMin: Int = 200,
    var whiteSMax: Int = 60,
    var haloRMin: Int = 6,
    var haloRMax: Int = 40,
    var haloCoverage: Int = 70,
    var lang: String = "en"
)

object SettingsManager {
    private const val FILE_NAME = "laser_settings.json"

    fun load(context: Context): LaserSettings {
        val s = LaserSettings()
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return s
        return try {
            val d = JSONObject(file.readText(Charsets.UTF_8))
            s.sMin = d.optInt("s_min", s.sMin)
            s.minArea = d.optInt("min_area", s.minArea)
            s.aspectMin = d.optDouble("aspect_min", s.aspectMin)
            s.filterShape = d.optBoolean("filter_shape", s.filterShape)
            s.roiRadius = d.optInt("roi_radius", s.roiRadius)
            s.centerTol = d.optInt("center_tol", s.centerTol)
            s.centerX = d.optInt("center_x", s.centerX)
            s.centerY = d.optInt("center_y", s.centerY)
            s.useWhiteCore = d.optBoolean("use_white_core", s.useWhiteCore)
            s.whiteMin = d.optInt("white_min", s.whiteMin)
            s.whiteSMax = d.optInt("white_s_max", s.whiteSMax)
            s.haloRMin = d.optInt("halo_r_min", s.haloRMin)
            s.haloRMax = d.optInt("halo_r_max", s.haloRMax)
            s.haloCoverage = d.optInt("halo_coverage", s.haloCoverage)
            val lg = d.optString("lang", s.lang)
            if (lg == "ar" || lg == "en") s.lang = lg
            s
        } catch (_: Exception) {
            s
        }
    }

    fun save(context: Context, s: LaserSettings): Boolean {
        return try {
            val d = JSONObject().apply {
                put("s_min", s.sMin)
                put("min_area", s.minArea)
                put("aspect_min", s.aspectMin)
                put("filter_shape", s.filterShape)
                put("roi_radius", s.roiRadius)
                put("center_tol", s.centerTol)
                put("center_x", s.centerX)
                put("center_y", s.centerY)
                put("use_white_core", s.useWhiteCore)
                put("white_min", s.whiteMin)
                put("white_s_max", s.whiteSMax)
                put("halo_r_min", s.haloRMin)
                put("halo_r_max", s.haloRMax)
                put("halo_coverage", s.haloCoverage)
                put("lang", s.lang)
            }
            File(context.filesDir, FILE_NAME).writeText(d.toString(2), Charsets.UTF_8)
            true
        } catch (_: Exception) {
            false
        }
    }
}

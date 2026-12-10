package com.teama.laserguide

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object SerialSystem {
    private const val SECRET_KEY = "xK9mP2vL7nQ4wR8tY3uJ6aB1cD5eF0gH_laser_2025_secret"

    @SuppressLint("HardwareIds")
    fun getHwid(context: Context): String {
        val androidId = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ANDROID_ID
        ) ?: "unknown_android_id"
        val raw = "android:$androidId"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    fun generateSerial(hwid: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(SECRET_KEY.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal(hwid.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02X".format(it) }.take(20)
        return hex.chunked(4).joinToString("-")
    }

    fun verifySerial(context: Context, serial: String?): Boolean {
        val clean = (serial ?: "").replace("-", "").replace(" ", "").uppercase()
        if (clean.length != 20) return false
        val expected = generateSerial(getHwid(context)).replace("-", "")
        return MessageDigest.isEqual(
            clean.toByteArray(Charsets.UTF_8),
            expected.toByteArray(Charsets.UTF_8)
        )
    }

    private fun licenseFile(context: Context): File =
        File(context.filesDir, "license.json")

    fun saveSerial(context: Context, serial: String) {
        val obj = JSONObject().apply {
            put("serial", serial)
            put("hwid", getHwid(context))
        }
        licenseFile(context).writeText(obj.toString(2), Charsets.UTF_8)
    }

    fun checkStartup(context: Context): Boolean {
        val file = licenseFile(context)
        if (!file.exists()) return false
        return try {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            verifySerial(context, obj.optString("serial", ""))
        } catch (_: Exception) {
            false
        }
    }
}

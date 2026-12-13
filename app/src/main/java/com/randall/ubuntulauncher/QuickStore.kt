package com.randall.ubuntulauncher

import android.content.Context
import org.json.JSONArray

// Guarda la lista de accesos rápidos (y su orden) en formato JSON
class QuickStore(context: Context) {

    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    // Devuelve null si nunca se guardó nada (primera vez)
    fun load(): List<String>? {
        val raw = prefs.getString(KEY, null) ?: return null
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<String>()
            for (i in 0 until arr.length()) list.add(arr.getString(i))
            list.distinct()
        } catch (e: Exception) {
            null
        }
    }

    fun save(keys: List<String>) {
        val arr = JSONArray()
        keys.forEach { arr.put(it) }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    companion object {
        private const val KEY = "quick_json"

        // Apps por defecto: para cada una se prueban varios nombres de paquete
        private val DEFAULT_GROUPS = listOf(
            listOf("com.whatsapp", "com.whatsapp.w4b"),
            listOf("com.google.android.gm"),
            listOf("com.samsung.android.messaging", "com.google.android.apps.messaging"),
            listOf(
                "com.samsung.android.dialer", "com.google.android.dialer",
                "com.android.dialer", "com.android.contacts"
            ),
            listOf(
                "com.sec.android.app.camera", "com.google.android.GoogleCamera",
                "com.android.camera", "com.android.camera2"
            ),
            listOf("com.android.chrome")
        )

        // WhatsApp, Gmail, Mensajes, Teléfono, Cámara y Chrome (los que estén instalados)
        fun defaults(apps: List<AppItem>): List<String> {
            return DEFAULT_GROUPS.mapNotNull { candidates ->
                candidates.firstNotNullOfOrNull { pkg ->
                    apps.firstOrNull {
                        it.shortcutId == null && it.webUrl == null && it.packageName == pkg
                    }?.key
                }
            }
        }
    }
}
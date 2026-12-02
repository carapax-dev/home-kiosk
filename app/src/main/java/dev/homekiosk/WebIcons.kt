package dev.homekiosk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import androidx.annotation.WorkerThread
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

/**
 * Icono de una web para su mosaico y su acceso directo. Se busca como lo haría
 * un navegador: iconos del manifiesto, `apple-touch-icon`, `<link rel="icon">`
 * y por último `/favicon.ico`. Se guarda en PNG en los ficheros de la app.
 */
object WebIcons {

    private const val TAG = "HomeKiosk"
    private const val MAX_PX = 192
    private const val MAX_HTML = 256 * 1024

    fun file(context: Context, url: String) = File(context.filesDir, "web_${abs(url.hashCode())}.png")

    fun cached(context: Context, url: String): Bitmap? =
        file(context, url).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

    /** Descarga y guarda el icono. Devuelve null si la web no tiene uno usable. */
    @WorkerThread
    fun fetch(context: Context, url: String): Bitmap? {
        val base = try { URL(url) } catch (e: IOException) { return null }
        val html = try { readText(base, MAX_HTML) } catch (e: IOException) { "" }

        val candidates = mutableListOf<URL>()
        linkHref(html, "manifest")?.let { href ->
            try { candidates += manifestIcons(URL(base, href)) } catch (e: Exception) { /* sin manifiesto */ }
        }
        linkHref(html, "apple-touch-icon")?.let { candidates += URL(base, it) }
        candidates += URL(base, "/apple-touch-icon.png")
        linkHrefs(html, "icon").filterNot { it.endsWith(".svg") }.forEach { candidates += URL(base, it) }
        candidates += URL(base, "/favicon.ico")

        for (candidate in candidates.distinct()) {
            val bitmap = try { readBitmap(candidate) } catch (e: IOException) { null } ?: continue
            if (bitmap.width < 32) continue
            val scaled = onTile(bitmap)
            try {
                file(context, url).outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } catch (e: IOException) {
                Log.w(TAG, "No se pudo guardar el icono de $url", e)
            }
            return scaled
        }
        return null
    }

    /**
     * Icono cuadrado de [MAX_PX]. Si el original tiene las esquinas
     * transparentes (pensado para fondo claro), va sobre un cuadrado blanco
     * redondeado, como los iconos de las apps; si no, solo se escala.
     */
    private fun onTile(source: Bitmap): Bitmap {
        val transparent = source.hasAlpha() && Color.alpha(source.getPixel(0, 0)) < 128 &&
            Color.alpha(source.getPixel(source.width - 1, source.height - 1)) < 128
        if (!transparent) return Bitmap.createScaledBitmap(source, MAX_PX, MAX_PX, true)

        val out = Bitmap.createBitmap(MAX_PX, MAX_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val radius = MAX_PX * 0.22f
        canvas.drawRoundRect(
            RectF(0f, 0f, MAX_PX.toFloat(), MAX_PX.toFloat()), radius, radius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE },
        )
        val inset = (MAX_PX * 0.16f).toInt()
        canvas.drawBitmap(
            source, null, Rect(inset, inset, MAX_PX - inset, MAX_PX - inset),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )
        return out
    }

    /** Iconos del manifiesto, los de propósito «any» primero y de mayor a menor. */
    private fun manifestIcons(manifest: URL): List<URL> {
        val icons = JSONObject(readText(manifest, MAX_HTML)).optJSONArray("icons") ?: return emptyList()
        return (0 until icons.length()).map { icons.getJSONObject(it) }
            .filterNot { it.optString("src").endsWith(".svg") }
            .sortedWith(
                compareBy<JSONObject> { if (it.optString("purpose", "any").contains("any")) 0 else 1 }
                    .thenByDescending { it.optString("sizes").substringBefore('x').toIntOrNull() ?: 0 },
            )
            .map { URL(manifest, it.optString("src")) }
    }

    private fun linkHref(html: String, rel: String) = linkHrefs(html, rel).firstOrNull()

    private fun linkHrefs(html: String, rel: String): List<String> =
        Regex("<link[^>]*>", RegexOption.IGNORE_CASE).findAll(html).map { it.value }
            .filter { Regex("""rel\s*=\s*["'][^"']*\b$rel\b""", RegexOption.IGNORE_CASE).containsMatchIn(it) }
            .mapNotNull { Regex("""href\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
            .filterNot { it.startsWith("data:") }
            .toList()

    private fun open(url: URL): HttpURLConnection = (url.openConnection() as HttpURLConnection).apply {
        connectTimeout = 6_000
        readTimeout = 6_000
        instanceFollowRedirects = true
        if (responseCode != 200) {
            disconnect()
            throw IOException("HTTP $responseCode en $url")
        }
    }

    private fun readText(url: URL, limit: Int): String {
        val conn = open(url)
        try {
            val bytes = conn.inputStream.use { input ->
                val buffer = ByteArray(limit)
                var total = 0
                while (total < limit) {
                    val n = input.read(buffer, total, limit - total)
                    if (n < 0) break
                    total += n
                }
                buffer.copyOf(total)
            }
            return String(bytes)
        } finally {
            conn.disconnect()
        }
    }

    private fun readBitmap(url: URL): Bitmap? {
        val conn = open(url)
        try {
            return conn.inputStream.use { BitmapFactory.decodeStream(it) }
        } finally {
            conn.disconnect()
        }
    }
}

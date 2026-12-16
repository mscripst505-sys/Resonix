package com.felipe.resonix

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Una canción ya separada: dónde quedaron la voz y la pista */
data class Separacion(val titulo: String, val voz: String, val pista: String, val fecha: Long, val segundos: Int)

/** Lista de separaciones y guardado de los archivos en Música/Resonix */
object Biblioteca {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("resonix", Context.MODE_PRIVATE)

    fun lista(ctx: Context): List<Separacion> = try {
        val a = JSONArray(prefs(ctx).getString("separaciones", "[]"))
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Separacion(o.getString("t"), o.getString("v"), o.getString("p"), o.getLong("f"), o.optInt("s"))
        }
    } catch (e: Exception) { emptyList() }

    private fun guardarLista(ctx: Context, l: List<Separacion>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("t", it.titulo).put("v", it.voz).put("p", it.pista).put("f", it.fecha).put("s", it.segundos)) }
        prefs(ctx).edit().putString("separaciones", a.toString()).apply()
    }

    @Synchronized fun agregar(ctx: Context, s: Separacion) = guardarLista(ctx, listOf(s) + lista(ctx))

    @Synchronized fun quitar(ctx: Context, s: Separacion, borrarArchivos: Boolean) {
        if (borrarArchivos) listOf(s.voz, s.pista).forEach { borrar(ctx, Uri.parse(it)) }
        guardarLista(ctx, lista(ctx).filter { it != s })
    }

    private fun borrar(ctx: Context, uri: Uri) {
        try {
            if (uri.scheme == "file") File(uri.path!!).delete() else ctx.contentResolver.delete(uri, null, null)
        } catch (_: Exception) { }
    }

    /** Copia un .m4a terminado a Música/Resonix y devuelve su dirección */
    fun publicar(ctx: Context, archivo: File, nombre: String): Uri {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, nombre)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Resonix")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val cr = ctx.contentResolver
            val uri = cr.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v) ?: error("No se pudo crear el archivo en Música")
            cr.openOutputStream(uri)!!.use { out -> archivo.inputStream().use { it.copyTo(out) } }
            v.clear(); v.put(MediaStore.Audio.Media.IS_PENDING, 0)
            cr.update(uri, v, null, null)
            archivo.delete()
            return uri
        }
        // Android 8 y 9: se queda en la carpeta de la app (Android/data/com.felipe.resonix/files/Music)
        val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "Resonix").apply { mkdirs() }
        val destino = File(dir, nombre)
        archivo.copyTo(destino, overwrite = true)
        archivo.delete()
        return Uri.fromFile(destino)
    }

    /** "Mi canción.mp3" → "Mi canción", sin caracteres que dan problemas en nombres de archivo */
    fun limpiarTitulo(nombre: String): String =
        nombre.substringBeforeLast('.').replace(Regex("[\\\\/:*?\"<>|#&']"), " ").replace(Regex("\\s+"), " ").trim().take(80).ifBlank { "Canción" }
}

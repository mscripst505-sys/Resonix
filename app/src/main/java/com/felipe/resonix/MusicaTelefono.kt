package com.felipe.resonix

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.text.Normalizer

/** Una canción guardada en el teléfono (de cualquier carpeta) */
data class Cancion(val uri: Uri, val titulo: String, val artista: String, val ms: Long) {
    /** Para buscar sin importar acentos ni mayúsculas */
    val clave = normal("$titulo $artista")

    companion object {
        fun normal(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
    }
}

/** Lee la música del teléfono con el permiso de "Música y audio" */
object MusicaTelefono {
    val permiso: String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    fun tienePermiso(ctx: Context) = ContextCompat.checkSelfPermission(ctx, permiso) == PackageManager.PERMISSION_GRANTED

    /** Todas las canciones, las más recientes primero (sin notas de voz ni la carpeta de Resonix) */
    fun listar(ctx: Context): List<Cancion> {
        if (!tienePermiso(ctx)) return emptyList()
        val coleccion = if (Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val col = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.DISPLAY_NAME
        )
        var filtro = "(${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DURATION} >= 60000)" +
            " AND ${MediaStore.Audio.Media.DURATION} >= 5000"
        if (Build.VERSION.SDK_INT >= 29) filtro += " AND ${MediaStore.Audio.Media.RELATIVE_PATH} NOT LIKE '%Resonix%'"
        val lista = mutableListOf<Cancion>()
        try {
            ctx.contentResolver.query(coleccion, col, filtro, null, "${MediaStore.Audio.Media.DATE_ADDED} DESC")?.use { c ->
                val iId = c.getColumnIndexOrThrow(col[0]); val iT = c.getColumnIndexOrThrow(col[1])
                val iA = c.getColumnIndexOrThrow(col[2]); val iD = c.getColumnIndexOrThrow(col[3])
                val iN = c.getColumnIndexOrThrow(col[4])
                while (c.moveToNext()) {
                    val titulo = c.getString(iT)?.takeIf { it.isNotBlank() } ?: c.getString(iN)?.substringBeforeLast('.') ?: "Sin título"
                    val artista = c.getString(iA)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: ""
                    lista += Cancion(ContentUris.withAppendedId(coleccion, c.getLong(iId)), titulo, artista, c.getLong(iD))
                }
            }
        } catch (_: Exception) { }
        return lista
    }
}

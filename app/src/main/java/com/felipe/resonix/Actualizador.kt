package com.felipe.resonix

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Una versión de Resonix publicada en GitHub */
data class VersionNueva(val nombre: String, val notas: String, val apkUrl: String, val bytes: Long)

/**
 * Busca, descarga e instala versiones nuevas de Resonix desde las publicaciones de GitHub.
 * Como todas las versiones están firmadas con la misma clave, se instalan encima sin borrar nada.
 */
object Actualizador {

    private const val API = "https://api.github.com/repos/mscripst505-sys/Resonix/releases/latest"
    const val ACCION_ESTADO = "com.felipe.resonix.ESTADO_ACTUALIZACION"

    /** ¿"remota" es más nueva que "local"? Compara número por número: 5.10 > 5.9, 5.5 > 5.4.6 */
    fun esMasNueva(remota: String, local: String): Boolean {
        fun partes(v: String) = v.trim().removePrefix("v").split('.', '-', ' ')
            .map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val r = partes(remota)
        val l = partes(local)
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /** Las notas pueden traer las dos versiones separadas por <!-- en -->: español arriba, inglés abajo */
    fun notasEnIdioma(md: String, ingles: Boolean): String {
        // La tabla de verificación (SHA-256) es para la página de GitHub, no para la ventana de la app
        val partes = md.substringBefore("<!-- verificacion -->").split("<!-- en -->", limit = 2)
        return if (partes.size < 2) md else if (ingles) partes[1] else partes[0]
    }

    /** Quita el formato de Markdown de las notas para mostrarlas en una ventana */
    fun limpiarNotas(md: String, maximo: Int = 700): String {
        val limpio = md.lines()
            .filterNot { it.trimStart().startsWith("#") }
            .filterNot { it.contains("**Instalar:**") || it.contains("**Install:**") }
            .filterNot { it.trimStart().startsWith("|") || it.contains("SHA-256") }
            .joinToString("\n") { linea ->
                linea.replace("**", "").replace("*", "")
                    .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
                    .replace(Regex("^\\s*-\\s+"), "• ")
            }
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
        return if (limpio.length > maximo) limpio.take(maximo - 1).trimEnd() + "…" else limpio
    }

    /** Esta app publica un solo APK que sirve en cualquier celular */
    fun nombreApk(abis: Array<String>): String? = "Resonix.apk"

    /** Consulta la última versión publicada. Devuelve null si no hay internet o no hay APK para este celular */
    fun buscar(): VersionNueva? = try {
        val con = (URL(API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        val json = con.inputStream.bufferedReader().use { it.readText() }
        con.disconnect()
        val o = JSONObject(json)
        val buscado = nombreApk(Build.SUPPORTED_ABIS)
        val assets = o.optJSONArray("assets")
        var url = ""
        var bytes = 0L
        if (assets != null && buscado != null) {
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name") == buscado) {
                    url = a.optString("browser_download_url")
                    bytes = a.optLong("size")
                }
            }
        }
        if (url.isEmpty()) null
        else VersionNueva(o.optString("tag_name").removePrefix("v"), o.optString("body"), url, bytes)
    } catch (e: Exception) {
        null
    }

    /** Descarga el APK a la memoria interna, avisando el porcentaje */
    fun descargar(ctx: Context, v: VersionNueva, cancelado: () -> Boolean, progreso: (Int) -> Unit): File? {
        val destino = File(ctx.cacheDir, "actualizacion.apk")
        return try {
            val con = (URL(v.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            val total = con.contentLengthLong.takeIf { it > 0 } ?: v.bytes
            con.inputStream.use { entrada ->
                destino.outputStream().use { salida ->
                    val buf = ByteArray(64 * 1024)
                    var leidos = 0L
                    var ultimo = -1
                    while (true) {
                        if (cancelado()) { con.disconnect(); destino.delete(); return null }
                        val n = entrada.read(buf)
                        if (n < 0) break
                        salida.write(buf, 0, n)
                        leidos += n
                        if (total > 0) {
                            val p = (leidos * 100 / total).toInt()
                            if (p != ultimo) { ultimo = p; progreso(p) }
                        }
                    }
                }
            }
            con.disconnect()
            destino
        } catch (e: Exception) {
            destino.delete()
            null
        }
    }

    /** Entrega el APK al instalador de Android. Android cierra Resonix al terminar */
    fun instalar(ctx: Context, apk: File) {
        val instalador = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            setSize(apk.length())
            // Android 12+: si Resonix ya se instaló a sí misma antes, puede actualizarse sin preguntar
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = instalador.createSession(params)
        instalador.openSession(id).use { sesion ->
            sesion.openWrite("neonfox.apk", 0, apk.length()).use { salida ->
                apk.inputStream().use { it.copyTo(salida) }
                sesion.fsync(salida)
            }
            val intent = Intent(ctx, ReceptorInstalacion::class.java).setAction(ACCION_ESTADO)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            sesion.commit(PendingIntent.getBroadcast(ctx, id, intent, flags).intentSender)
        }
    }
}

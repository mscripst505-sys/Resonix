package com.felipe.resonix

import android.content.Context
import android.media.MediaPlayer
import android.media.audiofx.DynamicsProcessing
import android.net.Uri
import android.os.Build
import android.util.Log
import java.io.File
import kotlin.math.log10

/**
 * Prueba automática para el teléfono virtual de GitHub (se activa con "--ez autoprueba true").
 * Separa una mezcla de prueba cuya voz conocemos y mide qué tan bien quedó (SDR en dB).
 * Al usuario normal nunca le aparece.
 */
object Autoprueba {
    private const val TAG = "Resonix"

    fun correr(ctx: Context) {
        val app = ctx.applicationContext
        Thread {
            try {
                probarEcualizador(app)
                probarSeparacion(app)
                Log.i(TAG, "AUTOPRUEBA_OK")
            } catch (e: Throwable) {
                Log.e(TAG, "AUTOPRUEBA_ERROR", e)
            }
        }.start()
    }

    /**
     * Crea vacíos los archivos de prueba en la carpeta de la app, para que la prueba
     * pueda escribirles encima desde fuera (Android no deja a la app leer archivos que creó otro).
     */
    fun preparar(ctx: Context) {
        val dir = File(ctx.getExternalFilesDir(null), "prueba").apply { mkdirs() }
        dir.setReadable(true, false); dir.setWritable(true, false); dir.setExecutable(true, false)
        for (n in listOf("mezcla.wav", "ref_voz.wav", "ref_musica.wav")) {
            val f = File(dir, n)
            f.delete(); f.createNewFile()
            f.setReadable(true, false); f.setWritable(true, false)
        }
        Log.i(TAG, "PREPARADO ${dir.absolutePath}")
    }

    private fun probarEcualizador(ctx: Context) {
        val mp = MediaPlayer()
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                for (s in listOf(0, mp.audioSessionId)) {
                    try {
                        val cfg = DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                            true, 5, false, 0, false, 0, true).build()
                        DynamicsProcessing(0, s, cfg).release()
                        Log.i(TAG, "EQ sesion $s: OK")
                    } catch (e: Exception) {
                        Log.i(TAG, "EQ sesion $s: no disponible (${e.javaClass.simpleName}: ${e.message})")
                    }
                }
            }
        } finally { mp.release() }
    }

    private fun probarSeparacion(ctx: Context) {
        val dir = File(ctx.getExternalFilesDir(null), "prueba").apply { mkdirs() }
        val mezcla = File(dir, "mezcla.wav")
        Log.i(TAG, "Buscando la mezcla de prueba en ${mezcla.absolutePath}")
        if (!mezcla.exists() || mezcla.length() < 1000) { Log.i(TAG, "SIN_MEZCLA (existe=${mezcla.exists()}, bytes=${mezcla.length()})"); return }

        val t0 = System.currentTimeMillis()
        var pcm = Audio.decodificar(ctx, Uri.fromFile(mezcla))
        Log.i(TAG, "Decodificada: ${pcm.frames} cuadros a ${pcm.frecuencia} Hz")
        if (pcm.frecuencia != Separador.FRECUENCIA)
            pcm = Pcm(Remuestreo.estereo(pcm.muestras, pcm.frecuencia, Separador.FRECUENCIA), Separador.FRECUENCIA)

        val voz = Juntar(); val pista = Juntar()
        val t1 = System.currentTimeMillis()
        Separador(ctx).use { it.separar(pcm, { v -> voz.add(v) }, { p -> pista.add(p) }) }
        val ms = System.currentTimeMillis() - t1
        Log.i(TAG, "Separación: ${ms} ms para ${"%.1f".format(pcm.segundos)} s de audio")

        fun ref(nombre: String) = File(dir, nombre).takeIf { it.exists() }?.let { Audio.decodificar(ctx, Uri.fromFile(it)).muestras }
        ref("ref_voz.wav")?.let { Log.i(TAG, "SDR_VOZ=${"%.2f".format(sdr(it, voz.array()))}") }
        ref("ref_musica.wav")?.let { Log.i(TAG, "SDR_PISTA=${"%.2f".format(sdr(it, pista.array()))}") }
        Log.i(TAG, "SDR_SIN_SEPARAR=${"%.2f".format(sdr(ref("ref_voz.wav") ?: ShortArray(0), pcm.muestras))}")

        // Codificar a M4A y volver a leerlo
        val m4a = File(dir, "voz.m4a")
        Audio.CodificadorAac(m4a, Separador.FRECUENCIA).apply { escribir(voz.array()); terminar() }
        val dur = Audio.duracion(ctx, Uri.fromFile(m4a))
        Log.i(TAG, "M4A: ${m4a.length() / 1024} KB, ${"%.2f".format(dur)} s")
        Log.i(TAG, "Total: ${System.currentTimeMillis() - t0} ms")

        // Ahora el camino real: el servicio con su notificación y la lista de canciones
        SeparadorService.iniciar(ctx, Uri.fromFile(mezcla))
    }

    private fun sdr(ref: ShortArray, est: ShortArray): Double {
        val n = minOf(ref.size, est.size)
        if (n == 0) return Double.NaN
        var s = 0.0; var e = 0.0
        for (i in 0 until n) { val r = ref[i].toDouble(); val d = r - est[i]; s += r * r; e += d * d }
        return 10 * log10(s / (e + 1e-9))
    }

    private class Juntar {
        private var a = ShortArray(1 shl 16); private var n = 0
        fun add(b: ShortArray) {
            if (n + b.size > a.size) a = a.copyOf(maxOf(a.size * 2, n + b.size))
            System.arraycopy(b, 0, a, n, b.size); n += b.size
        }
        fun array() = a.copyOf(n)
    }
}

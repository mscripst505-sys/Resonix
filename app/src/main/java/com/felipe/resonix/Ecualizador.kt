package com.felipe.resonix

import android.content.Context
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build
import android.util.Log
import kotlin.math.abs
import kotlin.math.ln

/** Una banda del ecualizador: nombre, frecuencia que se muestra y límite superior de la banda */
data class Banda(val nombre: String, val etiqueta: String, val centro: Float, val corte: Float)

data class Estilo(val clave: String, val nombre: String, val ganancias: FloatArray)

/**
 * Ecualizador de 5 bandas. Se aplica a:
 *  - la "sesión global" (0), que en muchos teléfonos afecta a todo lo que suena;
 *  - las sesiones que anuncian las apps de música (Spotify y otras lo hacen);
 *  - lo que reproduce Resonix (voz y pista del karaoke).
 */
object Ecualizador {
    const val MIN_DB = -12f
    const val MAX_DB = 12f

    val bandas = listOf(
        Banda("Graves", "60 Hz", 60f, 150f),
        Banda("Bajos", "230 Hz", 230f, 500f),
        Banda("Medios", "910 Hz", 910f, 2000f),
        Banda("Voces", "3.6 kHz", 3600f, 7000f),
        Banda("Agudos", "14 kHz", 14000f, 20000f)
    )

    val estilos = listOf(
        Estilo("normal", "Normal", floatArrayOf(0f, 0f, 0f, 0f, 0f)),
        Estilo("bajos", "Más bajos", floatArrayOf(6f, 4f, 0f, 0f, 0f)),
        Estilo("bajos_extremos", "Bajos extremos", floatArrayOf(10f, 7f, 1f, 0f, 0f)),
        Estilo("voces", "Voces claras", floatArrayOf(-2f, -1f, 3f, 4f, 1f)),
        Estilo("agudos", "Agudos brillantes", floatArrayOf(0f, 0f, 0f, 3f, 6f)),
        Estilo("pop", "Pop", floatArrayOf(-1f, 2f, 4f, 2f, -1f)),
        Estilo("rock", "Rock", floatArrayOf(5f, 2f, -2f, 3f, 5f)),
        Estilo("electronica", "Electrónica", floatArrayOf(6f, 3f, 0f, 2f, 4f)),
        Estilo("reggaeton", "Reggaetón", floatArrayOf(7f, 5f, -1f, 1f, 2f))
    )

    // ---- Estado guardado ----
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("resonix", Context.MODE_PRIVATE)

    fun activo(ctx: Context) = prefs(ctx).getBoolean("eqActivo", false)
    fun ponerActivo(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("eqActivo", v).apply()

    fun ganancias(ctx: Context): FloatArray {
        val p = prefs(ctx)
        return FloatArray(bandas.size) { p.getFloat("eqBanda$it", 0f) }
    }

    fun estilo(ctx: Context): String = prefs(ctx).getString("eqEstilo", "normal") ?: "normal"

    fun guardar(ctx: Context, g: FloatArray, estilo: String) {
        val e = prefs(ctx).edit()
        g.forEachIndexed { i, v -> e.putFloat("eqBanda$i", v.coerceIn(MIN_DB, MAX_DB)) }
        e.putString("eqEstilo", estilo).apply()
        aplicarATodas(g)
    }

    fun nombreEstilo(ctx: Context) = estilos.firstOrNull { it.clave == estilo(ctx) }?.nombre ?: "Personalizado"

    /** Si las ganancias coinciden con un estilo, su clave; si no, "personal" */
    fun estiloDe(g: FloatArray) = estilos.firstOrNull { e -> e.ganancias.indices.all { abs(e.ganancias[it] - g[it]) < 0.01f } }?.clave ?: "personal"

    // ---- Efectos de audio activos ----
    private class Efecto(val efecto: AudioEffect, val app: String)

    private val efectos = linkedMapOf<Int, Efecto>()
    var globalFunciona: Boolean? = null
        private set
    var alCambiar: (() -> Unit)? = null

    @Synchronized fun appsConectadas(): List<String> = efectos.filterKeys { it != 0 }.values.map { it.app }.distinct()

    @Synchronized fun conectar(ctx: Context, sesion: Int, app: String) {
        if (efectos.containsKey(sesion)) return
        val e = crear(sesion)
        if (sesion == 0) globalFunciona = e != null
        if (e != null) {
            efectos[sesion] = Efecto(e, app)
            aplicar(e, ganancias(ctx))
        }
        alCambiar?.invoke()
    }

    @Synchronized fun desconectar(sesion: Int) {
        efectos.remove(sesion)?.let { try { it.efecto.release() } catch (_: Exception) { } }
        alCambiar?.invoke()
    }

    @Synchronized fun desconectarTodo() {
        efectos.values.forEach { try { it.efecto.release() } catch (_: Exception) { } }
        efectos.clear()
        globalFunciona = null
        alCambiar?.invoke()
    }

    @Synchronized private fun aplicarATodas(g: FloatArray) {
        efectos.values.forEach { aplicar(it.efecto, g) }
    }

    private fun crear(sesion: Int): AudioEffect? {
        // Android 9+: DynamicsProcessing permite bandas a la medida y un limitador para que no se sature
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                val cfg = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                    true, bandas.size, false, 0, false, 0, true
                ).build()
                return DynamicsProcessing(1000, sesion, cfg).apply { enabled = true }
            } catch (e: Exception) {
                Log.w("Resonix", "DynamicsProcessing no disponible en sesión $sesion: ${e.message}")
            }
        }
        return try {
            Equalizer(1000, sesion).apply { enabled = true }
        } catch (e: Exception) {
            Log.w("Resonix", "Equalizer no disponible en sesión $sesion: ${e.message}")
            null
        }
    }

    private fun aplicar(e: AudioEffect, g: FloatArray) {
        try {
            if (Build.VERSION.SDK_INT >= 28 && e is DynamicsProcessing) {
                bandas.forEachIndexed { i, b ->
                    e.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, b.corte, g[i]))
                }
                // Si se suben bandas, se baja un poco la entrada y el limitador evita que truene
                val maximo = g.maxOrNull()?.coerceAtLeast(0f) ?: 0f
                e.setInputGainAllChannelsTo(-maximo * 0.5f)
                e.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1f, 0f))
            } else if (e is Equalizer) {
                val rango = e.bandLevelRange
                for (b in 0 until e.numberOfBands) {
                    val centro = e.getCenterFreq(b.toShort()) / 1000f
                    val db = interpolar(g, centro)
                    val mb = (db * 100).toInt().coerceIn(rango[0].toInt(), rango[1].toInt())
                    e.setBandLevel(b.toShort(), mb.toShort())
                }
            }
        } catch (ex: Exception) {
            Log.w("Resonix", "No se pudo aplicar el ecualizador: ${ex.message}")
        }
    }

    /** Ganancia en una frecuencia cualquiera, interpolando entre nuestras bandas (escala logarítmica) */
    fun interpolar(g: FloatArray, hz: Float): Float {
        if (hz <= bandas.first().centro) return g.first()
        if (hz >= bandas.last().centro) return g.last()
        for (i in 0 until bandas.size - 1) {
            val a = bandas[i].centro; val b = bandas[i + 1].centro
            if (hz in a..b) {
                val t = (ln(hz) - ln(a)) / (ln(b) - ln(a))
                return g[i] + (g[i + 1] - g[i]) * t
            }
        }
        return 0f
    }

    /** Nombre bonito de una app a partir de su paquete */
    fun nombreApp(ctx: Context, paquete: String?): String {
        if (paquete.isNullOrBlank()) return "Una app"
        return try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(paquete, 0)).toString()
        } catch (e: Exception) {
            when {
                "spotify" in paquete -> "Spotify"
                "youtube.music" in paquete || "apps.youtube.music" in paquete -> "YouTube Music"
                "youtube" in paquete -> "YouTube"
                else -> paquete.substringAfterLast('.')
            }
        }
    }
}

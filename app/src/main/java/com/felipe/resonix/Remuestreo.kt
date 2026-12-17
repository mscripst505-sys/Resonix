package com.felipe.resonix

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/** Cambia la frecuencia de muestreo (por ejemplo 48 000 → 44 100 Hz) con un filtro sinc con ventana */
object Remuestreo {
    private const val LADO = 24

    /** entrada intercalada (izq, der, izq, der…) en estéreo; devuelve también estéreo intercalado */
    fun estereo(entrada: ShortArray, desde: Int, hacia: Int, cancelado: () -> Boolean = { false }): ShortArray {
        if (desde == hacia) return entrada
        val frames = entrada.size / 2
        val salidaFrames = (frames.toLong() * hacia / desde).toInt()
        val salida = ShortArray(salidaFrames * 2)
        val razon = desde.toDouble() / hacia
        // Al bajar la frecuencia, el filtro corta un poco antes para evitar "aliasing"
        val corte = min(1.0, hacia.toDouble() / desde) * 0.95
        for (o in 0 until salidaFrames) {
            if (o % 44_100 == 0 && cancelado()) throw Separador.Cancelado()
            val t = o * razon
            val c = floor(t).toInt()
            var l = 0.0; var r = 0.0; var suma = 0.0
            for (k in c - LADO + 1..c + LADO) {
                if (k < 0 || k >= frames) continue
                val x = t - k
                val w = peso(x, corte)
                l += entrada[2 * k] * w; r += entrada[2 * k + 1] * w; suma += w
            }
            if (suma != 0.0) { l /= suma; r /= suma }
            salida[2 * o] = l.coerceIn(-32768.0, 32767.0).toInt().toShort()
            salida[2 * o + 1] = r.coerceIn(-32768.0, 32767.0).toInt().toShort()
        }
        return salida
    }

    private fun peso(x: Double, corte: Double): Double {
        if (x <= -LADO || x >= LADO) return 0.0
        val s = if (x == 0.0) corte else sin(PI * corte * x) / (PI * x)
        val ventana = 0.5 + 0.5 * cos(PI * x / LADO)   // Hann
        return s * ventana
    }
}

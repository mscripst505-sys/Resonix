package com.felipe.resonix

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * FFT compleja de tamaño potencia de 2, en el lugar (re, im).
 * Truco estéreo: el canal izquierdo va en la parte real y el derecho en la imaginaria;
 * una sola FFT da los dos espectros (ver [separarEstereo]).
 */
class Fft(val n: Int) {
    private val bits = Integer.numberOfTrailingZeros(n)
    private val inv = IntArray(n) { Integer.reverse(it) ushr (32 - bits) }
    private val cosT = DoubleArray(n / 2) { cos(2 * PI * it / n) }
    private val senT = DoubleArray(n / 2) { -sin(2 * PI * it / n) }

    init { require(n > 1 && n and (n - 1) == 0) { "n debe ser potencia de 2" } }

    /** inversa = true calcula la FFT inversa (sin dividir entre n) */
    fun calcular(re: FloatArray, im: FloatArray, inversa: Boolean = false) {
        for (i in 0 until n) {
            val j = inv[i]
            if (j > i) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        val signo = if (inversa) -1.0 else 1.0
        var tam = 2
        while (tam <= n) {
            val mitad = tam / 2
            val paso = n / tam
            var i = 0
            while (i < n) {
                var k = 0
                for (j in i until i + mitad) {
                    val wr = cosT[k]; val wi = senT[k] * signo
                    val l = j + mitad
                    val xr = re[l] * wr - im[l] * wi
                    val xi = re[l] * wi + im[l] * wr
                    re[l] = (re[j] - xr).toFloat(); im[l] = (im[j] - xi).toFloat()
                    re[j] = (re[j] + xr).toFloat(); im[j] = (im[j] + xi).toFloat()
                    k += paso
                }
                i += tam
            }
            tam *= 2
        }
    }

    companion object {
        /**
         * Después de una FFT de z = izq + i·der, recupera los espectros de cada canal
         * para los bins 0..n/2: Izq(k) = (Z(k) + conj Z(n-k))/2, Der(k) = (Z(k) - conj Z(n-k))/(2i)
         */
        fun separarEstereo(
            re: FloatArray, im: FloatArray, bins: Int,
            lRe: FloatArray, lIm: FloatArray, rRe: FloatArray, rIm: FloatArray
        ) {
            val n = re.size
            for (k in 0 until bins) {
                val nk = (n - k) % n
                val ar = re[k]; val ai = im[k]; val br = re[nk]; val bi = -im[nk]
                lRe[k] = (ar + br) / 2f; lIm[k] = (ai + bi) / 2f
                rRe[k] = (ai - bi) / 2f; rIm[k] = (br - ar) / 2f
            }
        }

        /** Arma z = Izq + i·Der con simetría hermitiana, para que la FFT inversa dé izq en re y der en im */
        fun unirEstereo(
            lRe: FloatArray, lIm: FloatArray, rRe: FloatArray, rIm: FloatArray, bins: Int,
            re: FloatArray, im: FloatArray
        ) {
            val n = re.size
            for (k in 0 until bins) {
                // Z(k) = L(k) + i R(k)
                re[k] = lRe[k] - rIm[k]; im[k] = lIm[k] + rRe[k]
            }
            for (k in 1 until n / 2) {
                // Z(n-k) = conj L(k) + i conj R(k)
                re[n - k] = lRe[k] + rIm[k]; im[n - k] = -lIm[k] + rRe[k]
            }
        }
    }
}

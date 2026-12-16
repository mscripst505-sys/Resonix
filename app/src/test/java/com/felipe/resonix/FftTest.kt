package com.felipe.resonix

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class FftTest {
    @Test
    fun idaYVueltaDevuelveLaSenal() {
        val n = 64
        val f = Fft(n)
        val re = FloatArray(n) { sin(it * 0.3f) + 0.5f * cos(it * 1.7f) }
        val im = FloatArray(n) { cos(it * 0.11f) }
        val r0 = re.copyOf(); val i0 = im.copyOf()
        f.calcular(re, im)
        f.calcular(re, im, inversa = true)
        for (i in 0 until n) {
            assertEquals(r0[i], re[i] / n, 1e-4f)
            assertEquals(i0[i], im[i] / n, 1e-4f)
        }
    }

    @Test
    fun estereoCoincideConDftDirecta() {
        val n = 32
        val l = FloatArray(n) { sin(2 * PI * 3 * it / n).toFloat() + 0.2f * it / n }
        val r = FloatArray(n) { cos(2 * PI * 5 * it / n).toFloat() - 0.1f }
        val re = l.copyOf(); val im = r.copyOf()
        Fft(n).calcular(re, im)
        val bins = n / 2 + 1
        val lr = FloatArray(bins); val li = FloatArray(bins); val rr = FloatArray(bins); val ri = FloatArray(bins)
        Fft.separarEstereo(re, im, bins, lr, li, rr, ri)
        for (k in 0 until bins) {
            var a = 0.0; var b = 0.0; var c = 0.0; var d = 0.0
            for (t in 0 until n) {
                val w = -2 * PI * k * t / n
                a += l[t] * cos(w); b += l[t] * sin(w); c += r[t] * cos(w); d += r[t] * sin(w)
            }
            assertEquals(a.toFloat(), lr[k], 1e-3f); assertEquals(b.toFloat(), li[k], 1e-3f)
            assertEquals(c.toFloat(), rr[k], 1e-3f); assertEquals(d.toFloat(), ri[k], 1e-3f)
        }
        // Y de regreso: unir + inversa = señales originales
        val re2 = FloatArray(n); val im2 = FloatArray(n)
        Fft.unirEstereo(lr, li, rr, ri, bins, re2, im2)
        Fft(n).calcular(re2, im2, inversa = true)
        for (t in 0 until n) {
            assertEquals(l[t], re2[t] / n, 1e-4f)
            assertEquals(r[t], im2[t] / n, 1e-4f)
        }
    }
}

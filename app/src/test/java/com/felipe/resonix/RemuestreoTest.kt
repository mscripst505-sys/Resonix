package com.felipe.resonix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class RemuestreoTest {
    @Test
    fun de48000a44100ConservaElTono() {
        val desde = 48_000; val hacia = 44_100; val hz = 440.0
        val frames = desde  // 1 segundo
        val ent = ShortArray(frames * 2) { i -> (10000 * sin(2 * PI * hz * (i / 2) / desde)).toInt().toShort() }
        val sal = Remuestreo.estereo(ent, desde, hacia)
        assertEquals(hacia * 2, sal.size)
        // En medio (lejos de las orillas) debe parecerse a un seno de 440 Hz muestreado a 44.1 kHz
        var maxErr = 0.0
        for (o in 1000 until 40000) {
            val esperado = 10000 * sin(2 * PI * hz * o / hacia)
            maxErr = maxOf(maxErr, abs(sal[2 * o] - esperado))
        }
        assertTrue("error máximo $maxErr", maxErr < 150)
    }

    @Test
    fun mismaFrecuenciaNoCambiaNada() {
        val a = ShortArray(100) { it.toShort() }
        assertTrue(Remuestreo.estereo(a, 44_100, 44_100) === a)
    }
}

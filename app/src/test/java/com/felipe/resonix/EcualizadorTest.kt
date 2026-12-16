package com.felipe.resonix

import org.junit.Assert.assertEquals
import org.junit.Test

class EcualizadorTest {
    @Test
    fun estilosTienenUnaGananciaPorBandaYDentroDelRango() {
        Ecualizador.estilos.forEach { e ->
            assertEquals(e.nombre, Ecualizador.bandas.size, e.ganancias.size)
            e.ganancias.forEach { assert(it in Ecualizador.MIN_DB..Ecualizador.MAX_DB) }
        }
        assertEquals(Ecualizador.estilos.size, Ecualizador.estilos.map { it.clave }.toSet().size)
    }

    @Test
    fun reconoceEstilosYPersonalizado() {
        assertEquals("bajos", Ecualizador.estiloDe(floatArrayOf(6f, 4f, 0f, 0f, 0f)))
        assertEquals("personal", Ecualizador.estiloDe(floatArrayOf(6f, 4f, 0f, 0f, 1f)))
    }

    @Test
    fun interpolaEntreBandas() {
        val g = floatArrayOf(10f, 0f, 0f, 0f, -10f)
        assertEquals(10f, Ecualizador.interpolar(g, 30f), 0.01f)
        assertEquals(-10f, Ecualizador.interpolar(g, 16000f), 0.01f)
        val medio = Ecualizador.interpolar(g, 117f)   // entre 60 y 230 Hz
        assert(medio in 0.1f..9.9f)
    }
}

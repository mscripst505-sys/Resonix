package com.felipe.resonix

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Separa una canción en voz y pista con el modelo Spleeter 2stems (Deezer, licencia MIT),
 * convertido a TensorFlow Lite. Trabaja igual que Spleeter: espectrograma de 4096 muestras
 * con saltos de 1024, bloques de 512 cuadros y máscaras con exponente 2.
 * Todo pasa en el teléfono, sin internet.
 */
class Separador(ctx: Context, hilos: Int = 4) : AutoCloseable {

    companion object {
        const val FRECUENCIA = 44_100
        const val N = 4096
        const val SALTO = 1024
        const val T = 512
        const val F = 1024
        const val BINS = N / 2 + 1
        // Suma de ventanas Hann² que se traslapan con salto N/4
        private const val NORMA = 1.5f
    }

    private val interprete: Interpreter
    private val fft = Fft(N)
    private val ventana = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
    @Volatile var cancelado = false

    init {
        val fd = ctx.assets.openFd("separador.tflite")
        val modelo = FileInputStream(fd.fileDescriptor).channel
            .map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        interprete = Interpreter(modelo, Interpreter.Options().setNumThreads(hilos))
    }

    override fun close() = interprete.close()

    class Cancelado : Exception("Cancelado")

    /**
     * pcm debe venir a 44 100 Hz. Va entregando la voz y la pista por pedazos (estéreo intercalado, 16 bits).
     * progreso recibe de 0.0 a 1.0.
     */
    fun separar(
        pcm: Pcm,
        voz: (ShortArray) -> Unit,
        pista: (ShortArray) -> Unit,
        progreso: (Double) -> Unit = {}
    ) {
        require(pcm.frecuencia == FRECUENCIA)
        val x = pcm.muestras
        val n = pcm.frames
        val totalCuadros = ((N + n) / SALTO + 1).let { ((it + T - 1) / T) * T }
        val bloques = totalCuadros / T

        val entrada = ByteBuffer.allocateDirect(T * F * 2 * 4).order(ByteOrder.nativeOrder())
        val salida = ByteBuffer.allocateDirect(T * F * 4 * 4).order(ByteOrder.nativeOrder())
        val entF = entrada.asFloatBuffer()
        val salF = salida.asFloatBuffer()

        // Espectro complejo del bloque: [cuadro][bin] para izq y der
        val sLRe = Array(T) { FloatArray(BINS) }; val sLIm = Array(T) { FloatArray(BINS) }
        val sRRe = Array(T) { FloatArray(BINS) }; val sRIm = Array(T) { FloatArray(BINS) }
        val re = FloatArray(N); val im = FloatArray(N)
        val yLRe = FloatArray(BINS); val yLIm = FloatArray(BINS); val yRRe = FloatArray(BINS); val yRIm = FloatArray(BINS)

        // Suma con traslape (rodante): voz izq/der y pista izq/der
        val largo = T * SALTO + N
        val olaV = arrayOf(FloatArray(largo), FloatArray(largo))
        val olaP = arrayOf(FloatArray(largo), FloatArray(largo))
        val masc = FloatArray(BINS)

        for (b in 0 until bloques) {
            if (cancelado) throw Cancelado()
            val base = b.toLong() * T * SALTO   // posición en la señal con relleno (N ceros al inicio)

            // 1) Espectrograma del bloque
            for (k in 0 until T) {
                val p0 = base + k.toLong() * SALTO - N   // índice en la canción original
                for (i in 0 until N) {
                    val j = p0 + i
                    if (j in 0 until n) {
                        val w = ventana[i] / 32768f
                        re[i] = x[(2 * j).toInt()] * w; im[i] = x[(2 * j + 1).toInt()] * w
                    } else { re[i] = 0f; im[i] = 0f }
                }
                fft.calcular(re, im)
                Fft.separarEstereo(re, im, BINS, sLRe[k], sLIm[k], sRRe[k], sRIm[k])
                for (f in 0 until F) {
                    entF.put((k * F + f) * 2, sqrt(sLRe[k][f] * sLRe[k][f] + sLIm[k][f] * sLIm[k][f]))
                    entF.put((k * F + f) * 2 + 1, sqrt(sRRe[k][f] * sRRe[k][f] + sRIm[k][f] * sRIm[k][f]))
                }
            }

            // 2) El modelo calcula las máscaras (canales 0-1 voz, 2-3 pista)
            entrada.rewind(); salida.rewind()
            interprete.run(entrada, salida)
            if (cancelado) throw Cancelado()

            // 3) Aplicar máscaras y volver al sonido
            for (k in 0 until T) {
                val inicio = k * SALTO
                for (tallo in 0..1) {
                    val ola = if (tallo == 0) olaV else olaP
                    for (canal in 0..1) {
                        val c = tallo * 2 + canal
                        var suma = 0f
                        for (f in 0 until F) {
                            val m = salF.get((k * F + f) * 4 + c)
                            masc[f] = m; suma += m
                        }
                        // Arriba de ~11 kHz el modelo no ve: se usa la máscara promedio del cuadro
                        val prom = suma / F
                        for (f in F until BINS) masc[f] = prom
                        val sr = if (canal == 0) sLRe[k] else sRRe[k]
                        val si = if (canal == 0) sLIm[k] else sRIm[k]
                        val dr = if (canal == 0) yLRe else yRRe
                        val di = if (canal == 0) yLIm else yRIm
                        for (f in 0 until BINS) { dr[f] = sr[f] * masc[f]; di[f] = si[f] * masc[f] }
                    }
                    Fft.unirEstereo(yLRe, yLIm, yRRe, yRIm, BINS, re, im)
                    fft.calcular(re, im, inversa = true)
                    val izq = ola[0]; val der = ola[1]
                    for (i in 0 until N) {
                        val w = ventana[i] / N
                        izq[inicio + i] += re[i] * w
                        der[inicio + i] += im[i] * w
                    }
                }
            }

            // 4) Lo anterior al siguiente bloque ya está completo: entregarlo
            val listo = T * SALTO
            fun entregar(ola: Array<FloatArray>, destino: (ShortArray) -> Unit) {
                val desde = maxOf(0L, N - base).toInt()                      // saltar el relleno inicial
                val hasta = minOf(listo.toLong(), N + n.toLong() - base).toInt() // no pasar del final
                if (hasta > desde) {
                    val out = ShortArray((hasta - desde) * 2)
                    var o = 0
                    for (i in desde until hasta) {
                        out[o++] = (ola[0][i] / NORMA * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()
                        out[o++] = (ola[1][i] / NORMA * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()
                    }
                    destino(out)
                }
                for (c in 0..1) {
                    System.arraycopy(ola[c], listo, ola[c], 0, largo - listo)
                    java.util.Arrays.fill(ola[c], largo - listo, largo, 0f)
                }
            }
            entregar(olaV, voz)
            entregar(olaP, pista)
            progreso((b + 1).toDouble() / bloques)
        }
    }
}

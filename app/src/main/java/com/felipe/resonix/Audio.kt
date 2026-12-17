package com.felipe.resonix

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteOrder

/** Audio decodificado: estéreo intercalado (izq, der…) en 16 bits */
class Pcm(val muestras: ShortArray, val frecuencia: Int) {
    val frames get() = muestras.size / 2
    val segundos get() = frames.toDouble() / frecuencia
}

object Audio {
    /** Límite para no llenar la memoria del teléfono: 20 minutos */
    const val MAX_SEGUNDOS = 20 * 60

    class Demasiado : Exception("La canción dura más de 20 minutos")

    /** Duración en segundos (sin decodificar) o -1 si no se puede leer */
    fun duracion(ctx: Context, uri: Uri): Double {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(ctx, uri, null)
            val i = pistaAudio(ex)
            if (i < 0) -1.0 else {
                val f = ex.getTrackFormat(i)
                if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) / 1e6 else -1.0
            }
        } catch (e: Exception) { -1.0 } finally { ex.release() }
    }

    private fun pistaAudio(ex: MediaExtractor): Int {
        for (i in 0 until ex.trackCount) {
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) return i
        }
        return -1
    }

    /** Decodifica cualquier formato que entienda el teléfono (MP3, M4A, Opus, FLAC, WAV…) a PCM estéreo */
    fun decodificar(ctx: Context, uri: Uri, cancelado: () -> Boolean = { false }, progreso: (Double) -> Unit = {}): Pcm {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        try {
            val pista = pistaAudio(ex)
            require(pista >= 0) { "El archivo no tiene audio" }
            ex.selectTrack(pista)
            val formato = ex.getTrackFormat(pista)
            val dur = if (formato.containsKey(MediaFormat.KEY_DURATION)) formato.getLong(MediaFormat.KEY_DURATION) else 0L
            if (dur > MAX_SEGUNDOS * 1_000_000L) throw Demasiado()
            val dec = MediaCodec.createDecoderByType(formato.getString(MediaFormat.KEY_MIME)!!)
            dec.configure(formato, null, null, 0)
            dec.start()
            var canales = formato.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var frecuencia = formato.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var flotante = false
            val salida = Acumulador()
            val info = MediaCodec.BufferInfo()
            var finEntrada = false
            var fin = false
            while (!fin) {
                if (cancelado()) { dec.stop(); dec.release(); throw Separador.Cancelado() }
                if (!finEntrada) {
                    val i = dec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = dec.getInputBuffer(i)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) {
                            dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            finEntrada = true
                        } else {
                            dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                            if (dur > 0) progreso(ex.sampleTime.toDouble() / dur)
                            ex.advance()
                        }
                    }
                }
                val o = dec.dequeueOutputBuffer(info, 10_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = dec.outputFormat
                        canales = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        frecuencia = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        flotante = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    o >= 0 -> {
                        val buf = dec.getOutputBuffer(o)!!
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        buf.order(ByteOrder.nativeOrder())
                        if (flotante) {
                            val fb = buf.asFloatBuffer()
                            val tmp = FloatArray(fb.remaining()); fb.get(tmp)
                            salida.agregarFloat(tmp, canales)
                        } else {
                            val sb = buf.asShortBuffer()
                            val tmp = ShortArray(sb.remaining()); sb.get(tmp)
                            salida.agregar(tmp, canales)
                        }
                        dec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) fin = true
                        if (salida.frames > MAX_SEGUNDOS.toLong() * frecuencia) throw Demasiado()
                    }
                }
            }
            dec.stop(); dec.release()
            return Pcm(salida.arreglo(), frecuencia)
        } finally {
            ex.release()
        }
    }

    /** Junta los pedazos decodificados en estéreo (mono → se duplica; más de 2 canales → se toman los 2 primeros) */
    private class Acumulador {
        private var datos = ShortArray(1 shl 20)
        private var n = 0
        val frames get() = n / 2

        private fun espacio(extra: Int) {
            if (n + extra > datos.size) {
                var nuevo = datos.size
                while (n + extra > nuevo) nuevo *= 2
                datos = datos.copyOf(nuevo)
            }
        }

        fun agregar(m: ShortArray, canales: Int) {
            val f = m.size / canales
            espacio(f * 2)
            for (i in 0 until f) {
                val l = m[i * canales]
                val r = if (canales > 1) m[i * canales + 1] else l
                datos[n++] = l; datos[n++] = r
            }
        }

        fun agregarFloat(m: FloatArray, canales: Int) {
            val f = m.size / canales
            espacio(f * 2)
            fun s(x: Float) = (x * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()
            for (i in 0 until f) {
                val l = m[i * canales]
                val r = if (canales > 1) m[i * canales + 1] else l
                datos[n++] = s(l); datos[n++] = s(r)
            }
        }

        fun arreglo() = datos.copyOf(n)
    }

    /** Codifica PCM estéreo de 16 bits a AAC (.m4a) poco a poco */
    class CodificadorAac(archivo: File, private val frecuencia: Int, kbps: Int = 256) {
        private val muxer = MediaMuxer(archivo.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private val codec: MediaCodec
        private var pista = -1
        private var framesEscritos = 0L
        private var finRecibido = false
        private val info = MediaCodec.BufferInfo()

        init {
            val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, frecuencia, 2)
            f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            f.setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000)
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        }

        /** muestras estéreo intercaladas */
        fun escribir(m: ShortArray, desde: Int = 0, cuantas: Int = m.size) {
            var pos = desde
            val fin = desde + cuantas
            while (pos < fin) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val buf = codec.getInputBuffer(i)!!
                    buf.clear(); buf.order(ByteOrder.nativeOrder())
                    val cabe = minOf((buf.remaining() / 2) and 1.inv(), fin - pos)
                    buf.asShortBuffer().put(m, pos, cabe)
                    val t = framesEscritos * 1_000_000L / frecuencia
                    codec.queueInputBuffer(i, 0, cabe * 2, t, 0)
                    framesEscritos += cabe / 2
                    pos += cabe
                }
                drenar(false)
            }
        }

        fun terminar() {
            var listo = false
            while (!listo && !finRecibido) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    codec.queueInputBuffer(i, 0, 0, framesEscritos * 1_000_000L / frecuencia, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    listo = true
                }
                drenar(false)
            }
            drenar(true)
            codec.stop(); codec.release()
            if (pista >= 0) muxer.stop()
            muxer.release()
        }

        private fun drenar(hastaElFinal: Boolean) {
            var esperas = 0
            while (!finRecibido) {
                val o = codec.dequeueOutputBuffer(info, if (hastaElFinal) 10_000 else 0)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        pista = muxer.addTrack(codec.outputFormat); muxer.start()
                    }
                    o >= 0 -> {
                        val buf = codec.getOutputBuffer(o)!!
                        val esConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!esConfig && info.size > 0 && pista >= 0) {
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            muxer.writeSampleData(pista, buf, info)
                        }
                        codec.releaseOutputBuffer(o, false)
                        // El final puede llegar aquí mismo; si no se recuerda, terminar() lo esperaría para siempre
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { finRecibido = true; return }
                    }
                    o == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!hastaElFinal) return
                        if (++esperas > 500) return   // ~5 s sin respuesta: no colgarse
                    }
                }
            }
        }
    }
}

package com.felipe.resonix

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Estado de la separación en curso, para la pantalla */
data class EstadoSeparacion(
    val trabajando: Boolean = false,
    val titulo: String = "",
    val progreso: Double = 0.0,
    val etapa: String = "",
    val error: String? = null,
    val terminada: Separacion? = null
)

/** Separa voz y pista en segundo plano, con el avance en una notificación */
class SeparadorService : Service() {

    companion object {
        const val CANCELAR = "com.felipe.resonix.CANCELAR_SEPARACION"
        private const val CANAL = "separacion"
        private const val CANAL_FIN = "separacion_lista"
        private const val ID = 5501
        val estado = MutableStateFlow(EstadoSeparacion())

        fun iniciar(ctx: Context, uri: Uri) {
            val i = Intent(ctx, SeparadorService::class.java).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ContextCompat.startForegroundService(ctx, i)
        }

        fun cancelar(ctx: Context) {
            ctx.startService(Intent(ctx, SeparadorService::class.java).setAction(CANCELAR))
        }

        fun titulo(ctx: Context, uri: Uri): String {
            var n: String? = null
            try {
                ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) n = it.getString(0)
                }
            } catch (_: Exception) { }
            return Biblioteca.limpiarTitulo(n ?: uri.lastPathSegment ?: "Canción")
        }
    }

    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var separador: Separador? = null
    @Volatile private var cancelado = false
    private var candado: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCELAR) {
            cancelado = true
            separador?.cancelado = true
            if (estado.value.trabajando) estado.value = estado.value.copy(etapa = "Cancelando…")
            if (!estado.value.trabajando) parar()
            return START_NOT_STICKY
        }
        val uri = intent?.data
        primerPlano("Preparando…", 0, true)
        if (uri == null || estado.value.trabajando) return START_NOT_STICKY
        cancelado = false
        candado = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "resonix:separar").apply { acquire(60 * 60 * 1000L) }
        alcance.launch { trabajar(uri) }
        return START_NOT_STICKY
    }

    private fun trabajar(uri: Uri) {
        val titulo = titulo(this, uri)
        fun avanzar(p: Double, etapa: String) {
            if (cancelado) return
            estado.value = EstadoSeparacion(true, titulo, p, etapa)
            primerPlano(etapa, (p * 100).toInt(), false)
        }
        val t0 = System.currentTimeMillis()
        val tmpVoz = File(cacheDir, "voz.m4a"); val tmpPista = File(cacheDir, "pista.m4a")
        var codificadores = emptyList<Audio.CodificadorAac>()
        try {
            avanzar(0.0, "Leyendo la canción…")
            var pcm = Audio.decodificar(this, uri, { cancelado }) { avanzar(it * 0.12, "Leyendo la canción…") }
            if (pcm.frames < Separador.FRECUENCIA) error("La canción es demasiado corta")
            if (pcm.frecuencia != Separador.FRECUENCIA) {
                avanzar(0.12, "Ajustando el audio…")
                pcm = Pcm(Remuestreo.estereo(pcm.muestras, pcm.frecuencia, Separador.FRECUENCIA) { cancelado }, Separador.FRECUENCIA)
            }
            val segundos = pcm.segundos.toInt()
            if (cancelado) throw Separador.Cancelado()
            val codV = Audio.CodificadorAac(tmpVoz, Separador.FRECUENCIA)
            val codP = Audio.CodificadorAac(tmpPista, Separador.FRECUENCIA)
            codificadores = listOf(codV, codP)
            val inicio = System.currentTimeMillis()
            if (cancelado) throw Separador.Cancelado()
            Separador(this).use { s ->
                separador = s
                s.cancelado = cancelado
                s.separar(pcm, { codV.escribir(it) }, { codP.escribir(it) }) { p ->
                    val trans = (System.currentTimeMillis() - inicio) / 1000.0
                    val falta = if (p > 0.02) (trans / p * (1 - p)).toInt() else -1
                    val etapa = "Separando voz y pista… " + if (falta >= 0) "faltan ${tiempo(falta)}" else ""
                    avanzar(0.15 + p * 0.8, etapa)
                }
            }
            separador = null
            avanzar(0.96, "Guardando…")
            codificadores = emptyList()
            codV.terminar(); codP.terminar()
            val uVoz = Biblioteca.publicar(this, tmpVoz, "$titulo - Voz.m4a")
            val uPista = Biblioteca.publicar(this, tmpPista, "$titulo - Pista.m4a")
            val sep = Separacion(titulo, uVoz.toString(), uPista.toString(), System.currentTimeMillis(), segundos)
            Biblioteca.agregar(this, sep)
            Log.i("Resonix", "Separación lista en ${(System.currentTimeMillis() - t0) / 1000} s")
            estado.value = EstadoSeparacion(false, titulo, 1.0, "¡Listo!", terminada = sep)
            avisarFin(titulo, null)
        } catch (e: Separador.Cancelado) {
            try { codificadores.forEach { it.terminar() } } catch (_: Exception) { }
            Log.i("Resonix", "Separación cancelada")
            estado.value = EstadoSeparacion(false, titulo, 0.0, "Cancelado")
        } catch (e: Audio.Demasiado) {
            estado.value = EstadoSeparacion(false, titulo, 0.0, "", error = "La canción dura más de 20 minutos.")
            avisarFin(titulo, "dura más de 20 minutos")
        } catch (e: OutOfMemoryError) {
            estado.value = EstadoSeparacion(false, titulo, 0.0, "", error = "Al teléfono le faltó memoria. Cierra otras apps y vuelve a intentar.")
            avisarFin(titulo, "faltó memoria")
        } catch (e: Exception) {
            Log.e("Resonix", "Error al separar", e)
            estado.value = EstadoSeparacion(false, titulo, 0.0, "", error = "No se pudo separar: ${e.message ?: e.javaClass.simpleName}")
            avisarFin(titulo, e.message ?: "error")
        } finally {
            separador = null
            tmpVoz.delete(); tmpPista.delete()
            parar()
        }
    }

    private fun tiempo(s: Int) = if (s >= 60) "${s / 60} min ${s % 60} s" else "$s s"

    private fun parar() {
        candado?.let { if (it.isHeld) it.release() }
        candado = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        separador?.cancelado = true
        alcance.cancel()
        candado?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    private fun canales() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CANAL, "Separando canciones", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CANAL_FIN, "Separación terminada", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    private var ultimoPct = -1

    private fun primerPlano(texto: String, pct: Int, indeterminado: Boolean) {
        if (pct == ultimoPct && !indeterminado) return
        ultimoPct = pct
        canales()
        val abrir = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra("seccion", "karaoke"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val cancelar = PendingIntent.getService(this, 2, Intent(this, SeparadorService::class.java).setAction(CANCELAR),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle(estado.value.titulo.ifBlank { "Karaoke" })
            .setContentText(texto)
            .setProgress(100, pct, indeterminado)
            .setOngoing(true).setSilent(true)
            .setContentIntent(abrir)
            .addAction(R.drawable.ic_apagar, "Cancelar", cancelar)
            .build()
        try {
            ServiceCompat.startForeground(this, ID, n,
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        } catch (_: Exception) { }
    }

    private fun avisarFin(titulo: String, error: String?) {
        canales()
        val abrir = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).putExtra("seccion", "karaoke"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CANAL_FIN)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle(if (error == null) "🎤 Lista: $titulo" else "No se pudo separar: $titulo")
            .setContentText(if (error == null) "Ya puedes escuchar la voz y la pista por separado." else error)
            .setAutoCancel(true)
            .setContentIntent(abrir)
            .build()
        try { getSystemService(NotificationManager::class.java).notify(ID + 1, n) } catch (_: SecurityException) { }
    }
}

package com.felipe.resonix

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Mantiene el ecualizador funcionando con la app cerrada.
 * Escucha los avisos de las apps de música ("abrí una sesión de audio") para conectarse a ellas.
 */
class EcualizadorService : Service() {

    companion object {
        const val APAGAR = "com.felipe.resonix.APAGAR_EQ"
        const val REFRESCAR = "com.felipe.resonix.REFRESCAR_EQ"
        private const val CANAL = "ecualizador"
        private const val ID = 4401
        @Volatile var corriendo = false
            private set

        fun encender(ctx: Context) {
            Ecualizador.ponerActivo(ctx, true)
            try { ContextCompat.startForegroundService(ctx, Intent(ctx, EcualizadorService::class.java)) } catch (_: Exception) { }
        }

        fun apagar(ctx: Context) {
            Ecualizador.ponerActivo(ctx, false)
            ctx.stopService(Intent(ctx, EcualizadorService::class.java))
            Ecualizador.desconectarTodo()
        }

        fun refrescar(ctx: Context) {
            if (corriendo) try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, EcualizadorService::class.java).setAction(REFRESCAR))
            } catch (_: Exception) { }
        }
    }

    private val sesiones = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val sesion = i.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
            if (sesion <= 0) return
            when (i.action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION ->
                    Ecualizador.conectar(c, sesion, Ecualizador.nombreApp(c, i.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)))
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> Ecualizador.desconectar(sesion)
            }
            actualizar()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val f = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        ContextCompat.registerReceiver(this, sesiones, f, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        primerPlano()
        if (intent?.action == APAGAR || !Ecualizador.activo(this)) {
            apagar(this)
            Mosaico.refrescar(this)
            return START_NOT_STICKY
        }
        corriendo = true
        Ecualizador.conectar(this, 0, "Todo el teléfono")
        actualizar()
        Mosaico.refrescar(this)
        return START_STICKY
    }

    override fun onDestroy() {
        corriendo = false
        try { unregisterReceiver(sesiones) } catch (_: Exception) { }
        Ecualizador.desconectarTodo()
        super.onDestroy()
    }

    private fun primerPlano() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CANAL, "Ecualizador activo", NotificationManager.IMPORTANCE_LOW)
            )
        }
        try {
            ServiceCompat.startForeground(this, ID, notificacion(),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        } catch (_: Exception) { }
    }

    private fun notificacion(): android.app.Notification {
        val apps = Ecualizador.appsConectadas()
        val texto = when {
            apps.isNotEmpty() -> "Conectado a " + apps.joinToString(", ")
            Ecualizador.globalFunciona == true -> "Modo global: para todo el teléfono"
            else -> "Esperando música…"
        }
        val abrir = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val apagar = PendingIntent.getService(this, 1, Intent(this, EcualizadorService::class.java).setAction(APAGAR),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle("Ecualizador · ${Ecualizador.nombreEstilo(this)}")
            .setContentText(texto)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(abrir)
            .addAction(R.drawable.ic_apagar, "Apagar", apagar)
            .build()
    }

    private fun actualizar() {
        try { getSystemService(NotificationManager::class.java).notify(ID, notificacion()) } catch (_: Exception) { }
    }
}

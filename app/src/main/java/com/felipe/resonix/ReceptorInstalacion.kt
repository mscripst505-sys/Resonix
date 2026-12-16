package com.felipe.resonix

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import androidx.core.app.NotificationCompat

/** Recibe lo que responde el instalador de Android mientras se actualiza Resonix */
class ReceptorInstalacion : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android pide que la persona confirme: mostramos su ventana de "¿Actualizar?"
                @Suppress("DEPRECATION")
                val confirmar = if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirmar?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { ctx.startActivity(it) } catch (_: Exception) { }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // Android cierra la app; ReceptorActualizado avisa
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                Toast.makeText(ctx, "Actualización cancelada.", Toast.LENGTH_SHORT).show()
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                Toast.makeText(ctx, "No se pudo instalar la actualización. $msg".trim(), Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** Android avisa aquí cuando Resonix acaba de actualizarse: dejamos una notificación para volver a abrirla */
class ReceptorActualizado : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel("actualizacion", "Actualizaciones de Resonix", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val version = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
        } catch (e: Exception) { "" }
        val abrir = PendingIntent.getActivity(
            ctx, 7,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, "actualizacion")
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle("Resonix se actualizó" + if (version.isNotEmpty()) " a la $version" else "")
            .setContentText("Toca aquí para abrirla.")
            .setContentIntent(abrir)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try { nm.notify(77, n) } catch (_: SecurityException) { }
    }
}

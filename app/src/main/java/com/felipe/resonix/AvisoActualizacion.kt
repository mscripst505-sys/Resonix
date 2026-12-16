package com.felipe.resonix

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ventanas de "Nueva versión disponible" → descarga → instalación */
class AvisoActualizacion(private val act: AppCompatActivity) {

    private val prefs = act.getSharedPreferences("resonix", Context.MODE_PRIVATE)
    private var esperandoPermiso: VersionNueva? = null
    private var buscando = false

    private fun versionLocal(): String = try {
        act.packageManager.getPackageInfo(act.packageName, 0).versionName ?: "0"
    } catch (e: Exception) { "0" }

    /**
     * Revisa si hay una versión nueva.
     * manual = true cuando la persona toca "Buscar actualizaciones": siempre responde algo.
     */
    fun revisar(manual: Boolean) {
        if (buscando) return
        val ahora = System.currentTimeMillis()
        if (!manual && ahora - prefs.getLong("ultimaRevisionApp", 0L) < 3L * 60 * 60 * 1000) return
        buscando = true
        if (manual) Toast.makeText(act, "Buscando actualizaciones…", Toast.LENGTH_SHORT).show()
        act.lifecycleScope.launch {
            val v = withContext(Dispatchers.IO) { Actualizador.buscar() }
            buscando = false
            if (act.isFinishing || act.isDestroyed) return@launch
            if (v == null) {
                if (manual) Toast.makeText(act, "No pude revisar. ¿Tienes internet?", Toast.LENGTH_SHORT).show()
                return@launch
            }
            prefs.edit().putLong("ultimaRevisionApp", ahora).apply()
            if (!Actualizador.esMasNueva(v.nombre, versionLocal())) {
                if (manual) Toast.makeText(act, "Ya tienes la versión más nueva (${versionLocal()}).", Toast.LENGTH_SHORT).show()
                return@launch
            }
            // "Ahora no" pospone esa misma versión un día
            val omitida = prefs.getString("versionOmitida", "") == v.nombre &&
                ahora - prefs.getLong("versionOmitidaCuando", 0L) < 24L * 60 * 60 * 1000
            if (!manual && omitida) return@launch
            mostrarNovedad(v)
        }
    }

    private fun mostrarNovedad(v: VersionNueva) {
        val mb = if (v.bytes > 0) " · ${v.bytes / 1_048_576} MB" else ""
        val notas = Actualizador.limpiarNotas(Actualizador.notasEnIdioma(v.notas, false))
        MaterialAlertDialogBuilder(act)
            .setTitle("¡Resonix ${v.nombre} ya está aquí!")
            .setMessage("Tienes la ${versionLocal()}$mb\n\n$notas")
            .setPositiveButton("Actualizar") { _, _ -> empezar(v) }
            .setNegativeButton("Ahora no") { _, _ ->
                prefs.edit()
                    .putString("versionOmitida", v.nombre)
                    .putLong("versionOmitidaCuando", System.currentTimeMillis())
                    .apply()
            }
            .show()
    }

    private fun puedeInstalar() =
        Build.VERSION.SDK_INT < 26 || act.packageManager.canRequestPackageInstalls()

    private fun empezar(v: VersionNueva) {
        if (puedeInstalar()) { descargar(v); return }
        // Solo la primera vez: Android pide permitir que Resonix instale actualizaciones
        MaterialAlertDialogBuilder(act)
            .setTitle("Un permiso, solo una vez")
            .setMessage("Para que Resonix pueda instalar sus propias actualizaciones, activa \"Permitir de esta fuente\" en la siguiente pantalla y regresa.")
            .setPositiveButton("Ir al permiso") { _, _ ->
                esperandoPermiso = v
                try {
                    act.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}"))
                    )
                } catch (e: Exception) {
                    esperandoPermiso = null
                    Toast.makeText(act, "No pude abrir los ajustes.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Llamar desde onResume: si la persona regresó de dar el permiso, seguimos solos */
    fun alVolver() {
        val v = esperandoPermiso ?: return
        esperandoPermiso = null
        if (puedeInstalar()) descargar(v)
        else Toast.makeText(act, "Sin ese permiso no puedo instalar la actualización.", Toast.LENGTH_LONG).show()
    }

    private fun descargar(v: VersionNueva) {
        val densidad = act.resources.displayMetrics.density
        val barra = LinearProgressIndicator(act).apply { max = 100; isIndeterminate = true }
        val texto = TextView(act).apply { text = "Descargando…"; alpha = 0.8f }
        val caja = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = (24 * densidad).toInt()
            setPadding(p, (8 * densidad).toInt(), p, 0)
            addView(texto)
            addView(barra, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * densidad).toInt() })
        }
        var cancelado = false
        val dialogo: AlertDialog = MaterialAlertDialogBuilder(act)
            .setTitle("Actualizando a ${v.nombre}")
            .setView(caja)
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancelado = true }
            .show()

        act.lifecycleScope.launch {
            val apk = withContext(Dispatchers.IO) {
                Actualizador.descargar(act, v, { cancelado }) { p ->
                    act.runOnUiThread {
                        barra.isIndeterminate = false
                        barra.setProgressCompat(p, true)
                        texto.text = "Descargando… $p%"
                    }
                }
            }
            if (cancelado) return@launch
            if (apk == null) {
                dialogo.dismiss()
                Toast.makeText(act, "La descarga falló. Revisa tu internet e inténtalo de nuevo.", Toast.LENGTH_LONG).show()
                return@launch
            }
            texto.text = "Instalando… Resonix se cerrará y te avisará cuando esté lista."
            barra.isIndeterminate = true
            try {
                withContext(Dispatchers.IO) { Actualizador.instalar(act, apk) }
            } catch (e: Exception) {
                dialogo.dismiss()
                Toast.makeText(act, "No se pudo iniciar la instalación.", Toast.LENGTH_LONG).show()
            }
        }
    }
}

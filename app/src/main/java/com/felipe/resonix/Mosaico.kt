package com.felipe.resonix

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Botón en los ajustes rápidos (la barra que bajas desde arriba) para prender o apagar el ecualizador */
class Mosaico : TileService() {

    companion object {
        fun refrescar(ctx: Context) {
            try { requestListeningState(ctx, ComponentName(ctx, Mosaico::class.java)) } catch (_: Exception) { }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        pintar()
    }

    override fun onClick() {
        super.onClick()
        if (Ecualizador.activo(this)) EcualizadorService.apagar(this) else EcualizadorService.encender(this)
        pintar()
    }

    private fun pintar() {
        val t = qsTile ?: return
        val activo = Ecualizador.activo(this)
        t.state = if (activo) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "Ecualizador"
        if (android.os.Build.VERSION.SDK_INT >= 29) t.subtitle = if (activo) Ecualizador.nombreEstilo(this) else "Apagado"
        t.updateTile()
    }
}

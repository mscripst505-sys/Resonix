package com.felipe.resonix

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateUtils
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.slider.Slider
import kotlinx.coroutines.launch
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private val avisoVersion by lazy { AvisoActualizacion(this) }
    private lateinit var secEq: View
    private lateinit var secKaraoke: View
    private lateinit var nav: BottomNavigationView

    // Ecualizador
    private lateinit var switchEq: MaterialSwitch
    private lateinit var estadoEq: TextView
    private lateinit var chips: ChipGroup
    private val sliders = mutableListOf<Slider>()
    private val valores = mutableListOf<TextView>()
    private var pintandoEq = false

    // Karaoke
    private var elegida: Uri? = null
    private val elegir = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { hoja?.dismiss(); usarCancion(uri) }
    }
    // Permiso de "Música y audio": Android muestra su ventana para aceptarlo
    private val pedirPermiso = registerForActivityResult(ActivityResultContracts.RequestPermission()) { si ->
        if (!si && !shouldShowRequestPermissionRationale(MusicaTelefono.permiso)) {
            getSharedPreferences("resonix", MODE_PRIVATE).edit().putBoolean("permisoNegado", true).apply()
        }
        abrirMusica(pedirSiFalta = false)
    }
    private var hoja: com.google.android.material.bottomsheet.BottomSheetDialog? = null

    // Reproductor
    private var reproductor: MediaPlayer? = null
    private var sesionReproductor = 0
    private val reloj = Handler(Looper.getMainLooper())
    private val tic = object : Runnable {
        override fun run() { pintarReproductor(); reloj.postDelayed(this, 400) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        secEq = findViewById(R.id.secEq)
        secKaraoke = findViewById(R.id.secKaraoke)
        nav = findViewById(R.id.navegacion)

        val barra = findViewById<MaterialToolbar>(R.id.barra)
        barra.overflowIcon = ContextCompat.getDrawable(this, R.drawable.ic_mas)?.mutate()?.apply {
            setTint(com.google.android.material.color.MaterialColors.getColor(barra, com.google.android.material.R.attr.colorOnPrimary))
        }
        barra.setOnMenuItemClickListener {
            when (it.itemId) {
                R.id.m_actualizar -> avisoVersion.revisar(manual = true)
                R.id.m_acerca -> acercaDe()
            }
            true
        }
        nav.setOnItemSelectedListener { mostrar(it.itemId); true }

        prepararEq()
        prepararKaraoke()
        prepararReproductor()

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        // Si el ecualizador estaba prendido (por ejemplo, después de reiniciar), se vuelve a encender
        if (Ecualizador.activo(this) && !EcualizadorService.corriendo) EcualizadorService.encender(this)

        manejarIntent(intent, inicio = true)
        if (intent.getBooleanExtra("preparar_prueba", false)) Autoprueba.preparar(this)
        if (intent.getBooleanExtra("autoprueba", false)) Autoprueba.correr(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        manejarIntent(intent, inicio = false)
    }

    /** Abrir desde la notificación de la separación, o "Abrir con / Compartir → Resonix" una canción */
    private fun manejarIntent(i: Intent?, inicio: Boolean) {
        val audio: Uri? = when (i?.action) {
            Intent.ACTION_VIEW -> i.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        when {
            audio != null -> { nav.selectedItemId = R.id.nav_karaoke; usarCancion(audio) }
            i?.getStringExtra("seccion") == "karaoke" -> nav.selectedItemId = R.id.nav_karaoke
            inicio -> mostrar(R.id.nav_eq)
        }
    }

    private fun mostrar(id: Int) {
        secEq.visibility = if (id == R.id.nav_eq) View.VISIBLE else View.GONE
        secKaraoke.visibility = if (id == R.id.nav_karaoke) View.VISIBLE else View.GONE
        val v = if (id == R.id.nav_eq) secEq else secKaraoke
        v.alpha = 0f; v.translationY = 20f
        v.animate().alpha(1f).translationY(0f).setDuration(180).start()
    }

    override fun onResume() {
        super.onResume()
        avisoVersion.alVolver()
        avisoVersion.revisar(manual = false)
        Ecualizador.alCambiar = { runOnUiThread { pintarEstadoEq() } }
        pintarEq()
        pintarLista()
    }

    override fun onPause() {
        Ecualizador.alCambiar = null
        super.onPause()
    }

    override fun onDestroy() {
        detener()
        super.onDestroy()
    }

    // ================= Ecualizador =================

    private fun prepararEq() {
        switchEq = secEq.findViewById(R.id.switchEq)
        estadoEq = secEq.findViewById(R.id.estadoEq)
        chips = secEq.findViewById(R.id.chipsEstilos)

        switchEq.setOnCheckedChangeListener { _, si ->
            if (pintandoEq) return@setOnCheckedChangeListener
            if (si) EcualizadorService.encender(this) else EcualizadorService.apagar(this)
            reconectarReproductor()
            estadoEq.postDelayed({ pintarEstadoEq() }, 600)
            pintarEstadoEq()
        }
        secEq.findViewById<View>(R.id.cardEq).setOnClickListener { switchEq.toggle() }

        Ecualizador.estilos.forEach { e ->
            val c = Chip(this).apply {
                text = e.nombre
                isCheckable = true
                tag = e.clave
                setOnClickListener {
                    Ecualizador.guardar(this@MainActivity, e.ganancias.copyOf(), e.clave)
                    animarSliders(e.ganancias)
                    pintarChips()
                    alCambiarEq()
                }
            }
            chips.addView(c)
        }
        chips.addView(Chip(this).apply { text = "Personalizado"; isCheckable = true; tag = "personal"; isClickable = false })

        val cont = secEq.findViewById<LinearLayout>(R.id.bandas)
        Ecualizador.bandas.forEachIndexed { i, b ->
            val v = layoutInflater.inflate(R.layout.item_banda, cont, false)
            v.findViewById<TextView>(R.id.bandaNombre).text = b.nombre
            v.findViewById<TextView>(R.id.bandaHz).text = b.etiqueta
            val s = v.findViewById<Slider>(R.id.bandaSlider)
            s.contentDescription = "${b.nombre}, ${b.etiqueta}"
            val valor = v.findViewById<TextView>(R.id.bandaValor)
            s.addOnChangeListener { _, x, deUsuario ->
                valor.text = db(x)
                if (!deUsuario || pintandoEq) return@addOnChangeListener
                val g = FloatArray(sliders.size) { sliders[it].value }
                Ecualizador.guardar(this, g, Ecualizador.estiloDe(g))
                pintarChips()
            }
            s.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) {}
                override fun onStopTrackingTouch(slider: Slider) { alCambiarEq() }
            })
            sliders += s; valores += valor
            cont.addView(v)
        }

        secEq.findViewById<View>(R.id.btnCompatibilidad).setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("¿Con qué apps funciona?")
                .setMessage(
                    "• Spotify y otras apps que avisan cuando suenan: el ecualizador se conecta solo a ellas.\n\n" +
                    "• YouTube, YouTube Music y el resto: se usa el modo global. Depende de la marca del teléfono; " +
                    "en algunos se nota en todo y en otros no hace nada.\n\n" +
                    "• Lo que reproduces aquí en Resonix (voz y pista del karaoke): siempre funciona.\n\n" +
                    "Si en una app no notas cambio, prueba con el estilo «Bajos extremos»: si tampoco se nota, " +
                    "tu teléfono no deja ecualizar esa app."
                )
                .setPositiveButton("Entendido", null)
                .show()
        }
    }

    private fun db(x: Float) = when {
        abs(x) < 0.01f -> "0 dB"
        x > 0 -> "+${fmt(x)} dB"
        else -> "${fmt(x)} dB"
    }

    private fun fmt(x: Float) = if (x % 1f == 0f) x.toInt().toString() else String.format(java.util.Locale.US, "%.1f", x)

    private fun alCambiarEq() {
        EcualizadorService.refrescar(this)
        Mosaico.refrescar(this)
    }

    private fun pintarEq() {
        pintandoEq = true
        switchEq.isChecked = Ecualizador.activo(this)
        val g = Ecualizador.ganancias(this)
        sliders.forEachIndexed { i, s -> s.value = g[i].coerceIn(Ecualizador.MIN_DB, Ecualizador.MAX_DB); valores[i].text = db(s.value) }
        pintandoEq = false
        pintarChips()
        pintarEstadoEq()
    }

    private fun animarSliders(destino: FloatArray) {
        val desde = FloatArray(sliders.size) { sliders[it].value }
        val anim = android.animation.ValueAnimator.ofFloat(0f, 1f).setDuration(260)
        anim.addUpdateListener { a ->
            val t = a.animatedValue as Float
            pintandoEq = true
            sliders.forEachIndexed { i, s ->
                val v = desde[i] + (destino[i] - desde[i]) * t
                s.value = (Math.round(v * 2) / 2f).coerceIn(Ecualizador.MIN_DB, Ecualizador.MAX_DB)
            }
            pintandoEq = false
        }
        anim.start()
    }

    private fun pintarChips() {
        val actual = Ecualizador.estilo(this)
        for (i in 0 until chips.childCount) {
            val c = chips.getChildAt(i) as Chip
            c.isChecked = c.tag == actual
            if (c.tag == "personal") c.visibility = if (actual == "personal") View.VISIBLE else View.GONE
        }
        pintarEstadoEq()
    }

    private fun pintarEstadoEq() {
        if (!Ecualizador.activo(this)) {
            estadoEq.text = "Apagado"
            return
        }
        val apps = Ecualizador.appsConectadas()
        estadoEq.text = when {
            apps.isNotEmpty() -> "Activo · ${Ecualizador.nombreEstilo(this)}\nConectado a ${apps.joinToString(", ")}"
            Ecualizador.globalFunciona == true -> "Activo · ${Ecualizador.nombreEstilo(this)}\nModo global: para todo el teléfono"
            Ecualizador.globalFunciona == false -> "Activo · ${Ecualizador.nombreEstilo(this)}\nEsperando una app de música…"
            else -> "Activo · ${Ecualizador.nombreEstilo(this)}"
        }
    }

    // ================= Karaoke =================

    private fun prepararKaraoke() {
        secKaraoke.findViewById<View>(R.id.btnElegir).setOnClickListener { abrirMusica(pedirSiFalta = true) }
        secKaraoke.findViewById<View>(R.id.btnQuitarElegida).setOnClickListener {
            elegida = null
            secKaraoke.findViewById<View>(R.id.filaElegida).visibility = View.GONE
            secKaraoke.findViewById<View>(R.id.btnSeparar).isEnabled = false
        }
        secKaraoke.findViewById<View>(R.id.btnSeparar).setOnClickListener {
            val u = elegida ?: return@setOnClickListener
            if (SeparadorService.estado.value.trabajando) return@setOnClickListener
            try {
                SeparadorService.iniciar(this, u)
            } catch (e: Exception) {
                Toast.makeText(this, "No se pudo empezar: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
        secKaraoke.findViewById<View>(R.id.btnCancelar).setOnClickListener { SeparadorService.cancelar(this) }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                var ultimaTerminada: Separacion? = null
                SeparadorService.estado.collect { e ->
                    pintarProgreso(e)
                    if (e.terminada != null && e.terminada != ultimaTerminada) {
                        ultimaTerminada = e.terminada
                        pintarLista()
                    }
                }
            }
        }
    }

    private fun usarCancion(uri: Uri) {
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
        elegida = uri
        val t = SeparadorService.titulo(this, uri)
        val d = Audio.duracion(this, uri)
        secKaraoke.findViewById<View>(R.id.filaElegida).visibility = View.VISIBLE
        secKaraoke.findViewById<TextView>(R.id.cancionElegida).text =
            "🎵 $t" + if (d > 0) " · ${DateUtils.formatElapsedTime(d.toLong())}" else ""
        secKaraoke.findViewById<View>(R.id.btnSeparar).isEnabled = !SeparadorService.estado.value.trabajando
    }

    private fun buscarEnCarpetas() {
        try { elegir.launch(arrayOf("audio/*")) } catch (e: Exception) {
            Toast.makeText(this, "No encontré un explorador de archivos", Toast.LENGTH_LONG).show()
        }
    }

    /** Lista de la música del teléfono, con buscador. Si falta el permiso, lo pide. */
    private fun abrirMusica(pedirSiFalta: Boolean) {
        val prefs = getSharedPreferences("resonix", MODE_PRIVATE)
        val tiene = MusicaTelefono.tienePermiso(this)
        if (!tiene && pedirSiFalta && !prefs.getBoolean("permisoNegado", false)) {
            pedirPermiso.launch(MusicaTelefono.permiso)
            return
        }
        if (tiene) prefs.edit().remove("permisoNegado").apply()

        val v = layoutInflater.inflate(R.layout.hoja_musica, null)
        val lista = v.findViewById<android.widget.ListView>(R.id.listaCanciones)
        val vacio = v.findViewById<TextView>(R.id.sinCanciones)
        val caja = v.findViewById<View>(R.id.cajaBuscar)
        v.findViewById<View>(R.id.btnCarpetas).setOnClickListener { buscarEnCarpetas() }

        val d = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        d.setContentView(v)
        d.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        d.behavior.skipCollapsed = true
        d.setOnDismissListener { if (hoja === d) hoja = null }
        hoja?.dismiss(); hoja = d

        if (!tiene) {
            caja.visibility = View.GONE; lista.visibility = View.GONE
            v.findViewById<View>(R.id.panelPermiso).visibility = View.VISIBLE
            val negado = prefs.getBoolean("permisoNegado", false)
            v.findViewById<TextView>(R.id.textoPermiso).text =
                if (negado) "Para ver tus canciones aquí, activa el permiso de «Música y audio» en los ajustes de Resonix.\n\nTambién puedes buscar la canción en tus carpetas."
                else "Resonix necesita permiso para ver la música guardada en tu teléfono. Tus canciones no salen de tu teléfono."
            v.findViewById<MaterialButton>(R.id.btnPermiso).apply {
                text = if (negado) "Abrir ajustes" else "Permitir acceso a mi música"
                setOnClickListener {
                    d.dismiss()
                    if (negado) {
                        try {
                            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                        } catch (_: Exception) { }
                    } else pedirPermiso.launch(MusicaTelefono.permiso)
                }
            }
            d.show()
            return
        }

        val todas = MusicaTelefono.listar(this)
        var visibles = todas
        val adaptador = object : android.widget.BaseAdapter() {
            override fun getCount() = visibles.size
            override fun getItem(p: Int) = visibles[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, conv: View?, padre: android.view.ViewGroup): View {
                val f = conv ?: layoutInflater.inflate(R.layout.item_cancion, padre, false)
                val c = visibles[p]
                f.findViewById<TextView>(R.id.canTitulo).text = c.titulo
                f.findViewById<TextView>(R.id.canDatos).text =
                    listOf(c.artista, DateUtils.formatElapsedTime(c.ms / 1000)).filter { it.isNotBlank() }.joinToString(" · ")
                return f
            }
        }
        lista.adapter = adaptador
        lista.setOnItemClickListener { _, _, p, _ -> d.dismiss(); usarCancion(visibles[p].uri) }
        fun pintarVacio(buscando: Boolean) {
            vacio.visibility = if (visibles.isEmpty()) View.VISIBLE else View.GONE
            vacio.text = if (buscando) "No encontré esa canción.\nPrueba con otra palabra o búscala en tus carpetas."
                else "No encontré música en tu teléfono.\nSi tienes canciones en otra carpeta, búscalas con el botón de abajo."
        }
        pintarVacio(false)
        if (todas.isEmpty()) { caja.visibility = View.GONE; lista.visibility = View.GONE }
        v.findViewById<android.widget.EditText>(R.id.buscar).addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                val q = Cancion.normal(e?.toString()?.trim() ?: "")
                visibles = if (q.isEmpty()) todas else todas.filter { it.clave.contains(q) }
                adaptador.notifyDataSetChanged()
                pintarVacio(q.isNotEmpty())
            }
        })
        d.show()
    }

    private var ultimoError: String? = null

    private fun pintarProgreso(e: EstadoSeparacion) {
        val card = secKaraoke.findViewById<MaterialCardView>(R.id.cardProgreso)
        val separar = secKaraoke.findViewById<MaterialButton>(R.id.btnSeparar)
        separar.isEnabled = elegida != null && !e.trabajando
        val visible = e.trabajando || e.terminada != null || e.etapa == "Cancelado"
        card.visibility = if (visible) View.VISIBLE else View.GONE
        secKaraoke.findViewById<TextView>(R.id.progTitulo).text = e.titulo
        val barra = secKaraoke.findViewById<LinearProgressIndicator>(R.id.progBarra)
        barra.setProgressCompat((e.progreso * 1000).toInt(), true)
        secKaraoke.findViewById<TextView>(R.id.progEtapa).text =
            if (e.terminada != null) "¡Listo! Ya están en tu lista y en Música › Resonix." else e.etapa
        secKaraoke.findViewById<View>(R.id.btnCancelar).visibility = if (e.trabajando) View.VISIBLE else View.GONE
        if (e.error != null && e.error != ultimoError) {
            ultimoError = e.error
            MaterialAlertDialogBuilder(this).setTitle("No se pudo separar").setMessage(e.error)
                .setPositiveButton("Entendido", null).show()
        }
    }

    private fun pintarLista() {
        val cont = secKaraoke.findViewById<LinearLayout>(R.id.listaSeparaciones)
        cont.removeAllViews()
        val lista = Biblioteca.lista(this)
        secKaraoke.findViewById<View>(R.id.vacio).visibility = if (lista.isEmpty()) View.VISIBLE else View.GONE
        lista.forEachIndexed { i, s ->
            val v = layoutInflater.inflate(R.layout.item_separacion, cont, false)
            v.findViewById<TextView>(R.id.sepTitulo).text = s.titulo
            v.findViewById<TextView>(R.id.sepDatos).text =
                DateUtils.formatElapsedTime(s.segundos.toLong()) + " · " +
                DateUtils.getRelativeTimeSpanString(s.fecha, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            v.findViewById<View>(R.id.sepVoz).setOnClickListener { reproducir(Uri.parse(s.voz), "🎤 Voz · ${s.titulo}") }
            v.findViewById<View>(R.id.sepPista).setOnClickListener { reproducir(Uri.parse(s.pista), "🎶 Pista · ${s.titulo}") }
            v.findViewById<View>(R.id.sepMas).setOnClickListener { b -> menuSeparacion(b, s) }
            cont.addView(v)
            v.alpha = 0f; v.translationY = 30f
            v.animate().alpha(1f).translationY(0f).setStartDelay(i * 40L).setDuration(220).start()
        }
    }

    private fun menuSeparacion(ancla: View, s: Separacion) {
        val m = PopupMenu(this, ancla)
        m.menu.add(0, 1, 0, "Compartir la voz")
        m.menu.add(0, 2, 1, "Compartir la pista")
        m.menu.add(0, 3, 2, "Quitar de la lista")
        m.menu.add(0, 4, 3, "Borrar los archivos")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> compartir(Uri.parse(s.voz))
                2 -> compartir(Uri.parse(s.pista))
                3 -> { Biblioteca.quitar(this, s, false); pintarLista() }
                4 -> MaterialAlertDialogBuilder(this)
                    .setTitle("¿Borrar «${s.titulo}»?")
                    .setMessage("Se borran la voz y la pista de Música › Resonix. La canción original no se toca.")
                    .setPositiveButton("Borrar") { _, _ -> detener(); Biblioteca.quitar(this, s, true); pintarLista() }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            true
        }
        m.show()
    }

    private fun compartir(uri: Uri) {
        try {
            val u = if (uri.scheme == "file") androidx.core.content.FileProvider.getUriForFile(this, "$packageName.archivos", java.io.File(uri.path!!)) else uri
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("audio/mp4")
                .putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Compartir"))
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo compartir", Toast.LENGTH_SHORT).show()
        }
    }

    // ================= Reproductor =================

    private fun prepararReproductor() {
        findViewById<ImageButton>(R.id.repPausa).setOnClickListener {
            val r = reproductor ?: return@setOnClickListener
            if (r.isPlaying) r.pause() else r.start()
            pintarReproductor()
        }
        findViewById<View>(R.id.repDetener).setOnClickListener { detener() }
        findViewById<SeekBar>(R.id.repPosicion).setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, deUsuario: Boolean) {
                if (deUsuario) reproductor?.seekTo(p)
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
    }

    private fun reproducir(uri: Uri, titulo: String) {
        detener()
        val r = MediaPlayer()
        try {
            r.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            r.setDataSource(this, uri)
            r.setOnPreparedListener {
                it.start()
                findViewById<SeekBar>(R.id.repPosicion).max = it.duration
                pintarReproductor()
            }
            r.setOnCompletionListener { pintarReproductor() }
            r.setOnErrorListener { _, _, _ ->
                Toast.makeText(this, "No se pudo reproducir. ¿Borraste el archivo?", Toast.LENGTH_LONG).show()
                detener(); true
            }
            reproductor = r
            sesionReproductor = r.audioSessionId
            if (Ecualizador.activo(this)) Ecualizador.conectar(this, sesionReproductor, "Resonix")
            r.prepareAsync()
        } catch (e: Exception) {
            r.release(); reproductor = null
            Toast.makeText(this, "No se pudo reproducir. ¿Borraste el archivo?", Toast.LENGTH_LONG).show()
            return
        }
        findViewById<TextView>(R.id.repTitulo).text = titulo
        val card = findViewById<View>(R.id.reproductor)
        if (card.visibility != View.VISIBLE) {
            card.visibility = View.VISIBLE
            card.translationY = 120f; card.animate().translationY(0f).setDuration(200).start()
        }
        reloj.removeCallbacks(tic); reloj.post(tic)
    }

    /** Si se prende o apaga el ecualizador mientras suena algo en Resonix */
    private fun reconectarReproductor() {
        if (reproductor == null || sesionReproductor == 0) return
        if (Ecualizador.activo(this)) Ecualizador.conectar(this, sesionReproductor, "Resonix")
        else Ecualizador.desconectar(sesionReproductor)
    }

    private fun detener() {
        reloj.removeCallbacks(tic)
        if (sesionReproductor != 0) Ecualizador.desconectar(sesionReproductor)
        sesionReproductor = 0
        reproductor?.let { try { it.stop() } catch (_: Exception) { }; it.release() }
        reproductor = null
        findViewById<View>(R.id.reproductor)?.visibility = View.GONE
    }

    private fun pintarReproductor() {
        val r = reproductor ?: return
        val pos = try { r.currentPosition } catch (_: Exception) { 0 }
        val dur = try { r.duration } catch (_: Exception) { 0 }
        findViewById<SeekBar>(R.id.repPosicion).progress = pos
        findViewById<TextView>(R.id.repTiempo).text =
            DateUtils.formatElapsedTime(pos / 1000L) + " / " + DateUtils.formatElapsedTime(dur.coerceAtLeast(0) / 1000L)
        val sonando = try { r.isPlaying } catch (_: Exception) { false }
        findViewById<ImageButton>(R.id.repPausa).apply {
            setImageResource(if (sonando) R.drawable.ic_pausa else R.drawable.ic_play)
            contentDescription = if (sonando) "Pausar" else "Reproducir"
        }
    }

    // ================= Acerca de =================

    private fun acercaDe() {
        val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "" }
        MaterialAlertDialogBuilder(this)
            .setTitle("Resonix $version")
            .setMessage(
                "Ecualizador y karaoke gratis, sin anuncios y sin cuentas.\n\n" +
                "La separación de voz y pista usa el modelo Spleeter de Deezer (licencia MIT) y funciona sin internet: " +
                "tus canciones no salen del teléfono.\n\n" +
                "Úsala con música que tengas derecho a usar.\n\n" +
                "App hecha por Felipe con ayuda de Claude (IA de Anthropic). Código abierto (GPL-3.0)."
            )
            .setPositiveButton("Cerrar", null)
            .setNeutralButton("Código fuente") { _, _ ->
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/mscripst505-sys/Resonix"))) } catch (_: Exception) { }
            }
            .show()
    }
}

# Resonix

Ecualizador y karaoke para Android. Gratis, sin anuncios y sin cuentas.

**Página de descarga:** https://mscripst505-sys.github.io/Resonix/

**Descarga directa:** [Resonix.apk (última versión)](https://github.com/mscripst505-sys/Resonix/releases/latest/download/Resonix.apk)

## Qué hace

- **Ecualizador de 5 bandas** (graves, bajos, medios, voces y agudos) con estilos listos: Más bajos, Bajos extremos, Voces claras, Agudos brillantes, Pop, Rock, Electrónica y Reggaetón.
  - Se conecta solo a Spotify y a las apps que avisan cuando suenan.
  - Para las demás usa el modo global (depende de la marca del teléfono).
  - Botón en los ajustes rápidos para prenderlo o apagarlo.
- **Karaoke:** elige una canción de tu teléfono y la inteligencia artificial la separa en **solo voz** y **solo pista**. Todo pasa en el teléfono, sin internet. Los archivos quedan en Música › Resonix.
- Se actualiza sola desde GitHub.

## Cómo funciona la separación

Usa el modelo **Spleeter 2stems** de Deezer (licencia MIT), convertido a TensorFlow Lite.
La conversión está en [`herramientas/convertir.py`](herramientas/convertir.py) y la misma separación en Python, para comparar, en [`herramientas/separar.py`](herramientas/separar.py).
En cada versión, GitHub abre la app en un teléfono virtual, separa una mezcla de prueba y mide qué tan limpia quedó la voz.

Úsala con música que tengas derecho a usar.

## Créditos

App hecha por Felipe con ayuda de Claude (IA de Anthropic). Código abierto bajo GPL-3.0.
Modelo de separación: [Spleeter](https://github.com/deezer/spleeter) © Deezer, licencia MIT (ver [LICENCIAS-TERCEROS.md](LICENCIAS-TERCEROS.md)).

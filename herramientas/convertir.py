"""Reconstruye el U-Net de Spleeter 2stems (Deezer, MIT) en Keras, carga los pesos
del checkpoint original y lo exporta a TFLite para Android.

Entrada del modelo: magnitud del espectrograma (1, 512, 1024, 2)
Salida: máscaras de voz y de pista (1, 512, 1024, 2) cada una, ya normalizadas
(exponente 2, como Spleeter), listas para multiplicar el espectrograma complejo."""
import numpy as np, tensorflow as tf, sys
from tensorflow import keras
from tensorflow.keras import layers as L

T, F = 512, 1024
ck = tf.train.load_checkpoint('/home/claude/resonix-ml/model')


def var(n):
    return ck.get_tensor(n)


def unet(x, c, d, b):
    """c, d, b: índices iniciales de conv2d, conv2d_transpose y batch_normalization"""
    def nm(base, i):
        return base if i == 0 else f'{base}_{i}'

    def conv(t, i, f):
        lay = L.Conv2D(f, 5, strides=2, padding='same')
        out = lay(t)
        lay.set_weights([var(nm('conv2d', i) + '/kernel'), var(nm('conv2d', i) + '/bias')])
        return out

    def deconv(t, i, f):
        lay = L.Conv2DTranspose(f, 5, strides=2, padding='same')
        out = lay(t)
        lay.set_weights([var(nm('conv2d_transpose', i) + '/kernel'), var(nm('conv2d_transpose', i) + '/bias')])
        return out

    def bn(t, i):
        lay = L.BatchNormalization(axis=-1, epsilon=1e-3)
        out = lay(t, training=False)
        n = nm('batch_normalization', i)
        lay.set_weights([var(n + '/gamma'), var(n + '/beta'), var(n + '/moving_mean'), var(n + '/moving_variance')])
        return out

    lrelu = lambda t: L.LeakyReLU(0.2)(t)
    convs = []
    h = x
    for k, f in enumerate([16, 32, 64, 128, 256, 512]):
        cv = conv(h, c + k, f)
        convs.append(cv)
        h = lrelu(bn(cv, b + k))
    # Decodificador (las uniones usan la salida de la convolución antes de normalizar, como en Spleeter)
    u = deconv(convs[5], d + 0, 256); u = L.ReLU()(u); u = bn(u, b + 6); u = L.Concatenate()([convs[4], u])
    u = deconv(u, d + 1, 128); u = L.ReLU()(u); u = bn(u, b + 7); u = L.Concatenate()([convs[3], u])
    u = deconv(u, d + 2, 64); u = L.ReLU()(u); u = bn(u, b + 8); u = L.Concatenate()([convs[2], u])
    u = deconv(u, d + 3, 32); u = L.ReLU()(u); u = bn(u, b + 9); u = L.Concatenate()([convs[1], u])
    u = deconv(u, d + 4, 16); u = L.ReLU()(u); u = bn(u, b + 10); u = L.Concatenate()([convs[0], u])
    u = deconv(u, d + 5, 1); u = L.ReLU()(u); u = bn(u, b + 11)
    last = L.Conv2D(2, 4, dilation_rate=2, padding='same', activation='sigmoid')
    m = last(u)
    i = c + 6
    last.set_weights([var(nm('conv2d', i) + '/kernel'), var(nm('conv2d', i) + '/bias')])
    return L.Multiply()([m, x])


entrada = keras.Input((T, F, 2), batch_size=1, name='espectrograma')
voz = unet(entrada, 0, 0, 0)          # primer U-Net: vocals
pista = unet(entrada, 7, 6, 12)       # segundo U-Net: accompaniment
eps = 1e-10
v2 = voz * voz
p2 = pista * pista
suma = v2 + p2 + eps
mascara_voz = (v2 + eps / 2) / suma
mascara_pista = (p2 + eps / 2) / suma
modelo = keras.Model(entrada, [mascara_voz, mascara_pista])

if __name__ == '__main__':
    modelo.save('/home/claude/resonix-ml/spleeter2.keras')
    conv = tf.lite.TFLiteConverter.from_keras_model(modelo)
    conv.optimizations = [tf.lite.Optimize.DEFAULT]
    conv.target_spec.supported_types = [tf.float16]
    open('/home/claude/resonix-ml/separador.tflite', 'wb').write(conv.convert())
    print('listo')

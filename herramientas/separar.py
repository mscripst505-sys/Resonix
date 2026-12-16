"""Separación en numpy + TFLite, idéntica a la que hará la app en Kotlin."""
import numpy as np, soundfile as sf, sys, time
import tensorflow as tf
N, HOP, T, F = 4096, 1024, 512, 1024
win = 0.5 - 0.5 * np.cos(2 * np.pi * np.arange(N) / N)   # Hann periódica

def separar(x, modelo='separador.tflite'):
    n = len(x)
    xp = np.concatenate([np.zeros((N, 2)), x, np.zeros((N + HOP * T, 2))])  # relleno inicial como Spleeter
    nframes = (N + n) // HOP + 1
    nframes = ((nframes + T - 1) // T) * T
    it = tf.lite.Interpreter(model_path=modelo, num_threads=2); it.allocate_tensors()
    ent = it.get_input_details()[0]['index']; sal = [o['index'] for o in it.get_output_details()]
    out_v = np.zeros_like(xp); out_p = np.zeros_like(xp)
    for c0 in range(0, nframes, T):
        S = np.zeros((T, N // 2 + 1, 2), complex)
        for k in range(T):
            s = (c0 + k) * HOP
            S[k] = np.fft.rfft(xp[s:s + N] * win[:, None], axis=0)
        it.set_tensor(ent, np.abs(S[:, :F, :]).astype(np.float32)[None])
        it.invoke()
        o = it.get_tensor(sal[0])[0]
        mv, mp = o[..., 0:2], o[..., 2:4]
        for m, out in ((mv, out_v), (mp, out_p)):
            full = np.concatenate([m, np.repeat(m.mean(axis=1, keepdims=True), N // 2 + 1 - F, axis=1)], axis=1)
            Y = S * full
            for k in range(T):
                s = (c0 + k) * HOP
                out[s:s + N] += np.fft.irfft(Y[k], n=N, axis=0) * win[:, None]
    return out_v[N:N + n] / 1.5, out_p[N:N + n] / 1.5

def sdr(ref, est):
    return 10 * np.log10(np.sum(ref ** 2) / (np.sum((ref - est) ** 2) + 1e-12))

it0 = tf.lite.Interpreter(model_path='separador.tflite'); it0.allocate_tensors()
print([o['name'] for o in it0.get_output_details()])
sal_orden = int(sys.argv[1]) if len(sys.argv) > 1 else 0
x, sr = sf.read('mezcla.wav'); rv, _ = sf.read('ref_voz.wav'); rm, _ = sf.read('ref_musica.wav')
t0 = time.time(); v, p = separar(x); print('tiempo', round(time.time() - t0, 1), 's')
print('SDR voz', round(sdr(rv, v), 2), 'dB | SDR pista', round(sdr(rm, p), 2), 'dB | reconstrucción', round(sdr(x, v + p), 1), 'dB')
print('SDR si no se separa (mezcla vs voz)', round(sdr(rv, x), 2))
sf.write('salida_voz.wav', v, sr); sf.write('salida_pista.wav', p, sr)

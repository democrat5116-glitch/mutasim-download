package com.iq.agent.voice

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Lightweight on-device speaker recognition: MFCC statistics (mean + std of 19 cepstra and their
 * deltas) compared with cosine similarity. Good enough to greet the owner – NOT a security lock.
 */
object VoiceId {
    private const val RATE = 16_000
    private const val FRAME = 400
    private const val HOP = 160
    private const val NFFT = 512
    private const val MELS = 32
    private const val CEPS = 19

    @SuppressLint("MissingPermission")
    suspend fun record(seconds: Float = 3f): ShortArray = withContext(Dispatchers.IO) {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, 4096))
        val total = (RATE * seconds).toInt()
        val out = ShortArray(total)
        try {
            rec.startRecording()
            var n = 0
            while (n < total) {
                val r = rec.read(out, n, min(2048, total - n))
                if (r <= 0) break
                n += r
            }
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
        out
    }

    private val window = FloatArray(FRAME) { (0.54 - 0.46 * cos(2 * PI * it / (FRAME - 1))).toFloat() }

    private val melBank: Array<FloatArray> by lazy {
        fun hz2mel(h: Double) = 2595 * log10(1 + h / 700)
        fun mel2hz(m: Double) = 700 * (Math.pow(10.0, m / 2595) - 1)
        val lo = hz2mel(80.0); val hi = hz2mel(7600.0)
        val pts = DoubleArray(MELS + 2) { mel2hz(lo + (hi - lo) * it / (MELS + 1)) }
        val bins = pts.map { (it / RATE * NFFT).toInt() }
        Array(MELS) { m ->
            FloatArray(NFFT / 2 + 1) { k ->
                val l = bins[m]; val c = bins[m + 1]; val r = bins[m + 2]
                when {
                    k in l until c -> (k - l).toFloat() / max(1, c - l)
                    k in c..r -> (r - k).toFloat() / max(1, r - c)
                    else -> 0f
                }
            }
        }
    }

    private fun fftPower(frame: FloatArray): FloatArray {
        val re = DoubleArray(NFFT); val im = DoubleArray(NFFT)
        for (i in frame.indices) re[i] = frame[i].toDouble()
        var j = 0
        for (i in 1 until NFFT) {
            var bit = NFFT shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
        }
        var len = 2
        while (len <= NFFT) {
            val ang = -2 * PI / len
            for (i in 0 until NFFT step len) for (k in 0 until len / 2) {
                val wr = cos(ang * k); val wi = kotlin.math.sin(ang * k)
                val ur = re[i + k]; val ui = im[i + k]
                val vr = re[i + k + len / 2] * wr - im[i + k + len / 2] * wi
                val vi = re[i + k + len / 2] * wi + im[i + k + len / 2] * wr
                re[i + k] = ur + vr; im[i + k] = ui + vi
                re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
            }
            len = len shl 1
        }
        return FloatArray(NFFT / 2 + 1) { ((re[it] * re[it] + im[it] * im[it]) / NFFT).toFloat() }
    }

    /** Returns null if there was not enough speech. */
    fun embed(pcm: ShortArray): FloatArray? {
        val nFrames = (pcm.size - FRAME) / HOP
        if (nFrames < 20) return null
        val energies = FloatArray(nFrames)
        val ceps = ArrayList<FloatArray>(nFrames)
        val frame = FloatArray(FRAME)
        for (f in 0 until nFrames) {
            var e = 0.0
            var prev = 0f
            for (i in 0 until FRAME) {
                val s = pcm[f * HOP + i] / 32768f
                val emph = s - 0.97f * prev
                prev = s
                frame[i] = emph * window[i]
                e += s * s
            }
            energies[f] = e.toFloat()
            val pow = fftPower(frame)
            val logMel = DoubleArray(MELS) { m ->
                var acc = 0.0
                val fb = melBank[m]
                for (k in fb.indices) acc += fb[k] * pow[k]
                ln(acc + 1e-10)
            }
            ceps += FloatArray(CEPS) { c ->
                var acc = 0.0
                for (m in 0 until MELS) acc += logMel[m] * cos(PI * (c + 1) * (m + 0.5) / MELS)
                acc.toFloat()
            }
        }
        // Keep voiced frames only (energy-based VAD).
        val sorted = energies.sorted()
        val thr = max(sorted[(sorted.size * 0.9).toInt()] * 0.08f, sorted[sorted.size / 5] * 3f)
        val voiced = ceps.indices.filter { energies[it] > thr }
        if (voiced.size < 25) return null
        // Cepstral mean normalisation per utterance removes some mic/room colour.
        val mean = FloatArray(CEPS)
        voiced.forEach { i -> for (c in 0 until CEPS) mean[c] += ceps[i][c] / voiced.size }
        val feats = voiced.map { i -> FloatArray(CEPS) { c -> ceps[i][c] - mean[c] } }
        val deltas = feats.indices.map { i ->
            val a = feats[max(0, i - 2)]; val b = feats[min(feats.lastIndex, i + 2)]
            FloatArray(CEPS) { c -> (b[c] - a[c]) / 4f }
        }
        fun stats(list: List<FloatArray>): Pair<FloatArray, FloatArray> {
            val m = FloatArray(CEPS); val s = FloatArray(CEPS)
            list.forEach { v -> for (c in 0 until CEPS) m[c] += v[c] / list.size }
            list.forEach { v -> for (c in 0 until CEPS) s[c] += (v[c] - m[c]) * (v[c] - m[c]) / list.size }
            return m to FloatArray(CEPS) { sqrt(s[it]) }
        }
        val (_, sd) = stats(feats)
        val (_, dsd) = stats(deltas)
        // Raw (un-normalised) cepstral means carry vocal-tract shape; stds carry dynamics.
        return (mean + sd + dsd).let { v ->
            val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-6f)
            FloatArray(v.size) { v[it] / n }
        }
    }

    fun similarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    /** Average of enrolment embeddings + a threshold derived from how consistent they were. */
    fun enroll(samples: List<FloatArray>): Pair<FloatArray, Float> {
        val n = samples.first().size
        val avg = FloatArray(n)
        samples.forEach { v -> for (i in 0 until n) avg[i] += v[i] / samples.size }
        val norm = sqrt(avg.sumOf { (it * it).toDouble() }).toFloat()
        for (i in 0 until n) avg[i] /= norm
        val selfSims = samples.map { similarity(it, avg) }
        val thr = (selfSims.min() - 0.035f).coerceIn(0.80f, 0.97f)
        return avg to thr
    }
}

/** Speech-to-text (Iraqi Arabic first) + text-to-speech. */
class Speech(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    init {
        tts = TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                val ar = Locale.forLanguageTag("ar-IQ")
                val r = tts?.setLanguage(ar)
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) tts?.setLanguage(Locale.forLanguageTag("ar"))
                tts?.setSpeechRate(1.05f)
            }
        }
    }

    val available: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    fun listen(onPartial: (String) -> Unit, onLevel: (Float) -> Unit, onFinal: (String?) -> Unit) {
        stopSpeaking()
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) = onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) { onFinal(null) }
            override fun onResults(results: Bundle?) {
                onFinal(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
            }
            override fun onPartialResults(partial: Bundle?) {
                partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial)
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-IQ")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ar-IQ")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        })
    }

    fun stopListening() { recognizer?.stopListening() }

    fun speak(text: String) {
        if (!ttsReady || text.isBlank()) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "agent")
    }

    fun stopSpeaking() { tts?.stop() }

    fun release() {
        recognizer?.destroy(); recognizer = null
        tts?.shutdown(); tts = null
    }
}

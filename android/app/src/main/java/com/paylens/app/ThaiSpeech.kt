package com.paylens.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

object ThaiSpeech {
    private val placeTokens = listOf("", "sip", "roi", "phan", "muen", "saen")

    private fun integerToTokens(num: Int): List<String> {
        if (num == 0) return listOf("0")
        val digits = num.toString().map { it.digitToInt() }
        val len = digits.size
        val out = mutableListOf<String>()
        for (i in 0 until len) {
            val d = digits[i]
            val place = len - 1 - i
            if (d == 0) continue
            when (place) {
                1 -> when (d) {
                    1 -> out.add("sip")
                    2 -> { out.add("yi"); out.add("sip") }
                    else -> { out.add(d.toString()); out.add("sip") }
                }
                0 -> if (d == 1 && len > 1) out.add("et") else out.add(d.toString())
                else -> { out.add(d.toString()); out.add(placeTokens[place]) }
            }
        }
        return out
    }

    fun amountToTokens(satang: Long, demo: Boolean): List<String> {
        val baht = (satang / 100L).toInt()
        val rem = (satang % 100L).toInt()
        val out = mutableListOf<String>()
        if (demo) out.add("demo")
        out.add("pay")
        if (baht > 0) {
            out.addAll(integerToTokens(baht))
            out.add("baht")
        }
        if (rem > 0) {
            out.addAll(integerToTokens(rem))
            out.add("satang")
        }
        return out
    }

    private fun playToneSequence(notes: List<Triple<Double, Double, Double>>) {
        val sampleRate = 44100
        val totalSec = notes.maxOf { it.second + it.third } + 0.04
        val numSamples = (totalSec * sampleRate).toInt()
        val pcm = ShortArray(numSamples)
        for ((freq, startSec, durSec) in notes) {
            val startIdx = (startSec * sampleRate).toInt()
            val len = (durSec * sampleRate).toInt()
            for (i in 0 until len) {
                val idx = startIdx + i
                if (idx >= numSamples) break
                val t = i.toDouble() / sampleRate
                val env = (if (t < 0.012) t / 0.012 else 1.0) * exp(-t * (5.5 / durSec))
                val sample = sin(2.0 * PI * freq * t) * env * 0.42
                val mixed = pcm[idx] / 32767.0 + sample
                pcm[idx] = (mixed.coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort()
            }
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(pcm, 0, pcm.size)
        track.play()
        Thread.sleep((totalSec * 1000).toLong())
        track.release()
    }

    suspend fun playErrorTone() = withContext(Dispatchers.IO) {
        try {
            playToneSequence(
                listOf(
                    Triple(300.0, 0.0, 0.13),
                    Triple(210.0, 0.14, 0.18)
                )
            )
        } catch (_: Exception) {
        }
    }

    suspend fun announcePayment(context: Context, satang: Long, demo: Boolean) {
        val speed = PaymentStore(context).speechSpeed()
        // 1. Coin chime SFX (B5 -> E6)
        withContext(Dispatchers.IO) {
            try {
                playToneSequence(
                    listOf(
                        Triple(987.77, 0.0, 0.14),
                        Triple(1318.51, 0.085, 0.42)
                    )
                )
            } catch (_: Exception) {
            }
        }

        val phrase = withContext(Dispatchers.IO) {
            buildPhrase(context, amountToTokens(satang, demo))
        }
        if (phrase.size <= 44) return
        suspendCancellableCoroutine<Unit> { cont ->
            val player = MediaPlayer()
            val finished = java.util.concurrent.atomic.AtomicBoolean()
            fun finish() {
                if (finished.compareAndSet(false, true)) {
                    player.release()
                    if (cont.isActive) cont.resume(Unit)
                }
            }
            try {
                player.setDataSource(PhraseSource(phrase))
                player.setOnCompletionListener { finish() }
                player.setOnErrorListener { _, _, _ -> finish(); true }
                player.setOnPreparedListener {
                    if (!finished.get()) {
                        runCatching {
                            it.playbackParams = android.media.PlaybackParams()
                                .allowDefaults().setPitch(1f).setSpeed(speed)
                        }
                        runCatching { it.start() }.onFailure { finish() }
                    }
                }
                player.prepareAsync()
                cont.invokeOnCancellation {
                    android.os.Handler(android.os.Looper.getMainLooper()).post { finish() }
                }
            } catch (_: Exception) {
                finish()
            }
        }
    }

    // One mono PCM16 WAV in memory for the entire utterance. No player restart between words.
    private fun buildPhrase(context: Context, tokens: List<String>): ByteArray {
        val data = java.io.ByteArrayOutputStream()
        for ((i, token) in tokens.withIndex()) {
            context.assets.open("voice/th_$token.pcm").use { it.copyTo(data) }
            val gapMs = when {
                i == tokens.lastIndex -> 40
                token == "demo" -> 90
                token == "pay" -> 65
                token == "baht" -> 35
                else -> 0
            }
            if (gapMs > 0) data.write(ByteArray(48 * gapMs))
        }
        val size = data.size()
        return java.nio.ByteBuffer.allocate(44 + size).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + size)
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(24000)
            putInt(48000)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(size)
            put(data.toByteArray())
        }.array()
    }

    private class PhraseSource(private val data: ByteArray) : android.media.MediaDataSource() {
        override fun getSize() = data.size.toLong()
        override fun close() = Unit
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            if (position < 0 || position >= data.size) return -1
            val start = position.toInt()
            val count = minOf(size, data.size - start)
            data.copyInto(buffer, offset, start, start + count)
            return count
        }
    }
}

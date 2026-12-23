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

    private fun tokenToResId(token: String): Int = when (token) {
        "0" -> R.raw.th_0
        "1" -> R.raw.th_1
        "2" -> R.raw.th_2
        "3" -> R.raw.th_3
        "4" -> R.raw.th_4
        "5" -> R.raw.th_5
        "6" -> R.raw.th_6
        "7" -> R.raw.th_7
        "8" -> R.raw.th_8
        "9" -> R.raw.th_9
        "et" -> R.raw.th_et
        "yi" -> R.raw.th_yi
        "sip" -> R.raw.th_sip
        "roi" -> R.raw.th_roi
        "phan" -> R.raw.th_phan
        "muen" -> R.raw.th_muen
        "saen" -> R.raw.th_saen
        "demo" -> R.raw.th_demo
        "pay" -> R.raw.th_pay
        "baht" -> R.raw.th_baht
        "satang" -> R.raw.th_satang
        else -> 0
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

        // 2. Play bundled Premwadee Thai voice clips sequentially
        val tokens = amountToTokens(satang, demo)
        for (token in tokens) {
            val resId = tokenToResId(token)
            if (resId == 0) continue
            suspendCancellableCoroutine { cont ->
                var mp: MediaPlayer? = null
                try {
                    mp = MediaPlayer.create(context, resId)
                    if (mp == null) {
                        if (cont.isActive) cont.resume(Unit)
                        return@suspendCancellableCoroutine
                    }
                    mp.setOnCompletionListener { player ->
                        player.release()
                        if (cont.isActive) cont.resume(Unit)
                    }
                    mp.setOnErrorListener { player, _, _ ->
                        player.release()
                        if (cont.isActive) cont.resume(Unit)
                        true
                    }
                    cont.invokeOnCancellation {
                        try { mp.release() } catch (_: Exception) {}
                    }
                    mp.start()
                } catch (_: Exception) {
                    try { mp?.release() } catch (_: Exception) {}
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
    }
}

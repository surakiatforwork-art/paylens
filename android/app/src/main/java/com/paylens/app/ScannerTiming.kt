package com.paylens.app

// Aggregate timing only. Never log frames, amounts or QR payloads.
internal class ScannerTiming {
    private var first = 0L
    private var count = 0
    private var ml = 0L
    private var fallback = 0L

    fun record(start: Long, mlDone: Long, end: Long, decoded: Boolean) {
        if (first == 0L) first = start
        count++
        ml += mlDone - start
        fallback += end - mlDone
        if (count % 30 == 0 || decoded) {
            android.util.Log.d("PayLensTiming",
                "frames=$count elapsedMs=${(end-first)/1000000} mlAvgUs=${ml/count/1000} extraAvgUs=${fallback/count/1000} decoded=$decoded")
        }
    }
}

package com.meshtrx.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.meshtrx.app.model.RangePoint
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Проверка дальности: раз в [INTERVAL_MS] нода спрашивает выбранную, та
 * отвечает сама. Каждая проба — точка с координатами телефона на момент
 * запроса: ответила или нет и с каким сигналом в обе стороны.
 *
 * Живёт в службе, а не на экране: проверяют на ходу, телефон в кармане.
 */
class RangeTest(private val send: (shortId: String, seq: Int) -> Boolean) {

    companion object {
        // Четыре секунды: запрос и ответ занимают эфир на десятки миллисекунд,
        // так что разговору в канале проверка почти не мешает, а точек на
        // прогулке набирается достаточно.
        const val INTERVAL_MS = 4000L
        // Ответ приходит за ~100 мс; три секунды — с большим запасом на занятый эфир
        const val TIMEOUT_MS = 3000L
        // Сколько проб держим: при 4 с это больше двух часов ходьбы
        const val MAX_POINTS = 2000
    }

    private val handler = Handler(Looper.getMainLooper())
    private var seq = 0
    private var pending: RangePoint? = null
    private var shortId = ""

    private val tick = object : Runnable {
        override fun run() {
            if (ServiceState.rangeRunning.value != true) return
            sendNext()
            handler.postDelayed(this, INTERVAL_MS)
        }
    }

    private val timeout = Runnable { closePending(null) }

    fun start(deviceId: String, name: String) {
        stop()
        shortId = deviceId.takeLast(4)
        ServiceState.rangeTargetId.value = deviceId
        ServiceState.rangeTargetName.value = name
        // Новая нода — новый замер: точки до чужой ноды смешивать нельзя
        if (ServiceState.rangePoints.value?.isNotEmpty() == true &&
            lastTarget != deviceId) {
            ServiceState.rangePoints.value = emptyList()
        }
        lastTarget = deviceId
        ServiceState.rangeRunning.value = true
        handler.post(tick)
    }

    private var lastTarget: String? = null

    fun stop() {
        handler.removeCallbacks(tick)
        handler.removeCallbacks(timeout)
        closePending(null)
        ServiceState.rangeRunning.value = false
    }

    fun clear() {
        stop()
        ServiceState.rangePoints.value = emptyList()
    }

    private fun sendNext() {
        // Предыдущий так и не ответил — засчитать потерю до нового запроса
        closePending(null)
        seq = (seq + 1) and 0xFF
        val p = RangePoint(seq, System.currentTimeMillis(),
            ServiceState.myLat.value, ServiceState.myLon.value, ok = false)
        if (!send(shortId, seq)) {
            // Нода не на связи — пробу не засчитываем вовсе: это не потеря в эфире
            return
        }
        pending = p
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, TIMEOUT_MS)
    }

    /** Ответ ноды: [cmd, seq, from0, from1, up_rssi(2), up_snr,
     *  down_rssi(2), down_snr, their_tx]. Вызывается из потока BLE. */
    fun onResult(data: ByteArray) {
        if (data.size < 10) return
        val s = data[1].toInt() and 0xFF
        val from = String.format("%02X%02X", data[2].toInt() and 0xFF, data[3].toInt() and 0xFF)
        val up = ((data[4].toInt() and 0xFF) or (data[5].toInt() shl 8)).toShort().toInt()
        val upSnr = data[6].toInt()
        val down = ((data[7].toInt() and 0xFF) or (data[8].toInt() shl 8)).toShort().toInt()
        val downSnr = data[9].toInt()
        val tx = if (data.size >= 11) data[10].toInt() else null
        handler.post {
            val p = pending ?: return@post
            if (p.seq != s || !from.equals(shortId, ignoreCase = true)) return@post
            handler.removeCallbacks(timeout)
            closePending(p.copy(ok = true, upRssi = up, upSnr = upSnr,
                downRssi = down, downSnr = downSnr, theirTxPower = tx))
        }
    }

    private fun closePending(answered: RangePoint?) {
        val p = answered ?: pending ?: return
        pending = null
        val list = (ServiceState.rangePoints.value ?: emptyList()) + p
        ServiceState.rangePoints.value =
            if (list.size > MAX_POINTS) list.takeLast(MAX_POINTS) else list
    }

    /** Выгрузка в CSV — открывается в любой таблице, координаты ложатся на карту. */
    fun exportCsv(ctx: Context): File? {
        val pts = ServiceState.rangePoints.value ?: return null
        if (pts.isEmpty()) return null
        val ts = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
        val f = File(ctx.cacheDir, "meshtrx-range-$ts.csv")
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val target = ServiceState.rangeTargetName.value ?: ""
        f.bufferedWriter().use { w ->
            w.write("time,target,seq,lat,lon,answered,up_rssi,up_snr,down_rssi,down_snr,their_tx_dbm\n")
            for (p in pts) {
                w.write(listOf(
                    fmt.format(Date(p.timeMs)), target.replace(",", " "), p.seq,
                    p.lat?.let { "%.6f".format(Locale.US, it) } ?: "",
                    p.lon?.let { "%.6f".format(Locale.US, it) } ?: "",
                    if (p.ok) 1 else 0,
                    p.upRssi ?: "", p.upSnr ?: "", p.downRssi ?: "", p.downSnr ?: "",
                    p.theirTxPower ?: ""
                ).joinToString(","))
                w.write("\n")
            }
        }
        return f
    }
}

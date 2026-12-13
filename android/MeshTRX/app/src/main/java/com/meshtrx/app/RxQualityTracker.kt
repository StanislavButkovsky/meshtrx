package com.meshtrx.app

import android.os.Handler
import android.os.Looper
import com.meshtrx.app.model.RxQuality

/**
 * Считает, сколько пакетов принятой фразы дошло и шла ли она через
 * ретранслятор. Номера пакетов у отправителя сквозные, поэтому ожидаемое
 * число — разница между первым и последним номером фразы.
 *
 * Человек слышит рваный голос и не знает, норма это или поломка: через
 * ретранслятор половина пакетов теряется всегда, напрямую — нет. Без этой
 * цифры в группе решили, что голос через ретранслятор не проходит вовсе.
 *
 * Данные (seq, ttl, уровень) прошивка шлёт с 4.4.43; со старой трекер молчит.
 */
class RxQualityTracker {

    companion object {
        // Отправитель ставит TTL 2, ретранслятор уменьшает на один
        private const val TTL_DEFAULT = 2
        // Конец фразы, если последний пакет с флагом конца потерялся
        private const val PHRASE_GAP_MS = 1500L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var sender = ""
    private var firstSeq = -1
    private var lastSeq = -1
    private val seen = HashSet<Int>()
    private var relayed = 0
    private var rssiSum = 0
    private var snrSum = 0

    private val finish = Runnable { publish() }

    /**
     * Учесть пакет. Возвращает false, если это повтор уже принятого пакета
     * (тот же пакет пришёл и напрямую, и через ретранслятор) — его не надо
     * проигрывать второй раз: голос растягивался бы и заикался.
     */
    @Synchronized
    fun onPacket(senderId: String, seq: Int, ttl: Int, rssi: Int, snr: Int,
                 start: Boolean, end: Boolean): Boolean {
        val now = System.currentTimeMillis()
        // Хвост уже закрытой фразы: копия от ретранслятора приходит позже
        // прямой. Без этой проверки она открывала бы «новую фразу» из одного
        // пакета и затирала итог настоящей.
        if (senderId == doneSender && now - doneAt < 3000 &&
            inWindow(seq, doneFirst, doneLast)) return false

        val sameRun = firstSeq >= 0 && senderId == sender
        // Флаг начала несут два пакета подряд — будящий и первый голосовой,
        // поэтому начало в двух номерах от первого — это та же фраза.
        val newPhrase = !sameRun || (start && ((seq - firstSeq) and 0xFF) > 2)
        if (newPhrase) {
            if (firstSeq >= 0) publishLocked()
            reset(senderId, seq)
        }
        if (!seen.add(seq)) return false
        // Номер может перейти через 255 → 0 внутри фразы
        if (((seq - firstSeq) and 0xFF) > ((lastSeq - firstSeq) and 0xFF)) lastSeq = seq
        if (ttl < TTL_DEFAULT) relayed++
        rssiSum += rssi
        snrSum += snr
        handler.removeCallbacks(finish)
        if (end) handler.post(finish) else handler.postDelayed(finish, PHRASE_GAP_MS)
        return true
    }

    private var doneSender = ""
    private var doneFirst = 0
    private var doneLast = 0
    private var doneAt = 0L

    private fun inWindow(seq: Int, first: Int, last: Int): Boolean =
        ((seq - first) and 0xFF) <= ((last - first) and 0xFF)

    private fun reset(senderId: String, seq: Int) {
        sender = senderId
        firstSeq = seq
        lastSeq = seq
        seen.clear()
        relayed = 0
        rssiSum = 0
        snrSum = 0
    }

    @Synchronized
    private fun publish() = publishLocked()

    private fun publishLocked() {
        val n = seen.size
        if (n == 0 || firstSeq < 0) return
        val expected = ((lastSeq - firstSeq) and 0xFF) + 1
        ServiceState.lastRxQuality.postValue(RxQuality(
            senderId = sender,
            received = n,
            expected = expected.coerceAtLeast(n),
            // Через ретранслятор — если так пришло большинство пакетов фразы
            viaRepeater = relayed * 2 > n,
            avgRssi = rssiSum / n,
            avgSnr = snrSum / n
        ))
        doneSender = sender
        doneFirst = firstSeq
        doneLast = lastSeq
        doneAt = System.currentTimeMillis()
        firstSeq = -1
        seen.clear()
    }
}

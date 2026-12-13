package com.meshtrx.app.model

import android.bluetooth.BluetoothDevice

enum class BleState { DISCONNECTED, SCANNING, CONNECTING, CONNECTED }
enum class TxMode { PTT, VOX }
enum class ListenMode { ALL, PRIVATE_ONLY }
// ACCEPTED — рация адресата приняла, но телефона у неё нет: сообщение ждёт
// на рации и будет показано, когда человек подключится (с 4.4.32).
enum class MessageStatus { SENDING, SENT, ACCEPTED, DELIVERED, FAILED }

data class ChatMessage(
    val id: Long,
    val text: String,
    val isOutgoing: Boolean,
    val senderId: String,      // кто отправил (deviceId или "me")
    val senderName: String = "",// позывной отправителя
    val destId: String? = null, // кому (deviceId), null = broadcast
    val destName: String? = null,// позывной получателя
    val rssi: Int?,
    val status: MessageStatus,
    val time: String,
    val timeMs: Long = System.currentTimeMillis(),
    val voicePath: String? = null,  // путь к .c2 файлу голосового сообщения
    // Номер, под которым сообщение ушло в эфир. По нему приходит подтверждение
    // доставки, и без него сопоставить ответ с сообщением нечем: время
    // отправки к номеру никакого отношения не имеет.
    val seq: Int? = null,
    // Было ли сообщение зашифровано. null — прошивка старая и не сказала;
    // false при заданном ключе означает, что сообщение пришло открытым.
    val encrypted: Boolean? = null,
    // Пришло лично нам, а не в общий чат. У исходящих не заполняется: там
    // адресат и так есть в destId. Нужен для уведомлений — личное сообщение и
    // общий разговор стоят разного.
    val toMe: Boolean = false
)

data class Peer(
    val deviceId: String,
    val callSign: String,
    val rssi: Int,
    val snr: Int,
    val txPower: Int,
    val batteryPct: Int?,
    val lastSeenMs: Long,
    val lat: Double? = null,  // null если GPS недоступен
    val lon: Double? = null,
    // Станция работает ретранслятором — приходит флагом в маяке. Для человека
    // это главное, что он хочет знать про сеть: дотянется ли его голос дальше
    // собственной слышимости.
    val isRepeater: Boolean = false
)

/** Haversine — расстояние в км между двумя координатами */
fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val R = 6371.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
            Math.sin(dLon / 2) * Math.sin(dLon / 2)
    return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
}

data class RecentCall(
    val deviceId: String,
    val callSign: String,
    val isOutgoing: Boolean,
    val callType: String,      // "ALL", "PRIVATE", "GROUP", "SOS"
    val groupName: String? = null,
    val rssi: Int? = null,
    val timeMs: Long = System.currentTimeMillis()
)

enum class CallType(val code: Int) {
    ALL(0), PRIVATE(1), GROUP(2), EMERGENCY(3);
    companion object {
        fun fromCode(code: Int) = entries.firstOrNull { it.code == code } ?: ALL
    }
}

data class IncomingCall(
    val callType: CallType,
    val senderId: String,
    val callSign: String,
    val lat: Double? = null,
    val lon: Double? = null,
    val callSeq: Int,
    val rssi: Int = 0,
    val timeMs: Long = System.currentTimeMillis()
)

enum class FileStatus { PENDING, TRANSFERRING, DONE, FAILED }

data class FileTransfer(
    val sessionId: Int,
    val fileName: String,
    val fileType: Int,      // 0x01=photo, 0x02=text, 0x03=binary
    val totalSize: Int,
    val chunksTotal: Int,
    val chunksDone: Int,
    val isOutgoing: Boolean,
    val status: FileStatus,
    val timeMs: Long = System.currentTimeMillis(),
    val data: ByteArray? = null, // в памяти (при передаче)
    val localPath: String? = null, // путь к файлу на диске
    val destMac: ByteArray? = null, // адресат (2 байта MAC), null = broadcast
    val destName: String? = null // имя адресата для отображения
) {
    /** Загрузить данные: из RAM или с диска */
    fun loadData(): ByteArray? {
        if (data != null) return data
        val path = localPath ?: return null
        return try { java.io.File(path).readBytes() } catch (_: Exception) { null }
    }
}

data class ScanDevice(
    val device: BluetoothDevice,
    val rssi: Int
)

/** Уровень сигнала для человека.
 *
 *  Ноль дБм — не «нет сигнала», а верх шкалы: приёмник считает уровень как
 *  минус половину беззнакового числа, поэтому выше нуля значение не поднимается
 *  и упирается в него, когда рации стоят рядом. Показывать при этом голый ноль
 *  значит вводить в заблуждение ровно наоборот. */
fun formatRssi(rssi: Int): String = if (rssi >= 0) "≥0dBm" else "${rssi}dBm"

/** Одна проба проверки дальности. Координаты — где стоял телефон в момент
 *  запроса; null, если GPS ещё не поймал. up — как проверяемая нода услышала
 *  запрос, down — как наша нода услышала её ответ. */
data class RangePoint(
    val seq: Int,
    val timeMs: Long,
    val lat: Double?,
    val lon: Double?,
    val ok: Boolean,
    val upRssi: Int? = null,
    val upSnr: Int? = null,
    val downRssi: Int? = null,
    val downSnr: Int? = null,
    val theirTxPower: Int? = null
)

/** Итог принятой фразы: сколько пакетов дошло и каким путём. */
data class RxQuality(
    val senderId: String,
    val received: Int,
    val expected: Int,
    val viaRepeater: Boolean,
    val avgRssi: Int,
    val avgSnr: Int,
    val timeMs: Long = System.currentTimeMillis()
) {
    val percent: Int get() = if (expected > 0) (received * 100 / expected).coerceAtMost(100) else 0
}

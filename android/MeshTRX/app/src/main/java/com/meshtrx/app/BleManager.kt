package com.meshtrx.app

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import java.util.UUID

@SuppressLint("MissingPermission")
class BleManager(private val context: Context) {

    companion object {
        private const val TAG = "BleManager"
        val SERVICE_UUID: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
        val RX_CHAR_UUID: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
        val TX_CHAR_UUID: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")

        const val CMD_AUDIO_TX = 0x01
        const val CMD_AUDIO_RX = 0x02
        const val CMD_PTT_START = 0x03
        const val CMD_PTT_END = 0x04
        const val CMD_SET_CHANNEL = 0x05
        const val CMD_STATUS_UPDATE = 0x06
        const val CMD_SEND_MESSAGE = 0x07
        const val CMD_RECV_MESSAGE = 0x08
        const val CMD_MESSAGE_ACK = 0x09
        const val CMD_SET_SETTINGS = 0x0A
        const val CMD_GET_SETTINGS = 0x0B
        const val CMD_SETTINGS_RESP = 0x0C
        const val CMD_FILE_START = 0x0D
        const val CMD_FILE_CHUNK = 0x0E
        const val CMD_FILE_RECV = 0x0F
        const val CMD_FILE_PROGRESS = 0x10
        const val CMD_SET_TX_MODE = 0x11
        const val CMD_VOX_STATUS = 0x12
        const val CMD_VOX_LEVEL = 0x13
        const val CMD_GET_LOCATION = 0x14
        const val CMD_LOCATION_UPD = 0x15
        const val CMD_BEACON_SENT = 0x16
        const val CMD_PEER_SEEN = 0x17
        // Флаги из маяка (байт 27 в CMD_PEER_SEEN), совпадают с прошивкой
        const val BEACON_FLAG_GPS_VALID = 0x01
        const val BEACON_FLAG_REPEATER = 0x08
        const val CMD_CALL_ALL = 0x18
        const val CMD_CALL_PRIVATE = 0x19
        const val CMD_CALL_GROUP = 0x1A
        const val CMD_CALL_EMERGENCY = 0x1B
        const val CMD_CALL_ACCEPT = 0x1C
        const val CMD_CALL_REJECT = 0x1D
        const val CMD_CALL_CANCEL = 0x1E
        const val CMD_INCOMING_CALL = 0x1F
        const val CMD_CALL_STATUS = 0x20
        const val CMD_PIN_CHECK = 0x25
        const val CMD_PIN_RESULT = 0x26
        const val CMD_FILE_DATA = 0x27
        const val CMD_SET_REPEATER = 0x28
        const val CMD_FILE_END = 0x29
        // File Transfer v2
        const val CMD_FILE_UPLOAD_START = 0x30
        const val CMD_FILE_UPLOAD_DATA = 0x31
        const val CMD_FILE_UPLOAD_STATUS = 0x32
        const val CMD_SCAN_PEERS = 0x33
        const val CMD_SCAN_CHANNELS = 0x34
        const val CMD_SCAN_RESULT = 0x35
        const val CMD_SET_CHANNEL_ALL = 0x36
        const val CMD_SET_KEY = 0x37
        const val CMD_KEY_STATE = 0x38
        const val CMD_GET_FW_VERSION = 0x39
        const val CMD_FW_VERSION = 0x3A
        const val CMD_CRYPTO_ALIEN = 0x3B
        const val CMD_GET_KEY_STATE = 0x3C
        const val CMD_HEAR_PLAINTEXT = 0x3D
        const val CMD_BAND_INFO = 0x3E
        const val CMD_PTT_BUTTON = 0x3F   // нода→телефон: [1/0] нажали/отпустили кнопку PTT на ноде
        // Проверка дальности (прошивка 4.4.43+)
        const val CMD_RANGE_PING = 0x40     // телефон→нода: [dest0, dest1, seq]
        const val CMD_RANGE_RESULT = 0x41   // нода→телефон: см. RangeTest.onResult
    }

    private val bluetoothAdapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private var bluetoothGatt: BluetoothGatt? = null
    private var rxCharacteristic: BluetoothGattCharacteristic? = null
    private var txCharacteristic: BluetoothGattCharacteristic? = null
    private val handler = Handler(Looper.getMainLooper())
    private var scanning = false

    /** Рация на кабеле. Пока порт открыт, все пакеты идут по нему, а не по
     *  Bluetooth: команды и голос у них общие. */
    var usbLink: UsbLink? = null

    var onConnected: (() -> Unit)? = null
    var onDisconnected: (() -> Unit)? = null
    var onDataReceived: ((ByteArray) -> Unit)? = null
    var onScanResult: ((BluetoothDevice, Int) -> Unit)? = null
    var onNeedPin: (() -> Unit)? = null  // запрос PIN от пользователя

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.device.name ?: return
            if (name.startsWith("MeshTRX-")) {
                onScanResult?.invoke(result.device, result.rssi)
            }
        }
    }

    fun startScan() {
        if (scanning) return
        val scanner = bluetoothAdapter?.bluetoothLeScanner ?: return
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(listOf(filter), settings, scanCallback)
        scanning = true
        Log.d(TAG, "Scan started")
        handler.postDelayed({ stopScan() }, 10000)
    }

    fun stopScan() {
        if (!scanning) return
        try { bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback) } catch (_: Exception) {}
        scanning = false
        Log.d(TAG, "Scan stopped")
    }

    // Попытка соединения или живое соединение, о конце которого приложению
    // ещё не сказали. По нему onDisconnected зовётся ровно один раз, откуда
    // бы ни пришёл разрыв: от стека, по таймауту или при выключении Bluetooth.
    @Volatile private var linkOpen = false

    // Таймаут смотрит только на то, появились ли характеристики. Раньше он
    // требовал ещё и живой bluetoothGatt — а когда Bluetooth выключен,
    // connectGatt возвращает null, таймаут молчал, и приложение вечно
    // показывало «соединение».
    private val connectTimeoutRunnable = Runnable {
        if (rxCharacteristic == null) {
            Log.w(TAG, "Connect timeout, closing GATT")
            dropLink("таймаут подключения")
        }
    }

    fun isAdapterOn(): Boolean = bluetoothAdapter?.isEnabled == true

    fun connect(device: BluetoothDevice) {
        stopScan()
        handler.removeCallbacks(connectTimeoutRunnable)
        linkOpen = true
        if (!isAdapterOn()) {
            dropLink("Bluetooth выключен")
            return
        }
        bluetoothGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        if (bluetoothGatt == null) {
            dropLink("connectGatt вернул null")
            return
        }
        Log.d(TAG, "Connecting to ${device.name}")
        handler.postDelayed(connectTimeoutRunnable, 10_000)  // 10 сек таймаут
    }

    /** Закрыть соединение по решению человека: о разрыве не сообщаем — он сам
     *  его попросил, и переподключение здесь ни к чему. */
    fun disconnect() {
        handler.removeCallbacks(connectTimeoutRunnable)
        linkOpen = false
        try { bluetoothGatt?.disconnect() } catch (_: Exception) {}
        try { bluetoothGatt?.close() } catch (_: Exception) {}
        bluetoothGatt = null
        rxCharacteristic = null
        txCharacteristic = null
    }

    /** Соединения больше нет, хотя никто его не закрывал: Bluetooth выключили,
     *  стек сообщил о разрыве, запись не прошла. Закрываем и говорим об этом
     *  приложению — один раз, сколько бы причин ни сошлось. */
    fun dropLink(reason: String) {
        handler.removeCallbacks(connectTimeoutRunnable)
        try { bluetoothGatt?.close() } catch (_: Exception) {}
        bluetoothGatt = null
        rxCharacteristic = null
        txCharacteristic = null
        if (!linkOpen) return
        linkOpen = false
        Log.d(TAG, "Link dropped: $reason")
        handler.post { onDisconnected?.invoke() }
    }

    fun isConnected(): Boolean = usbLink?.isOpen == true || isBleConnected()

    fun isBleConnected(): Boolean = bluetoothGatt != null && rxCharacteristic != null

    @Synchronized
    fun send(data: ByteArray): Boolean {
        usbLink?.let { if (it.isOpen) return it.send(data) }
        val rx = rxCharacteristic ?: return false
        val gatt = bluetoothGatt ?: return false
        return try {
            rx.value = data
            rx.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            gatt.writeCharacteristic(rx)
        } catch (e: Exception) {
            Log.e(TAG, "send failed: ${e.message}")
            false
        }
    }

    fun sendAudioData(codec2Data: ByteArray) {
        val pkt = ByteArray(1 + codec2Data.size)
        pkt[0] = CMD_AUDIO_TX.toByte()
        System.arraycopy(codec2Data, 0, pkt, 1, codec2Data.size)
        send(pkt)
    }

    /** Попросить соседей отозваться маяками: штатный маяк идёт раз в минуты,
     *  и до него список абонентов пуст — человек считает, что связи нет. */
    fun scanPeers() = send(byteArrayOf(CMD_SCAN_PEERS.toByte()))

    fun sendPttStart() = send(byteArrayOf(CMD_PTT_START.toByte()))
    fun sendPttEnd() = send(byteArrayOf(CMD_PTT_END.toByte()))
    fun setChannel(ch: Int) = send(byteArrayOf(CMD_SET_CHANNEL.toByte(), ch.toByte()))

    /** Перевести на другой канал всю группу: рация разошлёт команду в эфир,
     *  и все, кто её услышит, перейдут одновременно. */
    fun setChannelForAll(ch: Int) =
        send(byteArrayOf(CMD_SET_CHANNEL_ALL.toByte(), ch.toByte()))

    /** Кодовое слово группы: ключ из него выводит сама рация, телефон фразу не
     *  хранит и не превращает в ключ. */
    fun setPassphrase(phrase: String) {
        val bytes = phrase.toByteArray(Charsets.UTF_8)
        val pkt = ByteArray(2 + bytes.size)
        pkt[0] = CMD_SET_KEY.toByte()
        pkt[1] = 0x01
        bytes.copyInto(pkt, 2)
        send(pkt)
    }

    /** Спросить версию прошивки. Рация называет её и сама при подключении,
     *  но старая прошивка этого не умеет — тогда спрашиваем явно. */
    fun requestFirmwareVersion() = send(byteArrayOf(CMD_GET_FW_VERSION.toByte()))

    /** Спросить, задан ли ключ и какой у него отпечаток. Рация говорит это и
     *  сама после подключения, но запрос надёжнее: уведомление, посланное до
     *  того, как телефон подписался, теряется. */
    fun requestKeyState() = send(byteArrayOf(CMD_GET_KEY_STATE.toByte()))

    /** Слушать ли открытый эфир, когда ключ задан. */
    fun setHearPlaintext(on: Boolean) =
        send(byteArrayOf(CMD_HEAR_PLAINTEXT.toByte(), if (on) 1 else 0))

    /** Снять ключ: эфир снова открыт. */
    fun clearKey() = send(byteArrayOf(CMD_SET_KEY.toByte()))

    /** Попросить рацию прослушать все каналы и вернуть уровень шума по каждому. */
    fun scanChannels() {
        send(byteArrayOf(CMD_SCAN_CHANNELS.toByte()))
    }

    fun sendMessage(seq: Int, destId: String?, text: String): Boolean {
        val textBytes = text.toByteArray(Charsets.UTF_8)
        val pkt = ByteArray(4 + textBytes.size)
        pkt[0] = CMD_SEND_MESSAGE.toByte()
        pkt[1] = seq.toByte()
        // dest: 2 байта (0x0000 = broadcast)
        if (destId != null && destId.length >= 4) {
            pkt[2] = destId.substring(0, 2).toInt(16).toByte()
            pkt[3] = destId.substring(2, 4).toInt(16).toByte()
        } else {
            pkt[2] = 0; pkt[3] = 0 // broadcast
        }
        System.arraycopy(textBytes, 0, pkt, 4, textBytes.size)
        return send(pkt)
    }

    /** Запрос проверки дальности ноде shortId (последние 4 hex-знака deviceId). */
    fun sendRangePing(shortId: String, seq: Int): Boolean {
        if (shortId.length < 4) return false
        return send(byteArrayOf(CMD_RANGE_PING.toByte(),
            shortId.substring(0, 2).toInt(16).toByte(),
            shortId.substring(2, 4).toInt(16).toByte(),
            seq.toByte()))
    }

    fun sendSettings(json: String) {
        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        val pkt = ByteArray(1 + jsonBytes.size)
        pkt[0] = CMD_SET_SETTINGS.toByte()
        System.arraycopy(jsonBytes, 0, pkt, 1, jsonBytes.size)
        send(pkt)
    }

    fun requestSettings() = send(byteArrayOf(CMD_GET_SETTINGS.toByte()))

    fun sendRepeaterConfig(enable: Boolean, ssid: String = "", password: String = "", ip: String = "") {
        val ssidBytes = ssid.toByteArray(Charsets.UTF_8)
        val passBytes = password.toByteArray(Charsets.UTF_8)
        val ipBytes = ip.toByteArray(Charsets.UTF_8)
        val pkt = ByteArray(2 + ssidBytes.size + 1 + passBytes.size + 1 + ipBytes.size + 1)
        var offset = 0
        pkt[offset++] = CMD_SET_REPEATER.toByte()
        pkt[offset++] = if (enable) 1 else 0
        System.arraycopy(ssidBytes, 0, pkt, offset, ssidBytes.size); offset += ssidBytes.size
        pkt[offset++] = 0
        System.arraycopy(passBytes, 0, pkt, offset, passBytes.size); offset += passBytes.size
        pkt[offset++] = 0
        System.arraycopy(ipBytes, 0, pkt, offset, ipBytes.size); offset += ipBytes.size
        pkt[offset] = 0
        send(pkt)
    }

    /** Отправить PIN для проверки */
    fun sendPinCheck(pin: Int) {
        val pkt = ByteArray(5)
        pkt[0] = CMD_PIN_CHECK.toByte()
        pkt[1] = (pin and 0xFF).toByte()
        pkt[2] = ((pin shr 8) and 0xFF).toByte()
        pkt[3] = ((pin shr 16) and 0xFF).toByte()
        pkt[4] = ((pin shr 24) and 0xFF).toByte()
        send(pkt)
    }

    fun sendLocationUpdate(latE7: Int, lonE7: Int, altM: Short) {
        val pkt = ByteArray(11)
        pkt[0] = CMD_LOCATION_UPD.toByte()
        putInt(pkt, 1, latE7)
        putInt(pkt, 5, lonE7)
        putShort(pkt, 9, altM)
        send(pkt)
    }

    private fun putInt(arr: ByteArray, offset: Int, value: Int) {
        arr[offset] = (value and 0xFF).toByte()
        arr[offset + 1] = ((value shr 8) and 0xFF).toByte()
        arr[offset + 2] = ((value shr 16) and 0xFF).toByte()
        arr[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun putShort(arr: ByteArray, offset: Int, value: Short) {
        arr[offset] = (value.toInt() and 0xFF).toByte()
        arr[offset + 1] = ((value.toInt() shr 8) and 0xFF).toByte()
    }

    fun removeBond(device: BluetoothDevice) {
        try {
            val method = device.javaClass.getMethod("removeBond")
            method.invoke(device)
            Log.d(TAG, "Bond removed for ${device.name}")
        } catch (e: Exception) {
            Log.e(TAG, "removeBond failed: ${e.message}")
        }
    }

    fun getBondedDevices(): List<BluetoothDevice> {
        return bluetoothAdapter?.bondedDevices
            ?.filter { it.name?.startsWith("MeshTRX-") == true }
            ?.toList() ?: emptyList()
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            // Запоздалый колбэк от прежнего соединения не должен рвать новое.
            if (bluetoothGatt != null && gatt !== bluetoothGatt) {
                try { gatt.close() } catch (_: Exception) {}
                return
            }
            if (newState == BluetoothProfile.STATE_CONNECTED && status != BluetoothGatt.GATT_SUCCESS) {
                // «Подключено» с ошибкой — соединения на деле нет, а дальше
                // по нему никто не скажет ни слова.
                Log.w(TAG, "Connected with error status=$status, closing")
                dropLink("подключение с ошибкой $status")
            } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.d(TAG, "Connected, discovering services")
                // Таймаут не снимаем, а продлеваем: соединение установлено, но
                // характеристик ещё нет — застрять можно и на этом этапе.
                handler.removeCallbacks(connectTimeoutRunnable)
                handler.postDelayed(connectTimeoutRunnable, 15_000)
                gatt.requestMtu(128)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.d(TAG, "Disconnected (status=$status)")
                try { gatt.close() } catch (_: Exception) {}
                dropLink("стек сообщил о разрыве, status=$status")
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            Log.d(TAG, "MTU changed to $mtu")
            gatt.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            // Неудачный поиск сервисов раньше просто игнорировался: GATT оставался
            // открытым без характеристик, разрыв не приходил, и переподключение
            // не начиналось никогда — связь «пропадала и не восстанавливалась».
            val service = if (status == BluetoothGatt.GATT_SUCCESS)
                gatt.getService(SERVICE_UUID) else null
            if (service == null) {
                Log.w(TAG, "Service discovery failed (status=$status), closing GATT")
                try { gatt.close() } catch (_: Exception) {}
                dropLink("нет сервиса MeshTRX")
                return
            }
            rxCharacteristic = service.getCharacteristic(RX_CHAR_UUID)
            txCharacteristic = service.getCharacteristic(TX_CHAR_UUID)
            if (rxCharacteristic == null || txCharacteristic == null) {
                Log.w(TAG, "UART characteristics missing, closing GATT")
                try { gatt.close() } catch (_: Exception) {}
                dropLink("нет сервиса MeshTRX")
                return
            }

            handler.removeCallbacks(connectTimeoutRunnable)  // характеристики есть

            txCharacteristic?.let { tx ->
                gatt.setCharacteristicNotification(tx, true)
                val desc = tx.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
                desc?.let {
                    it.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    gatt.writeDescriptor(it)
                }
            }
            Log.d(TAG, "Services discovered, requesting PIN")
            // Сообщить приложению что нужно ввести PIN
            handler.post { onNeedPin?.invoke() }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (characteristic.uuid == TX_CHAR_UUID) {
                val data = characteristic.value
                if (data != null && data.isNotEmpty()) {
                    onDataReceived?.invoke(data)
                }
            }
        }
    }
}

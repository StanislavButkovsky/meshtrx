package com.meshtrx.app

import android.annotation.SuppressLint
import android.app.*
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.*
import android.util.Log
import androidx.core.app.NotificationCompat
import com.meshtrx.app.model.*

class MeshTRXService : Service() {

    companion object {
        private const val TAG = "MeshTRXService"
        private const val NOTIF_CHANNEL = "meshtrx_service"
        private const val NOTIF_ID = 1
        /** Кнопка «Выход» в уведомлении: служба держит связь и после закрытия
         *  окна, и другого способа её остановить, кроме «Остановить» в
         *  настройках Android, не было. */
        const val ACTION_EXIT = "com.meshtrx.app.EXIT"
        // Отдельные каналы для входящих сообщений: личное должно звучать,
        // общий чат — приходить тихо. Один канал с этим не справляется:
        // важность в Android задаётся каналу, а не отдельному уведомлению.
        private const val NOTIF_CHANNEL_PRIVATE = "meshtrx_msg_private"
        private const val NOTIF_CHANNEL_ALL = "meshtrx_msg_all"
        // Уведомления о сообщениях нумеруются от этой границы, чтобы не
        // столкнуться с постоянным уведомлением службы (NOTIF_ID = 1).
        private const val NOTIF_MSG_BASE = 1000
        // Режим уведомлений: ключ в настройках и значения
        const val NOTIFY_PREF = "notify_mode"
        const val NOTIFY_OFF = 0
        const val NOTIFY_PRIVATE = 1
        const val NOTIFY_ALL = 2
        // Как часто напоминать устройству, что приложение живо
        private const val KEEPALIVE_INTERVAL_MS = 15_000L
        private const val SCAN_END_MS = 10_500L   // чуть дольше самого поиска
        // Предел одной передачи; столько же стоит в прошивке и в записи
        // голосовых сообщений, чтобы правило было одно для всех режимов
        const val PTT_MAX_SECONDS = 10
        // Приём по умолчанию усилен вдвое: с голосом из Codec2 на штатной
        // громкости телефона на улице ничего не слышно
        const val DEFAULT_RX_VOLUME = 200
    }

    inner class LocalBinder : Binder() {
        fun getService(): MeshTRXService = this@MeshTRXService
    }

    private val binder = LocalBinder()
    lateinit var bleManager: BleManager
    lateinit var usbLink: UsbLink
    lateinit var headsetPtt: HeadsetPtt
    lateinit var audioEngine: AudioEngine
    private val rxQuality = RxQualityTracker()
    val rangeTest by lazy { RangeTest { id, seq -> bleManager.sendRangePing(id, seq) } }
    lateinit var voxEngine: VoxEngine

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("meshtrx", 0) }
    private var pendingDeviceAddr: String? = null
    private var msgSeq = 0
    private var reconnectAttempts = 0
    private var wasConnected = false  // был ли подключён (для авто-реконнекта)

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        Log.d(TAG, "Service created")

        createNotificationChannel()
        goForeground()

        bleManager = BleManager(applicationContext)
        usbLink = UsbLink(applicationContext)
        headsetPtt = HeadsetPtt(applicationContext) { handler.post { toggleHeadsetPtt() } }
        bleManager.usbLink = usbLink
        audioEngine = AudioEngine()
        voxEngine = VoxEngine()

        audioEngine.init()
        loadAudioSettings()
        setupCallbacks()
        setupGpsForwarding()
        loadSavedPeers()
        loadRecentCalls()
        loadFileTransfers()
        loadMessages()
        startPeerCleanup()
        registerReceiver(adapterReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        usbLink.start()

        // Загрузить позывной
        val saved = prefs.getString("my_callsign", null)
        if (!saved.isNullOrEmpty()) {
            ServiceState.callSign.value = saved
        }
    }

    private fun setupCallbacks() {
        bleManager.onConnected = {
            ServiceState.connectionState.postValue(BleState.CONNECTED)
            ServiceState.statusMessage.postValue("Подключено")
            audioEngine.startPlayback()
            if (headsetPttEnabled()) handler.post { headsetPtt.enable() }
            bleManager.requestSettings()
            // Рация могла смениться на прошивку другого диапазона: сетку
            // сбрасываем и спрашиваем заново (ответ BAND_INFO идёт за версией).
            // Запись без ответа идёт одна за раз: отправленная следом за
            // requestSettings команда теряется, поэтому — с паузой, а не
            // дошедший ответ доспрашивает keepalive.
            ServiceState.band.postValue(Band.EU868)
            // Версию здесь не стираем: нода присылает её сама через полторы
            // секунды после соединения, то есть ещё до ввода PIN. А на запрос
            // прошивки до 4.4.44 включительно отвечают одной сеткой частот —
            // версия теряется, и нода после первого PIN считалась «старой».
            handler.postDelayed({ bleManager.requestFirmwareVersion() }, 700)
            bleManager.scanPeers()      // список абонентов должен наполниться сразу
            wasConnected = true
            reconnectAttempts = 0
            handler.removeCallbacks(reconnectRunnable)
            handler.removeCallbacks(keepAliveRunnable)
            handler.postDelayed(keepAliveRunnable, KEEPALIVE_INTERVAL_MS)
            // Отправить GPS на ESP32 сразу при подключении
            sendGpsToDevice()
            pendingDeviceAddr?.let { addr ->
                prefs.edit()
                    .putString("last_device_addr", addr)
                    .putString("last_device_name", ServiceState.deviceName.value ?: "")
                    .apply()
            }
            updateNotification("Подключено — ${ServiceState.deviceName.value}")
        }

        bleManager.onDisconnected = onDisconnected@{
            // Bluetooth оборвался, а рация на кабеле — связь есть, ничего не гасим
            if (usbLink.isOpen) return@onDisconnected
            handler.post { headsetPtt.disable() }
            handler.removeCallbacks(keepAliveRunnable)
            ServiceState.connectionState.postValue(BleState.DISCONNECTED)
            ServiceState.statusMessage.postValue("Отключено")
            audioEngine.stopPlayback()
            if (ServiceState.txMode.value == TxMode.VOX) {
                audioEngine.stopVoxMonitoring()
                voxEngine.reset()
            }
            updateNotification("Отключено")
            // Переподключаемся и если соединение в этой сессии ещё ни разу не
            // состоялось: сервис живёт дольше экрана, а сохранённое устройство —
            // это явный выбор пользователя, а не случайная находка сканера.
            val saved = prefs.getString("last_device_addr", null)
            if (wasConnected || (saved != null && isDeviceAuthorized(saved))) {
                scheduleReconnect()
            }
        }

        bleManager.onScanResult = { device, rssi ->
            val current = ServiceState.scanResults.value?.toMutableList() ?: mutableListOf()
            if (current.none { it.device.address == device.address }) {
                current.add(ScanDevice(device, rssi))
                ServiceState.scanResults.postValue(current)
            }
        }

        bleManager.onNeedPin = {
            val addr = pendingDeviceAddr ?: ""
            ServiceState.firmwareVersion.postValue("")   // новое соединение — версия прежней ноды не годится
            if (isDeviceAuthorized(addr)) {
                Log.d(TAG, "Device $addr already authorized")
                bleManager.onConnected?.invoke()
            } else {
                Log.d(TAG, "Need PIN for $addr")
                ServiceState.connectionState.postValue(BleState.CONNECTING)
                handler.post { ServiceState.showPinDialog.value = true }
            }
        }

        bleManager.onDataReceived = { data -> handleBleData(data) }

        // Кабель главнее Bluetooth: раз рацию воткнули проводом, по нему и
        // работаем. PIN не спрашиваем — провод в руках и так даёт доступ к рации.
        usbLink.onData = { data -> handleBleData(data) }
        usbLink.onOpened = { board ->
            handler.post {
                stopReconnect()
                if (bleManager.isBleConnected()) bleManager.disconnect()
                pendingDeviceAddr = null      // сохранённая рация по Bluetooth остаётся прежней
                ServiceState.deviceName.value = board
                ServiceState.firmwareVersion.value = ""
                ServiceState.viaUsb.value = true
                bleManager.onConnected?.invoke()
            }
        }
        usbLink.onClosed = {
            handler.post {
                ServiceState.viaUsb.value = false
                bleManager.onDisconnected?.invoke()
            }
        }

        audioEngine.onAudioEncoded = { encoded ->
            if (ServiceState.isPttActive.value == true && bleManager.isConnected()) {
                bleManager.sendAudioData(encoded)
            }
        }

        audioEngine.onRmsLevel = { rms ->
            ServiceState.rmsLevel.postValue(rms)
            if (ServiceState.txMode.value == TxMode.VOX) {
                voxEngine.process(rms)
            }
        }

        voxEngine.onTxActivated = {
            Log.d(TAG, "VOX: TX activated")
            ServiceState.isPttActive.postValue(true)
            audioEngine.sendAudio = true
            bleManager.sendPttStart()
            // Предел речи одинаков для всех режимов, поэтому и отсчёт здесь
            // такой же: в голосовой активации кнопку не держат, и без счётчика
            // человек не поймёт, почему его перестали слышать.
            startPttLimit()
        }

        voxEngine.onTxDeactivated = {
            Log.d(TAG, "VOX: TX deactivated")
            stopPttLimit()
            ServiceState.isPttActive.postValue(false)
            audioEngine.sendAudio = false
            Thread { Thread.sleep(100); bleManager.sendPttEnd() }.start()
        }

        voxEngine.onStateChanged = { state ->
            ServiceState.voxState.postValue(state)
        }
    }

    // === Public commands (called by fragments via binding) ===

    fun startScan(showPicker: Boolean = false) {
        if (!hasBlePermission()) {
            ServiceState.connectionState.value = BleState.DISCONNECTED
            ServiceState.statusMessage.value = "Нет доступа к Bluetooth — разрешите его в настройках телефона"
            ServiceState.connectIssue.value = ServiceState.ConnectIssue.NO_PERMISSION
            return
        }
        if (!bleManager.isAdapterOn()) {
            // Сканера у выключенного адаптера нет: поиск молча не начинался,
            // а экран вечно показывал «Поиск»
            ServiceState.connectionState.value = BleState.DISCONNECTED
            ServiceState.statusMessage.value = "Bluetooth выключен"
            ServiceState.connectIssue.value = ServiceState.ConnectIssue.BLUETOOTH_OFF
            return
        }
        ServiceState.scanResults.value = emptyList()
        ServiceState.connectionState.value = BleState.SCANNING
        if (showPicker) {
            ServiceState.showDevicePicker.value = true
        }
        bleManager.startScan()
        handler.removeCallbacks(scanEndRunnable)
        handler.postDelayed(scanEndRunnable, SCAN_END_MS)
    }

    // Поиск сам останавливается через 10 секунд, но о пустом итоге никто не
    // говорил — «Поиск» на экране оставался навсегда.
    private val scanEndRunnable = Runnable {
        if (ServiceState.connectionState.value != BleState.SCANNING) return@Runnable
        bleManager.stopScan()
        // Нашлось, но человек ещё выбирает из списка — это не «не нашли»
        if (ServiceState.scanResults.value?.isNotEmpty() == true) return@Runnable
        ServiceState.connectionState.value = BleState.DISCONNECTED
        ServiceState.connectIssue.value = ServiceState.ConnectIssue.NOT_FOUND
    }

    /** Снова подключиться к ноде, у которой спрашивали PIN: после неверного
     *  PIN соединение закрыто, и без этого поиск начинался бы сначала. */
    fun reconnectForPin(): Boolean {
        val addr = pendingDeviceAddr ?: return false
        if (!hasBlePermission() || !bleManager.isAdapterOn()) return false
        val adapter = (applicationContext.getSystemService(Context.BLUETOOTH_SERVICE)
                as android.bluetooth.BluetoothManager).adapter ?: return false
        connect(adapter.getRemoteDevice(addr))
        return true
    }

    /** Личный вызов ноды — из списка вызовов и из мастера первого запуска. */
    fun callPrivate(peer: Peer) {
        val idBytes = peer.deviceId.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val pkt = ByteArray(1 + 4)
        pkt[0] = BleManager.CMD_CALL_PRIVATE.toByte()
        System.arraycopy(idBytes, 0, pkt, 1, idBytes.size.coerceAtMost(4))
        bleManager.send(pkt)
        addRecentCall(RecentCall(peer.deviceId, peer.callSign, true, "PRIVATE", rssi = peer.rssi))
    }

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        ServiceState.connectionState.postValue(BleState.CONNECTING)
        ServiceState.deviceName.postValue(device.name ?: "MeshTRX")
        pendingDeviceAddr = device.address
        bleManager.connect(device)
    }

    fun disconnect() {
        stopReconnect()
        usbLink.close()
        if (ServiceState.txMode.value == TxMode.VOX) {
            audioEngine.stopVoxMonitoring()
            voxEngine.reset()
        }
        bleManager.disconnect()
        // Сразу, а не postValue: отложенное «отключено» приходило уже после
        // начала нового поиска и затирало его состояние
        if (Looper.myLooper() == Looper.getMainLooper())
            ServiceState.connectionState.value = BleState.DISCONNECTED
        else ServiceState.connectionState.postValue(BleState.DISCONNECTED)
    }

    fun forgetAndScan() {
        disconnect()
        // Забываем устройство, а не всю жизнь приложения. Раньше здесь стоял
        // clear(): вместе с адресом ноды пропадали переписка, история файлов,
        // список абонентов, позывной и настройки звука — хотя человек в меню
        // выбрал всего лишь «Новое устройство».
        val editor = prefs.edit()
            .remove("last_device_addr")
            .remove("last_device_name")
        prefs.all.keys.filter { it.startsWith("auth_") }.forEach { editor.remove(it) }
        editor.apply()
        ServiceState.deviceName.value = ""
        startScan(showPicker = true)
    }

    // Bluetooth выключили в шторке. Стек о разрыве при этом часто молчит, и
    // приложение продолжало показывать «подключено» или вечное «соединение»,
    // пока человек сам не нажимал «отмена». Поэтому следим за адаптером сами:
    // выключили — соединения нет; включили — переподключаемся к своей рации.
    private val adapterReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    Log.d(TAG, "Bluetooth выключен")
                    handler.removeCallbacks(reconnectRunnable)
                    bleManager.dropLink("Bluetooth выключен")
                    // Рация на кабеле: Bluetooth ей не нужен, связь не трогаем
                    if (!usbLink.isOpen) {
                        // Если соединения и не было, dropLink молчит — статус ставим сами
                        ServiceState.connectionState.postValue(BleState.DISCONNECTED)
                        ServiceState.statusMessage.postValue("Bluetooth выключен")
                    }
                }
                BluetoothAdapter.STATE_ON -> {
                    Log.d(TAG, "Bluetooth включён, переподключаемся")
                    reconnectAttempts = 0
                    handler.removeCallbacks(reconnectRunnable)
                    handler.postDelayed(reconnectRunnable, 1500) // стеку нужно подняться
                }
            }
        }
    }

    // Устройство освобождает канал от молчащего клиента: иначе брошенное
    // соединение делает рацию невидимой для всех остальных. Приложение может
    // часами только слушать эфир, поэтому периодически напоминаем о себе.
    private val keepAliveRunnable = object : Runnable {
        override fun run() {
            if (ServiceState.connectionState.value == BleState.CONNECTED) {
                // Запись не прошла — соединения на деле нет, хотя о разрыве
                // никто не сообщил. Не делаем вид, что всё в порядке.
                if (!bleManager.requestSettings() && !bleManager.isConnected()) {
                    bleManager.dropLink("keepalive не ушёл")
                }
                // Версия и сетка частот приходят вместе; пока их нет — спрашиваем.
                // Прошивки до 4.4.22 не ответят никогда, это безвредно.
                if (ServiceState.firmwareVersion.value.isNullOrEmpty()) {
                    handler.postDelayed({ bleManager.requestFirmwareVersion() }, 700)
                }
            }
            handler.postDelayed(this, KEEPALIVE_INTERVAL_MS)
        }
    }

    private val reconnectRunnable = Runnable { autoConnect() }

    private fun scheduleReconnect() {
        // Попытки не прекращаем никогда: раньше после десяти неудач сервис
        // замолкал навсегда, и рация оставалась «мёртвой» до ручного
        // переподключения — даже когда устройство снова появлялось рядом.
        // Пользователь останавливает переподключение сам (stopReconnect).
        reconnectAttempts++
        // Нарастающая задержка с потолком в минуту: часто в начале, редко потом
        val delaySec = when {
            reconnectAttempts <= 1 -> 3L
            reconnectAttempts <= 2 -> 5L
            reconnectAttempts <= 3 -> 7L
            reconnectAttempts <= 6 -> 10L
            reconnectAttempts <= 10 -> 20L
            reconnectAttempts <= 20 -> 30L
            else -> 60L
        }
        Log.d(TAG, "Reconnect #$reconnectAttempts in ${delaySec}s")
        ServiceState.statusMessage.postValue("Переподключение #$reconnectAttempts через ${delaySec}с...")
        if (reconnectAttempts > 3) updateNotification("Нет связи, переподключение...")
        handler.removeCallbacks(reconnectRunnable)
        handler.postDelayed(reconnectRunnable, delaySec * 1000)
    }

    fun stopReconnect() {
        handler.removeCallbacks(reconnectRunnable)
        reconnectAttempts = 0
        wasConnected = false
    }

    @SuppressLint("MissingPermission")
    fun autoConnect() {
        // Микрофон могли разрешить уже после запуска службы — добавить ей тип
        // «микрофон», пока окно открыто: из фона Android 14 этого не позволит
        if (inForeground && !foregroundMic) goForeground()
        // Окно открылось — проверить кабель: рацию могли воткнуть, пока
        // приложение было свёрнуто, и тогда оповещение о ней пришло мимо службы
        usbLink.probe()
        if (usbLink.isOpen) return
        if (!hasBlePermission()) return
        val addr = prefs.getString("last_device_addr", null) ?: return
        val name = prefs.getString("last_device_name", "") ?: ""
        if (!isDeviceAuthorized(addr)) return
        if (ServiceState.connectionState.value != BleState.DISCONNECTED) return
        if (!bleManager.isAdapterOn()) {
            // Пробовать бессмысленно; включение адаптера разбудит нас само
            ServiceState.statusMessage.postValue("Bluetooth выключен")
            return
        }

        Log.d(TAG, "Auto-connecting to $name ($addr)")
        ServiceState.deviceName.postValue(name)
        ServiceState.connectionState.postValue(BleState.CONNECTING)
        ServiceState.statusMessage.postValue("Подключение к $name...")
        pendingDeviceAddr = addr

        val adapter = (applicationContext.getSystemService(Context.BLUETOOTH_SERVICE)
                as android.bluetooth.BluetoothManager).adapter
        val device = adapter?.getRemoteDevice(addr)
        if (device == null) {
            // Раньше здесь был тихий return после CONNECTING — статус застревал,
            // а следующая попытка ждала DISCONNECTED и не начиналась никогда.
            ServiceState.connectionState.postValue(BleState.DISCONNECTED)
            return
        }
        bleManager.connect(device)
    }

    fun submitPin(pin: Int) {
        bleManager.sendPinCheck(pin)
    }

    // Речь ограничена по времени: в полудуплексе говорящий занимает канал
    // целиком, и пока он держит кнопку, остальные не могут даже ответить.
    private val pttLimitRunnable = Runnable {
        if (ServiceState.isPttActive.value != true) return@Runnable
        ServiceState.statusMessage.postValue(
            "Достигнут предел $PTT_MAX_SECONDS с — передача завершена")
        if (ServiceState.txMode.value == TxMode.VOX) {
            // В голосовой активации кнопки нет: гасим передачу сами и сбрасываем
            // движок, иначе он продолжит считать, что человек ещё говорит.
            stopPttLimit()
            voxEngine.reset()
            ServiceState.isPttActive.postValue(false)
            audioEngine.sendAudio = false
            Thread { Thread.sleep(100); bleManager.sendPttEnd() }.start()
        } else {
            pttUp()
        }
    }

    /** Запустить отсчёт речи: и для удержания кнопки, и для голосовой активации. */
    private fun startPttLimit() {
        ServiceState.pttSecondsLeft.postValue(PTT_MAX_SECONDS)
        handler.removeCallbacks(pttLimitRunnable)
        handler.removeCallbacks(pttTickRunnable)
        handler.postDelayed(pttLimitRunnable, PTT_MAX_SECONDS * 1000L)
        handler.postDelayed(pttTickRunnable, 1000L)
    }

    private fun stopPttLimit() {
        handler.removeCallbacks(pttLimitRunnable)
        handler.removeCallbacks(pttTickRunnable)
        ServiceState.pttSecondsLeft.postValue(null)
    }

    fun pttDown() {
        if (ServiceState.txMode.value != TxMode.PTT) return
        ServiceState.isPttActive.value = true
        bleManager.sendPttStart()
        audioEngine.startRecording()
        startPttLimit()
    }

    private var hwPttDown = false
    private fun hardwarePtt(down: Boolean) {
        if (down) {
            if (ServiceState.txMode.value != TxMode.PTT || ServiceState.isPttActive.value == true) return
            hwPttDown = true
            pttDown()
        } else if (hwPttDown) {
            hwPttDown = false
            // Предел 10 с мог уже закончить передачу сам — второй раз не гасим
            if (ServiceState.isPttActive.value == true) pttUp()
        }
    }

    fun pttUp() {
        if (ServiceState.txMode.value != TxMode.PTT) return
        stopPttLimit()
        ServiceState.isPttActive.value = false
        audioEngine.stopRecording()
        audioEngine.preferredInput = null
        headsetPtt.stopSco()
        Thread { Thread.sleep(100); bleManager.sendPttEnd() }.start()
    }

    /** Обратный отсчёт для кнопки: человек должен видеть, сколько осталось. */
    private val pttTickRunnable = object : Runnable {
        override fun run() {
            val left = (ServiceState.pttSecondsLeft.value ?: 0) - 1
            ServiceState.pttSecondsLeft.postValue(left.coerceAtLeast(0))
            if (left > 0 && ServiceState.isPttActive.value == true) {
                handler.postDelayed(this, 1000L)
            }
        }
    }

    fun setTxMode(mode: TxMode) {
        val prev = ServiceState.txMode.value
        ServiceState.txMode.value = mode

        if (prev == TxMode.VOX && mode == TxMode.PTT) {
            audioEngine.stopVoxMonitoring()
            voxEngine.reset()
            ServiceState.isPttActive.value = false
            ServiceState.voxState.value = VoxEngine.State.IDLE
        }
        if (mode == TxMode.VOX && ServiceState.connectionState.value == BleState.CONNECTED) {
            voxEngine.reset()
            audioEngine.startVoxMonitoring()
        }
    }

    /** Обновить список абонентов по требованию пользователя. */
    fun refreshPeers() {
        bleManager.scanPeers()
    }

    fun setChannel(ch: Int) {
        bleManager.setChannel(ch)
        ServiceState.currentChannel.value = ch
    }

    fun setListenMode(mode: ListenMode) {
        ServiceState.listenMode.value = mode
    }

    fun acceptCall(call: IncomingCall) {
        val pkt = ByteArray(2)
        pkt[0] = BleManager.CMD_CALL_ACCEPT.toByte()
        pkt[1] = call.callSeq.toByte()
        bleManager.send(pkt)
        ServiceState.incomingCall.postValue(null)
        ServiceState.callActive.postValue(true)
        audioEngine.startPlayback()
        Log.d(TAG, "Call ACCEPTED: ${call.callSign}")
    }

    fun rejectCall(call: IncomingCall) {
        val pkt = ByteArray(2)
        pkt[0] = BleManager.CMD_CALL_REJECT.toByte()
        pkt[1] = call.callSeq.toByte()
        bleManager.send(pkt)
        ServiceState.incomingCall.postValue(null)
        Log.d(TAG, "Call REJECTED: ${call.callSign}")
    }

    private fun launchIncomingCallScreen(call: IncomingCall) {
        val intent = Intent(this, IncomingCallActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(IncomingCallActivity.EXTRA_CALL_TYPE, call.callType.code)
            putExtra(IncomingCallActivity.EXTRA_SENDER_ID, call.senderId)
            putExtra(IncomingCallActivity.EXTRA_CALL_SIGN, call.callSign)
            putExtra(IncomingCallActivity.EXTRA_CALL_SEQ, call.callSeq)
            putExtra(IncomingCallActivity.EXTRA_RSSI, call.rssi)
            call.lat?.let { putExtra(IncomingCallActivity.EXTRA_LAT, it) }
            call.lon?.let { putExtra(IncomingCallActivity.EXTRA_LON, it) }
        }
        startActivity(intent)
    }

    // === File transfer ===

    private var fileSessionCounter = 0
    private var fileDest = byteArrayOf(0, 0)

    // Буфер для приёма файла по BLE чанкам
    private var incomingFileBuffer: ByteArray? = null
    private var incomingFileSize = 0
    private var incomingFileOffset = 0
    private var incomingFileType = 0
    private var incomingFileName = ""
    private var incomingFileSender = ""

    /** Директория для хранения файлов передач */
    private val transfersDir: java.io.File by lazy {
        java.io.File(filesDir, "transfers").also { it.mkdirs() }
    }

    /** Сохранить данные файла на диск, вернуть путь */
    private fun saveFileData(name: String, timeMs: Long, data: ByteArray): String {
        val safe = name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val file = java.io.File(transfersDir, "${timeMs}_$safe")
        file.writeBytes(data)
        return file.absolutePath
    }

    /** Удалить файл данных с диска */
    fun deleteFileData(localPath: String?) {
        if (localPath == null) return
        try { java.io.File(localPath).delete() } catch (_: Exception) {}
    }

    /** destMac: последние 2 байта MAC получателя, или null для broadcast */
    /** File Transfer v2: загрузить файл в ESP32 RAM → ESP32 сам отправит по LoRa */
    fun sendFile(fileName: String, fileType: Int, data: ByteArray, destMac: ByteArray? = null, destName: String? = null) {
        val dest = destMac ?: byteArrayOf(0, 0)
        val timeMs = System.currentTimeMillis()
        val localPath = saveFileData(fileName, timeMs, data)

        // Имя файла — обрезать с сохранением расширения (макс 19 байт)
        val shortName = if (fileName.length > 19) {
            val ext = fileName.substringAfterLast('.', "")
            if (ext.isNotEmpty() && ext.length < 6) {
                fileName.take(19 - ext.length - 1) + "." + ext
            } else fileName.take(19)
        } else fileName

        // FILE_UPLOAD_START: cmd(1) + type(1) + dest(2) + size(4) + name(20) = 28
        val header = ByteArray(28)
        header[0] = BleManager.CMD_FILE_UPLOAD_START.toByte()
        header[1] = fileType.toByte()
        header[2] = dest[0]; header[3] = dest[1]
        header[4] = (data.size and 0xFF).toByte()
        header[5] = ((data.size shr 8) and 0xFF).toByte()
        header[6] = ((data.size shr 16) and 0xFF).toByte()
        header[7] = ((data.size shr 24) and 0xFF).toByte()
        val nameBytes = shortName.toByteArray(Charsets.UTF_8)
        System.arraycopy(nameBytes, 0, header, 8, nameBytes.size.coerceAtMost(20))
        bleManager.send(header)

        // Запись в список
        val sessionId = (++fileSessionCounter) and 0xFF
        val totalChunks = (data.size + 120 - 1) / 120
        val transfer = FileTransfer(sessionId, fileName, fileType, data.size,
            totalChunks, 0, true, FileStatus.TRANSFERRING, timeMs = timeMs,
            data = data, localPath = localPath, destMac = destMac, destName = destName)
        val initList = ArrayList(ServiceState.fileTransfers.value ?: emptyList())
        val existIdx = initList.indexOfFirst { it.fileName == fileName && it.isOutgoing }
        if (existIdx >= 0) initList[existIdx] = transfer else initList.add(0, transfer)
        ServiceState.fileTransfers.value = initList

        // Загрузить данные в ESP32 по BLE чанками (120 байт)
        Thread {
            Thread.sleep(50) // дать время ESP32 аллоцировать буфер
            val bleChunkSize = 120
            var offset = 0
            while (offset < data.size) {
                val len = minOf(bleChunkSize, data.size - offset)
                val chunk = ByteArray(1 + len)
                chunk[0] = BleManager.CMD_FILE_UPLOAD_DATA.toByte()
                System.arraycopy(data, offset, chunk, 1, len)
                bleManager.send(chunk)
                offset += len
                Thread.sleep(50) // BLE пропускная способность (NimBLE MTU 128)
            }
            Log.d(TAG, "File uploaded to ESP32: $fileName (${data.size} bytes)")

            // Ждать UPLOAD_STATUS = DELIVERED(3) или FAILED(4) или таймаут
            val timeoutMs = prefs.getInt("file_timeout", 120) * 1000L  // 120 сек по умолчанию
            val start = System.currentTimeMillis()
            while (System.currentTimeMillis() - start < timeoutMs) {
                Thread.sleep(500)
                val current = ServiceState.fileTransfers.value?.find {
                    it.fileName == fileName && it.isOutgoing
                }
                if (current?.status == FileStatus.DONE || current?.status == FileStatus.FAILED) {
                    break
                }
            }
            // Если таймаут и статус не обновился — ошибка
            val current = ServiceState.fileTransfers.value?.find {
                it.fileName == fileName && it.isOutgoing
            }
            if (current?.status != FileStatus.DONE) {
                updateFileProgress(sessionId, 0, FileStatus.FAILED)
            }
            saveFileTransfers()
        }.start()
    }

    /** Сохранить позывной локально (без отправки на девайс) */
    fun saveCallSignLocal(cs: String) {
        prefs.edit().putString("my_callsign", cs).apply()
        ServiceState.callSign.postValue(cs)
    }

    fun setCallSign(cs: String) {
        saveCallSignLocal(cs)
        // Отправить на девайс через настройки
        val json = """{"callsign":"$cs"}"""
        bleManager.sendSettings(json)
    }

    // Настройки звука переживают перезапуск. До этого они жили только в памяти:
    // человек подбирал порог VOX под свой голос и шум вокруг, закрывал
    // приложение — и следующий разговор начинался с заводских значений, причём
    // молча. Заметить такое трудно: выглядит как «VOX опять срабатывает не
    // вовремя», а не как потерянная настройка.
    private fun loadAudioSettings() {
        val volume = prefs.getInt("rx_volume", DEFAULT_RX_VOLUME)
        audioEngine.volumeBoost = volume / 100f
        audioEngine.squelchThreshold = prefs.getInt("ptt_rms", 0)
        audioEngine.rogerBeep = prefs.getBoolean("roger_beep", true)
        voxEngine.threshold = prefs.getInt("vox_threshold", VoxEngine.DEFAULT_THRESHOLD)
        voxEngine.hangtimeMs = prefs.getLong("vox_hangtime", VoxEngine.DEFAULT_HANGTIME_MS)
        ServiceState.rxVolume.value = volume
        // Сколько держать станцию в списке и сколько хранить историю файлов —
        // тоже телефонные настройки; раньше они жили только в памяти, и экран
        // настроек при каждом открытии возвращал их к 60 мин и 30 дням
        ServiceState.peerTimeoutMin.value = prefs.getInt("peer_timeout_min", 60)
        ServiceState.fileHistoryDays.value = prefs.getInt("file_history_days", 30)
    }

    fun setRxVolume(percent: Int) {
        audioEngine.volumeBoost = percent / 100f
        ServiceState.rxVolume.value = percent
        prefs.edit().putInt("rx_volume", percent).apply()
    }

    fun setPttRms(value: Int) {
        audioEngine.squelchThreshold = value
        prefs.edit().putInt("ptt_rms", value).apply()
    }

    fun setVoxThreshold(value: Int) {
        voxEngine.threshold = value
        prefs.edit().putInt("vox_threshold", value).apply()
    }

    fun setVoxHangtime(ms: Long) {
        voxEngine.hangtimeMs = ms
        prefs.edit().putLong("vox_hangtime", ms).apply()
    }

    fun setRogerBeep(enabled: Boolean) {
        audioEngine.rogerBeep = enabled
        prefs.edit().putBoolean("roger_beep", enabled).apply()
    }

    fun rxVolume(): Int = prefs.getInt("rx_volume", DEFAULT_RX_VOLUME)
    fun pttRms(): Int = prefs.getInt("ptt_rms", 0)
    fun voxThreshold(): Int = voxEngine.threshold
    fun voxHangtime(): Long = voxEngine.hangtimeMs
    fun rogerBeepEnabled(): Boolean = prefs.getBoolean("roger_beep", true)

    // Кнопка Bluetooth-гарнитуры как PTT. По умолчанию выключена: пока она
    // включена, MeshTRX забирает у музыкальных приложений кнопку паузы.
    fun headsetPttEnabled(): Boolean = prefs.getBoolean("headset_ptt", false)

    fun setHeadsetPtt(enabled: Boolean) {
        prefs.edit().putBoolean("headset_ptt", enabled).apply()
        if (enabled && bleManager.isConnected()) headsetPtt.enable() else headsetPtt.disable()
    }

    // Микрофон гарнитуры — отдельно и по умолчанию выключен. Чтобы взять его,
    // гарнитура переходит в «звонковый» режим, и у многих моделей кнопка в нём
    // уходит телефону как вызов помощника, а не как «плей/пауза»: передачу уже
    // не остановить (так было у Redmi AirDots 2 — выскакивал Gemini).
    fun headsetMicEnabled(): Boolean = prefs.getBoolean("headset_mic", false)

    fun setHeadsetMic(enabled: Boolean) {
        prefs.edit().putBoolean("headset_mic", enabled).apply()
    }

    /** Нажатие кнопки гарнитуры: передача идёт — закончить, нет — начать. */
    private fun toggleHeadsetPtt() {
        if (ServiceState.isPttActive.value == true) { pttUp(); return }
        if (ServiceState.txMode.value != TxMode.PTT || !bleManager.isConnected()) return
        headsetPtt.beep()
        if (!headsetMicEnabled()) { pttDown(); return }
        headsetPtt.startSco {
            audioEngine.preferredInput = headsetPtt.scoInput()
            pttDown()
        }
    }

    fun sendTextMessage(text: String, destId: String? = null, destName: String? = null) {
        val seq = msgSeq++
        // Раньше результат записи выбрасывался: при выключенном Bluetooth
        // сообщение получало «отправлено», а статус связи не менялся.
        val written = bleManager.sendMessage(seq, destId, text)
        if (!written && (!bleManager.isAdapterOn() || !bleManager.isConnected())) {
            bleManager.dropLink("сообщение не ушло на рацию")
        }
        val now = System.currentTimeMillis()
        val isAddressed = destId != null && destId.isNotEmpty()
        val msg = ChatMessage(
            id = now,
            text = text, isOutgoing = true, senderId = "me",
            senderName = ServiceState.callSign.value ?: "",
            destId = destId, destName = destName,
            rssi = null,
            status = when {
                !written -> MessageStatus.FAILED
                isAddressed -> MessageStatus.SENDING
                else -> MessageStatus.SENT
            },
            time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date()),
            timeMs = now,
            seq = seq
        )
        val list = ServiceState.messages.value?.toMutableList() ?: mutableListOf()
        list.add(msg)
        ServiceState.messages.postValue(list)
        saveMessages(list)

        // Адресное: повторяем, пока не придёт подтверждение.
        //
        // Паузы растут: через ретранслятор круг длиннее — сообщение идёт до
        // него, оттуда к адресату, обратно летит подтверждение и снова через
        // ретранслятор. Двух секунд на это не хватало, и приложение начинало
        // слать повторы поверх ещё не пришедшего ответа, занимая тот же
        // полудуплексный канал, по которому ответ и должен вернуться.
        if (isAddressed && written) {
            val msgId = now
            Thread {
                for (pause in longArrayOf(3000, 5000, 8000)) {
                    Thread.sleep(pause)
                    val current = ServiceState.messages.value?.find { it.id == msgId }
                    if (current?.status == MessageStatus.DELIVERED ||
                        current?.status == MessageStatus.ACCEPTED) return@Thread
                    Log.d(TAG, "[Text] Retry for seq=$seq")
                    bleManager.sendMessage(seq, destId, text)
                }
                // Подтверждения так и нет. Это не значит «не доставлено»:
                // сообщение могло дойти, а потеряться могло подтверждение —
                // ему возвращаться тем же занятым каналом. Крестик здесь врал,
                // и человек, проверявший дальность в одиночку, поворачивал
                // назад раньше времени. Поэтому «ушло, ответа нет» — отдельное
                // состояние, а не отказ.
                val current = ServiceState.messages.value?.find { it.id == msgId }
                if (current?.status != MessageStatus.DELIVERED &&
                    current?.status != MessageStatus.ACCEPTED) {
                    updateMessageStatus(msgId, MessageStatus.SENT)
                }
            }.start()
        }
    }

    fun saveVoiceData(name: String, timeMs: Long, data: ByteArray): String {
        return saveFileData(name, timeMs, data)
    }

    /** withBeep — личная PTT-запись: в конце сигнал, как у живой речи и как на iPhone */
    fun playVoiceMessage(data: ByteArray, withBeep: Boolean = false) {
        ServiceState.isPlayingVoice.postValue(true)
        Thread {
            val codec2 = Codec2Wrapper()
            codec2.init(Codec2Wrapper.MODE_3200)
            val totalFrames = data.size / Codec2Wrapper.FRAME_BYTES
            val pcm = ShortArray(totalFrames * Codec2Wrapper.FRAME_SAMPLES)
            for (i in 0 until totalFrames) {
                val frame = ByteArray(Codec2Wrapper.FRAME_BYTES)
                System.arraycopy(data, i * Codec2Wrapper.FRAME_BYTES, frame, 0, Codec2Wrapper.FRAME_BYTES)
                val decoded = codec2.decode(frame) ?: ShortArray(Codec2Wrapper.FRAME_SAMPLES)
                System.arraycopy(decoded, 0, pcm, i * Codec2Wrapper.FRAME_SAMPLES, Codec2Wrapper.FRAME_SAMPLES)
            }
            codec2.destroy()
            audioEngine.playPcmDirect(pcm, withBeep)
            // Подождать окончания воспроизведения
            Thread.sleep((pcm.size * 1000L / 8000) + 200)
            ServiceState.isPlayingVoice.postValue(false)
        }.start()
    }

    fun playVoiceFile(path: String) {
        val data = java.io.File(path).readBytes()
        playVoiceMessage(data)
    }

    private fun updateMessageStatus(msgId: Long, status: MessageStatus) {
        val list = ServiceState.messages.value?.toMutableList() ?: return
        val idx = list.indexOfFirst { it.id == msgId }
        if (idx >= 0) {
            list[idx] = list[idx].copy(status = status)
            ServiceState.messages.postValue(list)
            saveMessages(list)
        }
    }

    // === BLE data handling ===

    private fun handleBleData(data: ByteArray) {
        if (data.isEmpty()) return
        when (data[0].toInt() and 0xFF) {
            BleManager.CMD_AUDIO_RX -> {
                // cmd(1) + flags(1) + sender(2) + payload(32) = 36 байт
                val pktSize = 4 + Codec2Wrapper.PACKET_BYTES // 36
                if (data.size >= pktSize) {
                    val flags = data[1].toInt() and 0xFF
                    val senderId = String.format("%02X%02X", data[2].toInt() and 0xFF, data[3].toInt() and 0xFF)
                    val audio = data.copyOfRange(4, pktSize)
                    val isLast = (flags and 0x02) != 0 // PKT_FLAG_PTT_END
                    // С 4.4.43 за голосом идут seq, ttl и уровень именно этого
                    // пакета: по ним считаем, сколько фразы дошло, и отсекаем
                    // второй экземпляр пакета — напрямую и через ретранслятор.
                    var fresh = true
                    var pktRssi: Int? = null
                    var pktSnr: Int? = null
                    if (data.size >= pktSize + 5) {
                        val seq = data[pktSize].toInt() and 0xFF
                        val ttl = data[pktSize + 1].toInt() and 0xFF
                        pktRssi = ((data[pktSize + 2].toInt() and 0xFF) or
                                   (data[pktSize + 3].toInt() shl 8)).toShort().toInt()
                        pktSnr = data[pktSize + 4].toInt()
                        fresh = rxQuality.onPacket(senderId, seq, ttl, pktRssi, pktSnr,
                            start = (flags and 0x01) != 0, end = isLast)
                    }
                    // Воспроизводить если: слушаем всех ИЛИ вызов принят
                    val listen = ServiceState.listenMode.value == ListenMode.ALL
                    val active = ServiceState.callActive.value == true
                    if (fresh && (listen || active)) {
                        audioEngine.playEncodedPacket(audio, isLast)
                    }
                    // Обновить инфо абонента на PTT экране
                    if (senderId != "0000") {
                        val currentRssi = pktRssi ?: ServiceState.rssi.value ?: 0
                        val currentSnr = pktSnr ?: ServiceState.snr.value ?: 0
                        val peerName = ServiceState.peers.value
                            ?.find { it.deviceId.endsWith(senderId) }?.callSign ?: "TX-$senderId"
                        ServiceState.lastRxCallSign.postValue(peerName)
                        ServiceState.lastRxDeviceId.postValue(senderId)
                        ServiceState.lastRxRssi.postValue(currentRssi)
                        ServiceState.lastRxSnr.postValue(currentSnr)
                        ServiceState.isReceiving.postValue(!isLast)
                    }
                    // При PTT_END обновить peer
                    if (isLast && senderId != "0000") {
                        val currentRssi = ServiceState.rssi.value ?: 0
                        addMinimalPeer(senderId, currentRssi)
                    }
                }
            }
            BleManager.CMD_RANGE_RESULT -> {
                rangeTest.onResult(data)
                ServiceState.rangeReply.postValue(data)
            }
            BleManager.CMD_STATUS_UPDATE -> {
                if (data.size >= 5) {
                    ServiceState.currentChannel.postValue(data[1].toInt() and 0xFF)
                    val r = (data[2].toInt() and 0xFF) or ((data[3].toInt() and 0xFF) shl 8)
                    ServiceState.rssi.postValue(r.toShort().toInt())
                    ServiceState.snr.postValue(data[4].toInt())
                    if (data.size >= 6) {
                        val batRaw = data[5].toInt() and 0xFF
                        if (batRaw > 0) {
                            ServiceState.batteryVoltage.postValue(batRaw / 10.0f)
                        }
                    }
                }
            }
            BleManager.CMD_RECV_MESSAGE -> {
                if (data.size >= 4) {
                    val rssiVal = data[1].toInt()
                    // Конец текста ищем начиная с третьего байта, а не с начала
                    // пакета. В начале лежат команда и RSSI, и когда RSSI равен
                    // нулю, поиск «первого нуля» находил именно его: граница
                    // текста уезжала в конец, к сообщению приклеивались два
                    // байта адреса отправителя — те самые «mt» и «с» с
                    // кракозяброй из группы, — а сам отправитель становился
                    // неизвестным, «TX-??».
                    val textEnd = (2 until data.size).firstOrNull { data[it] == 0.toByte() }
                        ?: data.size
                    val text = String(data, 2, textEnd - 2, Charsets.UTF_8)
                    var senderId = "??"
                    if (textEnd + 2 < data.size) {
                        senderId = String.format("%02X%02X", data[textEnd + 1].toInt() and 0xFF, data[textEnd + 2].toInt() and 0xFF)
                    }
                    // Последний байт (если он есть) говорит, было ли сообщение
                    // зашифровано. Старые прошивки его не шлют — тогда пометки
                    // просто нет, и это честнее, чем угадывать.
                    val encrypted = if (textEnd + 3 < data.size)
                        data[textEnd + 3].toInt() == 1 else null
                    // Прошивки до 4.4.31 признака не шлют. Тогда считаем
                    // сообщение общим: разбудить зря хуже, чем промолчать.
                    val toMe = textEnd + 4 < data.size && data[textEnd + 4].toInt() == 1
                    // С 4.4.32 сообщение, пролежавшее на рации без телефона,
                    // приходит с возрастом в секундах — время в чате ставим
                    // по приёму, а не по подключению телефона.
                    val ageSec = if (textEnd + 8 < data.size)
                        (data[textEnd + 5].toLong() and 0xFF) or
                        ((data[textEnd + 6].toLong() and 0xFF) shl 8) or
                        ((data[textEnd + 7].toLong() and 0xFF) shl 16) or
                        ((data[textEnd + 8].toLong() and 0xFF) shl 24) else 0L

                    // Найти позывной отправителя из peers
                    val senderName = ServiceState.peers.value
                        ?.find { it.deviceId.endsWith(senderId) }?.callSign ?: "TX-$senderId"
                    val now = System.currentTimeMillis()
                    val rxAt = now - ageSec * 1000
                    val msg = ChatMessage(
                        id = now,
                        text = text, isOutgoing = false,
                        senderId = senderId, senderName = senderName,
                        rssi = rssiVal, status = MessageStatus.DELIVERED,
                        time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                            .format(java.util.Date(rxAt)),
                        timeMs = rxAt,
                        encrypted = encrypted,
                        toMe = toMe
                    )
                    val list = ServiceState.messages.value?.toMutableList() ?: mutableListOf()
                    list.add(msg)
                    ServiceState.messages.postValue(list)
                    saveMessages(list)
                    ServiceState.addUnread()
                    notifyIncomingMessage(msg)

                    if (senderId != "??") {
                        addMinimalPeer(senderId, rssiVal)
                    }
                }
            }
            BleManager.CMD_CRYPTO_ALIEN -> {
                if (data.size >= 3) {
                    val n = ((data[1].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF)
                    ServiceState.alienPackets.postValue(n)
                    Log.d(TAG, "Рядом говорят чужим ключом: $n пакетов")
                }
            }
            BleManager.CMD_FW_VERSION -> {
                if (data.size >= 2) {
                    val v = String(data, 1, data.size - 1, Charsets.US_ASCII).trim()
                    ServiceState.firmwareVersion.postValue(v)
                    Log.d(TAG, "Прошивка рации: $v")
                }
            }
            BleManager.CMD_PTT_BUTTON -> {
                // Кнопка на ноде говорит в общий канал в реальном времени, как
                // экранная «Говорить» без адресата: так она работает и с
                // погасшим экраном, когда окна приложения нет.
                if (data.size >= 2) {
                    val down = data[1].toInt() != 0
                    handler.post { hardwarePtt(down) }
                }
            }
            BleManager.CMD_BAND_INFO -> {
                // [cmd, база кГц u32 LE, шаг кГц u16 LE, каналов, макс дБм, мин дБм]
                if (data.size >= 10) {
                    val bb = java.nio.ByteBuffer.wrap(data, 1, 9).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    val band = Band(bb.int, bb.short.toInt() and 0xFFFF,
                        bb.get().toInt() and 0xFF, bb.get().toInt(), bb.get().toInt())
                    if (band.count in 1..64) {
                        ServiceState.band.postValue(band)
                        Log.d(TAG, "Сетка рации: $band")
                    }
                }
            }
            BleManager.CMD_KEY_STATE -> {
                if (data.size >= 6) {
                    val has = data[1].toInt() == 1
                    val fp = String(data, 2, 4, Charsets.US_ASCII)
                    ServiceState.keyFingerprint.postValue(if (has) fp else "")
                    if (data.size >= 7) {
                        ServiceState.hearPlaintext.postValue(data[6].toInt() == 1)
                    }
                    Log.d(TAG, "Ключ канала: ${if (has) "есть, отпечаток $fp" else "снят"}")
                }
            }
            BleManager.CMD_SCAN_RESULT -> {
                // [cmd, лучший канал, уровни всех каналов сетки] — уровни знаковые
                if (data.size >= 3) {
                    val best = data[1].toInt() and 0xFF
                    val levels = (2 until data.size).map { data[it].toInt() }
                    ServiceState.channelNoise.postValue(levels)
                    ServiceState.channelBest.postValue(best)
                    Log.d(TAG, "Scan: тише всего канал $best (${levels.getOrNull(best)} дБм)")
                }
            }
            BleManager.CMD_MESSAGE_ACK -> {
                val ackSeq = data[1].toInt() and 0xFF
                // Третий байт (с 4.4.32): 1 — рация адресата приняла, но
                // телефона у неё нет, сообщение ждёт там. Старые прошивки его
                // не шлют — это «доставлено», как и было.
                val stored = data.size >= 3 && data[2].toInt() == 1
                Log.d(TAG, "Message ACK seq=$ackSeq stored=$stored")
                // Найти сообщение с этим seq и пометить как доставленное
                val list = ServiceState.messages.value?.toMutableList() ?: return
                // Ищем по номеру, под которым сообщение ушло в эфир. Раньше
                // сравнивали остаток от времени отправки — время и номер не
                // связаны ничем, поэтому совпадение выпадало примерно раз на
                // двести пятьдесят шесть: подтверждение приходило, но не
                // находило своё сообщение. Человек видел крестик «не
                // доставлено» на сообщении, которое дошло, а приложение ещё и
                // повторяло его три раза, занимая эфир впустую.
                // Ищем и среди тех, что уже помечены «ответа нет»: подтверждение
                // могло прийти позже, чем мы перестали ждать, — и тогда честнее
                // поставить галочку задним числом, чем оставить сомнение.
                val idx = list.indexOfLast { it.isOutgoing && it.seq != null &&
                    (it.status == MessageStatus.SENDING || it.status == MessageStatus.SENT) &&
                    (it.seq and 0xFF) == ackSeq }
                if (idx >= 0) {
                    list[idx] = list[idx].copy(status =
                        if (stored) MessageStatus.ACCEPTED else MessageStatus.DELIVERED)
                    ServiceState.messages.postValue(list)
                    saveMessages(list)
                }
            }
            BleManager.CMD_PEER_SEEN -> {
                if (data.size >= 28) {
                    val id = String.format("%02X%02X%02X%02X",
                        data[1].toInt() and 0xFF, data[2].toInt() and 0xFF,
                        data[3].toInt() and 0xFF, data[4].toInt() and 0xFF)
                    val cs = String(data, 5, 9, Charsets.UTF_8).trimEnd('\u0000')
                    // Координаты: байты 14-17=lat_e7, 18-21=lon_e7 (int32 LE)
                    val latE7 = getInt(data, 14)
                    val lonE7 = getInt(data, 18)
                    val pRssi = ((data[22].toInt() and 0xFF) or
                            ((data[23].toInt() and 0xFF) shl 8)).toShort().toInt()
                    val pSnr = data[24].toInt()
                    val txPwr = data[25].toInt() and 0xFF
                    val batt = data[26].toInt() and 0xFF
                    val flags = if (data.size >= 28) data[27].toInt() and 0xFF else 0
                    val isRepeater = (flags and BleManager.BEACON_FLAG_REPEATER) != 0

                    val lat = if (latE7 != 0 || lonE7 != 0) latE7 / 1e7 else null
                    val lon = if (latE7 != 0 || lonE7 != 0) lonE7 / 1e7 else null

                    Log.d(TAG, "PEER_SEEN: id=$id cs='$cs' rssi=$pRssi snr=$pSnr")

                    val list = ServiceState.peers.value?.toMutableList() ?: mutableListOf()
                    // Найти существующий peer (по точному ID или по последним 4 символам)
                    val shortId = id.takeLast(4)
                    val existing = list.find { it.deviceId == id || it.deviceId.endsWith(shortId) }
                    // Сохранить позывной если в beacon пусто, но ранее был известен
                    val finalCs = if (cs.isNotEmpty()) cs
                        else existing?.callSign?.takeIf { it != "TX-$shortId" }
                        ?: "TX-$shortId"
                    list.removeAll { it.deviceId == id || it.deviceId.endsWith(shortId) }
                    val peer = Peer(id, finalCs, pRssi, pSnr, txPwr,
                        if (batt == 0xFF) null else batt,
                        System.currentTimeMillis(), lat, lon, isRepeater)
                    list.add(peer)
                    ServiceState.peers.postValue(list)
                    savePeers(list)
                }
            }
            BleManager.CMD_GET_LOCATION -> {
                // ESP32 запрашивает координаты для beacon
                val lat = ServiceState.myLat.value
                val lon = ServiceState.myLon.value
                if (lat != null && lon != null) {
                    val latE7 = (lat * 1e7).toInt()
                    val lonE7 = (lon * 1e7).toInt()
                    bleManager.sendLocationUpdate(latE7, lonE7, 0)
                    Log.d(TAG, "Location sent: $lat, $lon")
                } else {
                    bleManager.sendLocationUpdate(0, 0, 0)
                    Log.d(TAG, "Location requested but GPS not available")
                }
            }
            BleManager.CMD_SETTINGS_RESP -> {
                val json = String(data, 1, data.size - 1, Charsets.UTF_8)
                Log.d(TAG, "Settings: $json")
                try {
                    val doc = org.json.JSONObject(json)
                    if (doc.has("tx_power")) doc.optInt("tx_power").let {
                        if (ServiceState.deviceTxPower.value != it) ServiceState.deviceTxPower.postValue(it) }
                    if (doc.has("duty_cycle")) doc.optBoolean("duty_cycle").let {
                        if (ServiceState.deviceDutyCycle.value != it) ServiceState.deviceDutyCycle.postValue(it) }
                    if (doc.has("beacon_interval")) doc.optInt("beacon_interval").let {
                        if (ServiceState.deviceBeaconSec.value != it) ServiceState.deviceBeaconSec.postValue(it) }
                } catch (_: Exception) {}
                // Позывной: приоритет — локально сохранённый, иначе с девайса
                val saved = prefs.getString("my_callsign", null)
                if (!saved.isNullOrEmpty()) {
                    ServiceState.callSign.postValue(saved)
                    // Синхронизировать на девайс если отличается
                    try {
                        val doc = org.json.JSONObject(json)
                        val deviceCs = doc.optString("callsign", "")
                        if (deviceCs != saved) {
                            Log.d(TAG, "CallSign mismatch: device='$deviceCs' local='$saved', syncing to device")
                            bleManager.sendSettings("""{"callsign":"$saved"}""")
                        }
                    } catch (_: Exception) {}
                } else {
                    // Если локально пусто — взять с девайса
                    try {
                        val doc = org.json.JSONObject(json)
                        val deviceCs = doc.optString("callsign", "")
                        if (deviceCs.isNotEmpty() && !deviceCs.startsWith("TX-")) {
                            prefs.edit().putString("my_callsign", deviceCs).apply()
                            ServiceState.callSign.postValue(deviceCs)
                            Log.d(TAG, "CallSign loaded from device: $deviceCs")
                        }
                    } catch (_: Exception) {}
                }
            }
            BleManager.CMD_PIN_RESULT -> {
                if (data.size >= 2) {
                    val ok = data[1].toInt() == 1
                    if (ok) {
                        Log.d(TAG, "PIN accepted!")
                        pendingDeviceAddr?.let { authorizeDevice(it) }
                        bleManager.onConnected?.invoke()
                    } else {
                        Log.d(TAG, "PIN rejected!")
                        ServiceState.statusMessage.postValue("Неверный PIN")
                        bleManager.disconnect()
                        // disconnect() о разрыве не сообщает — без этого статус
                        // так и оставался «соединение»
                        ServiceState.connectionState.postValue(BleState.DISCONNECTED)
                        ServiceState.connectIssue.postValue(ServiceState.ConnectIssue.WRONG_PIN)
                    }
                }
            }
            BleManager.CMD_FILE_PROGRESS -> {
                if (data.size >= 6) {
                    val sid = data[1].toInt() and 0xFF
                    val done = (data[2].toInt() and 0xFF) or ((data[3].toInt() and 0xFF) shl 8)
                    val total = (data[4].toInt() and 0xFF) or ((data[5].toInt() and 0xFF) shl 8)
                    val list = ServiceState.fileTransfers.value?.toMutableList() ?: mutableListOf()
                    val idx = list.indexOfFirst { it.sessionId == sid }
                    if (idx >= 0) {
                        list[idx] = list[idx].copy(chunksDone = done, status = FileStatus.TRANSFERRING)
                        ServiceState.fileTransfers.postValue(list)
                    }
                }
            }
            BleManager.CMD_FILE_UPLOAD_STATUS -> {
                // File v2: статус от ESP32 — 0=ACCEPTED, 1=BUSY, 2=SENDING, 3=DELIVERED, 4=FAILED, 5=NO_MEMORY,
                // 6=SENT (разослано всем — подтверждать некому, с 4.4.35)
                if (data.size >= 3) {
                    val status = data[1].toInt() and 0xFF
                    val sid = data[2].toInt() and 0xFF
                    Log.d(TAG, "UPLOAD_STATUS: status=$status session=$sid")
                    val list = ServiceState.fileTransfers.value?.toMutableList() ?: mutableListOf()
                    // Найти по последнему исходящему файлу
                    val idx = list.indexOfLast { it.isOutgoing && it.status == FileStatus.TRANSFERRING }
                    if (idx >= 0) {
                        when (status) {
                            1 -> { // BUSY
                                list[idx] = list[idx].copy(status = FileStatus.FAILED)
                                ServiceState.statusMessage.postValue("Устройство занято")
                            }
                            3, 6 -> { // DELIVERED / SENT всем
                                list[idx] = list[idx].copy(status = FileStatus.DONE)
                            }
                            4 -> { // FAILED
                                list[idx] = list[idx].copy(status = FileStatus.FAILED)
                            }
                            5 -> { // NO_MEMORY
                                list[idx] = list[idx].copy(status = FileStatus.FAILED)
                                ServiceState.statusMessage.postValue("Файл слишком большой")
                            }
                        }
                        ServiceState.fileTransfers.postValue(list)
                        // Голосовое сообщение в чате — это тот же файл, и до сих пор
                        // его судьба до чата не доходила: текст получал галочку, а
                        // голосовое навсегда оставалось «отправляется». Для человека
                        // это одно и то же сообщение, поэтому статус переносим.
                        updateVoiceMessageStatus(list[idx].fileName, when (status) {
                            3 -> MessageStatus.DELIVERED
                            6 -> MessageStatus.SENT
                            1, 4, 5 -> MessageStatus.FAILED
                            else -> null
                        })
                    }
                }
            }
            BleManager.CMD_FILE_RECV -> {
                // Новый формат: cmd(1)+type(1)+size(4)+chunks(1)+sender(2)+name(20)=29
                // Старый формат: cmd(1)+type(1)+size(4)+chunks(1)+name(20)=27
                if (data.size >= 7) {
                    incomingFileType = data[1].toInt() and 0xFF
                    incomingFileSize = (data[2].toInt() and 0xFF) or
                        ((data[3].toInt() and 0xFF) shl 8) or
                        ((data[4].toInt() and 0xFF) shl 16) or
                        ((data[5].toInt() and 0xFF) shl 24)
                    if (data.size >= 29) {
                        // Новый формат с sender
                        val senderId = String.format("%02X%02X", data[7].toInt() and 0xFF, data[8].toInt() and 0xFF)
                        incomingFileName = String(data, 9, 20.coerceAtMost(data.size - 9), Charsets.UTF_8).trimEnd('\u0000')
                        incomingFileSender = senderId
                        val currentRssi = ServiceState.rssi.value ?: 0
                        addMinimalPeer(senderId, currentRssi)
                    } else if (data.size >= 27) {
                        // Старый формат без sender
                        incomingFileName = String(data, 7, 20, Charsets.UTF_8).trimEnd('\u0000')
                        incomingFileSender = ""
                    } else {
                        incomingFileName = ""
                        incomingFileSender = ""
                    }
                    incomingFileBuffer = ByteArray(incomingFileSize)
                    incomingFileOffset = 0
                    if (incomingFileType == 0x05) {
                        ServiceState.isReceivingFile.postValue(true)
                    }
                    Log.d(TAG, "File recv header: type=$incomingFileType size=$incomingFileSize name=$incomingFileName sender=$incomingFileSender")
                }
            }
            BleManager.CMD_FILE_DATA -> {
                // Чанк данных: cmd(1) + data
                if (data.size > 1 && incomingFileBuffer != null) {
                    val chunk = data.copyOfRange(1, data.size)
                    val remaining = incomingFileSize - incomingFileOffset
                    val toCopy = chunk.size.coerceAtMost(remaining)
                    System.arraycopy(chunk, 0, incomingFileBuffer!!, incomingFileOffset, toCopy)
                    incomingFileOffset += toCopy

                    // Файл полностью получен
                    if (incomingFileOffset >= incomingFileSize) {
                        val fileData = incomingFileBuffer!!
                        val fileType = incomingFileType

                        var recvFileName = if (incomingFileName.isNotEmpty()) {
                            // Добавить расширение если отсутствует
                            val n = incomingFileName
                            if (!n.contains('.')) {
                                when (fileType) { 0x01 -> "$n.jpg"; 0x02 -> "$n.txt"; else -> "$n.bin" }
                            } else n
                        } else when (fileType) {
                            0x01 -> "photo_received.jpg"
                            0x02 -> "text_received.txt"
                            else -> "file_received.bin"
                        }

                        var senderName = "??"
                        if (incomingFileSender.isNotEmpty()) {
                            senderName = ServiceState.peers.value
                                ?.find { it.deviceId.endsWith(incomingFileSender) }?.callSign
                                ?: "TX-$incomingFileSender"
                        } else {
                            val peers = ServiceState.peers.value
                            if (!peers.isNullOrEmpty()) {
                                val recent = peers.maxByOrNull { it.lastSeenMs }
                                if (recent != null) senderName = recent.callSign
                            }
                        }

                        if (fileType == 0x05) {
                            ServiceState.isReceivingFile.postValue(false)
                        }
                        Log.d(TAG, "File complete: type=$fileType size=${fileData.size} from=$senderName")
                        val timeMs = System.currentTimeMillis()
                        val localPath = saveFileData(recvFileName, timeMs, fileData)

                        if (fileType == 0x05) {
                            // PTT адресный голос — автовоспроизведение, не хранить
                            val expectedSize = incomingFileSize
                            val isPartial = fileData.size < expectedSize
                            if (isPartial) {
                                Log.w(TAG, "PTT voice partial: ${fileData.size}/$expectedSize bytes from $senderName")
                                // Показать "ошибка" но попытаться воспроизвести
                                ServiceState.statusMessage.postValue("ошибка приёма")
                            } else {
                                Log.d(TAG, "PTT voice received: ${fileData.size} bytes from $senderName")
                            }
                            // Воспроизвести в любом случае (даже битый)
                            playVoiceMessage(fileData, withBeep = true)
                            deleteFileData(localPath)
                        } else if (fileType == 0x04) {
                            // Голосовое сообщение из чата — добавить в чат, не в файлы
                            val durationSec = fileData.size / Codec2Wrapper.FRAME_BYTES *
                                Codec2Wrapper.FRAME_SAMPLES / 8000
                            val msg = ChatMessage(
                                id = timeMs, text = "\uD83C\uDFA4 ${durationSec}s",
                                isOutgoing = false, senderId = incomingFileSender.ifEmpty { "??" },
                                senderName = senderName, destId = null, destName = null,
                                rssi = ServiceState.rssi.value,
                                status = MessageStatus.DELIVERED,
                                time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                                    .format(java.util.Date()),
                                timeMs = timeMs,
                                voicePath = localPath
                            )
                            val msgList = ServiceState.messages.value?.toMutableList() ?: mutableListOf()
                            msgList.add(msg)
                            ServiceState.messages.postValue(msgList)
                            saveMessages(msgList)
                            ServiceState.addUnread()
                        } else {
                            val transfer = FileTransfer(
                                sessionId = 0, fileName = "$recvFileName от $senderName", fileType = fileType,
                                totalSize = fileData.size, chunksTotal = 0, chunksDone = 0,
                                isOutgoing = false, status = FileStatus.DONE, timeMs = timeMs,
                                data = fileData, localPath = localPath
                            )
                            val list = ServiceState.fileTransfers.value?.toMutableList() ?: mutableListOf()
                            list.add(0, transfer)
                            ServiceState.fileTransfers.postValue(list)
                            saveFileTransfers()
                        }

                        incomingFileBuffer = null
                    }
                }
            }
            BleManager.CMD_INCOMING_CALL -> {
                if (data.size >= 24) {
                    val callTypeCode = data[1].toInt() and 0xFF
                    val ct = CallType.fromCode(callTypeCode)
                    val sid = String.format("%02X%02X%02X%02X",
                        data[2].toInt() and 0xFF, data[3].toInt() and 0xFF,
                        data[4].toInt() and 0xFF, data[5].toInt() and 0xFF)
                    val cs = String(data, 6, 9, Charsets.UTF_8).trimEnd('\u0000')
                    val latE7 = getInt(data, 15)
                    val lonE7 = getInt(data, 19)
                    val lat = if (latE7 != 0 || lonE7 != 0) latE7 / 1e7 else null
                    val lon = if (latE7 != 0 || lonE7 != 0) lonE7 / 1e7 else null
                    val seq = data[23].toInt() and 0xFF
                    val currentRssi = ServiceState.rssi.value ?: 0

                    // Обновить/добавить peer из вызова
                    val peerList = ServiceState.peers.value?.toMutableList() ?: mutableListOf()
                    val existingPeer = peerList.find { it.deviceId == sid || it.deviceId.endsWith(sid.takeLast(4)) }
                    if (existingPeer != null) {
                        peerList.remove(existingPeer)
                        peerList.add(existingPeer.copy(
                            deviceId = sid, // обновить на полный ID
                            callSign = if (cs.isNotEmpty()) cs else existingPeer.callSign,
                            rssi = currentRssi,
                            lastSeenMs = System.currentTimeMillis(),
                            lat = lat ?: existingPeer.lat,
                            lon = lon ?: existingPeer.lon
                        ))
                    } else {
                        peerList.add(Peer(
                            deviceId = sid,
                            callSign = if (cs.isNotEmpty()) cs else "TX-${sid.takeLast(4)}",
                            rssi = currentRssi, snr = 0, txPower = 0,
                            batteryPct = null,
                            lastSeenMs = System.currentTimeMillis(),
                            lat = lat, lon = lon
                        ))
                    }
                    ServiceState.peers.postValue(peerList)
                    savePeers(peerList)

                    val listenMode = ServiceState.listenMode.value ?: ListenMode.ALL
                    val shouldShow = when {
                        ct == CallType.EMERGENCY -> true
                        ct == CallType.PRIVATE -> true
                        listenMode == ListenMode.ALL -> true
                        else -> false
                    }

                    if (shouldShow && ServiceState.incomingCall.value == null) {
                        val call = IncomingCall(ct, sid, cs, lat, lon, seq, currentRssi)
                        ServiceState.incomingCall.postValue(call)
                        addRecentCall(RecentCall(sid, cs, false, ct.name, rssi = currentRssi))
                        launchIncomingCallScreen(call)
                    }
                }
            }
            BleManager.CMD_CALL_STATUS -> {
                if (data.size >= 2) {
                    val status = data[1].toInt() and 0xFF
                    // 3=TIMEOUT, 4=CANCELLED → очистить
                    if (status >= 3) {
                        // Вызов закончился, а его не приняли и не отклонили —
                        // пропущенный
                        ServiceState.incomingCall.value?.let { ServiceState.addMissedCall(it) }
                        ServiceState.incomingCall.postValue(null)
                        ServiceState.callActive.postValue(false)
                    }
                }
            }
        }
    }

    // === Peers persistence ===

    fun savePeers(peerList: List<Peer>? = null) {
        val peers = peerList ?: ServiceState.peers.value ?: return
        val json = peers.joinToString(";") { p ->
            "${p.deviceId},${p.callSign},${p.rssi},${p.snr},${p.txPower}," +
            "${p.batteryPct ?: -1},${p.lastSeenMs},${p.lat ?: ""},${p.lon ?: ""}"
        }
        prefs.edit().putString("saved_peers", json).commit()
    }

    private fun loadSavedPeers() {
        val json = prefs.getString("saved_peers", null) ?: return
        val timeoutMs = (ServiceState.peerTimeoutMin.value ?: 60) * 60_000L
        val now = System.currentTimeMillis()
        val peers = json.split(";").mapNotNull { entry ->
            val p = entry.split(",")
            if (p.size < 7) return@mapNotNull null
            val lastSeen = p[6].toLongOrNull() ?: return@mapNotNull null
            if (now - lastSeen > timeoutMs) return@mapNotNull null // устарел
            // Отбросить peers с испорченными ID (от старого бага String.format без and 0xFF)
            if (p[0].contains("FFFFFF")) return@mapNotNull null
            Peer(
                deviceId = p[0], callSign = p[1],
                rssi = p[2].toIntOrNull() ?: 0,
                snr = p[3].toIntOrNull() ?: 0,
                txPower = p[4].toIntOrNull() ?: 0,
                batteryPct = p[5].toIntOrNull()?.let { if (it < 0) null else it },
                lastSeenMs = lastSeen,
                lat = p.getOrNull(7)?.toDoubleOrNull(),
                lon = p.getOrNull(8)?.toDoubleOrNull()
            )
        }
        if (peers.isNotEmpty()) {
            ServiceState.peers.value = peers
            Log.d(TAG, "Loaded ${peers.size} saved peers")
        }
    }

    private fun startPeerCleanup() {
        // Каждые 60 сек — удалить устаревших, сохранить
        handler.postDelayed(object : Runnable {
            override fun run() {
                cleanupPeers()
                savePeers()
                handler.postDelayed(this, 60_000)
            }
        }, 60_000)
    }

    private fun cleanupPeers() {
        val timeoutMs = (ServiceState.peerTimeoutMin.value ?: 60) * 60_000L
        val now = System.currentTimeMillis()
        val list = ServiceState.peers.value?.toMutableList() ?: return
        val groupIds = getGroupMemberIds()
        val before = list.size
        list.removeAll { peer ->
            (now - peer.lastSeenMs > timeoutMs) && !groupIds.contains(peer.deviceId)
        }
        if (list.size != before) {
            ServiceState.peers.postValue(list)
            savePeers()
            Log.d(TAG, "Peers cleanup: $before → ${list.size}")
        }
    }

    // === Recent calls ===

    fun addRecentCall(call: RecentCall) {
        val list = ServiceState.recentCalls.value?.toMutableList() ?: mutableListOf()
        // Убрать устаревшие типы
        list.removeAll { it.callType == "SOS" }
        // Дедупликация: ALL — по callType, остальные — по deviceId (endsWith)
        if (call.callType == "ALL") {
            list.removeAll { it.callType == "ALL" }
        } else {
            val shortId = call.deviceId.takeLast(4)
            list.removeAll { it.deviceId.endsWith(shortId) && it.callType == call.callType }
        }
        list.add(0, call) // новый сверху
        // Максимум 20
        while (list.size > 20) list.removeAt(list.size - 1)
        ServiceState.recentCalls.postValue(list)
        saveRecentCalls(list)
    }

    private fun saveRecentCalls(calls: List<RecentCall>) {
        val json = calls.joinToString("\n") { c ->
            "${c.deviceId}\t${c.callSign}\t${c.isOutgoing}\t${c.callType}\t${c.groupName ?: ""}\t${c.rssi ?: ""}\t${c.timeMs}"
        }
        prefs.edit().putString("recent_calls", json).commit()
    }

    private fun loadRecentCalls() {
        val json = prefs.getString("recent_calls", null) ?: return
        val calls = json.split("\n").mapNotNull { line ->
            val p = line.split("\t")
            if (p.size < 7) return@mapNotNull null
            if (p[3] == "SOS") return@mapNotNull null // убрать устаревшие
            RecentCall(
                deviceId = p[0], callSign = p[1],
                isOutgoing = p[2] == "true", callType = p[3],
                groupName = p[4].ifEmpty { null },
                rssi = p[5].toIntOrNull(),
                timeMs = p[6].toLongOrNull() ?: 0
            )
        }.toMutableList()
        // Дедупликация: оставить только последний ALL и по одному PRIVATE на deviceId
        val deduped = mutableListOf<RecentCall>()
        var hasAll = false
        val seenPrivate = mutableSetOf<String>()
        for (c in calls) {
            if (c.callType == "ALL") {
                if (!hasAll) { deduped.add(c); hasAll = true }
            } else {
                val key = c.deviceId.takeLast(4)
                if (key !in seenPrivate) { deduped.add(c); seenPrivate.add(key) }
            }
        }
        ServiceState.recentCalls.value = deduped
        if (deduped.size != calls.size) saveRecentCalls(deduped)
    }

    // === File transfers persistence ===

    private fun updateFileProgress(sessionId: Int, chunksDone: Int, newStatus: FileStatus?) {
        val list = ArrayList(ServiceState.fileTransfers.value ?: emptyList())
        val idx = list.indexOfFirst { it.sessionId == sessionId && it.isOutgoing }
        if (idx >= 0) {
            list[idx] = list[idx].copy(
                chunksDone = chunksDone,
                status = newStatus ?: list[idx].status
            )
            ServiceState.fileTransfers.postValue(list)
            if (newStatus == FileStatus.DONE || newStatus == FileStatus.FAILED) saveFileTransfers()
        }
    }

    fun saveFileTransfers() {
        val transfers = ServiceState.fileTransfers.value ?: return
        val json = transfers.filter { it.status == FileStatus.DONE || it.status == FileStatus.FAILED }
            .joinToString("\n") { t ->
                "${t.sessionId}\t${t.fileName}\t${t.fileType}\t${t.totalSize}\t${t.chunksTotal}\t" +
                "${t.chunksDone}\t${t.isOutgoing}\t${t.status.name}\t${t.timeMs}\t${t.localPath ?: ""}\t" +
                "${t.destMac?.joinToString(",") { (it.toInt() and 0xFF).toString() } ?: ""}\t${t.destName ?: ""}"
            }
        prefs.edit().putString("file_transfers", json).commit() // commit вместо apply — гарантирует запись
    }

    private fun loadFileTransfers() {
        val json = prefs.getString("file_transfers", null) ?: return
        val maxAgeMs = (ServiceState.fileHistoryDays.value ?: 30) * 86_400_000L
        val now = System.currentTimeMillis()
        val transfers = json.split("\n").mapNotNull { line ->
            val p = line.split("\t")
            if (p.size < 9) return@mapNotNull null
            val timeMs = p[8].toLongOrNull() ?: return@mapNotNull null
            if (now - timeMs > maxAgeMs) {
                // Устарел — удалить файл с диска
                val oldPath = p.getOrNull(9)
                if (!oldPath.isNullOrEmpty()) deleteFileData(oldPath)
                return@mapNotNull null
            }
            val localPath = p.getOrNull(9)?.ifEmpty { null }
            // Проверить что файл существует
            val validPath = if (localPath != null && java.io.File(localPath).exists()) localPath else null
            val destMacStr = p.getOrNull(10)?.ifEmpty { null }
            val destMac = destMacStr?.split(",")?.let { parts ->
                if (parts.size == 2) byteArrayOf(parts[0].toInt().toByte(), parts[1].toInt().toByte()) else null
            }
            val destName = p.getOrNull(11)?.ifEmpty { null }
            FileTransfer(
                sessionId = p[0].toIntOrNull() ?: 0,
                fileName = p[1],
                fileType = p[2].toIntOrNull() ?: 0,
                totalSize = p[3].toIntOrNull() ?: 0,
                chunksTotal = p[4].toIntOrNull() ?: 0,
                chunksDone = p[5].toIntOrNull() ?: 0,
                isOutgoing = p[6] == "true",
                status = try { FileStatus.valueOf(p[7]) } catch (_: Exception) { FileStatus.DONE },
                timeMs = timeMs,
                localPath = validPath,
                destMac = destMac,
                destName = destName
            )
        }
        if (transfers.isNotEmpty()) {
            ServiceState.fileTransfers.value = transfers
            Log.d(TAG, "Loaded ${transfers.size} file transfers")
        }
    }

    /** Device IDs привязанные к группам — не удалять при cleanup */
    private fun getGroupMemberIds(): Set<String> {
        val json = prefs.getString("saved_groups", null) ?: return emptySet()
        val ids = mutableSetOf<String>()
        json.split(";").forEach { entry ->
            val parts = entry.split(":")
            if (parts.size == 2) {
                parts[1].split(",").forEach { ids.add(it.trim()) }
            }
        }
        return ids
    }

    /** Добавить peer с минимальной информацией (из текста/аудио, не beacon) */
    private fun addMinimalPeer(shortId: String, rssi: Int) {
        val list = ServiceState.peers.value?.toMutableList() ?: mutableListOf()
        val existing = list.find { it.deviceId.endsWith(shortId) }
        if (existing != null) {
            // Обновить RSSI, SNR и время (callSign и deviceId сохраняются от beacon)
            val snr = ServiceState.snr.value ?: 0
            list.remove(existing)
            list.add(existing.copy(rssi = rssi, snr = snr, lastSeenMs = System.currentTimeMillis()))
        } else {
            // Новый peer — знаем только последние 2 байта MAC
            list.add(Peer(
                deviceId = "0000$shortId",
                callSign = "TX-$shortId",
                rssi = rssi, snr = 0, txPower = 0,
                batteryPct = null,
                lastSeenMs = System.currentTimeMillis()
            ))
        }
        ServiceState.peers.postValue(list)
        savePeers(list)
    }

    private fun getInt(data: ByteArray, offset: Int): Int {
        return (data[offset].toInt() and 0xFF) or
               ((data[offset + 1].toInt() and 0xFF) shl 8) or
               ((data[offset + 2].toInt() and 0xFF) shl 16) or
               ((data[offset + 3].toInt() and 0xFF) shl 24)
    }

    // === GPS forwarding to ESP32 ===

    private var lastGpsSentMs = 0L

    private fun setupGpsForwarding() {
        ServiceState.myLat.observeForever { sendGpsToDevice() }
    }

    private fun sendGpsToDevice() {
        val now = System.currentTimeMillis()
        if (now - lastGpsSentMs < 10_000) return // не чаще раз в 10 сек
        val lat = ServiceState.myLat.value ?: return
        val lon = ServiceState.myLon.value ?: return
        if (ServiceState.connectionState.value != BleState.CONNECTED) return
        val latE7 = (lat * 1e7).toInt()
        val lonE7 = (lon * 1e7).toInt()
        bleManager.sendLocationUpdate(latE7, lonE7, 0)
        lastGpsSentMs = now
        Log.d(TAG, "GPS sent to device: $lat, $lon")
    }

    // === Messages persistence ===

    /** Перенести исход передачи файла на голосовое сообщение в чате.
     *
     * Связь по имени файла: голосовое кладётся на диск под тем же именем, под
     * которым уходит в эфир, и путь к нему хранится в самом сообщении. */
    private fun updateVoiceMessageStatus(fileName: String, status: MessageStatus?) {
        if (status == null) return
        val list = ServiceState.messages.value?.toMutableList() ?: return
        val idx = list.indexOfLast {
            it.isOutgoing && it.status == MessageStatus.SENDING &&
                it.voicePath != null && it.voicePath.endsWith(fileName)
        }
        if (idx < 0) return
        list[idx] = list[idx].copy(status = status)
        ServiceState.messages.postValue(list)
        saveMessages(list)
    }

    // Список передаём явно: postValue применяется позже, и value сразу после
    // него ещё старое. Раньше так и сохранялось — после перезапуска галочки
    // откатывались к ⏳, а только что пришедшее сообщение могло пропасть.
    fun saveMessages(list: List<ChatMessage>? = null) {
        val msgs = list ?: ServiceState.messages.value ?: return
        val json = msgs.joinToString("\n") { m ->
            "${m.id}\t${m.text.replace("\t", " ").replace("\n", " ")}\t${m.isOutgoing}\t${m.senderId}\t" +
            "${m.senderName}\t${m.destId ?: ""}\t${m.destName ?: ""}\t${m.rssi ?: ""}\t" +
            "${m.status.name}\t${m.time}\t${m.timeMs}\t${m.voicePath ?: ""}\t${m.seq ?: ""}"
        }
        prefs.edit().putString("saved_messages", json).commit()
    }

    private fun loadMessages() {
        val json = prefs.getString("saved_messages", null) ?: return
        val maxAgeMs = (ServiceState.messageHistoryDays.value ?: 30) * 86_400_000L
        val now = System.currentTimeMillis()
        val msgs = json.split("\n").mapNotNull { line ->
            val p = line.split("\t")
            if (p.size < 11) return@mapNotNull null
            val timeMs = p[10].toLongOrNull() ?: return@mapNotNull null
            if (now - timeMs > maxAgeMs) return@mapNotNull null
            val voicePath = p.getOrNull(11)?.ifEmpty { null }
            // Проверить что voice файл существует
            val validVoice = if (voicePath != null && java.io.File(voicePath).exists()) voicePath else null
            ChatMessage(
                id = p[0].toLongOrNull() ?: 0,
                text = p[1],
                isOutgoing = p[2] == "true",
                senderId = p[3],
                senderName = p[4],
                destId = p[5].ifEmpty { null },
                destName = p[6].ifEmpty { null },
                rssi = p[7].toIntOrNull(),
                status = try { MessageStatus.valueOf(p[8]) } catch (_: Exception) { MessageStatus.DELIVERED },
                time = p[9],
                timeMs = timeMs,
                voicePath = validVoice,
                seq = p.getOrNull(12)?.toIntOrNull()
            )
        }
        if (msgs.isNotEmpty()) {
            ServiceState.messages.value = msgs
            Log.d(TAG, "Loaded ${msgs.size} messages")
        }
    }

    // === Auth ===

    private fun isDeviceAuthorized(addr: String) = prefs.getBoolean("auth_$addr", false)
    private fun authorizeDevice(addr: String) = prefs.edit().putBoolean("auth_$addr", true).apply()

    // === Notifications ===

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(NOTIF_CHANNEL, "MeshTRX", NotificationManager.IMPORTANCE_LOW)
            channel.description = getString(R.string.notif_chan_service)
            nm.createNotificationChannel(channel)

            val priv = NotificationChannel(NOTIF_CHANNEL_PRIVATE,
                getString(R.string.notif_chan_private), NotificationManager.IMPORTANCE_HIGH)
            priv.description = getString(R.string.notif_chan_private_desc)
            priv.enableVibration(true)
            nm.createNotificationChannel(priv)

            val all = NotificationChannel(NOTIF_CHANNEL_ALL,
                getString(R.string.notif_chan_all), NotificationManager.IMPORTANCE_DEFAULT)
            all.description = getString(R.string.notif_chan_all_desc)
            nm.createNotificationChannel(all)
        }
    }

    /**
     * Уведомление о входящем сообщении. Молчим, когда человек и так смотрит в
     * приложение: уведомление о том, что он видит на экране, — это шум.
     * Каждому отправителю своё уведомление, иначе второе сообщение затирает
     * первое и «кто написал» теряется.
     */
    private fun notifyIncomingMessage(msg: ChatMessage) {
        val mode = prefs.getInt(NOTIFY_PREF, NOTIFY_ALL)
        if (mode == NOTIFY_OFF) return
        if (mode == NOTIFY_PRIVATE && !msg.toMe) return
        if (ServiceState.appVisible.value == true) return

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            putExtra("open_chat", true)
        }
        val pi = PendingIntent.getActivity(this, msg.senderId.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val who = msg.senderName.ifEmpty { "TX-${msg.senderId}" }
        val title = if (msg.toMe) getString(R.string.notif_private_from, who)
                    else getString(R.string.notif_all_from, who)
        val notif = NotificationCompat.Builder(this,
                if (msg.toMe) NOTIF_CHANNEL_PRIVATE else NOTIF_CHANNEL_ALL)
            .setContentTitle(title)
            .setContentText(msg.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(msg.text))
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setPriority(if (msg.toMe) NotificationCompat.PRIORITY_HIGH
                         else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        // Номер уведомления: свой у каждого отправителя и отдельно у личного и
        // общего. Иначе тихое сообщение в общий чат затирает личное от того же
        // человека — а это два разных разговора, и звонкий из них один.
        val notifId = NOTIF_MSG_BASE + ((msg.senderId.hashCode() and 0x7F) shl 1) +
            (if (msg.toMe) 1 else 0)
        try {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .notify(notifId, notif)
        } catch (e: SecurityException) {
            // Разрешение на уведомления не выдано — это выбор человека, не сбой
            Log.d(TAG, "уведомление не показано: нет разрешения")
        }
    }

    private fun buildNotification(text: String): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val exit = PendingIntent.getService(this, 1,
            Intent(this, MeshTRXService::class.java).setAction(ACTION_EXIT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        return NotificationCompat.Builder(this, NOTIF_CHANNEL)
            .setContentTitle("MeshTRX")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(pi)
            .addAction(0, getString(R.string.exit_app), exit)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val notif = buildNotification(text)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, notif)
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_EXIT) {
            exitApp()
            return START_NOT_STICKY
        }
        goForeground()
        return super.onStartCommand(intent, flags, startId)
    }

    /** Есть ли разрешение на Bluetooth. До Android 12 оно выдаётся при установке. */
    fun hasBlePermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED

    // Фоновая служба «связь с устройством». Android 14+ закрывает приложение,
    // если включить её до того, как человек разрешил Bluetooth, — так RuStore
    // и отклонил 4.4.25: при первом запуске окно разрешений ещё открыто, а
    // служба уже стартовала. Без разрешения служба живёт просто привязанной к
    // экрану; MainActivity запустит её заново, когда разрешение дадут.
    //
    // Микрофон: с Android 11 запись с погасшим экраном разрешена только службе
    // с типом «микрофон», а без неё кнопка PTT на ноде молчала бы, как только
    // экран погас. Тип добавляем, только когда микрофон уже разрешён, — иначе
    // Android 14 закроет приложение; разрешат позже — окно позовёт нас снова.
    private var inForeground = false
    private var foregroundMic = false
    private fun hasMicPermission(): Boolean =
        checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    fun goForeground() {
        val mic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && hasMicPermission()
        if ((inForeground && (foregroundMic || !mic)) || !hasBlePermission()) return
        val notif = buildNotification("Запуск...")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                if (mic) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                startForeground(NOTIF_ID, notif, type)
            } else {
                startForeground(NOTIF_ID, notif)
            }
            inForeground = true
            foregroundMic = mic
        } catch (e: Exception) {
            Log.w(TAG, "фоновая служба не включена: ${e.message}")
        }
    }

    /** Отключиться от рации, убрать уведомление и остановиться. Окно, если
     *  оно открыто, закроется само — по ServiceState.exitRequested. */
    private fun exitApp() {
        disconnect()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION") stopForeground(true)
        }
        inForeground = false
        ServiceState.exitRequested.postValue(true)
        stopSelf()
    }

    override fun onDestroy() {
        stopReconnect()
        rangeTest.stop()
        try { unregisterReceiver(adapterReceiver) } catch (_: Exception) {}
        savePeers()
        saveFileTransfers()
        saveMessages()
        audioEngine.destroy()
        usbLink.stop()
        headsetPtt.disable()
        bleManager.disconnect()
        Log.d(TAG, "Service destroyed")
        super.onDestroy()
    }
}

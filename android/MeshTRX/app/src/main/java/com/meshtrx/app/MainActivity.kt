package com.meshtrx.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.*
import android.content.pm.PackageManager
import android.os.*
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.meshtrx.app.model.*
import com.meshtrx.app.ui.*

class MainActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.applyLocale(newBase))
    }

    var service: MeshTRXService? = null
    private var shownLang = ""
    private var bound = false

    // Экраны вкладок. При пересоздании окна (Xiaomi делает это в фоне, а
    // ещё смена темы или языка) система восстанавливает их сама — берём
    // восстановленные, а не добавляем новые поверх: двойники продолжали жить
    // отдельно, и таймер экрана «Голос» срабатывал уже на отсоединённом.
    private lateinit var voiceFragment: VoiceFragment
    private lateinit var messagesFragment: MessagesFragment
    private lateinit var filesFragment: FilesFragment
    private lateinit var mapFragment: MapFragment
    private lateinit var settingsFragment: SettingsFragment
    private lateinit var activeFragment: Fragment
    private var locationHelper: LocationHelper? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = (binder as MeshTRXService.LocalBinder).getService()
            bound = true
            // Авто-подключение
            service?.autoConnect()
        }
        override fun onServiceDisconnected(name: ComponentName) {
            service = null
            bound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Тема оформления (Основная / Хаки) — до создания окна
        com.meshtrx.app.ui.Colors.apply(this)
        setTheme(com.meshtrx.app.ui.Colors.themeRes(this))
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        setContentView(R.layout.activity_main)
        shownLang = LocaleHelper.getSavedLanguage(this)
        CrashLog.offerReport(this)

        requestPermissions()

        // Служба: привязка сразу, фоновый режим — только с разрешением Bluetooth
        startServiceIfAllowed()
        bindService(Intent(this, MeshTRXService::class.java), connection, Context.BIND_AUTO_CREATE)
        // Без привязки к жизненному циклу: окно в фоне тоже держит службу
        // привязкой, и пока оно не закроется, служба не остановится.
        ServiceState.exitRequested.value = false
        ServiceState.exitRequested.observeForever(exitObserver)

        // Fragments
        val fm = supportFragmentManager
        val restored = fm.findFragmentByTag("voice") as? VoiceFragment
        if (restored != null) {
            voiceFragment = restored
            messagesFragment = fm.findFragmentByTag("messages") as MessagesFragment
            filesFragment = fm.findFragmentByTag("files") as FilesFragment
            mapFragment = fm.findFragmentByTag("map") as MapFragment
            settingsFragment = fm.findFragmentByTag("settings") as SettingsFragment
            activeFragment = listOf(voiceFragment, messagesFragment, filesFragment,
                mapFragment, settingsFragment).firstOrNull { !it.isHidden } ?: voiceFragment
        } else {
            voiceFragment = VoiceFragment()
            messagesFragment = MessagesFragment()
            filesFragment = FilesFragment()
            mapFragment = MapFragment()
            settingsFragment = SettingsFragment()
            activeFragment = voiceFragment
            fm.beginTransaction()
                .add(R.id.fragmentContainer, settingsFragment, "settings").hide(settingsFragment)
                .add(R.id.fragmentContainer, mapFragment, "map").hide(mapFragment)
                .add(R.id.fragmentContainer, filesFragment, "files").hide(filesFragment)
                .add(R.id.fragmentContainer, messagesFragment, "messages").hide(messagesFragment)
                .add(R.id.fragmentContainer, voiceFragment, "voice")
                .commit()
        }

        // GPS — стартует после получения разрешений
        locationHelper = LocationHelper(this)
        tryStartLocation()

        // BottomNav
        val bottomNav = findViewById<BottomNavigationView>(R.id.bottomNav)
        bottomNav.setOnItemSelectedListener { item ->
            openTab(item.itemId)
            val target = when (item.itemId) {
                R.id.nav_voice -> voiceFragment
                R.id.nav_messages -> messagesFragment
                R.id.nav_files -> filesFragment
                R.id.nav_map -> mapFragment
                R.id.nav_settings -> settingsFragment
                else -> voiceFragment
            }
            supportFragmentManager.beginTransaction()
                .hide(activeFragment).show(target).commit()
            activeFragment = target
            true
        }
        bottomNav.setOnItemReselectedListener { openTab(it.itemId) }
        // После пересоздания окна счётчики не сбрасываем — только помечаем вкладку
        openTab(bottomNav.selectedItemId, clear = false)

        // Счётчики на вкладках: непрочитанные — на «Чате», пропущенные
        // вызовы — на «PTT» (там список последних вызовов)
        fun showBadge(itemId: Int, n: Int) {
            if (n > 0) {
                val badge = bottomNav.getOrCreateBadge(itemId)
                badge.number = n
                badge.maxCharacterCount = 3
                badge.backgroundColor = Colors.redTx
                badge.badgeTextColor = android.graphics.Color.WHITE
                badge.isVisible = true
            } else {
                bottomNav.removeBadge(itemId)
            }
        }
        ServiceState.unreadMessages.observe(this) { showBadge(R.id.nav_messages, it) }
        ServiceState.missedCalls.observe(this) { showBadge(R.id.nav_voice, it) }

        // === Хедер observers ===
        val tvCallSign = findViewById<android.widget.TextView>(R.id.tvCallSign)
        val tvDeviceName = findViewById<android.widget.TextView>(R.id.tvDeviceName)
        val ivBleStatus = findViewById<android.widget.ImageView>(R.id.ivBleStatus)
        val ivBattery = findViewById<android.widget.ImageView>(R.id.ivBattery)
        val tvBattery = findViewById<android.widget.TextView>(R.id.tvBattery)

        ServiceState.callSign.observe(this) { cs ->
            tvCallSign.text = if (cs.isNotEmpty()) cs else "MeshTRX"
        }
        ServiceState.deviceName.observe(this) { tvDeviceName.text = it }
        val tvChannelInfo = findViewById<android.widget.TextView>(R.id.tvChannelInfo)
        fun showChannel() {
            val ch = ServiceState.currentChannel.value ?: 0
            val band = ServiceState.band.value ?: Band.EU868
            tvChannelInfo.text = "CH $ch · ${band.mhz(ch)} MHz"
        }
        ServiceState.currentChannel.observe(this) { showChannel() }
        ServiceState.band.observe(this) { showChannel() }
        val tvUsbStatus = findViewById<android.widget.TextView>(R.id.tvUsbStatus)
        // Рация на кабеле — вместо значка Bluetooth надпись USB
        fun showLink() {
            val connected = ServiceState.connectionState.value == com.meshtrx.app.model.BleState.CONNECTED
            val usb = connected && ServiceState.viaUsb.value == true
            ivBleStatus.visibility = if (usb) android.view.View.GONE else android.view.View.VISIBLE
            tvUsbStatus.visibility = if (usb) android.view.View.VISIBLE else android.view.View.GONE
            ivBleStatus.setImageResource(
                if (connected) R.drawable.ic_bluetooth else R.drawable.ic_bluetooth_off
            )
        }
        ServiceState.viaUsb.observe(this) { showLink() }
        ServiceState.connectionState.observe(this) { state ->
            val connected = state == com.meshtrx.app.model.BleState.CONNECTED
            showLink()
            // Скрыть батарею если не подключены
            ivBattery.visibility = if (connected) android.view.View.VISIBLE else android.view.View.GONE
            tvBattery.visibility = if (connected) android.view.View.VISIBLE else android.view.View.GONE
        }
        ServiceState.batteryVoltage.observe(this) { voltage ->
            if (voltage > 0.5f) {
                tvBattery.text = "${"%.1f".format(voltage)}v"
                // Иконка и цвет по уровню напряжения
                val (iconRes, color) = when {
                    voltage >= 4.0f -> R.drawable.ic_battery_full to com.meshtrx.app.ui.Colors.greenAccent
                    voltage >= 3.8f -> R.drawable.ic_battery_75 to com.meshtrx.app.ui.Colors.greenAccent
                    voltage >= 3.6f -> R.drawable.ic_battery_50 to com.meshtrx.app.ui.Colors.amberAccent
                    voltage >= 3.4f -> R.drawable.ic_battery_25 to com.meshtrx.app.ui.Colors.redTx
                    else -> R.drawable.ic_battery_empty to com.meshtrx.app.ui.Colors.redTx
                }
                ivBattery.setImageResource(iconRes)
                ivBattery.setColorFilter(color)
                tvBattery.setTextColor(color)
            }
        }

        // Observers для диалогов (нужен Activity context)
        ServiceState.showPinDialog.observe(this) { show ->
            if (show) {
                ServiceState.showPinDialog.value = false
                showPinDialog()
            }
        }

        ServiceState.showDevicePicker.observe(this) { show ->
            if (show) {
                ServiceState.showDevicePicker.value = false
                // Подождать 5 сек для сбора всех устройств, потом показать
                Handler(Looper.getMainLooper()).postDelayed({
                    val results = ServiceState.scanResults.value ?: emptyList()
                    service?.bleManager?.stopScan()
                    if (results.isNotEmpty()) {
                        showDevicePicker(results)
                    } else {
                        service?.disconnect()
                        ServiceState.connectIssue.value = ServiceState.ConnectIssue.NOT_FOUND
                    }
                }, 5000)
            }
        }

        // Почему не подключились — словами, а не вечным «Поиск»
        ServiceState.connectIssue.observe(this) { issue ->
            if (issue == null) return@observe
            ServiceState.connectIssue.value = null
            showConnectIssue(issue)
        }

        // Автоподключение при обычном скане (не picker)
        ServiceState.scanResults.observe(this) { results ->
            if (results.isNotEmpty() &&
                ServiceState.connectionState.value == BleState.SCANNING &&
                ServiceState.showDevicePicker.value != true) {
                service?.bleManager?.stopScan()
                if (results.size == 1) {
                    service?.connect(results[0].device)
                } else {
                    showDevicePicker(results)
                }
            }
        }
    }

    /** Отметить открытую вкладку и сбросить её счётчик. */
    private fun openTab(itemId: Int, clear: Boolean = true) {
        val tab = when (itemId) {
            R.id.nav_messages -> ServiceState.Tab.MESSAGES
            R.id.nav_files -> ServiceState.Tab.FILES
            R.id.nav_map -> ServiceState.Tab.MAP
            R.id.nav_settings -> ServiceState.Tab.SETTINGS
            else -> ServiceState.Tab.VOICE
        }
        ServiceState.openTab.value = tab
        if (clear) when (tab) {
            ServiceState.Tab.MESSAGES -> ServiceState.clearUnread()
            ServiceState.Tab.VOICE -> ServiceState.clearMissedCalls()
            else -> {}
        }
    }

    override fun onResume() {
        super.onResume()
        // Язык сменили в мастере подключения — перерисовать и это окно
        if (shownLang != LocaleHelper.getSavedLanguage(this)) { recreate(); return }
        // Пока экран перед глазами, уведомления о сообщениях не нужны: человек
        // видит их в чате. Служба смотрит на этот признак.
        ServiceState.appVisible.value = true
        // Вернулись в приложение на открытом чате — пришедшее уже перед глазами
        if (ServiceState.openTab.value == ServiceState.Tab.MESSAGES) ServiceState.clearUnread()
        if (bound && ServiceState.connectionState.value == BleState.DISCONNECTED) {
            service?.autoConnect()
        }
        tryStartLocation()
    }

    override fun onPause() {
        super.onPause()
        ServiceState.appVisible.value = false
    }

    private fun tryStartLocation() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            == PackageManager.PERMISSION_GRANTED) {
            locationHelper?.start()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        tryStartLocation()
        startServiceIfAllowed()
        if (bound) service?.autoConnect()
    }

    // Фоновую службу «связь с устройством» Android 14+ разрешает включать
    // только после разрешения на Bluetooth, иначе закрывает приложение. При
    // первом запуске окно разрешений ещё открыто — тогда служба стартует из
    // onRequestPermissionsResult.
    private fun startServiceIfAllowed() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) return
        val serviceIntent = Intent(this, MeshTRXService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
    }

    private val exitObserver = androidx.lifecycle.Observer<Boolean> { exit ->
        if (exit == true) finishAndRemoveTask()
    }

    override fun onDestroy() {
        ServiceState.exitRequested.removeObserver(exitObserver)
        locationHelper?.stop()
        if (bound) {
            unbindService(connection)
            bound = false
        }
        super.onDestroy()
    }

    // === Dialogs ===

    fun showConnectionMenu() {
        AlertDialog.Builder(this)
            .setTitle(R.string.connection)
            .setItems(arrayOf(getString(R.string.conn_find), getString(R.string.conn_forget))) { _, which ->
                when (which) {
                    0 -> service?.startScan()
                    1 -> service?.forgetAndScan()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showConnectIssue(issue: ServiceState.ConnectIssue) {
        val b = AlertDialog.Builder(this)
        when (issue) {
            ServiceState.ConnectIssue.WRONG_PIN -> b.setTitle(R.string.setup_pin_wrong)
                .setMessage(R.string.setup_pin_text)
                .setPositiveButton(R.string.setup_retry) { _, _ -> service?.reconnectForPin() }
            ServiceState.ConnectIssue.BLUETOOTH_OFF -> b.setTitle(R.string.setup_bt_off)
                .setMessage(R.string.setup_bt_off_text)
                .setPositiveButton(R.string.setup_bt_on) { _, _ -> SetupActivity.askEnableBluetooth(this) }
            ServiceState.ConnectIssue.NO_PERMISSION -> b.setTitle(R.string.setup_perm_denied)
                .setMessage(R.string.setup_perm_denied_text)
                .setPositiveButton(R.string.setup_open_settings) { _, _ -> SetupActivity.openAppSettings(this) }
            ServiceState.ConnectIssue.NOT_FOUND -> b.setTitle(R.string.setup_not_found)
                .setMessage(SetupActivity.notFoundText(this))
                .setPositiveButton(R.string.setup_retry) { _, _ -> service?.startScan() }
        }
        b.setNegativeButton(R.string.cancel, null).show()
    }

    private fun showPinDialog() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "0000"
            maxLines = 1
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.setup_pin_title)
            .setMessage(R.string.setup_pin_text)
            .setView(input)
            .setPositiveButton("OK") { _, _ ->
                val pin = input.text.toString().toIntOrNull() ?: 0
                service?.submitPin(pin)
            }
            .setNegativeButton(R.string.cancel) { _, _ -> service?.disconnect() }
            .setCancelable(false)
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun showDevicePicker(results: List<ScanDevice>) {
        val names = results.map { "${it.device.name ?: "?"} (${it.rssi} dBm)" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.setup_choose)
            .setItems(names) { _, which -> service?.connect(results[which].device) }
            .setNegativeButton(R.string.cancel) { _, _ -> service?.disconnect() }
            .setCancelable(false)
            .show()
    }

    private fun requestPermissions() {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val needed = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 1)
        }
    }
}

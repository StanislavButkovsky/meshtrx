package com.meshtrx.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.*
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.meshtrx.app.model.*
import com.meshtrx.app.ui.Colors

/**
 * Мастер первого запуска: прошивка → разрешения → поиск ноды → PIN → позывной
 * → проверка связи. Каждая остановка говорит, что не так и что сделать: раньше
 * выключенный Bluetooth, занятая нода и неверный PIN выглядели одинаково —
 * ничего не происходило.
 *
 * Открывается сам один раз на новом телефоне и кнопкой в настройках.
 */
class SetupActivity : AppCompatActivity() {

    companion object {
        private const val PREFS = "meshtrx"
        private const val KEY_DONE = "setup_done"
        private const val FLASH_RU = "meshtrx.ru/flash"
        private const val FLASH_EN = "meshtrx.com/flash"
        private const val PEER_FRESH_MS = 10 * 60_000L
        private const val TEST_TRIES = 3
        private const val TEST_TIMEOUT_MS = 3000L
        private const val REQ_PERMS = 1

        /** Новый ли телефон. У тех, кто обновился, нода или позывной уже есть. */
        fun isNeeded(ctx: Context): Boolean {
            val p = ctx.getSharedPreferences(PREFS, 0)
            return !p.getBoolean(KEY_DONE, false) &&
                !p.contains("last_device_addr") && !p.contains("my_callsign")
        }

        @SuppressLint("MissingPermission")
        fun askEnableBluetooth(a: Activity) {
            try { a.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
            catch (_: Exception) { open(a, Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        }

        fun openAppSettings(a: Activity) = open(a, Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.packageName, null)))

        private fun open(a: Activity, i: Intent) {
            try { a.startActivity(i) } catch (_: Exception) {}
        }

        fun notFoundText(ctx: Context): String = ctx.getString(R.string.setup_not_found_text) +
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
                "\n\n" + ctx.getString(R.string.setup_not_found_loc) else ""
    }

    private enum class Step(val n: Int) {
        HELLO(1), FLASH(1), PERMS(2), SEARCH(3), PIN(4), NAME(5), TEST(6)
    }

    private var step = Step.HELLO
    private var service: MeshTRXService? = null
    private var bound = false
    private val handler = Handler(Looper.getMainLooper())

    // Подключение идёт по выбору человека в этом мастере
    private var connecting = false
    // PIN, введённый при закрытом соединении: уйдёт, как только нода ответит
    private var pinToSend: Int? = null
    // Почему стоим на месте (выключен Bluetooth и т. п.): по возвращении из
    // настроек телефона шаг поиска проверяет всё заново сам
    private var blocked = false

    private var testPeer: Peer? = null
    private var testSeq = 200
    private var testTry = 0

    private lateinit var tvTitle: TextView
    private lateinit var tvText: TextView
    private lateinit var tvStep: TextView
    private lateinit var progress: ProgressBar
    private lateinit var input: EditText
    private lateinit var list: LinearLayout
    private lateinit var btn1: Button
    private lateinit var btn2: Button

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.applyLocale(newBase))
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = (binder as MeshTRXService.LocalBinder).getService()
            // Нода могла быть уже на кабеле — тогда Bluetooth не понадобится
            service?.autoConnect()
            if (step == Step.SEARCH) show(Step.SEARCH)
        }
        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Colors.apply(this)
        setTheme(Colors.themeRes(this))
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        setContentView(R.layout.activity_setup)
        tvTitle = findViewById(R.id.tvSetupTitle)
        tvText = findViewById(R.id.tvSetupText)
        tvStep = findViewById(R.id.tvSetupStep)
        progress = findViewById(R.id.pbSetup)
        input = findViewById(R.id.etSetup)
        list = findViewById(R.id.llSetupList)
        btn1 = findViewById(R.id.btnSetupPrimary)
        btn2 = findViewById(R.id.btnSetupSecondary)

        findViewById<View>(R.id.btnSetupSkip).setOnClickListener { finishSetup() }
        val lang = LocaleHelper.getSavedLanguage(this)
        findViewById<TextView>(R.id.btnSetupLang).apply {
            text = if (lang == "ru") "English" else "Русский"
            setOnClickListener {
                LocaleHelper.setLanguage(this@SetupActivity, if (lang == "ru") "en" else "ru")
                recreate()
            }
        }

        // Прошлые события мастеру не нужны
        ServiceState.connectIssue.value = null
        ServiceState.rangeReply.value = null

        bound = bindService(Intent(this, MeshTRXService::class.java), connection, Context.BIND_AUTO_CREATE)
        observe()
        val saved = savedInstanceState?.getString("step")?.let { Step.valueOf(it) }
        // После пересоздания окна соединения для PIN уже может не быть
        show(if (saved == Step.PIN) Step.SEARCH else saved ?: Step.HELLO)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("step", step.name)
    }

    override fun onResume() {
        super.onResume()
        // Вернулись из настроек телефона: вдруг причина остановки устранена
        if (blocked && step == Step.SEARCH) show(Step.SEARCH)
        if (blocked && step == Step.PERMS && hasBle()) show(Step.SEARCH)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (bound) unbindService(connection)
        bound = false
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (step) {
            Step.FLASH, Step.PERMS -> show(Step.HELLO)
            Step.SEARCH, Step.PIN -> { cancelConnect(); show(Step.HELLO) }
            Step.TEST -> show(Step.NAME)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // === Каркас шага ===

    private fun page(title: String, text: String, busy: Boolean = false) {
        tvTitle.text = title
        tvText.text = text
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        input.visibility = View.GONE
        input.setOnEditorActionListener(null)
        list.removeAllViews()
        button(btn1, null) {}
        button(btn2, null) {}
        hideKeyboard()
    }

    private fun button(b: Button, text: String?, onClick: () -> Unit) {
        b.visibility = if (text == null) View.GONE else View.VISIBLE
        b.text = text
        b.isEnabled = true
        b.setOnClickListener { onClick() }
    }

    private fun addRow(text: String, onClick: () -> Unit) {
        val d = resources.displayMetrics.density
        list.addView(com.google.android.material.button.MaterialButton(this, null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            this.text = text
            isAllCaps = false
            textSize = 17f
            setTextColor(Colors.accent)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (56 * d).toInt()).apply {
                bottomMargin = (8 * d).toInt()
            }
            setOnClickListener { onClick() }
        })
    }

    private fun openInput() {
        input.visibility = View.VISIBLE
        // С задержкой: предыдущий шаг только что закрыл клавиатуру, и
        // открытие в тот же миг система отменяет
        handler.postDelayed({
            input.requestFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, 0)
        }, 250)
    }

    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(input.windowToken, 0)
    }

    private fun show(s: Step) {
        step = s
        blocked = false
        handler.removeCallbacksAndMessages(null)
        tvStep.text = getString(R.string.setup_step, s.n, Step.TEST.n)
        when (s) {
            Step.HELLO -> hello()
            Step.FLASH -> flash()
            Step.PERMS -> perms()
            Step.SEARCH -> search()
            Step.PIN -> pin(false)
            Step.NAME -> name()
            Step.TEST -> test()
        }
    }

    // === 1. Прошивка ===

    private fun hello() {
        page(getString(R.string.setup_hello), getString(R.string.setup_hello_text))
        button(btn1, getString(R.string.setup_has_fw)) { show(Step.PERMS) }
        button(btn2, getString(R.string.setup_no_fw)) { show(Step.FLASH) }
    }

    private fun flashUrl() =
        if (LocaleHelper.getSavedLanguage(this) == "ru") FLASH_RU else FLASH_EN

    private fun flash() {
        page(getString(R.string.setup_flash), getString(R.string.setup_flash_text, flashUrl()))
        button(btn1, getString(R.string.setup_flash_done)) { show(Step.PERMS) }
        button(btn2, getString(R.string.setup_flash_share)) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "https://${flashUrl()}/")
            }, null))
        }
    }

    // === 2. Разрешения ===

    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    /** Всё, без чего поиск по Bluetooth не работает на этой версии Android. */
    private fun hasBle() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        granted(Manifest.permission.BLUETOOTH_SCAN) && granted(Manifest.permission.BLUETOOTH_CONNECT)
        else granted(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun missingPerms(): Array<String> {
        val p = mutableListOf(Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            p += Manifest.permission.BLUETOOTH_SCAN
            p += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            p += Manifest.permission.POST_NOTIFICATIONS
        return p.filter { !granted(it) }.toTypedArray()
    }

    private fun perms() {
        val missing = missingPerms()
        if (missing.isEmpty()) { show(Step.SEARCH); return }
        page(getString(R.string.setup_perm), getString(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) R.string.setup_perm_text
            else R.string.setup_perm_text_old))
        button(btn1, getString(R.string.setup_allow)) {
            ActivityCompat.requestPermissions(this, missing, REQ_PERMS)
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        // Пустой ответ — окно закрыли, не ответив
        if (code != REQ_PERMS || results.isEmpty()) return
        startServiceIfAllowed()
        // Без микрофона и карты подключиться можно, без Bluetooth — только кабелем
        if (hasBle()) show(Step.SEARCH) else permsDenied()
    }

    private fun permsDenied() {
        page(getString(R.string.setup_perm_denied), getString(R.string.setup_perm_denied_text))
        blocked = true
        button(btn1, getString(R.string.setup_open_settings)) { openAppSettings(this) }
        button(btn2, getString(R.string.setup_use_cable)) { goMain() }
    }

    // Те же условия, что в MainActivity: до разрешения на Bluetooth Android 14
    // закрыл бы приложение за фоновую службу
    private fun startServiceIfAllowed() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !granted(Manifest.permission.BLUETOOTH_CONNECT)) return
        ContextCompat.startForegroundService(this, Intent(this, MeshTRXService::class.java))
    }

    // === 3. Поиск ===

    private fun connected() = ServiceState.connectionState.value == BleState.CONNECTED

    private fun search() {
        val svc = service
        if (svc == null) {               // служба ещё поднимается — позовёт нас сама
            page(getString(R.string.setup_search), getString(R.string.setup_searching), busy = true)
            return
        }
        if (connected()) {
            page(getString(R.string.setup_already, ServiceState.deviceName.value.orEmpty()), "")
            button(btn1, getString(R.string.setup_next)) { show(Step.NAME) }
            button(btn2, getString(R.string.setup_other_node)) { svc.disconnect(); startSearch() }
            return
        }
        if (!hasBle()) { permsDenied(); return }
        startSearch()
    }

    private fun startSearch() {
        val svc = service ?: return
        cancelConnect()                  // и прежнюю ноду из фона не зовём
        startServiceIfAllowed()
        if (!svc.bleManager.isAdapterOn()) { btOff(); return }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && !LocationManagerCompat.isLocationEnabled(
                getSystemService(LOCATION_SERVICE) as LocationManager)) {
            page(getString(R.string.setup_loc_off), getString(R.string.setup_loc_off_text))
            blocked = true
            button(btn1, getString(R.string.setup_open_settings)) {
                open(this, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
            return
        }
        page(getString(R.string.setup_search), getString(R.string.setup_searching), busy = true)
        svc.startScan()
    }

    private fun btOff() {
        page(getString(R.string.setup_bt_off), getString(R.string.setup_bt_off_text))
        blocked = true
        button(btn1, getString(R.string.setup_bt_on)) { askEnableBluetooth(this) }
    }

    @SuppressLint("MissingPermission")
    private fun showFound(found: List<ScanDevice>) {
        if (found.isEmpty() || connecting) return
        tvTitle.text = getString(R.string.setup_choose)
        tvText.text = getString(R.string.setup_choose_text)
        list.removeAllViews()
        for (d in found.sortedByDescending { it.rssi }) {
            val name = d.device.name ?: "MeshTRX"
            addRow(getString(R.string.setup_node_row, name, d.rssi)) {
                if (service?.bleManager?.isAdapterOn() != true) { btOff(); return@addRow }
                connecting = true
                page(getString(R.string.setup_search), getString(R.string.setup_connecting, name), busy = true)
                service?.connect(d.device)
            }
        }
        button(btn2, getString(R.string.setup_retry)) { startSearch() }
    }

    private fun cancelConnect() {
        connecting = false
        pinToSend = null
        if (!connected()) {
            service?.bleManager?.stopScan()
            service?.disconnect()
        }
    }

    private fun connectFailed() {
        connecting = false
        // Иначе служба уйдёт переподключаться к прежней, сохранённой ноде
        service?.stopReconnect()
        page(getString(R.string.setup_connect_fail), getString(R.string.setup_connect_fail_text))
        button(btn1, getString(R.string.setup_retry)) { startSearch() }
    }

    // === 4. PIN ===

    private fun pin(wrong: Boolean) {
        step = Step.PIN
        tvStep.text = getString(R.string.setup_step, step.n, Step.TEST.n)
        page(getString(if (wrong) R.string.setup_pin_wrong else R.string.setup_pin_title),
            getString(R.string.setup_pin_text))
        input.filters = arrayOf(InputFilter.LengthFilter(4))
        input.inputType = InputType.TYPE_CLASS_NUMBER
        input.hint = "0000"
        input.setText("")
        openInput()
        button(btn1, getString(R.string.setup_pin_check)) { submitPin() }
        button(btn2, getString(R.string.setup_other_node)) { show(Step.SEARCH) }
        input.setOnEditorActionListener { _, _, _ -> submitPin(); true }
    }

    private fun submitPin() {
        val text = input.text.toString()
        val value = text.toIntOrNull()
        if (text.length != 4 || value == null) return
        val svc = service ?: return
        hideKeyboard()
        btn1.isEnabled = false
        progress.visibility = View.VISIBLE
        connecting = true
        if (svc.bleManager.isBleConnected()) {
            sendPin(value)
        } else {
            // Нода закрывает соединение после неверного PIN и после долгого
            // молчания: подключаемся заново и отправляем введённое
            pinToSend = value
            if (!svc.reconnectForPin()) show(Step.SEARCH)
        }
    }

    private fun sendPin(value: Int) {
        service?.submitPin(value)
        // Запись без ответа может потеряться — не оставляем человека ждать
        handler.postDelayed({
            if (step == Step.PIN && connecting) { btn1.isEnabled = true; progress.visibility = View.GONE }
        }, 5000)
    }

    // === 5. Позывной ===

    // В прошивке под позывной 8 байт, а русская буква занимает два: лишнее
    // она обрезала бы посреди буквы. Кавычки и разделители сломали бы JSON
    // настроек и сохранённый список абонентов.
    private val nameFilter = InputFilter { src, start, end, dest, dStart, dEnd ->
        val keep = dest.toString().removeRange(dStart, dEnd).toByteArray().size
        val out = StringBuilder()
        for (c in src.subSequence(start, end)) {
            if (!c.isLetterOrDigit() && c !in "-_ .") continue
            if (keep + (out.toString() + c).toByteArray().size > 8) break
            out.append(c)
        }
        if (out.length == end - start) null else out.toString()
    }

    private fun name() {
        page(getString(R.string.setup_name), getString(R.string.setup_name_text))
        input.filters = arrayOf(nameFilter)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        input.hint = getString(R.string.callsign)
        input.setText(ServiceState.callSign.value.orEmpty())
        input.setSelection(input.text.length)
        openInput()
        val next = {
            val cs = input.text.toString().trim()
            if (cs.isNotEmpty() && cs != ServiceState.callSign.value) service?.setCallSign(cs)
            show(Step.TEST)
        }
        button(btn1, getString(R.string.setup_next)) { next() }
        input.setOnEditorActionListener { _, _, _ -> next(); true }
    }

    // === 6. Проверка связи ===

    private fun test() {
        testPeer = null
        page(getString(R.string.setup_test), getString(R.string.setup_test_wait), busy = true)
        finishButton()
        // С паузой: запись без ответа идёт одна за раз, а перед этим мог уйти позывной
        handler.postDelayed({ service?.bleManager?.scanPeers() }, 700)
        handler.postDelayed({ showPeers(true) }, 6000)
    }

    private fun finishButton() = button(btn1, getString(R.string.setup_finish)) { finishSetup() }

    private fun freshPeers() = ServiceState.peers.value.orEmpty()
        .filter { System.currentTimeMillis() - it.lastSeenMs < PEER_FRESH_MS }
        .sortedByDescending { it.lastSeenMs }.take(5)

    private fun showPeers(waited: Boolean) {
        if (step != Step.TEST || testPeer != null) return
        val peers = freshPeers()
        if (peers.isEmpty()) {
            if (!waited) return
            page(getString(R.string.setup_test), getString(R.string.setup_test_none,
                ServiceState.currentChannel.value ?: 0) + "\n\n" + getString(R.string.setup_finish_text))
            finishButton()
            button(btn2, getString(R.string.setup_retry)) { show(Step.TEST) }
            return
        }
        val fw = ServiceState.firmwareVersion.value.orEmpty()
        // Версия неизвестна — проверку всё равно предлагаем: «не ответила»
        // честнее, чем объявить ноду старой наугад
        val oldFw = UpdateChecker.firmwareOlder(fw, "4.4.43")
        page(getString(R.string.setup_test),
            if (oldFw) getString(R.string.setup_test_old_fw, flashUrl()) + "\n\n" +
                getString(R.string.setup_finish_text)
            else getString(R.string.setup_test_pick))
        if (!oldFw) peers.forEach { p -> addRow(p.callSign) { testTry = 0; runTest(p) } }
        finishButton()
    }

    private fun runTest(p: Peer) {
        handler.removeCallbacksAndMessages(null)
        testPeer = p
        testTry++
        testSeq = 200 + (testSeq - 199) % 50
        if (testTry == 1) {
            page(getString(R.string.setup_test), getString(R.string.setup_test_run, p.callSign), busy = true)
            finishButton()
        }
        service?.bleManager?.sendRangePing(p.deviceId.takeLast(4), testSeq)
        handler.postDelayed({
            if (testTry < TEST_TRIES) runTest(p)
            else testResult(p, getString(R.string.setup_test_fail, p.callSign), false)
        }, TEST_TIMEOUT_MS)
    }

    private fun onTestReply(d: ByteArray) {
        val p = testPeer ?: return
        if (step != Step.TEST || d.size < 10 || (d[1].toInt() and 0xFF) != testSeq) return
        val from = String.format("%02X%02X", d[2].toInt() and 0xFF, d[3].toInt() and 0xFF)
        if (!from.equals(p.deviceId.takeLast(4), ignoreCase = true)) return
        handler.removeCallbacksAndMessages(null)
        fun rssi(i: Int) = ((d[i].toInt() and 0xFF) or (d[i + 1].toInt() shl 8)).toShort().toInt()
        testResult(p, getString(R.string.setup_test_ok, p.callSign, rssi(4), rssi(7)) +
            "\n\n" + getString(R.string.setup_finish_text), true)
    }

    private fun testResult(p: Peer, text: String, ok: Boolean) {
        page(getString(R.string.setup_test), text)
        finishButton()
        // Ретранслятору звонить некому
        if (ok && !p.isRepeater) button(btn2, getString(R.string.setup_call, p.callSign)) {
            service?.callPrivate(p)
            finishSetup()
        } else if (!ok) button(btn2, getString(R.string.setup_retry)) { testTry = 0; runTest(p) }
    }

    // === События службы ===

    private fun observe() {
        ServiceState.scanResults.observe(this) {
            if (step == Step.SEARCH && ServiceState.connectionState.value == BleState.SCANNING) showFound(it)
        }
        ServiceState.showPinDialog.observe(this) { need ->
            if (need != true) return@observe
            ServiceState.showPinDialog.value = false
            connecting = false
            val queued = pinToSend
            pinToSend = null
            if (queued != null) {
                // Подписка на ответы пишется сразу после соединения — PIN следом за ней
                connecting = true
                handler.postDelayed({ sendPin(queued) }, 700)
            } else pin(false)
        }
        ServiceState.connectIssue.observe(this) { issue ->
            if (issue == null) return@observe
            ServiceState.connectIssue.value = null
            connecting = false
            when (issue) {
                ServiceState.ConnectIssue.WRONG_PIN -> pin(true)
                ServiceState.ConnectIssue.BLUETOOTH_OFF -> btOff()
                ServiceState.ConnectIssue.NO_PERMISSION -> permsDenied()
                ServiceState.ConnectIssue.NOT_FOUND -> if (step == Step.SEARCH) {
                    page(getString(R.string.setup_not_found), notFoundText(this))
                    button(btn1, getString(R.string.setup_retry)) { startSearch() }
                    button(btn2, getString(R.string.setup_flash)) { show(Step.FLASH) }
                }
            }
        }
        ServiceState.connectionState.observe(this) { st ->
            when (st) {
                BleState.CONNECTED -> if (step == Step.SEARCH || step == Step.PIN) {
                    connecting = false
                    show(Step.NAME)
                }
                BleState.DISCONNECTED -> {
                    // Обрыв посреди подключения. При неверном PIN следом придёт
                    // своё событие и заменит этот экран.
                    if (connecting && (step == Step.SEARCH || pinToSend != null)) {
                        pinToSend = null
                        step = Step.SEARCH
                        connectFailed()
                    }
                }
                else -> {}
            }
        }
        ServiceState.peers.observe(this) { if (list.childCount == 0) showPeers(false) }
        ServiceState.rangeReply.observe(this) { if (it != null) onTestReply(it) }
    }

    // === Выход ===

    private fun finishSetup() {
        getSharedPreferences(PREFS, 0).edit().putBoolean(KEY_DONE, true).apply()
        goMain()
    }

    private fun goMain() {
        if (!connected()) cancelConnect()
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}

package com.meshtrx.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import android.view.*
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.switchmaterial.SwitchMaterial
import com.meshtrx.app.*
import com.meshtrx.app.model.*

class VoiceFragment : Fragment() {

    private val service: MeshTRXService? get() = (activity as? MainActivity)?.service
    private var targetId: String? = null   // null = broadcast
    private var targetName: String? = null
    private val voiceRecorder = VoiceRecorder(maxDurationSec = 10)

    /** Кнопку удерживают после того, как время речи вышло: ждём отпускания. */
    private var pttBlockedUntilRelease = false
    private var updateTargetUiFn: (() -> Unit)? = null
    private var summaryTicker: Runnable? = null
    // Свой обработчик, а не view.postDelayed: снять отложенную задачу с view,
    // который уже отсоединён от окна, нельзя — она оставалась в очереди и
    // срабатывала на уничтоженном экране. Xiaomi выгружает экраны свёрнутого
    // приложения, и через минуту после сворачивания оно падало.
    private val summaryHandler = android.os.Handler(android.os.Looper.getMainLooper())

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreateView(inflater: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        val v = inflater.inflate(R.layout.fragment_voice, c, false)

        val switchVox = v.findViewById<SwitchMaterial>(R.id.switchVox)
        val tvVoxState = v.findViewById<TextView>(R.id.tvVoxState)
        val tvStatusLine = v.findViewById<TextView>(R.id.tvStatusLine)
        val pttButton = v.findViewById<PttButtonView>(R.id.pttButton)
        val btnListenAll = v.findViewById<Button>(R.id.btnListenAll)
        val btnListenMy = v.findViewById<Button>(R.id.btnListenMy)
        val btnSelectTarget = v.findViewById<ImageButton>(R.id.btnSelectTarget)
        val tvTargetName = v.findViewById<TextView>(R.id.tvTargetName)
        val tvTargetSignal = v.findViewById<TextView>(R.id.tvTargetSignal)
        val tvDeliveryStatus = v.findViewById<TextView>(R.id.tvDeliveryStatus)
        val btnCall = v.findViewById<ImageButton>(R.id.btnCall)
        val rvRecent = v.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvRecentCalls)
        rvRecent.layoutManager = LinearLayoutManager(requireContext())

        // Громкая связь — по умолчанию включена
        val btnSpeaker = v.findViewById<ImageButton>(R.id.btnSpeaker)
        val audioManager = requireContext().getSystemService(Context.AUDIO_SERVICE) as AudioManager
        var speakerOn = true
        audioManager.isSpeakerphoneOn = true
        fun updateSpeakerIcon() {
            btnSpeaker.setImageResource(if (speakerOn) R.drawable.ic_speaker else R.drawable.ic_speaker_off)
            btnSpeaker.setBackgroundResource(if (speakerOn) R.drawable.btn_circle_green else R.drawable.btn_circle_gray)
        }
        updateSpeakerIcon()
        btnSpeaker.setOnClickListener {
            speakerOn = !speakerOn
            audioManager.isSpeakerphoneOn = speakerOn
            updateSpeakerIcon()
        }

        // Listen mode toggle
        fun updateListenButtons(mode: ListenMode) {
            val isAll = mode == ListenMode.ALL
            btnListenAll.setTextColor(if (isAll) Colors.accent else Colors.textMuted)
            btnListenAll.backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (isAll) Colors.secondaryBg else Colors.elevated)
            btnListenMy.setTextColor(if (!isAll) Colors.accent else Colors.textMuted)
            btnListenMy.backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (!isAll) Colors.secondaryBg else Colors.elevated)
        }
        btnListenAll.setOnClickListener {
            service?.setListenMode(ListenMode.ALL)
            updateListenButtons(ListenMode.ALL)
        }
        btnListenMy.setOnClickListener {
            service?.setListenMode(ListenMode.PRIVATE_ONLY)
            updateListenButtons(ListenMode.PRIVATE_ONLY)
        }
        updateListenButtons(ServiceState.listenMode.value ?: ListenMode.ALL)

        // === Выбор адресата ===
        fun updateTargetUI() {
            // VOX только для broadcast — при адресате деактивировать
            if (targetId != null) {
                if (ServiceState.txMode.value == TxMode.VOX) {
                    service?.setTxMode(TxMode.PTT)
                    switchVox.isChecked = false
                }
                switchVox.isEnabled = false
            } else {
                val connected = ServiceState.connectionState.value == BleState.CONNECTED
                switchVox.isEnabled = connected
            }

            if (targetId == null) {
                tvTargetName.text = getString(R.string.general_channel)
                tvTargetName.setTextColor(Colors.secondary)
                tvTargetSignal.visibility = View.GONE
            } else {
                tvTargetName.text = targetName ?: "TX-$targetId"
                tvTargetName.setTextColor(Colors.greenAccent)
                // Найти peer и показать сигнал
                val shortTarget = targetId!!.takeLast(4)
                val peer = ServiceState.peers.value?.find { it.deviceId.endsWith(shortTarget) }
                if (peer != null) {
                    val agoMs = System.currentTimeMillis() - peer.lastSeenMs
                    val ago = agoMs / 1000
                    val agoStr = when {
                        ago < 60 -> "${ago}s"
                        ago < 3600 -> "${ago / 60}m"
                        else -> "${ago / 3600}h"
                    }
                    val isStale = agoMs > 15 * 60 * 1000 // >15 мин
                    if (isStale) {
                        tvTargetSignal.text = "✗ ${agoStr}"
                        tvTargetSignal.setTextColor(Colors.redTx)
                        tvTargetName.setTextColor(Colors.textDim)
                    } else {
                        tvTargetSignal.text = "${formatRssi(peer.rssi)} / ${peer.snr}dB · $agoStr"
                        tvTargetSignal.setTextColor(Colors.rssiColor(peer.rssi))
                        tvTargetName.setTextColor(Colors.greenAccent)
                    }
                    tvTargetSignal.visibility = View.VISIBLE
                } else {
                    tvTargetSignal.visibility = View.GONE
                }
            }
        }

        updateTargetUiFn = { updateTargetUI() }

        btnSelectTarget.setOnClickListener {
            val sheet = FileDestPickerSheet()
            sheet.customTitle = getString(R.string.select_subscriber)
            sheet.onSelectedFull = { deviceId, name ->
                if (deviceId == null) {
                    targetId = null
                    targetName = null
                } else {
                    targetId = deviceId  // полный ID (8 hex символов)
                    targetName = name
                }
                updateTargetUI()
            }
            sheet.show(parentFragmentManager, "target_picker")
        }

        // Вызов — адресат уже выбран
        btnCall.setOnClickListener {
            if (targetId == null) {
                // Общий вызов
                service?.bleManager?.send(byteArrayOf(BleManager.CMD_CALL_ALL.toByte()))
                service?.addRecentCall(RecentCall("BROADCAST", getString(R.string.general_channel), true, "ALL"))
                Toast.makeText(requireContext(), getString(R.string.call_general), Toast.LENGTH_SHORT).show()
            } else {
                // Приватный вызов выбранному адресату
                val idBytes = targetId!!.padStart(8, '0').chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                val pkt = ByteArray(1 + 4)
                pkt[0] = BleManager.CMD_CALL_PRIVATE.toByte()
                System.arraycopy(idBytes, 0, pkt, 1, 4.coerceAtMost(idBytes.size))
                service?.bleManager?.send(pkt)
                service?.addRecentCall(RecentCall(targetId!!, targetName ?: "TX-$targetId", true, "PRIVATE",
                    rssi = ServiceState.rssi.value))
                Toast.makeText(requireContext(), "Call → ${targetName}", Toast.LENGTH_SHORT).show()
            }
        }

        // Авто-отправка при достижении лимита записи
        // Волны вокруг кнопки и при личной записи: она идёт мимо AudioEngine,
        // и раньше уровень никто не показывал — казалось, что запись не идёт
        voiceRecorder.onRmsLevel = { rms -> ServiceState.rmsLevel.postValue(rms) }
        voiceRecorder.onMaxReached = {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                sendBufferedVoice(tvStatusLine, tvDeliveryStatus, pttButton)
            }
        }

        // PTT — touch: broadcast = realtime, addressed = buffered
        pttButton.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    if (pttBlockedUntilRelease) {
                        // Время речи вышло, а палец с кнопки не сняли. Пока не
                        // отпустят — новую передачу не начинаем, иначе канал
                        // занимался бы бесконечной чередой десятисекундных
                        // отрезков одного человека.
                        return@setOnTouchListener true
                    }
                    if (targetId == null) {
                        // Broadcast: обычный realtime PTT
                        service?.pttDown()
                    } else {
                        // Addressed: буферизованная запись
                        voiceRecorder.startRecording()
                        pttButton.state = PttButtonView.State.TX
                        tvStatusLine.text = "● запись..."
                        tvStatusLine.setTextColor(Colors.redTx)
                        tvDeliveryStatus.visibility = View.GONE
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pttBlockedUntilRelease = false
                    if (targetId == null) {
                        service?.pttUp()
                    } else {
                        // Остановить запись, отправить
                        sendBufferedVoice(tvStatusLine, tvDeliveryStatus, pttButton)
                    }
                    true
                }
                else -> true
            }
        }

        // VOX switch
        switchVox.setOnCheckedChangeListener { _, isVox ->
            service?.setTxMode(if (isVox) TxMode.VOX else TxMode.PTT)
        }

        // === Observers ===
        ServiceState.connectionState.observe(viewLifecycleOwner) { state ->
            val connected = state == BleState.CONNECTED
            val playing = ServiceState.isPlayingVoice.value == true
            pttButton.isEnabled = connected && !playing
            switchVox.isEnabled = connected && targetId == null
            btnSelectTarget.isEnabled = connected
            btnCall.isEnabled = connected
        }

        ServiceState.isPlayingVoice.observe(viewLifecycleOwner) { playing ->
            val connected = ServiceState.connectionState.value == BleState.CONNECTED
            pttButton.isEnabled = connected && !playing
            if (playing) {
                pttButton.state = PttButtonView.State.RX
                tvStatusLine.text = "● воспроизведение..."
                tvStatusLine.setTextColor(Colors.blueAccent)
            } else if (ServiceState.isPttActive.value != true && ServiceState.isReceiving.value != true
                       && ServiceState.isReceivingFile.value != true) {
                val isVox = ServiceState.txMode.value == TxMode.VOX
                pttButton.state = if (isVox) PttButtonView.State.VOX_IDLE else PttButtonView.State.IDLE
                tvStatusLine.text = "● ожидание"
                tvStatusLine.setTextColor(Colors.greenDim)
            }
        }

        // Приём адресного голосового файла — блокировать PTT, показать RX
        ServiceState.isReceivingFile.observe(viewLifecycleOwner) { receiving ->
            val connected = ServiceState.connectionState.value == BleState.CONNECTED
            val playing = ServiceState.isPlayingVoice.value == true
            pttButton.isEnabled = connected && !receiving && !playing
            if (receiving) {
                pttButton.state = PttButtonView.State.RX
                tvStatusLine.text = "● приём..."
                tvStatusLine.setTextColor(Colors.blueAccent)
            } else if (!playing && ServiceState.isPttActive.value != true && ServiceState.isReceiving.value != true) {
                val isVox = ServiceState.txMode.value == TxMode.VOX
                pttButton.state = if (isVox) PttButtonView.State.VOX_IDLE else PttButtonView.State.IDLE
                tvStatusLine.text = "● ожидание"
                tvStatusLine.setTextColor(Colors.greenDim)
            }
        }

        // Остаток времени речи: человек должен видеть, что передача сама
        // прекратится, а не гадать, почему его перестали слышать.
        ServiceState.pttSecondsLeft.observe(viewLifecycleOwner) { left ->
            pttButton.secondsLeft = left
            if (left != null && ServiceState.isPttActive.value == true) {
                tvStatusLine.text = "● передача… осталось $left с"
                tvStatusLine.setTextColor(if (left <= 3) Colors.amberAccent else Colors.redTx)
                if (left == 0) {
                    // Передачу остановил предел, а не человек. В режиме
                    // удержания ждём, пока отпустят кнопку; в голосовой
                    // активации ждать нечего — там кнопку не держат.
                    val isVox = ServiceState.txMode.value == TxMode.VOX
                    pttBlockedUntilRelease = !isVox && pttButton.isPressed
                    tvStatusLine.text = if (isVox)
                        "● предел 10 с — сделайте паузу"
                    else
                        "● предел 10 с — отпустите кнопку"
                    tvStatusLine.setTextColor(Colors.amberAccent)
                }
            }
        }

        ServiceState.isPttActive.observe(viewLifecycleOwner) { active ->
            if (active) {
                val isVox = ServiceState.txMode.value == TxMode.VOX
                pttButton.state = if (isVox) PttButtonView.State.VOX_TX else PttButtonView.State.TX
                tvStatusLine.text = "● передача..."
                tvStatusLine.setTextColor(Colors.redTx)
            } else {
                val isVox = ServiceState.txMode.value == TxMode.VOX
                pttButton.state = if (isVox) PttButtonView.State.VOX_IDLE else PttButtonView.State.IDLE
                tvStatusLine.text = "● ожидание"
                tvStatusLine.setTextColor(Colors.greenDim)
            }
        }

        ServiceState.txMode.observe(viewLifecycleOwner) { mode ->
            val isVox = mode == TxMode.VOX
            pttButton.state = if (isVox) PttButtonView.State.VOX_IDLE else PttButtonView.State.IDLE
            tvVoxState.visibility = if (isVox) View.VISIBLE else View.GONE
        }

        ServiceState.voxState.observe(viewLifecycleOwner) { state ->
            tvVoxState.text = when (state) {
                VoxEngine.State.IDLE -> ""
                VoxEngine.State.ATTACK -> "..."
                VoxEngine.State.ACTIVE -> ">>> TX <<<"
                VoxEngine.State.HANGTIME -> "TX (пауза)"
                else -> ""
            }
        }

        ServiceState.rmsLevel.observe(viewLifecycleOwner) { rms ->
            pttButton.rmsLevel = rms / 5000f
        }

        ServiceState.listenMode.observe(viewLifecycleOwner) { mode ->
            updateListenButtons(mode)
        }

        // === Инфо входящего broadcast вызова (пузырёк слева) ===
        val layoutRxInfo = v.findViewById<View>(R.id.layoutRxInfo)
        val tvRxCallSign = v.findViewById<TextView>(R.id.tvRxCallSign)
        val tvRxSignal = v.findViewById<TextView>(R.id.tvRxSignal)
        val rxHideHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val rxHideRunnable = Runnable { layoutRxInfo.visibility = View.GONE }

        val tvRxQuality = v.findViewById<TextView>(R.id.tvRxQuality)

        ServiceState.isReceiving.observe(viewLifecycleOwner) { receiving ->
            if (receiving) {
                // Показать пузырёк с инфо абонента при любом приёме
                layoutRxInfo.visibility = View.VISIBLE
                tvRxQuality.visibility = View.GONE
                rxHideHandler.removeCallbacks(rxHideRunnable)
                pttButton.state = PttButtonView.State.RX
                tvStatusLine.text = "● приём"
                tvStatusLine.setTextColor(Colors.blueAccent)
            } else if (ServiceState.isPttActive.value != true
                       && ServiceState.isPlayingVoice.value != true
                       && ServiceState.isReceivingFile.value != true) {
                val isVox = ServiceState.txMode.value == TxMode.VOX
                pttButton.state = if (isVox) PttButtonView.State.VOX_IDLE else PttButtonView.State.IDLE
                tvStatusLine.text = "● ожидание"
                tvStatusLine.setTextColor(Colors.greenDim)
                // Скрыть пузырёк через 5 сек
                rxHideHandler.removeCallbacks(rxHideRunnable)
                rxHideHandler.postDelayed(rxHideRunnable, 5000)
            }
        }
        // Итог фразы: «дошло 52% (26 из 50) · через ретранслятор» и одной
        // строкой — нормально ли это. Висит дольше обычного пузырька: его
        // надо успеть прочитать.
        ServiceState.lastRxQuality.observe(viewLifecycleOwner) { q ->
            if (q == null) return@observe
            if (System.currentTimeMillis() - q.timeMs > 15000) return@observe
            val path = getString(if (q.viaRepeater) R.string.rxq_via_repeater else R.string.rxq_direct)
            val hint = getString(when {
                q.percent >= 90 -> R.string.rxq_good
                q.viaRepeater && q.percent >= 35 -> R.string.rxq_rep_normal
                q.viaRepeater -> R.string.rxq_rep_bad
                q.avgRssi < -105 || q.avgSnr < 0 -> R.string.rxq_weak
                else -> R.string.rxq_interference
            })
            tvRxQuality.text = getString(R.string.rxq_received, q.percent, q.received, q.expected) +
                " · " + path + "\n" + hint
            tvRxQuality.setTextColor(when {
                q.percent >= 90 -> Colors.accent
                q.viaRepeater && q.percent >= 35 -> Colors.textMuted
                else -> 0xFFf59e0b.toInt()
            })
            tvRxQuality.visibility = View.VISIBLE
            layoutRxInfo.visibility = View.VISIBLE
            rxHideHandler.removeCallbacks(rxHideRunnable)
            if (ServiceState.isReceiving.value != true) rxHideHandler.postDelayed(rxHideRunnable, 15000)
        }
        ServiceState.lastRxCallSign.observe(viewLifecycleOwner) { name ->
            if (name.isNotEmpty()) tvRxCallSign.text = name
        }
        // Здесь был пустой подписчик на lastRxDeviceId. Пустая лямбда — один
        // общий объект на всё приложение, и когда экранов голоса становилось два
        // (приложение открыли повторно поверх открытого), LiveData падала:
        // «Cannot add the same observer with different lifecycles».

        // Пункт 2: авто-выбор адресата только при входящем PRIVATE вызове
        ServiceState.incomingCall.observe(viewLifecycleOwner) { call ->
            if (call != null && call.callType == CallType.PRIVATE) {
                val senderId = call.senderId
                if (senderId.isNotEmpty() && senderId != "00000000" && senderId != "0000") {
                    targetId = senderId  // полный deviceId
                    targetName = call.callSign
                    updateTargetUI()
                }
            }
        }
        ServiceState.lastRxRssi.observe(viewLifecycleOwner) { rssi ->
            val snr = ServiceState.lastRxSnr.value ?: 0
            tvRxSignal.text = "${formatRssi(rssi)} / ${snr}dB"
            tvRxSignal.setTextColor(Colors.rssiColor(rssi))
        }

        fun refreshRecentList() {
            val calls = ServiceState.recentCalls.value ?: emptyList()
            val peers = ServiceState.peers.value ?: emptyList()
            val now = System.currentTimeMillis()
            // Обновить RSSI из peers, сортировать по времени
            val updated = calls.take(20).map { call ->
                val peer = peers.find { it.deviceId.endsWith(call.deviceId.takeLast(4)) }
                if (peer != null) call.copy(rssi = peer.rssi, callSign = peer.callSign) else call
            }.sortedByDescending { it.timeMs }
            rvRecent.adapter = RecentCallAdapter(updated, now) { call -> redial(call) }
        }
        ServiceState.recentCalls.observe(viewLifecycleOwner) { refreshRecentList() }
        ServiceState.peers.observe(viewLifecycleOwner) { refreshRecentList() }

        // === Сводка о сети вверху экрана ===
        val tvSummaryNetwork = v.findViewById<TextView>(R.id.tvSummaryNetwork)
        val tvSummaryLast = v.findViewById<TextView>(R.id.tvSummaryLast)

        fun refreshSummary() {
            if (!isAdded || view == null) return
            // Слышимые станции считаем по тому же сроку, что и список абонентов:
            // станция, замолчавшая час назад, в сети уже не участвует.
            val timeoutMs = (ServiceState.peerTimeoutMin.value ?: 60) * 60_000L
            val now = System.currentTimeMillis()
            val live = ServiceState.peers.value.orEmpty().filter { now - it.lastSeenMs < timeoutMs }
            val repeater = live.find { it.isRepeater }
            tvSummaryNetwork.text = buildString {
                append(resources.getQuantityString(R.plurals.stations_heard, live.size, live.size))
                append(" · ")
                append(if (repeater != null)
                    getString(R.string.repeater_in_net, repeater.callSign, formatRssi(repeater.rssi))
                else getString(R.string.no_repeater))
            }

            // Последнее движение в эфире: кто, когда и с каким уровнем. Уровень
            // здесь важнее имени — по нему видно, дотянется ли ответ.
            val last = live.maxByOrNull { it.lastSeenMs }
            tvSummaryLast.text = if (last == null) getString(R.string.air_quiet)
            else {
                val agoSec = ((now - last.lastSeenMs) / 1000).toInt()
                val ago = when {
                    agoSec < 60 -> getString(R.string.ago_sec, agoSec)
                    agoSec < 3600 -> getString(R.string.ago_min, agoSec / 60)
                    else -> getString(R.string.ago_hour, agoSec / 3600)
                }
                getString(R.string.last_activity, last.callSign, ago, formatRssi(last.rssi), last.snr)
            }
        }

        refreshSummary()
        ServiceState.peers.observe(viewLifecycleOwner) { refreshSummary() }
        // «Минуту назад» стареет само по себе, без новых событий, поэтому строку
        // пересчитываем по тому же таймеру, что и список последних вызовов.
        summaryTicker = object : Runnable {
            override fun run() {
                if (!isAdded || view == null) return
                refreshSummary()
                summaryHandler.postDelayed(this, 15_000)
            }
        }
        summaryHandler.postDelayed(summaryTicker!!, 15_000)

        // Обновлять target info и позывной при изменении peers
        ServiceState.peers.observe(viewLifecycleOwner) { peers ->
            if (targetId != null) {
                // Обновить позывной из peers (мог прийти из beacon)
                val shortTarget = targetId!!.takeLast(4)
                val peer = peers?.find { it.deviceId.endsWith(shortTarget) }
                if (peer != null && !peer.callSign.startsWith("TX-")) {
                    targetName = peer.callSign
                }
                updateTargetUI()
            }
        }

        return v
    }

    override fun onDestroyView() {
        // Таймер держит ссылку на view: не снять его — и он будет дёргать
        // разметку уже уничтоженного экрана.
        summaryTicker?.let { summaryHandler.removeCallbacks(it) }
        summaryTicker = null
        super.onDestroyView()
    }

    private fun sendBufferedVoice(tvStatusLine: TextView, tvDeliveryStatus: TextView, pttButton: PttButtonView) {
        val data = voiceRecorder.stopAndEncode()

        if (data == null || targetId == null) {
            pttButton.state = PttButtonView.State.IDLE
            tvStatusLine.text = "● ожидание"
            tvStatusLine.setTextColor(Colors.greenDim)
            return
        }

        // Кнопка серая + "ОТПРАВКА"
        pttButton.isEnabled = false
        pttButton.state = PttButtonView.State.SENDING
        tvStatusLine.text = "● отправка..."
        tvStatusLine.setTextColor(Colors.amberAccent)
        tvDeliveryStatus.visibility = View.GONE

        val shortId = targetId!!.takeLast(4)
        val destMac = byteArrayOf(
            shortId.substring(0, 2).toInt(16).toByte(),
            shortId.substring(2, 4).toInt(16).toByte()
        )
        val fileName = "ptt_${System.currentTimeMillis()}.c2"
        service?.sendFile(fileName, 0x05, data, destMac, targetName) // FILE_TYPE_PTT_VOICE

        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            // Ждём итога от рации: «доставлено» или «не дошло». Раньше ждали
            // ровно 15 с и писали «не доставлено», хотя через стену с
            // переспросами доставка идёт дольше — собеседник всё слышал, а у
            // отправителя висел красный статус. Служба сама ждёт до таймаута
            // файла и тогда помечает передачу неудачной; здесь — до 2 минут.
            var delivered = false
            for (i in 0 until 240) {
                Thread.sleep(500)
                val transfers = ServiceState.fileTransfers.value
                val last = transfers?.firstOrNull { it.isOutgoing && it.fileName == fileName }
                if (last?.status == com.meshtrx.app.model.FileStatus.DONE) { delivered = true; break }
                if (last?.status == com.meshtrx.app.model.FileStatus.FAILED) break
                // Через 15 с кнопку возвращаем — говорить можно, итог доставки
                // покажем, когда придёт
                if (i == 30) handler.post {
                    pttButton.isEnabled = true
                    pttButton.state = PttButtonView.State.IDLE
                    tvStatusLine.text = "● доставка..."
                }
            }
            handler.post {
                // Если за это время человек уже снова говорит или слушает —
                // кнопку и строку состояния не трогаем
                val st = pttButton.state
                if (st != PttButtonView.State.IDLE && st != PttButtonView.State.SENDING) return@post
                pttButton.isEnabled = true
                pttButton.state = PttButtonView.State.IDLE
                if (delivered) {
                    tvStatusLine.text = "● доставлено"
                    tvStatusLine.setTextColor(Colors.greenAccent)
                    handler.postDelayed({
                        tvStatusLine.text = "● ожидание"
                        tvStatusLine.setTextColor(Colors.greenDim)
                    }, 3000)
                } else {
                    tvStatusLine.text = "● не доставлено"
                    tvStatusLine.setTextColor(Colors.redTx)
                    handler.postDelayed({
                        tvStatusLine.text = "● ожидание"
                        tvStatusLine.setTextColor(Colors.greenDim)
                    }, 5000)
                }
            }
        }.start()
    }

    private fun redial(call: RecentCall) {
        when (call.callType) {
            "ALL" -> {
                service?.bleManager?.send(byteArrayOf(BleManager.CMD_CALL_ALL.toByte()))
                service?.addRecentCall(call.copy(timeMs = System.currentTimeMillis()))
                // Сбросить адресат на общий канал
                targetId = null
                targetName = null
            }
            "PRIVATE" -> {
                // Полный deviceId (8 hex = 4 байта) для LoRa пакета
                val fullId = call.deviceId.padStart(8, '0')
                val idBytes = fullId.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                val pkt = ByteArray(1 + 4)
                pkt[0] = BleManager.CMD_CALL_PRIVATE.toByte()
                System.arraycopy(idBytes, 0, pkt, 1, 4.coerceAtMost(idBytes.size))
                service?.bleManager?.send(pkt)
                service?.addRecentCall(call.copy(timeMs = System.currentTimeMillis()))
                // Установить как адресат для диалога (полный ID)
                targetId = call.deviceId
                targetName = call.callSign
            }
        }
        updateTargetUiFn?.invoke()
        Toast.makeText(requireContext(), getString(R.string.calling, call.callSign), Toast.LENGTH_SHORT).show()
    }

    inner class RecentCallAdapter(
        private val calls: List<RecentCall>,
        private val now: Long,
        private val onRedial: (RecentCall) -> Unit
    ) : androidx.recyclerview.widget.RecyclerView.Adapter<RecentCallAdapter.VH>() {

        inner class VH(view: View) : androidx.recyclerview.widget.RecyclerView.ViewHolder(view) {
            val tvIcon: TextView = view.findViewById(R.id.tvCallIcon)
            val tvName: TextView = view.findViewById(R.id.tvRecentName)
            val tvInfo: TextView = view.findViewById(R.id.tvRecentInfo)
            val btnCall: ImageButton = view.findViewById(R.id.btnRecentCall)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            return VH(LayoutInflater.from(parent.context).inflate(R.layout.item_recent_call, parent, false))
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val call = calls[position]

            holder.tvIcon.text = if (call.isOutgoing) "→" else "←"
            val typeColor = when (call.callType) {
                "PRIVATE" -> Colors.greenAccent; "ALL" -> Colors.blueAccent
                "GROUP" -> Colors.amberAccent; "SOS" -> Colors.redAccent
                else -> Colors.textDim
            }
            holder.tvIcon.setTextColor(typeColor)

            val name = when {
                call.callType == "ALL" -> getString(R.string.general_channel)
                call.callType == "SOS" -> "SOS"
                call.groupName != null -> call.groupName
                else -> call.callSign
            }
            holder.tvName.text = name
            holder.tvName.setTextColor(Colors.textSecondary)

            val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date(call.timeMs))
            val typeStr = when (call.callType) {
                "ALL" -> getString(R.string.call_type_all); "PRIVATE" -> getString(R.string.call_type_private); "GROUP" -> getString(R.string.call_type_group)
                else -> call.callType
            }
            val rssiStr = call.rssi?.let { " · ${formatRssi(it)}" } ?: ""

            // Проверить актуальность peer (>15 мин = связь утрачена)
            val peer = ServiceState.peers.value?.find { it.deviceId.endsWith(call.deviceId.takeLast(4)) }
            val isStale = peer != null && (now - peer.lastSeenMs > 15 * 60 * 1000)
            val staleStr = if (isStale && call.callType != "ALL") " · ✗" else ""

            holder.tvInfo.text = "$time · $typeStr$rssiStr$staleStr"
            if (isStale && call.callType != "ALL") {
                holder.tvInfo.setTextColor(Colors.redTx)
                holder.tvName.setTextColor(Colors.textDim)
            } else {
                holder.tvInfo.setTextColor(Colors.textDim)
                holder.tvName.setTextColor(Colors.textSecondary)
            }

            holder.btnCall.setOnClickListener { onRedial(call) }
            holder.itemView.setOnClickListener { onRedial(call) }
        }

        override fun getItemCount() = calls.size
    }
}

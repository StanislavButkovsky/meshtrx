package com.meshtrx.app.ui

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.*
import androidx.fragment.app.Fragment
import com.meshtrx.app.CoverageSubmit
import com.meshtrx.app.R
import com.meshtrx.app.ServiceState
import java.util.Locale

/**
 * Окно «Добавить на карту сети». Ноду можно взять одну из услышанных
 * ретрансляторов или подключённую; место — с GPS телефона, поэтому стоять надо
 * рядом с ретранслятором. Что ввёл человек, запоминается: следующая заявка
 * (сдвинули ретранслятор, сменили высоту) — в два нажатия.
 */
object CoverageDialog {

    private const val PREFS = "coverage"

    private data class NodeChoice(val id: String, val label: String, val name: String)

    fun show(f: Fragment) {
        val ctx = f.requireContext()
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        // Сначала услышанные ретрансляторы — на карту ставят их, и подключённая
        // к телефону нода обычно ручная, а не та, что висит на крыше
        val choices = mutableListOf<NodeChoice>()
        ServiceState.peers.value.orEmpty().filter { it.isRepeater }.forEach { p ->
            val id = p.deviceId.takeLast(4).uppercase(Locale.US)
            if (choices.none { it.id == id }) choices += NodeChoice(id, "⟳ ${p.callSign} ($id)", p.callSign)
        }
        val dev = ServiceState.deviceName.value.orEmpty()
        // ID есть только в имени по Bluetooth «MeshTRX-C4C8»; по кабелю там имя платы
        val own = Regex("MeshTRX-([0-9A-Fa-f]{4})$").find(dev)?.groupValues?.get(1)
        if (ServiceState.connectionState.value == com.meshtrx.app.model.BleState.CONNECTED && own != null) {
            val id = own.uppercase(Locale.US)
            val cs = ServiceState.callSign.value.orEmpty().ifBlank { dev }
            choices += NodeChoice(id, "$cs ($id)", cs)
        }
        choices += NodeChoice("", f.getString(R.string.coverage_node_manual), "")

        val pad = (16 * ctx.resources.displayMetrics.density).toInt()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        fun label(res: Int) = TextView(ctx).apply { setText(res); textSize = 12f; setPadding(0, pad / 2, 0, 0) }
        fun edit(hint: Int, type: Int = InputType.TYPE_CLASS_TEXT) = EditText(ctx).apply {
            setHint(hint); inputType = type; isSingleLine = true; textSize = 14f
        }

        box.addView(TextView(ctx).apply { setText(R.string.coverage_intro); textSize = 12f })
        box.addView(label(R.string.coverage_node))
        val spNode = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, choices.map { it.label })
        }
        box.addView(spNode)
        val etName = edit(R.string.coverage_name)
        val etPlace = edit(R.string.coverage_place)
        val etHeight = edit(R.string.coverage_height, InputType.TYPE_CLASS_NUMBER)
        box.addView(etName); box.addView(etPlace); box.addView(etHeight)

        val lat = ServiceState.myLat.value
        val lon = ServiceState.myLon.value
        val tvCoords = TextView(ctx).apply {
            textSize = 12f; setPadding(0, pad / 2, 0, 0)
            text = if (lat != null && lon != null)
                f.getString(R.string.coverage_coords, "%.5f".format(Locale.US, lat), "%.5f".format(Locale.US, lon))
            else f.getString(R.string.coverage_no_gps)
        }
        box.addView(tvCoords)
        val cbConsent = CheckBox(ctx).apply { setText(R.string.coverage_consent); textSize = 13f }
        box.addView(cbConsent)

        // Прошлая заявка — подставить, чтобы не вводить заново
        etPlace.setText(prefs.getString("place", ""))
        etHeight.setText(prefs.getString("height", ""))
        val lastNode = prefs.getString("node", null)
        val start = choices.indexOfFirst { it.id == lastNode }.takeIf { it >= 0 } ?: 0
        spNode.setSelection(start)
        etName.setText(prefs.getString("name", null)?.takeIf { lastNode == choices[start].id }
            ?: choices[start].name)
        spNode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (pos != start || etName.text.isBlank()) etName.setText(choices[pos].name)
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        val dlg = AlertDialog.Builder(ctx)
            .setTitle(R.string.coverage_title)
            .setView(ScrollView(ctx).apply { addView(box) })
            .setPositiveButton(R.string.coverage_send, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dlg.setOnShowListener {
            val send = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
            fun refresh() {
                send.isEnabled = lat != null && lon != null && cbConsent.isChecked && etName.text.isNotBlank()
            }
            refresh()
            cbConsent.setOnCheckedChangeListener { _, _ -> refresh() }
            etName.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) = refresh()
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            send.setOnClickListener {
                val node = choices[spNode.selectedItemPosition]
                val req = CoverageSubmit.Request(
                    nodeId = node.id,
                    name = etName.text.toString().trim().take(40),
                    lat = lat ?: return@setOnClickListener,
                    lon = lon ?: return@setOnClickListener,
                    heightM = etHeight.text.toString().trim().toIntOrNull(),
                    place = etPlace.text.toString().trim().take(120)
                )
                prefs.edit().putString("node", node.id).putString("name", req.name)
                    .putString("place", req.place).putString("height", etHeight.text.toString().trim())
                    .apply()
                send.isEnabled = false
                send.setText(R.string.coverage_sending)
                Thread {
                    val res = CoverageSubmit.send(req)
                    f.activity?.runOnUiThread {
                        if (!f.isAdded) return@runOnUiThread
                        val msg = when (res) {
                            is CoverageSubmit.Result.Pending -> f.getString(R.string.coverage_pending)
                            is CoverageSubmit.Result.Updated -> f.getString(R.string.coverage_updated)
                            is CoverageSubmit.Result.Error -> f.getString(R.string.coverage_failed, res.message)
                        }
                        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                        if (res is CoverageSubmit.Result.Error) {
                            send.setText(R.string.coverage_send); refresh()
                        } else dlg.dismiss()
                    }
                }.start()
            }
        }
        dlg.show()
    }
}

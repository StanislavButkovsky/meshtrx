package com.meshtrx.app.ui

import com.meshtrx.app.model.formatRssi
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.*
import android.widget.*
import androidx.fragment.app.Fragment
import com.meshtrx.app.R
import com.meshtrx.app.ServiceState
import com.meshtrx.app.model.distanceKm
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

class MapFragment : Fragment() {

    private var mapView: MapView? = null
    private var radarView: RadarView? = null
    private var isRadarMode = false
    private var centeredOnce = false

    override fun onCreateView(inflater: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        val ctx = requireContext()
        Configuration.getInstance().userAgentValue = ctx.packageName

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Colors.bg)
        }

        // Табы: Карта / Радар
        val tabBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Colors.bgDeep)
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 8)
        }

        val btnMap = Button(ctx).apply {
            text = getString(R.string.map_tab)
            setTextColor(Colors.accent)
            setBackgroundColor(Colors.secondaryBg)
            setPadding(32, 8, 32, 8)
        }
        val btnRadar = Button(ctx).apply {
            text = getString(R.string.radar_tab)
            setTextColor(Colors.textMuted)
            setBackgroundColor(Colors.surface)
            setPadding(32, 8, 32, 8)
        }
        val btnRange = Button(ctx).apply {
            text = getString(R.string.range_tab)
            setTextColor(Colors.textMuted)
            setBackgroundColor(Colors.surface)
            setPadding(32, 8, 32, 8)
        }
        tabBar.addView(btnMap, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        tabBar.addView(btnRadar, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        tabBar.addView(btnRange, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(tabBar)

        // Контейнер для карты и радара
        val container = FrameLayout(ctx)
        root.addView(container, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // OSM Map
        mapView = MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            // Без этого при сильном отдалении мир повторялся столбиком сверху
            // вниз, а метки уезжали на одну из копий.
            isVerticalMapRepetitionEnabled = false
            setScrollableAreaLimitLatitude(MapView.getTileSystem().maxLatitude,
                MapView.getTileSystem().minLatitude, 0)
            minZoomLevel = 3.0
            controller.setZoom(14.0)
        }
        container.addView(mapView)

        // Radar
        radarView = RadarView(ctx).apply {
            visibility = View.GONE
        }
        container.addView(radarView)

        // FAB контейнер
        val fabContainer = FrameLayout(ctx)
        container.addView(fabContainer, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val fabMyPos = createFab(ctx, getString(R.string.fab_me)).apply {
            setOnClickListener { centerOnMe() }
        }
        val fabAll = createFab(ctx, getString(R.string.fab_all)).apply {
            setOnClickListener { zoomToFitAll() }
        }
        fabContainer.addView(fabMyPos, FrameLayout.LayoutParams(
            100, 100, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, 16, 180)
        })
        fabContainer.addView(fabAll, FrameLayout.LayoutParams(
            100, 100, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, 16, 72)
        })

        // GPS статус (поверх карты и радара)
        val tvGps = TextView(ctx).apply {
            text = getString(R.string.gps_waiting)
            setTextColor(0xFFf59e0b.toInt())
            textSize = 12f
            setPadding(16, 4, 16, 4)
            setBackgroundColor(0xCC111111.toInt())
        }
        container.addView(tvGps, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START).apply { setMargins(8, 8, 0, 0) })

        val rangePanel = buildRangePanel(ctx)
        rangePanel.visibility = View.GONE
        container.addView(rangePanel, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP))

        ServiceState.myLat.observe(viewLifecycleOwner) { lat ->
            val lon = ServiceState.myLon.value
            if (lat != null && lon != null) {
                tvGps.text = "GPS: %.5f, %.5f".format(lat, lon)
                tvGps.setTextColor(Colors.accent)
                if (!centeredOnce && !isRadarMode) {
                    centeredOnce = true
                    mapView?.controller?.setCenter(org.osmdroid.util.GeoPoint(lat, lon))
                    mapView?.controller?.setZoom(15.0)
                    updateMap()
                }
            } else {
                tvGps.text = getString(R.string.gps_waiting)
                tvGps.setTextColor(0xFFf59e0b.toInt())
            }
        }

        // Табы переключение: карта, радар, дальность (карта + панель проверки)
        val tabs = listOf(btnMap, btnRadar, btnRange)
        fun select(btn: Button) {
            for (b in tabs) {
                val on = b === btn
                b.setTextColor(if (on) Colors.accent else Colors.textMuted)
                b.setBackgroundColor(if (on) Colors.secondaryBg else Colors.surface)
            }
        }
        btnMap.setOnClickListener {
            isRadarMode = false
            mapView?.visibility = View.VISIBLE
            radarView?.visibility = View.GONE
            radarView?.stopCompass()
            fabContainer.visibility = View.VISIBLE
            rangePanel.visibility = View.GONE
            tvGps.visibility = View.VISIBLE
            select(btnMap)
            updateMap()
        }
        btnRadar.setOnClickListener {
            isRadarMode = true
            mapView?.visibility = View.GONE
            radarView?.visibility = View.VISIBLE
            radarView?.startCompass()
            fabContainer.visibility = View.GONE
            rangePanel.visibility = View.GONE
            tvGps.visibility = View.VISIBLE
            select(btnRadar)
        }
        btnRange.setOnClickListener {
            isRadarMode = false
            mapView?.visibility = View.VISIBLE
            radarView?.visibility = View.GONE
            radarView?.stopCompass()
            fabContainer.visibility = View.VISIBLE
            rangePanel.visibility = View.VISIBLE
            tvGps.visibility = View.GONE
            select(btnRange)
            refreshRangePanel()
            updateMap()
        }

        // Observers
        ServiceState.peers.observe(viewLifecycleOwner) {
            if (!isRadarMode) updateMap()
        }
        ServiceState.myLat.observe(viewLifecycleOwner) {
            if (!isRadarMode) updateMap()
        }

        ServiceState.rangePoints.observe(viewLifecycleOwner) {
            refreshRangePanel()
            if (!isRadarMode) updateMap()
        }
        ServiceState.rangeRunning.observe(viewLifecycleOwner) { refreshRangePanel() }
        ServiceState.peers.observe(viewLifecycleOwner) { refreshPeerSpinner() }
        ServiceState.firmwareVersion.observe(viewLifecycleOwner) { refreshRangePanel() }

        // Начальная позиция
        updateMap()

        return root
    }

    private fun createFab(ctx: android.content.Context, label: String): Button {
        return Button(ctx).apply {
            text = label
            textSize = 11f
            setTextColor(Colors.text)
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Colors.secondaryBg)
                setStroke(2, Colors.secondaryBorder)
            }
            background = bg
            setPadding(0, 0, 0, 0)
            gravity = Gravity.CENTER
        }
    }

    private fun updateMap() {
        val map = mapView ?: return
        map.overlays.clear()

        val myLat = ServiceState.myLat.value
        val myLon = ServiceState.myLon.value

        // Маркер "Я"
        if (myLat != null && myLon != null) {
            val myMarker = Marker(map).apply {
                position = GeoPoint(myLat, myLon)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                title = getString(R.string.me_label)
                snippet = "%.5f, %.5f".format(myLat, myLon)
            }
            map.overlays.add(myMarker)
        }

        // Peers
        val peers = ServiceState.peers.value ?: emptyList()
        val now = System.currentTimeMillis()
        for (peer in peers) {
            if (peer.lat == null || peer.lon == null) continue
            val ageSec = (now - peer.lastSeenMs) / 1000

            val marker = Marker(map).apply {
                position = GeoPoint(peer.lat, peer.lon)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                title = peer.callSign
                val dist = if (myLat != null && myLon != null) {
                    val d = distanceKm(myLat, myLon, peer.lat, peer.lon)
                    if (d < 1) "${(d * 1000).toInt()}м" else "%.1fкм".format(d)
                } else "?"
                snippet = "${formatRssi(peer.rssi)} · $dist · ${formatAge(ageSec)}"
            }
            map.overlays.add(marker)

            // Линия до peer
            if (myLat != null && myLon != null) {
                val line = Polyline().apply {
                    addPoint(GeoPoint(myLat, myLon))
                    addPoint(GeoPoint(peer.lat, peer.lon))
                    outlinePaint.color = when {
                        ageSec < 300 -> 0x60FABE14.toInt()
                        ageSec < 600 -> 0x60f59e0b.toInt()
                        else -> 0x60f87171.toInt()
                    }
                    outlinePaint.strokeWidth = 2f
                    outlinePaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(10f, 10f), 0f)
                }
                map.overlays.add(line)
            }
        }

        // Пробы проверки дальности: зелёная — нода ответила, красная — нет
        for (p in ServiceState.rangePoints.value ?: emptyList()) {
            if (p.lat == null || p.lon == null) continue
            val dot = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (p.ok) 0xFF22c55e.toInt() else 0xFFef4444.toInt())
                setStroke(2, 0xFF111111.toInt())
                setSize(22, 22)
            }
            map.overlays.add(Marker(map).apply {
                position = GeoPoint(p.lat, p.lon)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                icon = dot
                title = "#${p.seq} " + java.text.SimpleDateFormat("HH:mm:ss",
                    java.util.Locale.getDefault()).format(java.util.Date(p.timeMs))
                snippet = if (p.ok) getString(R.string.range_last_ok,
                    formatRssi(p.upRssi ?: 0), p.upSnr ?: 0,
                    formatRssi(p.downRssi ?: 0), p.downSnr ?: 0)
                else getString(R.string.range_last_lost)
            })
        }

        map.invalidate()
    }

    // === Проверка дальности ===

    private var spPeers: Spinner? = null
    private var peerIds: List<String> = emptyList()
    private var peerNames: List<String> = emptyList()
    private var btnRangeStart: Button? = null
    private var tvRangeStats: TextView? = null
    private var tvRangeLast: TextView? = null
    private var tvRangeNote: TextView? = null

    private val service get() = (activity as? com.meshtrx.app.MainActivity)?.service

    private fun buildRangePanel(ctx: android.content.Context): View {
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xE6111111.toInt())
            setPadding(20, 12, 20, 12)
        }
        panel.addView(TextView(ctx).apply {
            text = getString(R.string.range_pick_peer)
            setTextColor(Colors.textMuted); textSize = 11f
        })
        spPeers = Spinner(ctx)
        panel.addView(spPeers)

        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        fun btn(label: String) = Button(ctx).apply {
            text = label; textSize = 12f
            setTextColor(Colors.text); setBackgroundColor(Colors.secondaryBg)
        }
        btnRangeStart = btn(getString(R.string.range_start)).apply {
            setOnClickListener { toggleRange() }
        }
        val btnShare = btn(getString(R.string.range_share)).apply {
            setOnClickListener { shareRange() }
        }
        val btnClear = btn(getString(R.string.range_clear)).apply {
            setOnClickListener { service?.rangeTest?.clear() }
        }
        val lp = { LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 8, 4, 8) } }
        row.addView(btnRangeStart, lp()); row.addView(btnShare, lp()); row.addView(btnClear, lp())
        panel.addView(row)

        tvRangeStats = TextView(ctx).apply { setTextColor(Colors.text); textSize = 13f }
        tvRangeLast = TextView(ctx).apply { setTextColor(Colors.textMuted); textSize = 11f }
        tvRangeNote = TextView(ctx).apply { setTextColor(Colors.textMuted); textSize = 11f; setPadding(0, 6, 0, 0) }
        panel.addView(tvRangeStats); panel.addView(tvRangeLast); panel.addView(tvRangeNote)
        refreshPeerSpinner()
        return panel
    }

    private fun refreshPeerSpinner() {
        val sp = spPeers ?: return
        val peers = (ServiceState.peers.value ?: emptyList()).sortedByDescending { it.lastSeenMs }
        val ids = peers.map { it.deviceId }
        val names = peers.map { (if (it.isRepeater) "⟳ " else "") + it.callSign }
        if (ids == peerIds && names == peerNames) return
        val keep = peerIds.getOrNull(sp.selectedItemPosition)
            ?: ServiceState.rangeTargetId.value
        peerIds = ids; peerNames = names
        sp.adapter = ArrayAdapter(requireContext(),
            android.R.layout.simple_spinner_dropdown_item, names)
        ids.indexOf(keep).takeIf { it >= 0 }?.let { sp.setSelection(it) }
        refreshRangePanel()
    }

    private fun fwTooOld(): Boolean {
        val fw = ServiceState.firmwareVersion.value ?: ""
        val connected = ServiceState.connectionState.value == com.meshtrx.app.model.BleState.CONNECTED
        return connected && (fw.isBlank() || com.meshtrx.app.UpdateChecker.firmwareOlder(fw, "4.4.43"))
    }

    private fun refreshRangePanel() {
        val running = ServiceState.rangeRunning.value == true
        btnRangeStart?.text = getString(if (running) R.string.range_stop else R.string.range_start)
        btnRangeStart?.setTextColor(if (running) Colors.redAccent else Colors.text)
        spPeers?.isEnabled = !running

        val pts = ServiceState.rangePoints.value ?: emptyList()
        val ok = pts.count { it.ok }
        tvRangeStats?.text = getString(R.string.range_stats, pts.size, ok,
            if (pts.isEmpty()) 0 else ok * 100 / pts.size)
        val last = pts.lastOrNull()
        tvRangeLast?.text = when {
            last == null -> ""
            last.ok -> getString(R.string.range_last_ok, formatRssi(last.upRssi ?: 0), last.upSnr ?: 0,
                formatRssi(last.downRssi ?: 0), last.downSnr ?: 0)
            else -> getString(R.string.range_last_lost)
        }
        tvRangeNote?.text = when {
            fwTooOld() -> getString(R.string.range_need_fw)
            peerIds.isEmpty() -> getString(R.string.range_no_peers)
            running && ServiceState.myLat.value == null -> getString(R.string.range_no_gps)
            else -> getString(R.string.range_hint)
        }
    }

    private fun toggleRange() {
        val rt = service?.rangeTest ?: return
        if (ServiceState.rangeRunning.value == true) { rt.stop(); return }
        val i = spPeers?.selectedItemPosition ?: -1
        val id = peerIds.getOrNull(i) ?: return
        rt.start(id, peerNames.getOrNull(i)?.removePrefix("⟳ ") ?: id)
    }

    private fun shareRange() {
        val ctx = requireContext()
        val f = service?.rangeTest?.exportCsv(ctx)
        if (f == null) {
            Toast.makeText(ctx, getString(R.string.range_nothing), Toast.LENGTH_SHORT).show()
            return
        }
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(android.content.Intent.createChooser(send, f.name))
    }

    private fun centerOnMe() {
        val lat = ServiceState.myLat.value
        val lon = ServiceState.myLon.value
        if (lat == null || lon == null) {
            Toast.makeText(requireContext(), getString(R.string.gps_no_coords), Toast.LENGTH_SHORT).show()
            return
        }
        mapView?.controller?.animateTo(GeoPoint(lat, lon))
        mapView?.controller?.setZoom(16.0)
        updateMap()
    }

    private fun zoomToFitAll() {
        val points = mutableListOf<GeoPoint>()
        ServiceState.myLat.value?.let { lat ->
            ServiceState.myLon.value?.let { lon -> points.add(GeoPoint(lat, lon)) }
        }
        ServiceState.peers.value?.forEach { peer ->
            if (peer.lat != null && peer.lon != null) points.add(GeoPoint(peer.lat, peer.lon))
        }
        if (points.size < 2) {
            centerOnMe()
            return
        }
        val box = BoundingBox.fromGeoPoints(points)
        mapView?.zoomToBoundingBox(box.increaseByScale(1.3f), true)
    }

    private fun formatAge(sec: Long): String = when {
        sec < 60 -> "${sec}с"
        sec < 3600 -> "${sec / 60}мин"
        else -> "${sec / 3600}ч"
    }

    override fun onResume() {
        super.onResume()
        mapView?.onResume()
        if (isRadarMode) radarView?.startCompass()
    }

    override fun onPause() {
        super.onPause()
        mapView?.onPause()
        radarView?.stopCompass()
    }

    override fun onDestroyView() {
        mapView?.onDetach()
        radarView?.stopCompass()
        super.onDestroyView()
    }
}

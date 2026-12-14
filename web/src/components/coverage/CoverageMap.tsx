'use client';

import { useEffect, useRef } from 'react';
import 'leaflet/dist/leaflet.css';
import type { Map as LMap, LayerGroup } from 'leaflet';

// Точка карты покрытия — то, что отдаёт /coverage.json (и админка, с
// дополнительными полями).
export interface CoveragePoint {
  id: string;
  name: string;
  lat: number;
  lon: number;
  height_m?: number | null;
  place?: string | null;
  radius_km?: number | null;
  channel?: number | null;
  added?: string;
  updated?: string;
  last_seen?: string | null;
}

interface Props {
  points: CoveragePoint[];
  // Подписи во всплывающем окне точки; строки берутся из i18n снаружи
  popup: (p: CoveragePoint) => string;
  // Щелчок по пустому месту карты — для админки: подставить координаты
  onPick?: (lat: number, lon: number) => void;
  // Точка, выбранная снаружи (например, в списке) — карта к ней подлетит
  focus?: CoveragePoint | null;
  height?: string;
}

const ACCENT = '#FABE14';

// Ретранслятор с интернетом раз в 15 минут присылает «жив» (прошивка 4.4.44,
// coverage_ping.cpp). По давности последнего сигнала — цвет точки.
export type Alive = 'online' | 'recent' | 'stale' | 'none';
const HOUR = 3600 * 1000;
export function aliveState(p: CoveragePoint, now = Date.now()): Alive {
  if (!p.last_seen) return 'none';
  const age = now - new Date(p.last_seen).getTime();
  if (age <= HOUR) return 'online';          // пропущено не больше трёх сигналов
  if (age <= 24 * HOUR) return 'recent';
  return 'stale';
}
export const ALIVE_COLOR: Record<Alive, string> = {
  online: '#22C55E',   // на связи
  recent: ACCENT,      // отзывался за сутки
  stale: '#EF4444',    // давно молчит
  none: '#94A3B8',     // сигналов не шлёт (нет интернета или старая прошивка)
};

// Названия и места приходят из заявок, а всплывающее окно Leaflet вставляет
// HTML как есть: всё пользовательское — только через esc().
export function esc(s: unknown): string {
  return String(s ?? '').replace(/[&<>"']/g, (c) => (
    { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c] as string));
}

// Leaflet трогает window, поэтому грузится только в браузере. Маркеры —
// векторные кружки: стандартные картинки маркеров Leaflet при статической
// сборке теряют пути, а кружок ещё и читается на тёмной теме.
export default function CoverageMap({ points, popup, onPick, focus, height = '480px' }: Props) {
  const box = useRef<HTMLDivElement>(null);
  const map = useRef<LMap | null>(null);
  const layer = useRef<LayerGroup | null>(null);
  const L = useRef<typeof import('leaflet') | null>(null);
  const pickRef = useRef(onPick);
  pickRef.current = onPick;

  useEffect(() => {
    let cancelled = false;
    import('leaflet').then((mod) => {
      if (cancelled || !box.current || map.current) return;
      L.current = mod;
      const m = mod.map(box.current, { worldCopyJump: true }).setView([55.75, 37.62], 4);
      mod.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
        maxZoom: 18,
        attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>',
      }).addTo(m);
      m.on('click', (e) => pickRef.current?.(e.latlng.lat, e.latlng.lng));
      layer.current = mod.layerGroup().addTo(m);
      map.current = m;
      draw();
    });
    return () => {
      cancelled = true;
      map.current?.remove();
      map.current = null;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  function draw() {
    const mod = L.current, m = map.current, g = layer.current;
    if (!mod || !m || !g) return;
    g.clearLayers();
    for (const p of points) {
      if (p.radius_km) {
        mod.circle([p.lat, p.lon], {
          radius: p.radius_km * 1000, color: ALIVE_COLOR[aliveState(p)], weight: 1, fillOpacity: 0.08,
        }).addTo(g);
      }
      mod.circleMarker([p.lat, p.lon], {
        radius: 8, color: '#0E1A33', weight: 2, fillColor: ALIVE_COLOR[aliveState(p)], fillOpacity: 1,
      }).bindPopup(popup(p)).addTo(g);
    }
    if (points.length === 1) {
      m.setView([points[0].lat, points[0].lon], 12);
    } else if (points.length > 1) {
      m.fitBounds(mod.latLngBounds(points.map((p) => [p.lat, p.lon] as [number, number])), {
        padding: [40, 40], maxZoom: 13,
      });
    }
  }

  useEffect(draw, // eslint-disable-line react-hooks/exhaustive-deps
    [points]);

  useEffect(() => {
    if (focus && map.current) map.current.setView([focus.lat, focus.lon], 14);
  }, [focus]);

  return <div ref={box} style={{ height }} className="w-full rounded-xl border border-border overflow-hidden z-0" />;
}

'use client';

import { useCallback, useEffect, useState } from 'react';
import dynamic from 'next/dynamic';
import { useLanguage } from '@/components/LanguageProvider';
import { esc, aliveState, ALIVE_COLOR, type CoveragePoint } from '@/components/coverage/CoverageMap';

const CoverageMap = dynamic(() => import('@/components/coverage/CoverageMap'), { ssr: false });

// Управление картой сети. Страница и её API закрыты паролем на уровне nginx
// (браузер спросит его сам); в сборке сайта здесь только оболочка без данных.

type AdminPoint = CoveragePoint & { node_id?: string | null; source?: string; alive_fp?: string };
// Ретранслятор, приславший «жив»; point_id — к какой точке привязан
type Repeater = { fp: string; node_id: string; first_seen: string; last_seen: string; fw?: string; point_id?: string };
type Pending = AdminPoint & { pid: string; received: string; key_fp: string };

const API = '/api/coverage/admin/';
const EMPTY = { name: '', lat: '', lon: '', place: '', height_m: '', radius_km: '', channel: '', node_id: '' };
type Form = typeof EMPTY & { id?: string };

async function call(action: string, body?: object) {
  const r = await fetch(API + action, body
    ? { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) }
    : { cache: 'no-store' });
  const d = await r.json().catch(() => ({}));
  if (!r.ok) throw new Error(d.error || `HTTP ${r.status}`);
  return d;
}

export default function CoverageAdmin() {
  const { t, locale } = useLanguage();
  const [points, setPoints] = useState<AdminPoint[]>([]);
  const [pending, setPending] = useState<Pending[]>([]);
  const [repeaters, setRepeaters] = useState<Repeater[]>([]);
  const [form, setForm] = useState<Form | null>(null);
  const [error, setError] = useState('');
  const [focus, setFocus] = useState<CoveragePoint | null>(null);

  const reload = useCallback(() => {
    call('state').then((d) => { setPoints(d.points); setPending(d.pending); setRepeaters(d.repeaters ?? []); setError(''); })
      .catch((e) => setError(String(e.message)));
  }, []);
  useEffect(reload, [reload]);

  const act = (action: string, body: object) =>
    call(action, body).then(() => { setForm(null); reload(); }).catch((e) => setError(String(e.message)));

  const edit = (p?: AdminPoint) => setForm(p ? {
    id: p.id, name: p.name, lat: String(p.lat), lon: String(p.lon), place: p.place ?? '',
    height_m: p.height_m != null ? String(p.height_m) : '', radius_km: p.radius_km ? String(p.radius_km) : '',
    channel: p.channel != null ? String(p.channel) : '', node_id: p.node_id ?? '',
  } : { ...EMPTY });

  const when = (iso?: string | null) => iso ? new Date(iso).toLocaleString(locale === 'ru' ? 'ru-RU' : 'en-GB') : '';
  const field = (k: keyof typeof EMPTY, label: string, wide = false) => (
    <label className={`block text-sm ${wide ? 'sm:col-span-2' : ''}`}>
      <span className="text-text-secondary">{label}</span>
      <input value={form?.[k] ?? ''} onChange={(e) => setForm((f) => f && { ...f, [k]: e.target.value })}
        className="mt-1 w-full rounded-lg bg-bg border border-border px-3 py-2 text-text-primary" />
    </label>
  );
  const btn = 'px-3 py-1.5 rounded-lg text-sm font-semibold';

  return (
    <div className="max-w-5xl mx-auto px-4 py-12">
      <h1 className="text-3xl font-bold mb-6">{t('admin.title')}</h1>
      {error && <p className="mb-4 p-3 rounded-lg border border-red-500 text-red-300">{t('admin.error')}: {error}</p>}

      <CoverageMap points={[...points, ...pending]} focus={focus} height="420px"
        popup={(p) => `<b>${esc(p.name)}</b>${p.place ? '<br>' + esc(p.place) : ''}`}
        onPick={form ? (lat, lon) => setForm((f) => f && { ...f, lat: lat.toFixed(6), lon: lon.toFixed(6) }) : undefined} />

      <h2 className="text-xl font-bold mt-8 mb-3">{t('admin.pending')} ({pending.length})</h2>
      {pending.length === 0 ? <p className="text-text-secondary">{t('admin.none')}</p> : (
        <ul className="divide-y divide-border border border-border rounded-xl bg-bg-card">
          {pending.map((p) => (
            <li key={p.pid} className="px-4 py-3 flex flex-wrap items-center gap-3">
              <button onClick={() => setFocus(p)} className="text-left flex-1 min-w-[240px]">
                <span className="font-semibold">{p.name}</span>
                {p.node_id && <span className="text-text-secondary"> · {p.node_id}</span>}
                {p.place && <span className="text-text-secondary"> — {p.place}</span>}
                <span className="block text-xs text-text-secondary">
                  {p.lat}, {p.lon}{p.height_m != null ? ` · ${p.height_m} м` : ''} · {t('admin.received')} {when(p.received)} · ключ {p.key_fp}
                </span>
              </button>
              <button onClick={() => act('approve', { pid: p.pid })} className={`${btn} bg-accent text-bg`}>{t('admin.approve')}</button>
              <button onClick={() => act('reject', { pid: p.pid })} className={`${btn} border border-border`}>{t('admin.reject')}</button>
            </li>
          ))}
        </ul>
      )}

      <div className="flex items-center justify-between mt-8 mb-3">
        <h2 className="text-xl font-bold">{t('admin.points')} ({points.length})</h2>
        {!form && <button onClick={() => edit()} className={`${btn} bg-accent text-bg`}>{t('admin.add')}</button>}
      </div>

      {form && (
        <form onSubmit={(e) => { e.preventDefault(); act('point', form); }}
          className="mb-6 p-4 rounded-xl border border-accent bg-bg-card grid sm:grid-cols-2 gap-3">
          {field('name', t('admin.name'), true)}
          {field('lat', t('admin.lat'))}
          {field('lon', t('admin.lon'))}
          <p className="sm:col-span-2 text-xs text-text-secondary -mt-1">{t('admin.pick')}</p>
          {field('place', t('admin.place'), true)}
          {field('height_m', t('admin.height'))}
          {field('radius_km', t('admin.radius'))}
          {field('channel', t('admin.channel'))}
          {field('node_id', t('admin.node'))}
          <div className="sm:col-span-2 flex gap-2">
            <button type="submit" className={`${btn} bg-accent text-bg`}>{t('admin.save')}</button>
            <button type="button" onClick={() => setForm(null)} className={`${btn} border border-border`}>{t('admin.cancel')}</button>
          </div>
        </form>
      )}

      {points.length === 0 ? <p className="text-text-secondary">{t('admin.none')}</p> : (
        <ul className="divide-y divide-border border border-border rounded-xl bg-bg-card">
          {points.map((p) => (
            <li key={p.id} className="px-4 py-3 flex flex-wrap items-center gap-3">
              <button onClick={() => setFocus(p)} className="text-left flex-1 min-w-[240px]">
                <span className="inline-block w-2.5 h-2.5 rounded-full mr-2 align-middle"
                  style={{ background: ALIVE_COLOR[aliveState(p)] }} />
                <span className="font-semibold">{p.name}</span>
                {p.node_id && <span className="text-text-secondary"> · {p.node_id}</span>}
                {p.place && <span className="text-text-secondary"> — {p.place}</span>}
                <span className="block text-xs text-text-secondary">
                  {p.lat}, {p.lon} · {p.source} · {t('coverage.added')} {when(p.added)}
                  {p.last_seen ? ` · ${t('coverage.seen')} ${when(p.last_seen)}` : ` · ${t('coverage.noSignal')}`}
                  {p.alive_fp ? ` · ${t('admin.key')} ${p.alive_fp}` : ''}
                </span>
              </button>
              {p.alive_fp && (
                <button onClick={() => confirm(t('admin.confirmUnbind')) && act('unbind', { id: p.id })}
                  className={`${btn} border border-border`}>{t('admin.unbind')}</button>
              )}
              <button onClick={() => edit(p)} className={`${btn} border border-border`}>{t('admin.edit')}</button>
              <button onClick={() => confirm(t('admin.confirmDelete')) && act('delete', { id: p.id })}
                className={`${btn} border border-red-500 text-red-300`}>{t('admin.delete')}</button>
            </li>
          ))}
        </ul>
      )}

      <h2 className="text-xl font-bold mt-8 mb-1">{t('admin.repeaters')} ({repeaters.length})</h2>
      <p className="text-xs text-text-secondary mb-3">{t('admin.repeatersHint')}</p>
      {repeaters.length === 0 ? <p className="text-text-secondary">{t('admin.none')}</p> : (
        <ul className="divide-y divide-border border border-border rounded-xl bg-bg-card">
          {repeaters.map((r) => {
            const bound = points.find((p) => p.id === r.point_id);
            return (
              <li key={r.fp} className="px-4 py-3 flex flex-wrap items-center gap-3">
                <div className="flex-1 min-w-[240px]">
                  <span className="font-semibold">{r.node_id || '—'}</span>
                  <span className="text-text-secondary"> · {t('admin.key')} {r.fp}{r.fw ? ` · ${r.fw}` : ''}</span>
                  <span className="block text-xs text-text-secondary">
                    {t('coverage.seen')} {when(r.last_seen)} · {bound ? `→ ${bound.name}` : t('admin.unbound')}
                  </span>
                </div>
                <select defaultValue="" onChange={(e) => e.target.value && act('bind', { fp: r.fp, id: e.target.value })}
                  className="rounded-lg bg-bg border border-border px-2 py-1.5 text-sm">
                  <option value="">{t('admin.bindTo')}</option>
                  {points.map((p) => <option key={p.id} value={p.id}>{p.name}{p.node_id ? ` (${p.node_id})` : ''}</option>)}
                </select>
                <button onClick={() => confirm(t('admin.confirmForget')) && act('forget', { fp: r.fp })}
                  className={`${btn} border border-border`}>{t('admin.forget')}</button>
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
}

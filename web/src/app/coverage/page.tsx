'use client';

import { useEffect, useState } from 'react';
import dynamic from 'next/dynamic';
import { useLanguage } from '@/components/LanguageProvider';
import { SITE } from '@/lib/constants';
import { esc, aliveState, ALIVE_COLOR, type Alive, type CoveragePoint } from '@/components/coverage/CoverageMap';

// Карта только в браузере: Leaflet трогает window
const CoverageMap = dynamic(() => import('@/components/coverage/CoverageMap'), { ssr: false });

// Точки не входят в сборку сайта: их отдаёт /coverage.json, который
// переписывает служба карты покрытия. Новая точка видна без выкладки сайта.
export default function CoveragePage() {
  const { t, locale } = useLanguage();
  const [points, setPoints] = useState<CoveragePoint[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [focus, setFocus] = useState<CoveragePoint | null>(null);

  useEffect(() => {
    fetch('/coverage.json', { cache: 'no-cache' })
      .then((r) => (r.ok ? r.json() : Promise.reject(r.status)))
      .then((d) => setPoints(Array.isArray(d.points) ? d.points : []))
      .catch(() => { setFailed(true); setPoints([]); });
  }, []);

  const date = (iso?: string | null) =>
    iso ? new Date(iso).toLocaleDateString(locale === 'ru' ? 'ru-RU' : 'en-GB') : '';

  // «12 мин назад», «5 ч назад», «3 дн назад» — для последнего сигнала
  const ago = (iso: string) => {
    const m = Math.max(0, Math.round((Date.now() - new Date(iso).getTime()) / 60000));
    if (m < 60) return `${m} ${t('coverage.ago.min')}`;
    if (m < 48 * 60) return `${Math.round(m / 60)} ${t('coverage.ago.h')}`;
    return `${Math.round(m / 1440)} ${t('coverage.ago.d')}`;
  };
  const signal = (p: CoveragePoint) =>
    p.last_seen ? `${t('coverage.seen')}: ${ago(p.last_seen)}` : t('coverage.noSignal');
  const ALIVES: Alive[] = ['online', 'recent', 'stale', 'none'];

  const facts = (p: CoveragePoint) => [
    p.height_m != null ? `${t('coverage.height')}: ${p.height_m} ${t('coverage.m')}` : '',
    p.radius_km ? `${t('coverage.radius')}: ~${p.radius_km} ${t('coverage.km')}` : '',
    p.channel != null ? `${t('coverage.channel')}: ${p.channel}` : '',
    p.added ? `${t('coverage.added')}: ${date(p.added)}` : '',
    signal(p),
  ].filter(Boolean);

  const popup = (p: CoveragePoint) =>
    `<span style="display:inline-block;width:10px;height:10px;border-radius:50%;background:${ALIVE_COLOR[aliveState(p)]};margin-right:6px"></span>` +
    `<b>${esc(p.name)}</b>` +
    (p.place ? `<br>${esc(p.place)}` : '') +
    facts(p).map((f) => `<br>${esc(f)}`).join('');

  return (
    <div className="max-w-5xl mx-auto px-4 py-12">
      <h1 className="text-3xl font-bold mb-2">{t('coverage.title')}</h1>
      <p className="text-text-secondary mb-6">{t('coverage.desc')}</p>

      <CoverageMap points={points ?? []} popup={popup} focus={focus} />

      <p className="text-sm text-text-secondary mt-3">
        {points === null ? t('coverage.loading')
          : failed ? t('coverage.error')
          : points.length === 0 ? t('coverage.empty')
          : `${t('coverage.count')}: ${points.length}. ${t('coverage.circle')}`}
      </p>

      <ul className="flex flex-wrap gap-x-5 gap-y-1 mt-2 text-xs text-text-secondary">
        {ALIVES.map((a) => (
          <li key={a} className="flex items-center gap-1.5">
            <span className="inline-block w-2.5 h-2.5 rounded-full" style={{ background: ALIVE_COLOR[a] }} />
            {t(`coverage.alive.${a}` as const)}
          </li>
        ))}
      </ul>

      {points && points.length > 0 && (
        <ul className="mt-6 divide-y divide-border border border-border rounded-xl bg-bg-card">
          {points.map((p) => (
            <li key={p.id}>
              <button onClick={() => setFocus(p)} className="w-full text-left px-4 py-3 hover:bg-bg-hover">
                <span className="inline-block w-2.5 h-2.5 rounded-full mr-2 align-middle"
                  style={{ background: ALIVE_COLOR[aliveState(p)] }} />
                <span className="font-semibold text-text-primary">{p.name}</span>
                {p.place && <span className="text-text-secondary"> — {p.place}</span>}
                <span className="block text-xs text-text-secondary mt-1">{facts(p).join(' · ')}</span>
              </button>
            </li>
          ))}
        </ul>
      )}

      {/* RU — тема «📍Покрытие» форума группы (id 1723): заявки пишут туда руками */}
      <section className="mt-10 p-6 rounded-xl border border-border bg-bg-card">
        <h2 className="text-xl font-bold mb-2">{t('coverage.how.title')}</h2>
        <p className="text-text-secondary mb-4">{t('coverage.how.text')}</p>
        <a href={locale === 'ru' ? `${SITE.telegram}/1723` : SITE.telegramEn} target="_blank" rel="noopener noreferrer"
           className="inline-block px-4 py-2 rounded-lg bg-accent text-bg font-semibold hover:bg-accent-dim">
          {t('coverage.how.link')}
        </a>
      </section>
    </div>
  );
}

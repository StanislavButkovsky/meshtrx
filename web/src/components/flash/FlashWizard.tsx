'use client';

import { useState, useRef } from 'react';
import { isWebSerialSupported, requestPort, flashFirmware, restoreBackup, flashBoards, type FlashBoard, type FlashProgress as FlashProgressType } from '@/lib/flash-utils';
import { DOWNLOAD_LINKS, VERSION } from '@/lib/constants';
import { useLanguage } from '@/components/LanguageProvider';
import type { TranslationKey } from '@/lib/i18n';
import BrowserCheck from './BrowserCheck';
import FlashProgress from './FlashProgress';

const STEP_KEYS: TranslationKey[] = ['flash.step1', 'flash.step2', 'flash.step3'];

export default function FlashWizard() {
  const { t } = useLanguage();
  const [port, setPort] = useState<SerialPort | null>(null);
  // Плату человек выбирает сам и явно: прошивка чужой ревизии запустится,
  // но усилителем будет управлять не тот вывод. Угадывать по умолчанию нельзя.
  const boards = flashBoards(DOWNLOAD_LINKS);
  const [board, setBoard] = useState<FlashBoard | null>(null);
  const [eraseAll, setEraseAll] = useState(false);
  // Вернуться на Meshtastic или MeshCore можно только из копии, снятой до
  // MeshTRX: она хранит и прошивку, и каналы с ключами. Без копии — с их
  // официальных прошивальщиков, но настройки тогда задаются заново.
  const [mode, setMode] = useState<'flash' | 'restore'>('flash');
  const [backupFirst, setBackupFirst] = useState(false);
  const [backupFile, setBackupFile] = useState<File | null>(null);
  const [progress, setProgress] = useState<FlashProgressType>({
    stage: 'idle',
    percent: 0,
    message: '',
  });
  const [logs, setLogs] = useState<string[]>([]);
  const [flashing, setFlashing] = useState(false);
  const logRef = useRef<HTMLDivElement>(null);

  const idleMessage = !port ? t('flash.idle') : t('flash.port.ok');

  const addLog = (line: string) => {
    setLogs((prev) => [...prev, line]);
    setTimeout(() => {
      if (logRef.current) {
        logRef.current.scrollTop = logRef.current.scrollHeight;
      }
    }, 50);
  };

  const handleConnect = async () => {
    if (!isWebSerialSupported()) return;
    const selectedPort = await requestPort();
    if (selectedPort) {
      setPort(selectedPort);
      addLog('> Port selected');
      setProgress({ stage: 'idle', percent: 0, message: t('flash.port.ok') });
    }
  };

  const handleFlash = async () => {
    if (!port) return;
    if (mode === 'flash' ? !board : !backupFile) return;
    setFlashing(true);
    setLogs([]);
    try {
      if (mode === 'flash' && board) await flashFirmware(port, board, setProgress, addLog, '', eraseAll, backupFirst);
      else if (backupFile) await restoreBackup(port, backupFile, setProgress, addLog);
    } catch {
      // Error handled in flashFirmware
    } finally {
      setFlashing(false);
    }
  };

  const step = !port ? 1 : progress.stage === 'idle' ? 2 : 3;

  return (
    <div className="space-y-6">
      <BrowserCheck />

      <div className="flex items-center gap-4">
        {STEP_KEYS.map((key, i) => (
          <div key={i} className="flex items-center gap-2">
            <div
              className={`w-8 h-8 rounded-full flex items-center justify-center text-sm font-bold border-2 ${
                step >= i + 1
                  ? 'border-accent text-accent bg-accent/10'
                  : 'border-border text-text-secondary'
              }`}
            >
              {i + 1}
            </div>
            <span className={`text-sm ${step >= i + 1 ? 'text-text-primary' : 'text-text-secondary'}`}>
              {t(key)}
            </span>
            {i < 2 && <div className="w-8 h-px bg-border" />}
          </div>
        ))}
      </div>

      <div className="flex flex-wrap gap-2">
        {(['flash', 'restore'] as const).map((m) => (
          <button
            key={m}
            onClick={() => setMode(m)}
            disabled={flashing}
            className={`px-4 py-2 rounded-lg border text-sm font-semibold transition-colors disabled:opacity-50 ${
              mode === m
                ? 'border-accent bg-accent/15 text-accent'
                : 'border-border text-text-secondary hover:border-accent/40 hover:text-accent'
            }`}
          >
            {t(m === 'flash' ? 'flash.mode.flash' : 'flash.mode.restore')}
          </button>
        ))}
      </div>

      {mode === 'restore' && (
        <div className="p-4 rounded-xl bg-bg-card border border-border space-y-4">
          <div>
            <h4 className="text-sm font-semibold text-text-primary mb-1">{t('flash.restore.title')}</h4>
            <p className="text-sm text-text-secondary leading-relaxed mb-3">{t('flash.restore.hint')}</p>
            <label className={`inline-block px-4 py-2 rounded-lg border border-border text-sm font-semibold text-text-secondary hover:border-accent/40 hover:text-accent cursor-pointer ${flashing ? 'opacity-50 pointer-events-none' : ''}`}>
              {t('flash.restore.file')}
              <input
                type="file"
                accept=".bin,application/octet-stream"
                className="hidden"
                disabled={flashing}
                onChange={(e) => setBackupFile(e.target.files?.[0] ?? null)}
              />
            </label>
            <span className="ml-3 text-sm text-text-secondary">
              {backupFile ? `${backupFile.name} · ${(backupFile.size / 1024 / 1024).toFixed(0)} МБ` : t('flash.restore.none')}
            </span>
          </div>
          <div className="pt-3 border-t border-border">
            <h4 className="text-sm font-semibold text-text-primary mb-1">{t('flash.nobackup.title')}</h4>
            <p className="text-sm text-text-secondary leading-relaxed">
              {t('flash.nobackup.text')}{' '}
              <a href="https://flasher.meshtastic.org/" target="_blank" rel="noopener noreferrer" className="text-accent hover:underline">Meshtastic</a>
              {' · '}
              <a href="https://meshcore.io/flasher" target="_blank" rel="noopener noreferrer" className="text-accent hover:underline">MeshCore</a>
            </p>
          </div>
        </div>
      )}

      {mode === 'flash' && (
      <div className="p-4 rounded-xl bg-bg-card border border-border">
        <h4 className="text-sm font-semibold text-text-primary mb-1">{t('flash.board.title')}</h4>
        <p className="text-sm text-text-secondary leading-relaxed mb-3">{t('flash.board.hint')}</p>
        <div className="flex flex-wrap gap-2">
          {boards.map((b) => (
            <button
              key={b.id}
              onClick={() => setBoard(b)}
              disabled={flashing}
              className={`px-4 py-2 rounded-lg border text-sm font-semibold transition-colors disabled:opacity-50 ${
                board?.id === b.id
                  ? 'border-accent bg-accent/15 text-accent'
                  : 'border-border text-text-secondary hover:border-accent/40 hover:text-accent'
              }`}
            >
              {b.label}
            </button>
          ))}
        </div>
        <label className="flex items-start gap-2 mt-4 text-sm text-text-secondary cursor-pointer">
          <input
            type="checkbox"
            checked={eraseAll}
            onChange={(e) => setEraseAll(e.target.checked)}
            disabled={flashing}
            className="mt-1 accent-current"
          />
          <span>
            <span className="text-text-primary font-medium">{t('flash.erase.title')}</span>
            {' — '}{t('flash.erase.hint')}
          </span>
        </label>
        <label className="flex items-start gap-2 mt-3 text-sm text-text-secondary cursor-pointer">
          <input
            type="checkbox"
            checked={backupFirst}
            onChange={(e) => setBackupFirst(e.target.checked)}
            disabled={flashing}
            className="mt-1 accent-current"
          />
          <span>
            <span className="text-text-primary font-medium">{t('flash.backup.title')}</span>
            {' — '}{t('flash.backup.hint')}
          </span>
        </label>
      </div>
      )}

      <div className="p-6 rounded-xl bg-bg-card border border-border space-y-4">
        <div className="flex items-center justify-between">
          <div>
            <h3 className="font-semibold text-text-primary">
              {mode === 'flash' ? `Firmware v${VERSION.firmware}` : t('flash.restore.title')}
            </h3>
            <p className="text-sm text-text-secondary">
              {mode === 'flash' ? (board ? board.label : t('flash.board.none')) : (backupFile ? backupFile.name : t('flash.restore.none'))}
            </p>
          </div>
          <div className="flex gap-3">
            {!port && (
              <button
                onClick={handleConnect}
                disabled={!isWebSerialSupported()}
                className="px-4 py-2 bg-accent text-bg font-semibold rounded-lg hover:bg-accent-dim transition-colors disabled:opacity-50 disabled:cursor-not-allowed"
              >
                {t('flash.select')}
              </button>
            )}
            {port && (
              <button
                onClick={handleFlash}
                disabled={flashing || (mode === 'flash' ? !board : !backupFile)}
                className="px-4 py-2 bg-accent text-bg font-semibold rounded-lg hover:bg-accent-dim transition-colors disabled:opacity-50 disabled:cursor-not-allowed"
              >
                {flashing ? t('flash.btn.busy') : t(mode === 'flash' ? 'flash.btn' : 'flash.restore.btn')}
              </button>
            )}
          </div>
        </div>

        <FlashProgress progress={{
          ...progress,
          message: progress.message || idleMessage,
        }} />

        {port && progress.stage === 'idle' && (
          <div className="p-3 rounded-lg bg-yellow-500/15 border border-yellow-500/40">
            <p className="text-sm font-semibold text-yellow-400">
              {t('flash.port.ok')}
            </p>
          </div>
        )}
      </div>

      {logs.length > 0 && (
        <div className="rounded-xl bg-bg-card border border-border overflow-hidden">
          <div className="px-4 py-2 border-b border-border flex items-center gap-2">
            <div className="w-3 h-3 rounded-full bg-red-500/50" />
            <div className="w-3 h-3 rounded-full bg-yellow-500/50" />
            <div className="w-3 h-3 rounded-full bg-green-500/50" />
            <span className="text-xs text-text-secondary ml-2">Terminal</span>
          </div>
          <div ref={logRef} className="p-4 max-h-64 overflow-y-auto font-mono text-xs text-text-secondary space-y-0.5">
            {logs.map((line, i) => (
              <div key={i} className={line.includes('ERROR') || line.includes('ОШИБКА') ? 'text-red-400' : line.includes('Done') || line.includes('Готово') ? 'text-accent' : ''}>
                {line}
              </div>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}

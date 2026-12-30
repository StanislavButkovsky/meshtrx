export interface FlashProgress {
  stage: 'idle' | 'connecting' | 'erasing' | 'backup' | 'flashing' | 'verifying' | 'done' | 'error';
  percent: number;
  message: string;
}

export function isWebSerialSupported(): boolean {
  return typeof navigator !== 'undefined' && 'serial' in navigator;
}

export function getBrowserName(): string {
  if (typeof navigator === 'undefined') return 'unknown';
  const ua = navigator.userAgent;
  if (ua.includes('Chrome') && !ua.includes('Edg')) return 'Chrome';
  if (ua.includes('Edg')) return 'Edge';
  if (ua.includes('Firefox')) return 'Firefox';
  if (ua.includes('Safari') && !ua.includes('Chrome')) return 'Safari';
  return 'unknown';
}

async function baud1200Reset(port: SerialPort): Promise<void> {
  // Порт бывает ещё не отпущен системой (плату только что воткнули или
  // перезагрузили) — пробуем ещё пару раз, прежде чем сдаться.
  for (let i = 0; ; i++) {
    try { await port.open({ baudRate: 1200 }); break; }
    catch (e) { if (i >= 2) throw e; await new Promise(r => setTimeout(r, 1000)); }
  }
  await new Promise(r => setTimeout(r, 500));
  await port.close();
  await new Promise(r => setTimeout(r, 1000));
}

export async function requestPort(): Promise<SerialPort | null> {
  try {
    const port = await navigator.serial.requestPort({});
    return port;
  } catch {
    return null;
  }
}

// Что заливать на каждую плату. Раньше мастер умел только V3, а владельцам
// V4 предлагал esptool. У V4 своя прошивка (другой усилитель — другой вывод
// управления) и своя таблица разделов: памяти 16 МБ, а не 8. В заголовке
// загрузчика записан размер памяти; esptool.py правит его при записи
// (--flash-size 16MB), а esptool-js 0.5.7 этот шаг молча пропускает — читает
// двоичную строку через parseInt и решает, что это не образ. С загрузчиком
// «на 8 МБ» плата пишет «partition exceeds flash chip size» и не стартует.
// Поэтому для V4 лежит отдельный загрузчик, уже исправленный на 16 МБ
// (esptool merge_bin --flash_size 16MB, контрольная сумма пересчитана).
export interface FlashBoard {
  id: 'v3' | 'v3_433' | 'v4' | 'v43';
  label: string;
  firmware: string;
  bootloader: string;
  partitions: string;
  flash16MB: boolean;
}

export function flashBoards(links: { firmware: string; firmwareV3_433: string; firmwareV4: string; firmwareV43: string }): FlashBoard[] {
  return [
    { id: 'v3', label: 'Heltec V3', firmware: links.firmware,
      bootloader: '/downloads/bootloader.bin', partitions: '/downloads/partitions.bin', flash16MB: false },
    { id: 'v3_433', label: 'Heltec V3 · 433 MHz', firmware: links.firmwareV3_433,
      bootloader: '/downloads/bootloader.bin', partitions: '/downloads/partitions.bin', flash16MB: false },
    { id: 'v4', label: 'Heltec V4 (rev 4.2)', firmware: links.firmwareV4,
      bootloader: '/downloads/bootloader-v4-16mb.bin', partitions: '/downloads/partitions-v4.bin', flash16MB: true },
    { id: 'v43', label: 'Heltec V4.3', firmware: links.firmwareV43,
      bootloader: '/downloads/bootloader-v4-16mb.bin', partitions: '/downloads/partitions-v4.bin', flash16MB: true },
  ];
}

type Loader = InstanceType<typeof import('esptool-js').ESPLoader>;
type Link = InstanceType<typeof import('esptool-js').Transport>;
type Log = (line: string) => void;
type Progress = (progress: FlashProgress) => void;

async function fetchBin(url: string, what: string): Promise<ArrayBuffer> {
  const res = await fetch(url);
  if (!res.ok) throw new Error(`Не удалось загрузить ${what}: ${res.status}`);
  return res.arrayBuffer();
}

// Вход в загрузчик и подключение. Общее для прошивки, копии и возврата из копии.
async function connect(port: SerialPort, onProgress: Progress, onLog: Log): Promise<{ loader: Loader; transport: Link }> {
  onLog('> Загрузка esptool...');
  const { ESPLoader, Transport } = await import('esptool-js');

  // 1200-baud reset trick — переводит ESP32-S3 (USB-CDC) в download mode.
  onProgress({ stage: 'connecting', percent: 5, message: 'Сброс в режим загрузки (1200 baud)...' });
  onLog('> 1200-baud reset для входа в download mode...');
  await baud1200Reset(port);

  const transport = new Transport(port, true);
  const loader = new ESPLoader({
    transport,
    baudrate: 460800,
    romBaudrate: 115200,
    terminal: {
      clean: () => {},
      writeLine: (data: string) => onLog(data),
      write: (data: string) => onLog(data),
    },
  });

  onProgress({ stage: 'connecting', percent: 10, message: 'Подключение к ESP32-S3...' });
  onLog('> Подключение к ESP32...');
  const chipInfo = await loader.main();
  onLog(`> Чип: ${chipInfo}`);
  return { loader, transport };
}

/** Размер памяти платы в байтах; 0 — если чип не сказал. */
async function flashBytes(loader: Loader, onLog: Log): Promise<number> {
  // esptool-js 0.8 отвечает строкой вида «8MB»; неизвестный чип памяти — undefined
  const name = await loader.detectFlashSize();
  const mb = name ? parseInt(name, 10) : NaN;
  if (!(mb > 0)) return 0;
  onLog(`> Память: ${mb} МБ`);
  return mb * 1024 * 1024;
}

async function finish(loader: Loader, transport: Link, onLog: Log): Promise<void> {
  onLog('> Перезагрузка устройства...');
  // DTR держит GPIO0 «внизу» с момента входа в загрузчик. Если не отпустить
  // его до сброса, плата с USB-JTAG (V4) перезагрузится обратно в режим
  // прошивки и будет молчать, хотя на экране «Готово».
  await transport.setDTR(false);
  await loader.after('hard_reset');
  await transport.disconnect();
}

// Копия всей памяти платы — то, что стояло до MeshTRX: Meshtastic или
// MeshCore вместе с каналами, ключами и настройками. Записанная обратно с
// адреса 0, она возвращает плату ровно в прежнее состояние.
//
// Читаем кусками: esptool-js 0.5.7 склеивает пакеты копированием всего
// накопленного, и 16 МБ одним вызовом читались бы часами.
const BACKUP_CHUNK = 256 * 1024;

async function readAll(loader: Loader, total: number, onProgress: Progress, from: number, span: number): Promise<Uint8Array<ArrayBuffer>> {
  const out = new Uint8Array(total);
  const t0 = Date.now();
  for (let addr = 0; addr < total; addr += BACKUP_CHUNK) {
    const len = Math.min(BACKUP_CHUNK, total - addr);
    const part = await loader.readFlash(addr, len);
    if (part.length < len) throw new Error(`Плата отдала ${part.length} байт вместо ${len} (адрес 0x${addr.toString(16)})`);
    out.set(part.subarray(0, len), addr);
    const done = addr + len;
    const sec = (Date.now() - t0) / 1000;
    const left = sec > 3 && done < total ? Math.round((sec / done) * (total - done) / 60) : null;
    onProgress({
      stage: 'backup',
      percent: from + Math.round((done / total) * span),
      message: `Копия: ${Math.round(done / 1024)} из ${total / 1024} КБ` + (left !== null ? `, осталось ~${Math.max(left, 1)} мин` : ''),
    });
  }
  return out;
}

function saveFile(data: Uint8Array, name: string): void {
  const url = URL.createObjectURL(new Blob([data as Uint8Array<ArrayBuffer>], { type: 'application/octet-stream' }));
  const a = document.createElement('a');
  a.href = url;
  a.download = name;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 60_000);
}

function backupName(board: FlashBoard | null): string {
  const d = new Date();
  const p = (n: number) => String(n).padStart(2, '0');
  const stamp = `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}_${p(d.getHours())}-${p(d.getMinutes())}`;
  return `heltec-${board ? board.id : 'board'}-backup-${stamp}.bin`;
}

/** Копия пустой платы бесполезна, но и вреда в ней нет; а вот копия, где
 *  нет даже загрузчика, — признак сбоя чтения. */
function looksLikeImage(data: Uint8Array): boolean {
  return data[0] === 0xe9;
}

export async function flashFirmware(
  port: SerialPort,
  board: FlashBoard,
  onProgress: Progress,
  onLog: Log,
  base = '',
  eraseAll = false,
  backupFirst = false
): Promise<void> {
  onProgress({ stage: 'connecting', percent: 0, message: 'Загрузка файлов прошивки...' });

  try {
    onLog(`> Плата: ${board.label}${eraseAll ? ' (с полным стиранием)' : ''}${backupFirst ? ', сначала копия' : ''}`);
    const [bootloaderData, partitionsData, bootApp0Data, firmwareData] = await Promise.all([
      fetchBin(base + board.bootloader, 'bootloader'),
      fetchBin(base + board.partitions, 'partitions'),
      fetchBin(base + '/downloads/boot_app0.bin', 'boot_app0'),
      fetchBin(base + board.firmware, 'прошивку'),
    ]);
    onLog(`> Bootloader: ${bootloaderData.byteLength} байт`);
    onLog(`> Partitions: ${partitionsData.byteLength} байт`);
    onLog(`> Boot app0: ${bootApp0Data.byteLength} байт`);
    onLog(`> Firmware: ${firmwareData.byteLength} байт`);

    const { loader, transport } = await connect(port, onProgress, onLog);
    const size = await flashBytes(loader, onLog);
    if (board.flash16MB && size > 0 && size < 16 * 1024 * 1024) {
      // Прошивка V4 на плату с 8 МБ не поместится — лучше сказать сразу,
      // чем залить и получить плату, которая не стартует
      throw new Error(`На плате ${size / 1024 / 1024} МБ памяти, а у V4 — 16 МБ. Похоже, это V3: выберите V3 и прошейте снова.`);
    }

    let writeFrom = 20;
    if (backupFirst) {
      const total = size || (board.flash16MB ? 16 : 8) * 1024 * 1024;
      onLog(`> Копия всей памяти платы (${total / 1024 / 1024} МБ) — это несколько минут...`);
      const image = await readAll(loader, total, onProgress, 12, 43);
      if (!looksLikeImage(image)) {
        throw new Error('Копия не похожа на образ платы: в начале памяти нет загрузчика. Прошивку не начинаю — попробуйте ещё раз.');
      }
      const name = backupName(board);
      saveFile(image, name);
      onLog(`> Копия сохранена: ${name}. Прошивка MeshTRX ничего в ней не изменит.`);
      writeFrom = 55;
    }

    onProgress({ stage: 'flashing', percent: writeFrom, message: 'Запись прошивки...' });
    onLog('> Запись прошивки...');
    const fileArray = [
      { data: new Uint8Array(bootloaderData), address: 0x0 },
      { data: new Uint8Array(partitionsData), address: 0x8000 },
      { data: new Uint8Array(bootApp0Data), address: 0xe000 },
      { data: new Uint8Array(firmwareData), address: 0x10000 },
    ];
    await loader.writeFlash({
      fileArray,
      flashSize: 'keep',
      flashMode: 'keep',
      flashFreq: 'keep',
      // Полное стирание убирает и чужие настройки: после Meshtastic в памяти
      // остаются его ключи Bluetooth, и телефон подключается и сразу рвётся.
      // По умолчанию не стираем — иначе обновление сбрасывало бы позывной и ключ.
      eraseAll,
      compress: true,
      reportProgress: (_fileIndex: number, written: number, total: number) => {
        const pct = writeFrom + Math.round((written / total) * (95 - writeFrom));
        onProgress({ stage: 'flashing', percent: pct, message: `Запись: ${written}/${total} байт` });
      },
    });

    await finish(loader, transport, onLog);
    onProgress({ stage: 'done', percent: 100, message: 'Прошивка завершена!' });
    onLog('> Готово! Устройство перезагружается.');
  } catch (error) {
    fail(error, onProgress, onLog);
    throw error;
  }
}

/** Вернуть плату из копии: образ всей памяти пишется с адреса 0 как есть. */
export async function restoreBackup(
  port: SerialPort,
  file: File,
  onProgress: Progress,
  onLog: Log
): Promise<void> {
  onProgress({ stage: 'connecting', percent: 0, message: 'Чтение копии...' });
  try {
    const image = new Uint8Array(await file.arrayBuffer());
    onLog(`> Копия: ${file.name}, ${image.length} байт`);
    if (!looksLikeImage(image)) {
      throw new Error('Это не копия платы: в начале файла нет загрузчика ESP32. Нужен файл, который сохранил этот прошивальщик (heltec-…-backup-….bin).');
    }
    const { loader, transport } = await connect(port, onProgress, onLog);
    const size = await flashBytes(loader, onLog);
    if (size > 0 && image.length !== size) {
      throw new Error(`Копия на ${image.length / 1024 / 1024} МБ, а память платы — ${size / 1024 / 1024} МБ. Похоже, копия от другой платы.`);
    }
    onProgress({ stage: 'flashing', percent: 15, message: 'Запись копии...' });
    onLog('> Запись копии с адреса 0x0...');
    await loader.writeFlash({
      fileArray: [{ data: image, address: 0x0 }],
      // Заголовок загрузчика в копии уже свой — не трогаем ни размер, ни режим
      flashSize: 'keep',
      flashMode: 'keep',
      flashFreq: 'keep',
      eraseAll: false,
      compress: true,
      reportProgress: (_i: number, written: number, total: number) => {
        onProgress({ stage: 'flashing', percent: 15 + Math.round((written / total) * 80), message: `Запись копии: ${written}/${total} байт` });
      },
    });
    await finish(loader, transport, onLog);
    onProgress({ stage: 'done', percent: 100, message: 'Плата возвращена в прежнее состояние' });
    onLog('> Готово! На плате снова то, что было до MeshTRX.');
  } catch (error) {
    fail(error, onProgress, onLog);
    throw error;
  }
}

function fail(error: unknown, onProgress: Progress, onLog: Log): void {
  const msg = error instanceof Error ? error.message : 'Неизвестная ошибка';
  onProgress({ stage: 'error', percent: 0, message: msg });
  onLog(`> ОШИБКА: ${msg}`);
}

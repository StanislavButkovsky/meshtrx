# MeshTRX — Лог проекта

> Файл обновляется автоматически по мере работы над проектом.
> Последнее обновление: 2026-08-28 (v4.4.4 в продакшене, мост в Telegram на сервере)

---

## Обзор

**MeshTRX** — децентрализованная голосовая mesh-сеть на LoRa + BLE.
- Домен: meshtrx.com
- Пакет Android: com.meshtrx.app
- BLE имя: MeshTRX-XXXX

---

## Аппаратура

- **Устройство**: Heltec WiFi LoRa 32 V3 (ESP32-S3 + SX1262)
- **MAC подключённого**: 10:51:DB:52:7E:88
- **USB порт**: /dev/ttyUSB0 (CP2102)
- **Android телефон**: Huawei HRX6R20C15006006 (подключён по USB, авторизован для ADB)

---

## Выполненные работы

### 1. Прошивка ESP32 (firmware/) — ГОТОВО ✓

**Дата**: 2026-03-17

**Файлы**:
- `platformio.ini` — PlatformIO конфиг (Heltec V3, RadioLib 6.6.0, NimBLE 1.4.3, U8g2 2.36.18, ArduinoJson 7.4.3)
- `src/packet.h` — все структуры пакетов LoRa (аудио 0xA0, текст 0xB0, файлы 0xC0-C3, beacon 0xD0, вызовы 0xE0-E6)
- `src/lora_radio.h/.cpp` — SX1262, 23 канала (863.15-869.75 МГц, шаг 300 кГц), SF7, BW250
- `src/ble_service.h/.cpp` — NimBLE NUS, 36+ BLE команд (0x01-0x24)
- `src/oled_display.h/.cpp` — SSD1306 128x64, Vext GPIO36 питание, два режима + авто-сон 60 сек
- `src/audio_codec.h/.cpp` — обёртка Codec2 1200bps (6 байт/фрейм, 8 фреймов/пакет = 48 байт)
- `src/vox.h/.cpp` — VOX state machine (IDLE→ATTACK→ACTIVE→HANGTIME)
- `src/roger_beep.h/.cpp` — 5 типов тонов (временно отключён — вызывал BLE disconnect)
- `src/beacon.h/.cpp` — beacon задача, CRC16-CCITT, PEER_SEEN
- `src/repeater.h/.cpp` — Store&Forward ретранслятор, дедупликация 64×30сек
- `src/call_manager.h/.cpp` — ALL/PRIVATE/GROUP/EMERGENCY вызовы
- `src/main.cpp` — FreeRTOS задачи (LoRa Core 0, BLE Core 1, Beacon Core 1)
- `lib/codec2/` — Codec2 1.2.0 (минимальный набор для mode 1200) + все codebook-и

**Размер**: RAM 23.2%, Flash ~20%

**Исправления при сборке** (хронологически):
1. `codec2/version.h` — создан вручную
2. `beacon.h`, `call_manager.h` — `#include <stddef.h>` для `size_t`
3. `audio_codec.cpp` — `#include <Arduino.h>` для Serial
4. `vox.cpp` — `timerStart` → `voxTimerStart` (конфликт с ESP32 HAL)
5. `lora_radio.cpp` — убран `radio.setDutyCycle()` (не существует в RadioLib)
6. `ble_service.cpp` — callback-и NimBLE 1.4.x (`NimBLEConnInfo&` → `ble_gap_conn_desc*`)
7. `main.cpp` — `containsKey()` → `doc["key"].is<T>()` (ArduinoJson 7)
8. `platformio.ini` — `ARDUINO_USB_CDC_ON_BOOT=0`, `ARDUINO_LOOP_STACK_SIZE=16384`
9. `oled_display.cpp` — Vext GPIO36 LOW для питания OLED
10. `main.cpp` — `nvs_flash_init()` / `nvs_flash_erase()`
11. Codebook-и сгенерированы утилитой `generate_codebook` (codebook.c, codebookd.c, codebookjmv.c, codebookge.c, codebooknewamp1*.c, codebooknewamp2*.c)
12. `audio_codec.h` — FRAME_BYTES=6 (не 8), FRAMES_PER_PKT=8 (Codec2 1200 = 48 бит = 6 байт)
13. `main.cpp` — roger beep отключён при PTT_END (блокировал BLE → disconnect)
14. `main.cpp` — LED индикация: TX=горит, BLE=вспышка/5сек, нет BLE=мигание/300мс
15. `oled_display.cpp` — авто-сон экрана через 60 сек, `oledWake()`/`oledSleepTick()`/`oledOff()`
16. `main.cpp` — кнопка USER короткое нажатие = будит экран; OLED обновляется каждые 500мс из bleTask

### 2. Переименование MeshTalk → MeshTRX — ГОТОВО ✓

**Дата**: 2026-03-17

Заменено во всех файлах прошивки и Android. Позывной: MT- → TX-.

### 3. Android приложение (android/MeshTRX/) — ГОТОВО ✓

**Дата**: 2026-03-17

**Файлы**:
- `build.gradle` (project) — Gradle 8.5, Kotlin 1.9.22, AGP 8.2.2
- `app/build.gradle` — minSdk 26, targetSdk 34, NDK 26.1.10909125, Codec2 JNI CMake
- `AndroidManifest.xml` — BLE, Audio, Location, FileProvider
- `app/src/main/jni/CMakeLists.txt` — нативная сборка Codec2 (24 .c файла)
- `app/src/main/jni/codec2_jni.cpp` — JNI: init/encode/decode/free
- `app/src/main/jni/codec2/` — полная копия Codec2 + все codebook-и
- `Codec2Wrapper.kt` — Kotlin обёртка JNI (6 байт/фрейм, 8 фреймов/пакет)
- `BleManager.kt` — BLE scan/connect/disconnect, NUS, @Synchronized send(), все команды
- `AudioEngine.kt` — запись/воспроизведение 8kHz моно, Codec2, RMS, режимы PTT и VOX мониторинг
- `VoxEngine.kt` — VOX state machine на Android (IDLE→ATTACK→ACTIVE→HANGTIME)
- `MainViewModel.kt` — MVVM, LiveData, PTT/VOX режимы, peers, messages, BLE data handling
- `MainActivity.kt` — UI: PTT, VOX switch, VU-meter, порог/hangtime ползунки, чат, каналы
- `activity_main.xml` — layout с VOX контролами
- `res/values/` — темы Material, строки
- `res/xml/file_paths.xml` — FileProvider
- `gradlew` + `gradle-wrapper.jar` — Gradle wrapper 8.5

**Исправления при сборке**:
1. NDK 25 повреждён → указан NDK 26.1.10909125 в build.gradle
2. Недостающие codebook.c и codebookd.c (lsp_cb, lsp_cbd) — сгенерированы
3. `AudioEngine.kt` — `poll(TimeUnit, Long)` → `poll(Long, TimeUnit)`
4. `MainViewModel.kt` — `ByteArray.indexOf(Byte, Int)` → `indexOfFirst`
5. `Codec2Wrapper.kt` — FRAME_BYTES=6, FRAMES_PER_PACKET=8 (краш ArrayIndexOutOfBounds)
6. `MainViewModel.kt` — `sendPttEnd()` через Thread с задержкой 100мс (BLE disconnect fix)
7. `BleManager.kt` — `send()` @Synchronized + try-catch

**APK**: собирается, устанавливается через ADB, BLE подключение работает.

### 4. VOX система — ГОТОВО ✓

**Дата**: 2026-03-17

Реализован на стороне Android (рекомендация спека для v1):
- `VoxEngine.kt` — state machine: IDLE→ATTACK(50мс)→ACTIVE→HANGTIME(800мс)→IDLE
- `AudioEngine.kt` — режим `startVoxMonitoring()`: микрофон слушает постоянно, RMS идёт в VoxEngine, кодирование только когда `sendAudio=true`
- `MainViewModel.kt` — переключение PTT/VOX, callbacks onTxActivated/onTxDeactivated
- `MainActivity.kt` — SwitchMaterial PTT/VOX, VU-meter ProgressBar, SeekBar порога (0-5000) и hangtime (200-2000мс)
- В режиме VOX кнопка PTT скрывается, показываются VU-meter и настройки

### 5. OLED авто-сон + LED индикация — ГОТОВО ✓

**Дата**: 2026-03-17

**OLED**:
- Экран гаснет через 60 сек после последней активности (setPowerSave)
- Кнопка USER (GPIO0) короткое нажатие — будит экран на 60 сек
- Входящие сообщения/пиры автоматически будят экран (oledShowMessage вызывает oledWake)
- Обновление каждые 500мс из bleTask (канал, RSSI, SNR, BLE статус, PTT/VOX)

**LED (GPIO35)**:
- TX активен: горит постоянно
- BLE подключён: короткая вспышка каждые 5 сек
- Ожидание BLE: быстрое мигание каждые 300мс

**Кнопка USER (GPIO0)**:
- Короткое нажатие: включить OLED на 60 сек
- Удержание >3 сек: переключить нормальный/ретранслятор режим
- Удержание >5 сек (при SOS): отмена SOS

---

## Известные проблемы / TODO

1. **Roger Beep** — отключён, вызывает BLE disconnect (нужно отправлять асинхронно через очередь)
2. **NVS ошибки** — `nvs_open failed: NOT_FOUND` при первом запуске (не критично, пространства создаются при первой записи)
3. **Полный тест голоса** — требует второе устройство Heltec V3
4. **Android UI** — пока один экран, по спеку нужны 4 вкладки (Голос, Сообщения, Файлы, Сеть) + Settings + карта
5. **Передача файлов** — не реализовано в Android
6. **Карта OpenStreetMap** — не реализована
7. **Система вызовов** — реализована в firmware, UI в Android не сделан

---

## Установленные инструменты

- PlatformIO 6.1.19
- CMake (pip3)
- Android SDK: /home/datasub/Android/Sdk (build-tools 34/35, platforms 31/34/35, NDK 26, CMake 3.22.1)
- ADB: работает, телефон авторизован
- Gradle 8.5 (wrapper)

---

## Текущий план: следующие этапы

### ЭТАП: Фоновое аудио — СЛЕДУЮЩИЙ
- Аудио продолжает играть при свёрнутом приложении
- Notification actions: Mute, Disconnect

### ЭТАП: Система вызовов UI
- IncomingCallOverlay, зумер/вибрация
- Управление громкостью по режиму прослушивания

### ЭТАП: Roger Beep (асинхронный)
### ЭТАП: Передача файлов/фото
### ЭТАП: Карта + GPS

### 6. BLE PIN авторизация на уровне приложения — ГОТОВО ✓

**Дата**: 2026-03-18

- BLE security убран (NimBLE pairing не работал стабильно на Huawei)
- PIN проверяется на уровне приложения: ESP32 команда 0x25 PIN_CHECK / 0x26 PIN_RESULT
- PIN генерируется из MAC, показывается на OLED по нажатию кнопки USER
- Авторизованные устройства сохраняются в SharedPreferences (повторный PIN не нужен)
- Долгое нажатие "Подключить" → "Новое устройство" → сброс авторизаций → скан 5 сек → список → PIN
- Автоподключение к последнему устройству при запуске/onResume

### 7. Спецификация v2 обновлена — ГОТОВО ✓

**Дата**: 2026-03-18

Добавлено в MESHTRX_SPEC.md:
- §12: Режимы прослушивания (слушать всех / только мои)
- §12.2: Приоритет звука вызовов
- §12.3: Зумер/вибрация по настройке AudioManager
- §12.4: Foreground Service (MeshTRXService)
- §12.5: Процесс вызова (отправитель/принимающий)
- §13: Структура Android v2 — мультиэкран (4 вкладки с wireframes)
- §14: Этапы реализации v2 (7 этапов)

### 8. Архитектура v2: Service + 4 вкладки — ГОТОВО ✓

**Дата**: 2026-03-18

- MeshTRXService (Foreground Service) владеет BLE, Audio, VOX
- ServiceState singleton для service-to-UI коммуникации
- 4 вкладки: VoiceFragment, MessagesFragment, FilesFragment, SettingsFragment
- BottomNavigationView с show/hide фрагментов
- MainViewModel удалён, логика в Service
- model/Models.kt: BleState, TxMode, ListenMode, Peer, ChatMessage, RecentCall

### 9. CallPickerSheet + Recent Calls + Peer Persistence — ГОТОВО ✓

**Дата**: 2026-03-18

- CallPickerSheet BottomSheet: табы Станции/Группы, RecyclerView
- Сортировка: по сигналу / по имени / по расстоянию (Haversine)
- Peer из PEER_SEEN beacon (полные данные + координаты) и из текстовых сообщений (минимальные)
- Peers сохраняются в SharedPreferences, загружаются при старте
- Auto-cleanup по таймауту (настраивается 15мин-24ч, по умолчанию 60мин)
- Peers в группах защищены от cleanup
- Recent calls: последние 5 на Voice экране с redial кнопкой, сохраняются

### 10. Тёмная тактическая тема — ГОТОВО ✓

**Дата**: 2026-03-18

По MESHTRX_DESIGN_SPEC.md:
- Colors.kt: полная палитра цветов
- PttButtonView: кастомная круглая кнопка IDLE/TX/RX/VOX с анимацией расходящихся волн по RMS
- VOX: на кнопке надпись "VOX", волны при голосе, настройки перенесены в Settings
- Шапка: позывной крупно (#e8e8e8) + имя устройства полутоном (#555555)
- RSSI цветовой (зелёный/жёлтый/красный)
- Кнопки: ОБЩИЙ(синяя) ВЫЗВАТЬ(зелёная) SOS(красная) с разделителем
- Все фоны #141414, навбар #111111

### 11. Позывной из настроек — ГОТОВО ✓

**Дата**: 2026-03-18

- Позывной задаётся в Settings → "Применить"
- Сохраняется в SharedPreferences + отправляется на ESP32 через SET_SETTINGS callsign
- ESP32 парсит callsign из JSON, сохраняет в NVS через beaconSetCallSign()
- Шапка показывает пользовательский позывной, не сгенерированный TX-XXXX
- При запуске загружается автоматически

### 12. Система входящих вызовов — ГОТОВО ✓

**Дата**: 2026-03-18

- IncomingCallActivity: полноэкранный overlay поверх экрана блокировки
  - PRIVATE: кнопки Принять/Отклонить, зелёный акцент
  - ALL: кнопка Закрыть, синий акцент
  - GROUP: Принять/Отклонить, жёлтый акцент
  - EMERGENCY: красный экран, SOS, координаты, нельзя закрыть back
- CallRinger: зумер/вибрация по режиму AudioManager
  - Normal → рингтон + вибрация
  - Vibrate → только вибрация
  - Silent → вибрация для PRIVATE/EMERGENCY, ничего для ALL
  - Паттерны: EMERGENCY тревога, PRIVATE 3 импульса, GROUP 2, ALL 1
- Парсинг CMD_INCOMING_CALL (0x1F) с фильтрацией по ListenMode
- Парсинг CMD_CALL_STATUS (0x20) для отмены
- acceptCall()/rejectCall() через BLE
- Audio RX учитывает callActive (PRIVATE_ONLY + принятый вызов → аудио играет)
- Таймер 30 сек авто-dismiss
- CallType enum, IncomingCall data class

### 13. Roger Beep асинхронный — ГОТОВО ✓

**Дата**: 2026-03-18

- Roger Beep отправляется из loraTask (Core 0), не из BLE callback
- PTT_END ставит флаг `rogerBeepPending`, loraTask подхватывает
- pcmBuf[6400] сделан static (был 12.8 КБ на стеке → краш)
- loraTask стек увеличен 8192 → 16384 (Codec2 encode ~4-6 КБ)
- Исправлен Guru Meditation "Stack canary watchpoint triggered (lora)"
- PTT touch: requestDisallowInterceptTouchEvent — ScrollView не крадёт ACTION_UP
- Протестировано 30+ циклов PTT без единого краша

### 14. Оба устройства прошиты v2.7 — ГОТОВО ✓

**Дата**: 2026-03-18

- MeshTRX-7E88 и MeshTRX-6770 на одинаковой прошивке
- Roger Beep, 16K стек loraTask, async beep, все исправления

### 15. Общий хедер + disabled состояния — ГОТОВО ✓

**Дата**: 2026-03-18

- Хедер (позывной + имя устройства + статус подключения) перенесён в activity_main.xml
- Виден на всех 4 вкладках, observers в MainActivity
- Убран дублирующий хедер из fragment_voice.xml
- Без BLE подключения disabled (серые):
  - PTT кнопка, VOX переключатель, кнопки вызовов (Voice)
  - Поле ввода + кнопка отправки (Messages)
  - Кнопка "Применить" (Settings)
- Кнопка подключения в Settings всегда активна

### 16. Передача файлов/фото — ГОТОВО ✓

**Дата**: 2026-03-18

- ImageProcessor.kt: resize 160x120, JPEG 40%, EXIF rotate
- FilesFragment: фото picker, файл picker, предпросмотр, отправка
- Протокол: FILE_START header + FILE_CHUNK (200 байт, 200мс интервал)
- Прогресс: локальное обновление каждый чанк (setValue на main thread)
- Повторная отправка обновляет существующую запись (не дублирует)
- Нажатие на строку: диалог с предпросмотром + Поделиться/Повторить/Удалить
- Share через FileProvider + стандартный Android intent
- История: сохраняется в SharedPreferences, загружается при старте
- Настройки: срок хранения 7/14/30/90 дней
- Кнопки retry/delete в строке списка
- Приём файлов: парсинг FILE_RECV и FILE_PROGRESS от ESP32

### 17. Хранение файлов на диске + адресная передача — ГОТОВО ✓

**Дата**: 2026-03-19

**Хранение данных**:
- Данные файлов сохраняются в `files/transfers/` (internal storage)
- Имя файла: `{timestamp}_{filename}` для уникальности
- `localPath` хранится в SharedPreferences вместе с метаданными
- При удалении из списка — файл удаляется с диска
- При истечении срока хранения — файлы удаляются автоматически
- Retry/Share работают после перезапуска (загрузка с диска через `loadData()`)

**Адресная передача файлов**:
- Поле `dest[2]` добавлено в `LoRaFileHeader` и `LoRaFileChunk` (packet.h)
- `0x0000` = broadcast, иначе последние 2 байта MAC получателя
- ESP32 фильтрует: игнорирует пакеты не для себя и не broadcast
- Android: `FileDestPickerSheet` (BottomSheet + RecyclerView) — выбор "Всем" или peer
- Повторная отправка сохраняет адресат автоматически
- В деталях файла показывается кому/от кого

**Улучшения файлов**:
- Фото превью: 320×426, JPEG 70%, без метаданных (EXIF)
- Имя фото берётся из галереи (оригинальное имя файла)
- Лимит файла: 100 КБ, пауза между чанками: 100мс
- 60 КБ передаётся за ~35 сек (~1.7 КБ/с)
- LED мигает при передаче файлов (firmware: fileTxActive/fileRxActive)
- Кнопки retry/delete убраны из строки списка (остались в деталях)
- Превью в деталях: масштабируется пропорционально (70% ширины, 40% высоты экрана)
- Отображается для всех изображений (по расширению .jpg/.png/.webp/.bmp)

### 18. Мессенджер — полная переработка — ГОТОВО ✓

**Дата**: 2026-03-19

**UI**:
- RecyclerView с пузырями сообщений (chat bubbles)
- Исходящие: справа, синий фон (#1a3a5c), закруглённые углы (хвостик справа)
- Входящие: слева, тёмно-серый фон (#2a2a2a), позывной отправителя, хвостик слева
- Тёмная тема: #141414 фон, #111111 панели
- Кнопка отправки: зелёная с иконкой треугольника (ic_send)
- Кнопка "Кому": синяя с иконкой @ (как кнопка "ОБЩИЙ")

**Адресная отправка сообщений**:
- Кнопка `@` → FileDestPickerSheet (BottomSheet) → выбор "Всем" или peer
- "Кому: ..." отображается над полем ввода
- В мета-строке пузыря: "→ TX-ABCD" для адресных

**Фильтр**:
- Spinner сверху: "Все" + список контактов из истории
- Фильтрует по отправителю (входящие) или получателю (исходящие)
- Автообновляется при новых сообщениях

**Persistence**:
- Сообщения сохраняются в SharedPreferences (tab-delimited)
- Загружаются при старте сервиса
- Очистка по дате: 30 дней (настраивается)
- Поля: id, text, isOutgoing, senderId, senderName, destId, destName, rssi, status, time, timeMs

### 19. Карта + Радар + GPS — ГОТОВО ✓

**Дата**: 2026-03-19

**5-я вкладка** "Карта" с двумя режимами:

**Режим Карта (osmdroid)**:
- OpenStreetMap тайлы, автокеширование для оффлайн
- Маркер "Я" (GPS), маркеры peers с позывными и RSSI
- Пунктирные линии до peers с цветом по давности
- FAB: "Я" (центр + zoom 16), "Все" (zoom to fit)
- Автоцентр при первом получении GPS

**Режим Радар (кастомный Canvas)**:
- Тактический стиль: чёрный фон, зелёные кольца
- Peers по реальному азимуту и расстоянию (Haversine + bearing)
- Компас: TYPE_ROTATION_VECTOR, стороны света С/Ю/З/В
- Автомасштаб по самому дальнему peer
- Пульсирующая точка в центре
- Размер точек по RSSI, цвет по давности

**GPS (LocationHelper.kt)**:
- Android LocationManager (не GMS — Huawei без Play Services)
- GPS + Network провайдеры, 15 сек интервал
- Координаты в ServiceState.myLat/myLon
- GPS статус в углу на обоих режимах

### 20. Локализация ru/en — ГОТОВО ✓

**Дата**: 2026-03-19

- values/strings.xml (English) + values-ru/strings.xml (Русский)
- Переключатель языка в Settings → activity.recreate()
- LocaleHelper: attachBaseContext для runtime locale
- Все экраны: PTT, Chat, Files, Map/Radar, Settings, CallPicker, IncomingCall
- По умолчанию: русский

### 21. Файловая передача — полная отладка — ГОТОВО ✓

**Дата**: 2026-03-19

Баги найдены и исправлены при тестировании между двумя устройствами:
- **fileSessionId** не сохранялся отправителем → чанки отклонялись (v3.4)
- **loraStartReceive()** отсутствовал после приёма чанка → радио застревало
- **ACK убран** — блокировал приём следующего чанка
- **CHUNK_SIZE 200→120** — не влезал в BLE MTU 128, данные обрезались
- **BLE протокол** CMD_FILE_DATA для чанков данных ESP32→телефон
- **BLE отправка из bleTask** — из loraTask вызывало WDT crash
- **Bitmap уникальных чанков** — исключает подсчёт дубликатов
- **Имя файла** обрезается с сохранением расширения (19 символов)
- **calloc** вместо malloc, таймаут 10 сек на fileRxActive
- Интервал чанков: 100мс (оптимум, 98/98 без потерь)
- 11КБ фото передаётся за ~10 сек, данные целые

### 22. Голос — громкая связь, roger beep, громкость, шумоподавление — ГОТОВО ✓

**Дата**: 2026-03-19

- **Кнопка громкой связи** на PTT экране (круглая, зелёная/серая), по умолчанию вкл
- **Roger beep** воспроизводится локально на телефоне (80мс двухтональный)
  - ESP32 отправляет LoRa пакет с PKT_FLAG_PTT_END при отпускании PTT
  - Телефон получатель воспроизводит тон при получении флага
  - Не кодируется через Codec2, не искажается
- **Громкость приёма** — слайдер в Settings (50%-300%, по умолчанию 200%)
  - volumeBoost в AudioEngine, усиливает PCM данные
- **Шумоподавление** — тишина не передаётся (RMS порог 150)
- **SOS убран** — дублировал общий вызов
- BLE аудио формат: cmd + flags + senderId + payload (68 байт)

### 23. Codec2 3200, громкость, PTT RMS настройка — ГОТОВО ✓

**Дата**: 2026-03-20

**Codec2 1200 → 3200** — значительное улучшение качества речи:
- Фрейм: 160 сэмплов (20мс) / 8 байт (было 320/40мс/6 байт)
- Payload: 64 байт (было 48), пакет LoRa: 71 байт (было 55)
- Задержка: 160мс на пакет (было 320мс) — вдвое меньше
- Airtime: ~20мс (было ~15мс) при BW250/SF7
- codebook.c и codebookd.c добавлены в firmware (нужны для mode 3200)

**Громкость исправлена** — AudioTrack переключён с USAGE_VOICE_COMMUNICATION на USAGE_MEDIA:
- Убирает привязку к тихому STREAM_VOICE_CALL
- Отключает AEC (echo cancellation), который давил уровень
- Теперь воспроизведение через медиа-стрим — громкость сопоставима с плеером

**PTT RMS** — управление порогом шумоподавления в Settings:
- Слайдер 0-1000, по умолчанию 0 (отключён)
- ru: "PTT RMS: N (отсечка шума)", en: "PTT RMS: N (noise gate)"

**Исправление roger beep** — PTT_END пакет (нулевой payload) больше не декодируется:
- Раньше Codec2 декодировал 48 нулей → шум перед тоном
- Теперь при isLastPacket сразу roger beep без декодирования

**Файлы изменены** (firmware):
- `audio_codec.h` — FRAME_SAMPLES 160, FRAME_BYTES 8, PKT_BYTES 64
- `audio_codec.cpp` — CODEC2_MODE_3200
- `packet.h` — payload[64]
- `main.cpp` — BLE буферы 68 байт, memcpy 64
- `lib/codec2/library.json` — CODEC2_MODE_3200_EN=1
- `lib/codec2/codebook.c`, `codebookd.c` — добавлены

**Файлы изменены** (Android):
- `Codec2Wrapper.kt` — MODE_3200, FRAME_SAMPLES 160, FRAME_BYTES 8
- `AudioEngine.kt` — MODE_3200, FRAME_SAMPLES 160, USAGE_MEDIA, squelchThreshold=0 var
- `MeshTRXService.kt` — размер аудио BLE пакета 68
- `codec2_jni.cpp` — case 1 → CODEC2_MODE_3200
- `CMakeLists.txt` — CODEC2_MODE_3200_EN=1
- `fragment_settings.xml` — слайдер PTT RMS
- `SettingsFragment.kt` — обработчик PTT RMS
- `strings.xml` (en/ru) — строка ptt_rms

**Тестирование**: качество голоса "даже очень хорошо", громкость на уровне плеера.

### 24. v3.8 — UI, ретранслятор, батарея, кнопка — ГОТОВО ✓

**Дата**: 2026-03-20

**1. PTT экран — уникальные вызовы + фиксированный лейаут:**
- Дедупликация без ограничения 60 сек — уникальные записи по deviceId+callType
- Корневой ScrollView → LinearLayout, PTT кнопка не скроллится
- RecyclerView с weight=1 скроллится отдельно, до 20 записей

**2. Канал перемещён в Settings, listen mode на PTT:**
- Spinner канала из PTT → Settings (секция "Радио")
- Частота + канал в шапке справа зелёным: "CH 5 · 864.65 MHz"
- Toggle "Все"/"Мои" вместо channel spinner на PTT экране
- RadioGroup listen mode убран

**3. Подсветка активного таба:**
- Color state list: selected=#4ade80, unselected=#444444

**4. Ретранслятор — полная реализация:**
- BLE команда 0x28 SET_REPEATER (enable, ssid, pass, static_ip)
- BLE работает в режиме ретранслятора (для управления через приложение)
- WiFi веб-монитор: SoftAP "MeshTRX-Repeater" или STA с статическим IP
- Веб-страница: uptime, канал, TX power, счётчики fwd/drop, RSSI, смена канала
- UI в Settings: SSID, пароль, статический IP, кнопки вкл/выкл
- Кнопка 3сек для включения ретранслятора убрана — только через приложение
- Подтверждающий диалог перед включением

**5. Батарея — единый модуль:**
- `battery.h/cpp` — единая функция для main и beacon
- GPIO37 enable, усреднение 8 замеров
- Множитель 5.32 (калибровка по реальным замерам: 4.09V/4.20V)
- OLED: 2 знака после запятой (4.09v вместо 4.1v)

**6. Кнопка на девайсе:**
- Короткое нажатие (<1с) — включить экран
- Длинное (>1с) — показать PIN + имя устройства 10 сек
- Кнопка >3с для ретранслятора — убрана

**Спецификация обновлена**: аудио пакет 71 байт (Codec2 3200), BLE аудио 68 байт, файловый хедер 29 байт, CHUNK_SIZE 120, BLE 0x28

---

### 25. Публичный сайт meshtrx.com — ГОТОВО ✓

**Дата**: 2026-03-21

**Сайт проекта** на Next.js 14 + TypeScript + Tailwind CSS:
- Домены: meshtrx.com, meshtrx.ru (+ www), SSL Let's Encrypt
- Static export (`output: 'export'`), хостинг на VPS (nginx)
- Тёмная тема (#141414 + #4ade80), шрифт JetBrains Mono
- Двуязычный интерфейс (RU/EN) с переключателем в хедере

**Страницы**:
- **/** — лендинг: Hero с SVG mesh-диаграммой, статистика, 6 фичей, оборудование, роадмап, CTA
- **/download/** — APK карточка, QR-код, инструкция, changelog
- **/flash/** — Web Serial wizard (esptool-js), прошивка Heltec V3 через браузер
- **/docs/** — USER_GUIDE рендерится через react-markdown, sticky TOC
- **/about/** — описание, лицензия, GitHub, Telegram

**Стек**: Next.js 14, esptool-js, qrcode.react, react-markdown, remark-gfm

**Файлы**: `web/src/` — 32 файла (app, components, lib, content)

### 26. Энергооптимизация прошивки + BLE реконнект + GPS beacon fix — ГОТОВО ✓

**Дата**: 2026-03-21

**Энергооптимизация firmware:**
- Батарея читается раз в 5 сек вместо каждые 500мс (кеш `getCachedBattery()`)
- OLED таймаут: 60→30 сек
- LED вспышка BLE: 100→70мс (30% короче)
- Калибровка батареи: множитель 5.32→5.55 (среднее по 2 устройствам)
- Serial логи за макросами LOG_D/LOG_F, отключаются флагом `-DNDEBUG`

**BLE авто-реконнект (Android):**
- При потере связи — автоматическое переподключение (до 10 попыток)
- Нарастающая задержка: 3, 5, 7, 10 сек
- Таймаут подключения 10 сек (раньше — бесконечное ожидание)
- `gatt.close()` при disconnect для освобождения BLE стека
- Статус "Переподключение #N через Xс..." в UI
- Ручной disconnect останавливает реконнект

**GPS в beacon (Android):**
- Добавлен обработчик `CMD_GET_LOCATION` (0x14) в MeshTRXService
- ESP32 запрашивает координаты перед отправкой beacon — теперь Android отвечает
- Peers с GPS-координатами отображаются на радаре и карте

### 27. v4.2 — Радар улучшения, GPS в вызовах, splash screen, иконка — ГОТОВО ✓

**Дата**: 2026-03-21

**Радар:**
- Кнопки масштаба +/− (правый нижний угол), диапазон 100м–100км
- Автомасштаб по дальней станции с ненулевым RSSI, по умолчанию 5 км
- Кнопка переключения контраста ☾/☀ (левый нижний угол): обычный и высококонтрастный режимы для улицы
- Яркость точек и текста по уровню RSSI (сильный = ярче, слабый = тусклее)
- Позывной отображается на точке абонента
- Точки фиксированного малого размера

**GPS в пакетах вызовов:**
- GPS координаты добавлены в LoRa пакеты ALL/PRIVATE/GROUP вызовов (lat_e7/lon_e7)
- Android отправляет GPS на ESP32 при подключении BLE и при каждом обновлении (раз в 10 сек)
- Исправлен баг: ESP32 отбрасывал GPS от телефона (проверка len < 12 вместо < 11)
- Peer добавляется/обновляется при входящем вызове, сообщении, файле и PTT_END
- Sender ID добавлен в BLE аудио пакет (66→68 байт) и файловый хедер (27→29 байт)

**Android UI:**
- Фиксированная книжная ориентация (portrait)
- Splash screen: камуфляжный фон + логотип с fade-in анимацией
- Иконка приложения из logo.png с прозрачным фоном (все плотности mdpi-xxxhdpi)
- Кнопки "Слушать всех"/"Только мои": autoSizeText 8-12sp (подстройка под экран)

---

## Исследования (2026-04-01)

### Roger Beep — мёртвый код в firmware

- `rogerBeepPending` объявлен, проверяется в loraTask (main.cpp:344), но **нигде не выставляется в true**
- Единственный живой вызов `sendRogerBeep()` — из VOX деактивации (main.cpp:1013)
- Roger beep на приёмной стороне реализован локально в Android (`AudioEngine.playEncodedPacket` при PKT_FLAG_PTT_END)
- **Решение**: удалить roger_beep.h/cpp и все связанные вызовы из firmware

### VOX на ESP32 — мёртвый код в firmware

- VOX state machine полностью реализована на стороне Android (`VoxEngine.kt`)
- Android считает RMS в `AudioEngine`, передаёт в `VoxEngine.process(rms)`
- При активации VOX Android сам отправляет PTT_START/PTT_END через BLE
- `BLE_CMD_VOX_LEVEL` (0x13) на ESP32 принимает RMS, но Android его не отправляет — мёртвый путь
- ESP32-сторона `vox.h/cpp` не задействована в реальном потоке данных
- **Решение**: удалить vox.h/cpp и все связанные обработчики из firmware main.cpp

### Качество голоса на расстоянии >300м

Проблема: речь рвётся, становится "как робот" на расстояниях >300м (пригород).
Причина: потеря LoRa пакетов → пропуски аудио по 320мс.

**Текущие параметры**: Codec2 3200 bps, 8 фреймов/пакет (320мс), BW250, SF7, CR 4/5, 71 байт/пакет, ~37мс airtime.

**Codec2 1200 bps**: протестирован на близком расстоянии — очень плохое качество речи, отклонён.

**Варианты улучшения**:
1. **CR 4/5 → 4/7** — больше FEC, airtime ~60мс (было 37), одна строчка кода
2. **8 → 4 фрейма/пакет** — потеря = 160мс (не 320), пакет 39 байт, быстрее airtime
3. **Редундантность** — в каждый пакет дублировать последний фрейм предыдущего (+8 байт)
4. **SF7 → SF8** — +3дБ чувствительности (~×1.5 дальности), airtime ×2
5. **BW250 → BW500** — НЕ поможет, -3дБ чувствительности (хуже дальность)

**Нужно проверить при тестировании**: RSSI/SNR на OLED при "роботизации", Serial лог — есть ли CRC ошибки.

---

### 28. v4.3 — Устойчивость, cleanup, надёжная доставка — ГОТОВО ✓

**Дата**: 2026-04-01

**Устойчивость голоса:**
- CR 4/5 → 4/7 (больше FEC, airtime ~25мс вместо ~18мс)
- 8 → 4 фрейма/пакет: payload 64→32 байт, пакет 71→39 байт, потеря = 80мс (было 320)
- Изменения: firmware (lora_radio.h, audio_codec.h, packet.h, main.cpp) + Android (Codec2Wrapper, AudioEngine, MeshTRXService)

**Хедер UI:**
- Иконка BLE (зелёная/серая) вместо текста "Подключено"/"Отключено"
- Батарея устройства: иконка с уровнем (full/75/50/25/empty) + напряжение, цвет по уровню
- STATUS_UPDATE расширен: 6-й байт = напряжение × 10

**PTT экран — инфо абонента:**
- Слева от PTT кнопки: позывной, device ID, RSSI/SNR при приёме аудио
- ServiceState: lastRxCallSign, lastRxDeviceId, lastRxRssi, lastRxSnr, isReceiving
- PTT кнопка переключается в RX состояние при приёме

**Удалён мёртвый код из firmware:**
- roger_beep.h/cpp — удалены (rogerBeepPending нигде не выставлялся в true)
- vox.h/cpp — удалены (VOX работает на стороне Android)
- Вычищены все ссылки из main.cpp (includes, переменные, settings, BLE handlers)
- RAM: 34.2% → 30.3% (высвободили ~13КБ)

**Надёжная доставка текстовых сообщений:**
- Адресные: LoRa ACK (PKT_TYPE_TEXT_ACK 0xB1), retry ×3 с таймаутом 2 сек, UI: SENDING→DELIVERED/FAILED
- Broadcast: blind repeat ×2 с рандомной задержкой 100-300мс
- Дедупликация входящих текстов: кеш 16 записей × 30 сек (sender+seq)
- LoRaTextPacket расширен: dest[2] для адресности
- BLE SEND_MESSAGE: новый формат [0x07, seq, dest_lo, dest_hi, text...]

**Файловая передача — только адресная + NACK:**
- Broadcast (dest=0x0000) убран из FILE_START и FILE_CHUNK
- NACK bitmap: после FILE_END получатель отправляет ACK (OK) или NACK (список до 50 пропущенных чанков)
- LoRaFileAck переработан: status + dest + missing_count + missing[50]
- Android: "Отправить всем" скрыт в FileDestPickerSheet для файлов (showBroadcast=false)

### 29. v4.3.1 — Адресные вызовы, callSign sync, UI фиксы — ГОТОВО ✓

**Дата**: 2026-04-02

**Критический баг: String.format byte sign extension:**
- `String.format("%02X", data[N])` для байтов >= 0x80 давал "FFFFFFXX" вместо "XX"
- Все deviceId были искажены, matching между peers/calls мог не работать
- Исправлено во всех 5 местах (CMD_AUDIO_RX, CMD_RECV_MESSAGE, CMD_PEER_SEEN, CMD_FILE_RECV, CMD_INCOMING_CALL): добавлено `.toInt() and 0xFF`
- При загрузке старые peers с "FFFFFF" в ID отфильтровываются

**Адресный вызов (CALL_PRIVATE) не доходил:**
- targetId хранился как 4 hex (2 байта MAC), при отправке padStart → `[00,00,XX,XX]`
- ESP32 сравнивает memcmp все 4 байта → не совпадало с реальным deviceId
- Исправлено: targetId теперь полный 8 hex (4 байта), FileDestPickerSheet возвращает полный deviceId через onSelectedFull callback
- Исправлены все зависимые места: redial, incoming call auto-target, isReceiving matching, destMac для PTT файлов

**CallSign синхронизация телефон ↔ ESP32:**
- Firmware GET_SETTINGS теперь возвращает `callsign` в JSON ответе
- Android при SETTINGS_RESP: сверяет callsign телефона с ESP32, если отличается — синхронизирует
- Если на телефоне пусто — берёт callsign с устройства
- В CMD_PEER_SEEN: сохраняет существующий callSign если beacon приходит с пустым полем
- Убрана двойная отправка callsign в SettingsFragment (было setCallSign + sendSettings)

**UI улучшения:**
- Экран входящего вызова: одна кнопка OK (закрыть + стоп зумер), таймаут 10 сек (было 30)
- PTT кнопка блокируется при приёме адресного голосового файла (новое состояние isReceivingFile)
- Текст под PTT возвращается в "ожидание" после воспроизведения голосового
- PTT кнопка переходит в RX при воспроизведении адресного голосового
- Позывной адресата обновляется live при получении beacon от peers
- Stale-индикатор в списке звонков: если peer не виден >15 мин — ✗ красным
- Кнопка "Очистить список абонентов" в настройках (peers + recent calls)
- Дедупликация recent calls: один ALL, один PRIVATE на deviceId

**Файлы**: MeshTRXService.kt, ServiceState.kt, VoiceFragment.kt, FileDestPickerSheet.kt, SettingsFragment.kt, IncomingCallActivity.kt, fragment_settings.xml, strings.xml (en/ru), firmware/main.cpp

### 30. Оптимизация энергопотребления (Power Optimization) — ГОТОВО ✓

**Дата**: 2026-04-03 — 2026-04-04

**Исследование**: полный анализ потребления всех компонентов (LoRa, CPU, BLE, OLED, Serial, PA).
Исходное idle: ~70-130 мА. Документация: `docs/POWER_OPTIMIZATION.md`, `docs/HELTEC_V4_SPECS.md`.

**Event-driven LoRa task (экономия 15-30 мА):**
- Заменён busy polling 1мс на `ulTaskNotifyTake()` — задача спит до прерывания DIO1
- ISR `onRxDone` будит задачу через `vTaskNotifyGiveFromISR()`
- При PTT active — таймаут 5мс (для TX очереди), иначе 50мс

**BLE tuning (экономия 7-12 мА):**
- Connection interval: 12мс/12мс → 60мс/100мс, slave latency 0→2
- Advertising: scan response отключён, interval увеличен (100-200мс)
- TX power: P9 → P6 (+6dBm вместо +9dBm)

**OLED Vext полное отключение (экономия 1-5 мА):**
- При sleep: `digitalWrite(36, HIGH)` — полностью снимает питание Vext
- При wake: `digitalWrite(36, LOW)` + delay 50мс перед инициализацией дисплея

**Serial conditional (экономия 5-10 мА при NDEBUG):**
- `Serial.begin()` обёрнут в `#ifndef NDEBUG`
- Создан `debug.h` с макросами LOG_D/LOG_F/DBG_PRINT
- В platformio.ini: раскомментировать `-DNDEBUG` для release

**Main loop delay (экономия 3-5 мА):**
- `delay(50)` → `delay(200)` — кнопка реагирует 200мс (приемлемо)

**LoRa sleep при отсутствии BLE (экономия ~5 мА):**
- BLE не подключен (и не ретранслятор) → LoRa SLEEP (~0 мА)
- Beacon TX продолжает раз в 5 мин (радио просыпается на ~50мс)
- При подключении BLE → мгновенный переход в continuous RX
- Ретранслятор исключён — всегда continuous RX

**Длинная преамбула 32 символа:**
- `LORA_PREAMBLE` увеличен с 8 до 32 для всех пакетов
- Добавляет ~12мс к airtime — пренебрежимо
- Обеспечивает совместимость с RX Duty Cycle (если активируется в будущем)

**GC1109 PA управление для V4 (экономия ~5-10 мА):**
- Добавлен GPIO7 (PA_FEM_POWER) — питание PA
- `loraPaEnable()` / `loraPaDisable()` — полное вкл/выкл PA
- PA автоматически выключается в SLEEP, включается при continuous RX
- При beacon TX из sleep: PA временно включается и выключается
- V3 не затронут (#ifdef BOARD_V4)

**LoRa RX Duty Cycle API (реализовано, не активировано):**
- `loraSetPowerMode(LORA_POWER_DUTY_CYCLE_RX)` — аппаратный duty cycle SX1262
- Оставлен на будущее для автономного ретранслятора без WiFi

**Итого:**
- V3 idle BLE connected: **~20-28 мА** (было ~70-130 мА, улучшение **4-5x**)
- V3 idle BLE disconnected: **~6-10 мА** (улучшение **10-15x**)
- V4 idle BLE connected: **~25-38 мА** (с PA management)
- V4 idle BLE disconnected: **~6-10 мА** (PA выключен)
- Время работы 1200мАч BLE connected: **~43-60 часов** (было ~9-17)

**Файлы**: debug.h (новый), main.cpp, lora_radio.h, lora_radio.cpp, ble_service.cpp, oled_display.cpp, beacon.cpp, call_manager.cpp

### 31. File Transfer v2 — буферизация на ESP32 — ГОТОВО ✓

**Дата**: 2026-04-06

**Проблема**: старый протокол терял ~30% чанков — телефон слал BLE→LoRa напрямую, ESP32 был прозрачным мостом без контроля.

**Решение**: файл загружается в RAM ESP32 (~230 КБ свободно), ESP32 автономно управляет LoRa отправкой с retry.

**Новый BLE протокол:**
- `FILE_UPLOAD_START` (0x30): телефон→ESP32, заголовок файла (тип, dest, размер, имя)
- `FILE_UPLOAD_DATA` (0x31): телефон→ESP32, чанки данных по 120 байт (BLE delay 50мс)
- `FILE_UPLOAD_STATUS` (0x32): ESP32→телефон, статус (ACCEPTED/BUSY/SENDING/DELIVERED/FAILED/NO_MEMORY)

**Автономная LoRa отправка (fileSendTask, Core 1):**
- FILE_START с длинной преамбулой 32 (loraSendWake)
- Чанки с паузой 50мс, стандартная преамбула 8
- FILE_END после последнего чанка
- Ожидание ACK/NACK до 30 сек
- При NACK: досылка пропущенных чанков (макс 3 раунда)
- При ACK: DELIVERED на телефон
- При таймауте: FAILED на телефон

**ACK/NACK надёжность:**
- ACK/NACK отправляются с длинной преамбулой (loraSendWake) — решило проблему потери ACK
- Кеш ответа на приёмнике (30 сек) — при повторном FILE_END переотправляет из кеша
- DELIVERED дублируется через bleTask (pendingUploadStatus)

**Radio mutex (loraRadioMutex):**
- SemaphoreHandle_t защищает loraSend() и loraStartReceive()
- Предотвращает SPI конфликт между fileSendTask (Core 1) и loraTask (Core 0)
- PTT голос и текст работают во время файловой передачи (mutex serializes)

**State machine:**
- FILE_STATE_IDLE → UPLOADING → SENDING → IDLE
- FILE_STATE_RECEIVING (приём из LoRa)
- BUSY при попытке отправки/приёма в занятом состоянии
- Приём имеет приоритет над отправкой

**Настраиваемый таймаут:**
- `file_timeout` в NVS (30-180 сек, по умолчанию 60)
- Доступен через JSON settings (GET/SET)
- Android: 120 сек таймаут по умолчанию

**UI:**
- Прогресс: ⏳ (песочные часы, жёлтый) при передаче
- Доставлено: ✓ (зелёный)
- Ошибка: ✗ (красный)
- Голосовые файлы (0x04, 0x05) скрыты из вкладки "Файлы"

**Тестирование:**
- 21 КБ фото: 179/179 чанков, 0 потерь, ACK подтверждён (RSSI -19)
- 23 КБ фото: 194/194 чанков, 0 потерь, ACK подтверждён (RSSI -31)
- Тест на минимальной мощности (1 dBm): доставлено успешно
- NACK при потере: 2 чанка пропущено → NACK отправлен (проверено)

**Файлы:**
- Firmware: main.cpp (fileSendTask, state machine, BLE handlers, ACK cache), lora_radio.h/cpp (mutex, loraSendWake), ble_service.h (0x30-0x32)
- Android: BleManager.kt (CMD_FILE_UPLOAD_*), MeshTRXService.kt (sendFile v2, UPLOAD_STATUS handler), FilesFragment.kt (⏳ иконка)
- Документация: docs/TASK_FILE_TRANSFER_V2.md

### 32. Голосовые сообщения (Voice Messages) — В РАБОТЕ

**Концепция**: кнопка 🎤 в чате → запись до 10 сек → Codec2 → отправка через файловый протокол → воспроизведение в чате.

**Размер**: 10 сек = 4 КБ (Codec2 3200), передача ~3.4 сек по LoRa.

**Решения**:
- Транспорт: FILE_TYPE_VOICE (0x04) через существующий файловый протокол
- UI: голосовые видны только в чате (не на вкладке "Файлы")
- Хранение: 30 дней (как файлы), .c2 файл на диске
- Запись: удержание кнопки (как Telegram)

### Запланированное

**Интеграционные тесты между двумя девайсами (Python скрипт):**
- Два ESP32 подключены по USB (/dev/ttyUSB0 + /dev/ttyUSB1)
- Python скрипт загружает тестовую прошивку на оба, управляет через Serial
- Тесты: LoRa TX→RX (отправить пакет, проверить приём), файловая передача end-to-end,
  голосовой PTT (отправить аудио пакеты, проверить приём), вызовы (CALL_ALL, CALL_PRIVATE),
  beacon visibility, NACK retry при потерях
- Скрипт читает Serial обоих устройств, парсит логи, проверяет результат
- Запуск: `python test/test_integration.py`

**Миграция на pioarduino (Path B — Light Sleep):**
- Переход на Arduino 3.x + ESP-IDF 5.x для auto light sleep с BLE
- Тесты (48 шт) проверят совместимость после миграции
- См. `docs/PLAN_LIGHT_SLEEP.md`

### 33. Тесты firmware — ГОТОВО ✓

**Дата**: 2026-04-07

**Native тесты (20 шт, pio test -e native):**
- CRC16-CCITT: пустой буфер, single zero, known vector "123456789"→0x29B1, детерминизм, различие, большой буфер
- Bitmap операции: clear, set/get, various positions, no duplicates, find_missing (none/some/all/max_limit), count_set
- Размеры структур пакетов: Audio(39), Beacon(36), FileHeader(35), FileAck(107), FileEnd(5)
- utils.h — вынесены чистые функции (CRC16, bitmap) для тестируемости

**Embedded тесты (28 шт, pio test -e test_embedded):**
- CPU: частота 160 МГц (тест прошёл, но BLE Advertising крашится — подтверждение блокера)
- GPIO: LED(35), кнопка(0), Vext(36)
- OLED: init, sleep/wake, show message
- Батарея: напряжение 3.0-4.5V, процент 0-255
- Heap: >100 КБ свободно, malloc 200 КБ + write pattern
- WiFi: безопасное отключение WIFI_OFF
- LoRa (10 тестов): init, mutex, set channel (valid/invalid), frequency mapping, TX power, start receive, send small packet, power mode continuous/sleep, send wake
- BLE: init, PIN <10000, not connected
- Beacon: init, callsign, send

**Файлы:** firmware/test/test_native/test_main.cpp (199 строк), firmware/test/test_embedded/test_hardware.cpp (289 строк)
**platformio.ini:** `[env:native]` test_build_src=false, `[env:test_embedded]` test_build_src=true + PIO_UNIT_TESTING

### 34. Миграция на pioarduino + NimBLE 2.x + Power Optimization — В РАБОТЕ

**Дата**: 2026-04-08

**Контекст**: полевой тест показал 12 часов на 1200 мА·ч ≈ 100 мА среднее (ожидалось 20-28 мА).
Подключили Serial — обнаружили `[Power] esp_pm_configure failed: 0x106` (NOT_SUPPORTED).

**Причина**: `custom_sdkconfig` был в `[common]`, но НЕ наследовался в `[env:heltec_wifi_lora_32_V3]`.
`CONFIG_PM_ENABLE` отсутствует в предсобранных Arduino 3.x libs → esp_pm_configure() — заглушка.

**Попытка исправить custom_sdkconfig**: добавлен `custom_sdkconfig = ${common.custom_sdkconfig}` в env V3.
Результат: pioarduino 55.03.37 не компилирует IDF 5.5.2 из исходников:
- `esp_adapter.c`: `os_get_time`, `os_get_random` undeclared (include path баг)
- `eloop.c`: `os_reltime`, `os_semphr_give` undeclared (та же проблема)
- `esp_insights`/`esp_rainmaker`: missing `.S` files from `target_add_binary_data`
- **Вердикт**: custom_sdkconfig с pioarduino 55.03.37 + IDF 5.5.2 не работает. Light sleep отложен.
- Патч `esp_adapter.c` (forward declarations) решает одну ошибку, но за ней десятки других.

**Что сделано (софтверные оптимизации, без light sleep):**

**platformio.ini:**
- `platform` → pioarduino (Arduino 3.x + ESP-IDF 5.x)
- `NimBLE-Arduino` 1.4.x → **2.5.0** (новый API)
- `custom_sdkconfig` подготовлен в `[common]`, но закомментирован в env V3 (см. выше)
- Добавлен `gen_cert_stubs.py` — workaround для pioarduino `target_add_binary_data` (пока не нужен)

**ble_service.cpp — NimBLE 2.x API миграция:**
- `ble_gap_conn_desc*` → `NimBLEConnInfo&`
- `std::string` → `NimBLEAttValue` для getValue()
- `ESP_PWR_LVL_P6` → `NimBLEDevice::setPower(6)`
- `setScanResponse(false)` → `enableScanResponse(false)`
- `setMinPreferred/setMaxPreferred` → `setPreferredParams(160, 320)`
- Добавлен `pServer->advertiseOnDisconnect(true)` (NimBLE 2.x не рестартует advertising автоматически)
- Убран ручной `NimBLEDevice::startAdvertising()` из onDisconnect

**main.cpp — Power Management + Duty Cycle + Wake Packet:**
- `setupPowerManagement()` вызывает `esp_pm_configure()` — пока возвращает 0x106 (NOT_SUPPORTED без custom_sdkconfig)
- Добавлен `esp_sleep_enable_bt_wakeup()`, GPIO wakeup: DIO1(14) + кнопка USER(0)

**main.cpp — LoRa duty cycle (АКТИВИРОВАНО):**
- После 10 сек idle при BLE connected → `LORA_POWER_DUTY_CYCLE_RX` (аппаратный SX1262 duty cycle)
- При получении любого LoRa пакета → мгновенный возврат в `LORA_POWER_CONTINUOUS_RX`
- При PTT/file transfer → continuous RX (duty cycle не включается)
- Без BLE → `LORA_POWER_SLEEP` (standby, только beacon TX)

**main.cpp — PTT wake-пакет:**
- При `BLE_CMD_PTT_START` отправляется аудио пакет с `PKT_FLAG_PTT_START` + **длинная преамбула (32)**
- Будит приёмники из duty cycle перед началом голосовой передачи
- Приёмник получает wake-пакет → переключается в continuous RX → ловит все последующие аудио пакеты с короткой преамбулой

**main.cpp — Таймауты оптимизированы:**
- loraTask idle: 50мс → **500мс** (CPU просыпается в 10× реже, DIO1 ISR по-прежнему будит мгновенно)
- BLE STATUS_UPDATE: 2 сек → **10 сек** (реже будит BLE radio)
- Arduino loop(): 200мс → **500мс** (кнопка/OLED)

**Тестирование 2026-04-08:**
- Serial лог подтверждает: BLE connected → CONTINUOUS_RX → idle 10 сек → DUTY_CYCLE_RX ✓
- Beacon от второго устройства: получен в DUTY_CYCLE (long preamble) → переход в CONTINUOUS_RX ✓
- Без BLE → STANDBY ✓
- Отправка файла (24.6 КБ, 206 чанков): ACCEPTED → SENDING → ACK received → **DELIVERED** за 42 сек ✓
- PTT и сообщения: нужен полевой тест на расстоянии

**Ожидаемое потребление (без light sleep, с duty cycle):**
| Состояние | Оценка | Время на 1200 мА·ч |
|-----------|--------|---------------------|
| BLE connected, idle (duty cycle) | ~40-60 мА | ~20-30 ч |
| BLE disconnected (standby) | ~6-10 мА | ~120-200 ч |
| С light sleep (будущее) | ~10-18 мА | ~67-120 ч |

**Блокер для light sleep:**
pioarduino 55.03.37 не поддерживает `custom_sdkconfig` корректно (IDF 5.5.2 WiFi/WPA supplicant не компилируется из исходников). Варианты:
1. Ждать обновлённую версию pioarduino с исправленным IDF
2. Собирать IDF libs отдельно через `idf.py` и подменять
3. Попробовать другую версию pioarduino (51.x / 53.x)

### 35. Баг: ACK не доходит при отправке с MeshTRX-6770 — НЕ РЕШЕНО

**Дата**: 2026-04-08

**Симптом**: при отправке файла с 6770→7E88, файл доходит полностью (0 потерь), но ACK от приёмника (7E88) не принимается отправителем (6770). Таймаут 30 сек → FAILED. В обратном направлении (7E88→6770) ACK приходит и файл помечается DELIVERED.

**Подтверждено Serial логами обоих устройств:**

*На приёмнике (7E88) — всё работает:*
```
[File] RX start: i.jpeg (18275 bytes, 153 chunks)
[LoRa RX] type=0xC1 ... (153 чанков, 0 потерь)
[File] RX all chunks: i.jpeg (153/153) — waiting for FILE_END
[File] RX complete via FILE_END: i.jpeg (18275 bytes)
[File] Sending ACK (long preamble)
[File] Sent to phone OK
```

*На отправителе (6770) — ACK не приходит:*
```
[FileSend] Starting: i.jpeg (18275 bytes, 153 chunks)
[LoRa] Power: CONTINUOUS_RX
[FileSend] FILE_END sent, waiting for ACK...
[LoRa] RX restarted by loraTask    ← 15 перезапусков RX за 30 сек
...
[FileSend] ACK timeout
[FileSend] FAILED (61306 ms, 0 NACK rounds)
```

**Что проверено (всё не помогло):**
1. ~~`loraStartReceive()` из fileSendTask (Core 1)~~ — заменён на флаг `loraNeedRxRestart`, loraTask (Core 0) перезапускает RX
2. ~~Периодический перезапуск RX каждые 2 сек в цикле ожидания ACK~~ — 15 перезапусков, ни один пакет не получен
3. ~~Duty cycle мешает приёму~~ — CONTINUOUS_RX подтверждён логом
4. ~~Радио не в RX~~ — `[LoRa] RX restarted by loraTask` подтверждает startReceive()

**Характеристики проблемы:**
- Направление 6770→7E88 (данные): работает идеально, 0 потерь, RSSI -47...-55
- Направление 7E88→6770 (данные): работает идеально, 0 потерь
- Направление 7E88→6770 (ACK после файла 7E88→6770): **работает** ✓
- Направление 7E88→6770 (ACK после файла 6770→7E88): **НЕ работает** ✗
- При этом beacons от 7E88 на 6770 приходят нормально (вне окна file transfer)
- RSSI отличный (-28...-59 dBm), TX power 1 dBm, расстояние ~1м

**Гипотезы для следующей сессии:**
1. **Устройства на РАЗНОЙ прошивке** — 7E88 прошит ранее (до loraNeedRxRestart), 6770 — позже. Нужно прошить оба одинаково и протестировать.
2. **Cross-core SPI race**: fileSendTask (Core 1) вызывает `loraSend()` через SPI, затем loraTask (Core 0) вызывает `loraStartReceive()` через тот же SPI. Mutex защищает, но возможны тонкие проблемы с DMA/кешем.
3. **RadioLib state**: после `loraSend()` из Core 1 RadioLib/SX1262 может оставаться в неконсистентном состоянии, и `radio.startReceive()` из Core 0 не работает корректно.
4. **DIO1 ISR не срабатывает**: ISR привязана к DIO1 через RadioLib. После `loraSend()` DIO1 переключается с onTxDone на onRxDone. Может быть edge case с пропуском прерывания.
5. **Аппаратная проблема 6770**: возможна разница в кристалле/PA/настройке приёмника именно 6770.

**Текущее состояние кода (незакоммичено):**
- `loraNeedRxRestart` — volatile bool флаг, fileSendTask ставит, loraTask обрабатывает
- fileSendTask НЕ вызывает `loraStartReceive()` напрямую (всё через флаг)
- Периодический перезапуск RX каждые 2 сек в ACK wait loop
- `loraSetPowerMode(CONTINUOUS_RX)` вызывается в начале fileSendTask

**План для следующей сессии:**
1. Прошить ОБА устройства одинаковой прошивкой
2. Тест в обоих направлениях: 7E88→6770 и 6770→7E88
3. Если 6770→7E88 всё ещё fail — добавить лог в ACK wait: проверить `radio.getModemStatus()` или аналог для подтверждения что SX1262 реально в RX
4. Попробовать вариант: fileSendTask ставит FILE_END в очередь, loraTask отправляет его (весь SPI доступ с Core 0)
5. Попробовать вариант: после loraSend() в fileSendTask вызвать `radio.standby()` + задержка + затем флаг на loraTask

---

### 36. NimBLE 2.x миграция + power management — ГОТОВО ✓

**Дата**: 2026-04-14

**Что сделано:**
- **NimBLE-Arduino 2.5.0** — полная миграция API в `ble_service.cpp`:
  - `ble_gap_conn_desc*` → `NimBLEConnInfo&`
  - `setPower(ESP_PWR_LVL_P6)` → `setPower(6)`
  - `advertiseOnDisconnect(true)` — авто-рестарт advertising
  - `enableScanResponse()` / `setPreferredParams()` — новый API
- **pioarduino** (platform-espressif32 stable) — замена стандартной espressif32
- **custom_sdkconfig** для V4/test_embedded:
  - `CONFIG_PM_ENABLE=y` + `CONFIG_FREERTOS_USE_TICKLESS_IDLE=y`
  - `CONFIG_BT_CTRL_MODEM_SLEEP=y` + modem sleep mode 1
  - `CONFIG_BT_CTRL_MAIN_XTAL_PU_DURING_LIGHT_SLEEP=y`
  - `CONFIG_ESP_PHY_MAC_BB_PD=y` — power down MAC/BB during sleep
- **Auto light sleep** в `main.cpp`: `esp_pm_configure()` (240/80 МГц)
- **BT wakeup**: `esp_sleep_enable_bt_wakeup()`
- **Duty cycle RX**: idle 10 сек → DUTY_CYCLE_RX, активность → CONTINUOUS_RX
- V3 env: `custom_sdkconfig` закомментирован (pioarduino не компилирует IDF из исходников)

**Результат тестирования:**
- Прошивка залита и протестирована на устройствах
- Аккумулятор 1200 мАч: **10–12 часов** автономной работы
- BLE, LoRa, OLED — всё работает стабильно

---

### Анализ энергопотребления — статус проблем (2026-04-08)

**Проблема 1: LoRa duty cycle НЕ активирован — РЕШЕНО ✓**
- Был комментарий `// Duty cycle отключён`. Теперь: idle 10 сек → DUTY_CYCLE_RX, активность → CONTINUOUS_RX.
- PTT wake-пакет с длинной преамбулой будит приёмники перед голосом.

**Проблема 2: loraTask будит Core 0 каждые 50мс — РЕШЕНО ✓**
- Таймаут idle: 50мс → 500мс. DIO1 ISR по-прежнему будит мгновенно при пакете.

**Проблема 3: Arduino loop() каждые 200мс — РЕШЕНО ✓**
- Увеличен до 500мс.

**Проблема 4: BLE STATUS_UPDATE каждые 2 сек — РЕШЕНО ✓**
- Увеличен до 10 сек.

**Проблема 5: Serial включён (debug build) — НЕ РЕШЕНО**
- `NDEBUG` не определён. UART ~5 мА. Не критично пока идёт отладка.

**Проблема 6: esp_pm_configure() не работает — РЕШЕНО ✓ (V4), НЕ РЕШЕНО (V3)**
- V4: pioarduino + `custom_sdkconfig` с CONFIG_PM_ENABLE=y — light sleep работает.
- V3: `custom_sdkconfig` закомментирован (pioarduino 55.03.37 не компилирует IDF из исходников).

**Проблема 7: Serial.print без LOG_D — НЕ РЕШЕНО**
- lora_radio.cpp, beacon.cpp используют `Serial.print()` напрямую. Не критично пока NDEBUG не включён.

**Прочее:**
- Pre-emphasis/de-emphasis фильтр (дополнительное улучшение разборчивости)
- AGC (нормализация уровня микрофона)
- Скрипты автоматизации (install_deps, flash, build)
- Полный тест ретранслятора (WiFi монитор, смена канала через веб)
- Шифрование AES-128 для голоса и сообщений
- Групповые вызовы с аудио-микшированием

---

### 37. Восстановление связи + тестовый стенд + закрытие бага №35 — ГОТОВО ✓

**Дата**: 2026-08-18

**Исходная проблема**: после коммита `52d42e4` устройство циклически перезагружалось
(`boot → advertising 3 с → deep sleep 10 с → rst:0x5 DSLEEP`, период ~15 с), телефон терял
BLE и не мог переподключиться. Замерено вживую: 2 полных ребута за 25 с лога.

**Firmware — стабильность связи:**
- Удалён цикл deep sleep целиком; возвращены `esp_pm_configure(240/80)` + BT/GPIO wakeup
  (на V3 `esp_pm_configure` → 0x106, light sleep по-прежнему недоступен — см. этап 4 плана)
- `EVT BOOT reason=… count=…` — причина reset и счётчик перезагрузок в NVS
- Advertising 100-200 мс + scan response; `setPreferredParams(1600,3200)` просил соединение
  1000-2000 мс (в коде это ошибочно называлось интервалом рекламы) → 30-50 мс;
  `updateConnParams` slave latency 2 → 0
- OLED убран из BLE-колбэка (там были `delay(100)` и реинициализация I2C в контексте NimBLE)
- `loop()` 500 мс независимо от BLE; `bleTask` не спит 30 с без телефона

**Firmware — потокобезопасность радио:**
- Весь доступ к SX1262 под `loraRadioMutex`: разделение locked/unlocked + RAII `MutexGuard`
- `loraSendWake` атомарен (преамбула → TX → возврат в приём) и возвращает приём безусловно
- `loraAppBusy` — beacon больше не влезает в активную передачу
- Утечка: принятый файл без телефона навсегда оставался в heap — освобождается

**Баг №35 (ACK не доходил) — закрыт.** Причина не в «разнице устройств»: beacon уходил
посреди приёма файла, после чего радио не возвращалось в приём (`loraSendWake` делал это
только при подключённом телефоне). Из 43 чанков доходило 26, `FILE_END` терялся, приёмник
зависал в `FILE_STATE_RECEIVING` и отвечал `busy`. После фикса файлы 1/5/20 КБ проходят
в обе стороны с симметричным временем и 0 NACK-раундов.

**Тестовый стенд (новое):**
- `firmware/src/test_console.*` — консоль в dev-сборке (`-DTEST_CONSOLE`), env `heltec_v3_dev` /
  `heltec_v4_dev`; команды PING/INFO/TESTMODE/CH/PWR/TX TEXT|AUDIO|FILE|BEACON|CALL/RX STATS/LORA/BLE
- Ответы машинного формата `EVT <NAME> k=v` — парсятся стендом
- `firmware/test/harness/` — `device.py` (драйвер UART + парсер событий), `run_tests.py`
  (31 проверка), `README.md`; `pyserial` в `vendor/` (системный pip закрыт PEP 668)
- Тесты гоняются на минимальной мощности −9 дБм: платы лежат рядом, при 14 дБм канал
  ничего не проверяет (кламп `power < 1` снят, введён `MIN_RADIO_DBM`)

**Результат: 31/31 проверка за 172 с.** Голос 100/100 пакетов без потерь; текст, ACK, beacon,
вызовы ALL/PRIV/SOS, изоляция каналов — работают; 0 ребутов, память стабильна.

**Выявленные ограничения:**
- Реальный потолок файла ≈65 КБ (heap ~97 КБ, требуется size+30 КБ), а README обещает 100 КБ
- Скорость файлов 585 Б/с — половина времени уходит на паузы 50 мс между чанками
- Энергосбережение сейчас отсутствует (связь важнее); light sleep на V3 требует CONFIG_PM_ENABLE
- Не проверены: BLE-путь эмулятором телефона, Android-реконнект (лимит 10 попыток не снят)

**План работ**: `docs/TASK_STABILITY_AND_TESTBENCH.md`

---

## Git коммиты

- `2b16391` v1.0 — firmware + Android app, full working state
- `4131919` v1.1 — PIN auth, auto-connect, spec v2
- `6d4e1bc` v2.0 — Multi-tab UI, Foreground Service, listen modes
- `fca05f9` v2.1 — Call picker, recent calls, peer persistence
- `04b16fa` v2.2 — Dark tactical theme, PttButtonView with waves
- `221d135` v2.3 — Callsign from settings, header layout
- `ae0ab2f` v2.4 — Clean voice layout, remove duplicate row
- `ee0a7f0` v2.4+ — Spec wireframe update
- `4bb7b59` v2.5 — Incoming call system (overlay, ringer, vibration)
- `2cd17e6` v2.6 — Async Roger Beep
- `2f87c6d` v2.7 — Stack overflow fix (static pcmBuf + 16K lora stack)
- `edcb829` v2.7+ — PROJECT_LOG update
- `ad4dd9a` v2.8 — Shared header, disabled controls without BLE
- `ef4acfb` v2.8+ — PROJECT_LOG update
- `0858d65` v2.9 — File transfer: photo/file send, ImageProcessor
- `91e6730` v3.0 — File history, share, retry, delete, persistence
- `851eae9` v3.1 — File transfer fixes, list display, retry/share
- `4ec47c3` v3.2 — File storage on disk, addressed transfers, messenger UI overhaul
- `43c7427` v3.2+ — PROJECT_LOG update
- `c5937fd` v3.3 — Map/Radar, GPS, i18n (ru/en), 5-tab navigation
- `f7c65f7` v3.4 — File transfer fix: CHUNK_SIZE 120, BLE protocol, auto-complete
- `ea7f002` v3.5 — File transfer stability: bleTask, bitmap, filename, 100ms
- `34d08d9` v3.6 — Speaker, local roger beep, RX volume, squelch, no SOS
- `da96e08` v3.8 — UI, repeater, battery, button
- `8fbca94` v4.0 — Public website meshtrx.com + meshtrx.ru, i18n RU/EN
- `e34d2f2` v4.1 — Power optimization, BLE auto-reconnect, GPS beacon fix
- `xxxxxxx` v4.2 — Radar improvements, GPS in calls, splash screen, app icon
- `166b3ef` v4.3 — Voice reliability, addressed PTT, voice messages, UI overhaul
- `bf7538b` v4.3.0 — Version bump, deploy to meshtrx.com
- `b4cb82d` v4.3.1 — Addressed calls fix, callSign sync, UI improvements
- `4745dfd` Docs: power optimization research + Heltec V4 specs
- `faffaea` Firmware: power optimization — event-driven LoRa, BLE tuning, OLED Vext off
- `6542052` Power optimization: LoRa sleep without BLE, PA management V4, preamble 32
- `7597f57` Fix: signed release APK for website download
- `7414a9e` File transfer: FILE_END support, preamble fix, chunk delay tuning
- `7273685` Task: file transfer v2 protocol design
- `3fd25ce` File Transfer v2: ESP32 RAM buffering, autonomous LoRa TX with NACK retry
- `70ee714` File Transfer v2: ACK delivery fixed, radio mutex, full working pipeline
- `10c756a` Docs: PROJECT_LOG and SPEC updated for File Transfer v2, power optimization
- `da04edd` Tests: embedded hardware tests + clean platformio.ini
- `2dcba19` Tests: native unit tests + utils.h refactoring
- `8ff7f18` Docs: Light Sleep implementation plan — Path A (manual) + Path B (pioarduino)
- `bb18e06` Revert pioarduino: CONFIG_PM_ENABLE crashes BLE controller
- `2a1b727` Revert CPU 160MHz: BLE controller crashes on non-240MHz
- `8b4f5f3` Task: NimBLE migration to IDF 5.x — unlock light sleep and CPU scaling
- (незакоммичено) NimBLE 2.x API migration, pioarduino + custom_sdkconfig, auto light sleep, duty cycle RX

---

### 38. Устройство без телефона снова слышит эфир + энергетика с цифрами — ГОТОВО ✓

**Дата**: 2026-08-19

**Главная находка.** В `loraTask` устройство без подключённого телефона уводило радио
в полный standby (`LORA_POWER_SLEEP`). Замер на стенде: **0 из 4** адресованных сообщений
и **0 из 5** маяков. То есть узел, у которого телефон разрядился, ушёл из зоны или просто
закрыл приложение, полностью выпадал из сети до следующего BLE-подключения — ровно то,
что выглядело как «связь пропадает и не восстанавливается». Заменено на duty cycle RX
(слушает периодически, просыпается на длинную преамбулу): **4/4** после правки.
Цена — около 1 мА против standby при 45 мА, которые потребляет контроллер.

**Сопутствующие дефекты, найденные по дороге:**
- Смена режима радио стояла *перед* `readData()`, а внутри неё `startReceive()` сбрасывает
  буфер чипа — пакет, ради которого устройство проснулось, стирался. Теперь читаем, потом
  переключаем.
- Текст и первый кадр голоса шли короткой преамбулой, поэтому спящий приёмник их не слышал
  (маяки и вызовы будили правильно). Теперь текст всегда, а голос после паузы — `loraSendWake`.
- Перерисовка OLED на каждый принятый аудиопакет не давала задаче приёма вернуться в эфир:
  было 27/30 при интервале 80 мс, стало **30/30**, потерь на BLE ноль.
- `bleNotifyFail` считал и попытки при отсутствии телефона — 30 % «неудач» на пустом месте.
  Разделено на `notify_noconn` / `notify_retry` / `notify_fail`, добавлен один повтор через
  20 мс. На прогоне BLE: 195 уведомлений, 0 неудач, 20/20 циклов переподключения.
- `EVT INFO` печатал адрес побайтово, а консоль принимает его как 16-битное значение —
  байты переставлялись, и тест, подставивший свой же `id`, слал пакет в никуда. Формат
  приведён к единому `%04X`; тесты больше не хранят адреса константами.

**Android:** снят лимит в 10 попыток переподключения — сервис замолкал навсегда и рация
оставалась мёртвой, даже когда устройство снова оказывалось рядом. Теперь попытки
бесконечны с нарастающей паузой до минуты, и они идут даже если соединение в этой сессии
ещё ни разу не состоялось (при сохранённом авторизованном устройстве).

**Энергетика — впервые с цифрами.** Прошивка считает время в режимах радио
(`RADIO TIME`), `power.py` переводит это в средний ток и ресурс батареи:

| Сценарий | Радио | Всего | Ресурс от 2000 мАч |
|----------|-------|-------|--------------------|
| покой, телефона нет | 0,8 мА | 45,8 мА | 43,7 ч |
| постоянный приём | 5,3 мА | 50,3 мА | 39,8 ч |
| передача голоса 12 пак/с | 12,4 мА | 74,4 мА | 26,9 ч |
| приём голоса | 5,3 мА | 67,3 мА | 29,7 ч |

Вывод: режимы LoRa на батарею почти не влияют, всё решает контроллер. Наблюдавшиеся
10-12 часов от 2000 мАч — это около 170 мА, вчетверо больше расчётных: искать нужно
постоянно включённый экран, питание платы и отсутствие light sleep, а не настройки радио.

**Новое в стенде:** `RADIO TIME`, `DUTY ON|OFF`, `EVT FILE_RX_START` / `FILE_END_RX` /
`TEXT_ACK_RX`, скрипты `power.py` (энергия) и `soak.py` (многочасовой прогон с CSV),
блок `idle` в `run_tests.py` — регрессия против главного дефекта этого дня.

**Результат: 54/55 проверок за 340 с** (единственный отказ — коллизия двух маяков в эфире,
при отдельном прогоне блок проходит), блок `idle` — 3/3 сообщений после простоя.
BLE: 14/14 проверок, 20/20 циклов подключения, среднее 2,6 с, 0 потерянных уведомлений.
Фаззинг 300 пакетов — 0 падений. Прогон 30 минут смешанного трафика — 0 перезагрузок,
куча не сдвинулась ни на байт.

**Дополнительно за этот день:** одиночный чужой `FILE_START` занимал приёмник на минуту —
пустая сессия теперь закрывается за 15 с; проверены ответы на вызов (`accept`/`reject`/
`cancel`); в Android найдено второе место, где связь не восстанавливалась — неудачный
поиск сервисов GATT завершался молчаливым `return`, оставляя открытое соединение без
характеристик и без события разрыва.

**Подтверждено про энергию:** `esp_pm_configure` возвращает `0x106` — light sleep
недоступен в текущих библиотеках, контроллер постоянно на 240 МГц. Это главный расход
(45 мА против 2,5 мА), и это следующая задача; в истории проекта два отката подряд
из-за падений BLE, поэтому включать вслепую нельзя. Для честного замера добавлен
`battery.py` — устройство на аккумуляторе без USB, ноутбук пишет напряжение по BLE.

### 39. Смешанная пара V3 + V4 на стенде — ГОТОВО ✓

**Дата**: 2026-08-19

Стенд переведён на пару разных плат: V3 через мост (`ttyUSB`), V4 нативным USB
(`ttyACM`). Порты определяются сами.

Три дефекта, которые видны только на такой паре:
- Команда `CH` меняла частоту радио, но не `currentChannel` — устройства слышали друг
  друга и отбрасывали пакеты как «чужой канал». На двух одинаковых платах не всплывало.
- Телеметрия V4 терялась в USB CDC: радио принимало 20 пакетов из 20, а до стенда
  доходило 13-18 событий, и часть строк приходила обрезанной. Событие теперь пишется
  одной операцией, буфер CDC 8 КБ, таймаут записи 20 мс — стало 20/20.
- Уровень сигнала перестал быть константой: рядом лежащие платы перегружают входной
  тракт V4, разнесённые дают −85 дБм. Перед прогоном стенд калибрует мощность замером.

Усилитель V4 проверен новой командой `FEM`: комбинация 1/1/0 даёт −58 дБм против
−68…−69 у остальных, то есть LNA включён верно, дефекта тракта нет.

**Результат: 55/56 проверок за 385 с**; файловый блок отдельно — 21/21, включая 20 КБ
в обе стороны с симметричным временем (35,1 и 35,2 с).

### 40. v4.4.0 — деплой на meshtrx.com для полевого тестирования — ГОТОВО ✓

**Дата**: 2026-08-19

Прошивки V3/V4 и APK пересобраны и выложены на сайт, версия поднята до 4.4.0
(`versionCode` 45). Релизная сборка (без тестовой консоли) проверена на железе перед
выкладкой: V3 без подключённого телефона принимает адресные сообщения и отвечает ACK —
3 из 3, BLE-подключение 3,0 с в среднем за пять циклов. APK подписан прежним ключом,
ставится поверх установленного.

**Сайт**: `web/out/` собран статикой и выгружен по rsync на VPS (195.133.1.248,
`/var/www/meshtrx`), перед выгрузкой снят архив прежней версии в `/root/`. Проверено:
оба домена отвечают 200, страница загрузки показывает 4.4.0, хеши выложенных прошивок
совпадают с локально собранными.

**Changelog** переписан на язык последствий, а не внутренностей: пользователю важно
«устройство без телефона снова слышит эфир», а не «loraSetPowerMode вместо standby».

**Новое на странице загрузки** — блок с просьбой проверить ровно те три вещи, на которых
связь и ломалась: держится ли BLE и восстанавливается ли сам, доходят ли сообщения и
вызовы до устройства без телефона, и как ведут себя голос и дальность в реальных
условиях. Ссылки на Telegram и GitHub Issues.

### 41. Настольный клиент для Windows / Linux / macOS — ГОТОВО ✓

**Дата**: 2026-08-19

Python + PySide6 + bleak + sounddevice, Codec2 подключается через ctypes к системной
библиотеке. Выбор платформы объяснялся тем, что переписывать протокол ради красивого
нативного приложения нет смысла: он один и тот же на трёх языках, а bleak даёт BLE
одинаково на всех трёх системах.

Перенесено всё, что есть в телефоне: голос по удержанию кнопки или пробела, сообщения
широковещательные и адресные, файлы, вызовы, радар, карта по маякам, настройки и
ретранслятор. Сверх телефона — журнал диагностики: видно, что именно приходит по BLE.

**Проверка на живой паре** (клиент на одном устройстве, тестовое — на втором): 28
проверок, два дефекта найдены и закрыты. Один из них — рваный приём голоса: клиент
проигрывал кадры по мере поступления, а эфир приходит рывками; вылечено буфером.

### 42. v4.4.1–4.4.2 — рация не пропадает из списка и находит соседей за секунду — ГОТОВО ✓

**Дата**: 2026-08-20 … 2026-08-21

Устройство переставало объявлять о себе после разрыва соединения и исчезало из списка
Bluetooth до перезагрузки. Добавлено `bleEnsureAdvertising()` — периодическая проверка,
что устройство слышно в эфире, и освобождение брошенного соединения через 45 секунд
тишины: телефон, ушедший в карман с выключенным Bluetooth, больше не держит место.

Соседние узлы раньше появлялись в списке через минуты — по расписанию маяков. Введён
флаг `BEACON_FLAG_REQUEST` (0x10, потому что 0x08 занят признаком ретранслятора):
новичок просит соседей отозваться, и список собирается за секунду.

### 43. Прошивка для Heltec V4 rev 4.3 — ГОТОВО ✓

**Дата**: 2026-08-26

У ревизии 4.3 другой усилитель: KCT8103L вместо GC1109, и управляется он другим
выводом (CTX = GPIO5, низкий уровень включает малошумящий усилитель, вместо CPS =
GPIO46). Прошивки разведены по окружениям `heltec_wifi_lora_32_V4` и
`heltec_wifi_lora_32_V43`; версия платы попала в имя файла на сайте, чтобы человек
не гадал, что скачал.

Заодно пересчитан делитель измерения батареи для V4: показывало 4,35 В вместо 4,20 В,
коэффициент 5,36 против 5,55 у V3.

### 44. v4.4.3 — найдена настоящая причина «телефон не видит ноду» — ГОТОВО ✓

**Дата**: 2026-08-26

Жалоба тестировщиков звучала как «не видит устройства», и несколько версий подряд
чинилось не то. Настоящая причина: в основном пакете объявления всего 31 байт, три
уходят на флаги, восемнадцать — на 128-битный идентификатор сервиса, и на имя из
двенадцати символов места не остаётся. Устройство было в эфире всё это время, но
безымянным, а приложение искало по имени.

Имя переехало в основной пакет, идентификатор сервиса — в scan response. Плюс
устранена вторая причина той же жалобы: приложение с сайта бралось из кеша браузера,
поэтому в имена файлов добавлена версия, а на nginx выставлен запрет кеширования.

### 45. Речь ограничена десятью секундами во всех режимах — ГОТОВО ✓

**Дата**: 2026-08-28

Канал полудуплексный: пока кто-то говорит, остальных не слышно вовсе. Предел в 10
секунд действует в удержании кнопки, в голосовой активации, в голосовом сообщении и
в адресном голосе, и продублирован в прошивке (`PTT_MAX_SECONDS`) — зависший телефон
больше не занимает эфир, устройство само прекращает передачу и пишет на экране
`LIMIT 10s`.

На кнопке передачи идёт обратный отсчёт, на нуле передача прекращается даже при
удерживаемой кнопке; чтобы продолжить, нужно отпустить и нажать заново. Тот же отсчёт
показывается в режиме голосовой активации. Реализовано одинаково в телефоне и в
настольном клиенте.

**Режим SOS убран** из приложения и прошивки: отдельная тревожная кнопка рядом с
кнопкой передачи нажималась случайно, а в сети, где все слышат друг друга, отдельный
канал тревоги не нужен. Код типа вызова оставлен в таблице протокола ради устройств
со старой прошивкой.

### 46. Ретранслятор проверен на стенде — ГОТОВО ✓

**Дата**: 2026-08-28

Текст проходит через ретранслятор 5 из 5, маяки 2 из 2, голос — примерно наполовину
(около 10 пакетов из 20): ретранслятор повторяет пакет сразу и попадает в хвост чужой
передачи. Это известное ограничение, лечится сдвигом повтора — записано в
[ROADMAP](docs/ROADMAP.md).

Блок проверок ретранслятора перенесён в конец прогона: перезагрузка платы сбрасывала
тестовый режим и роняла всё, что шло после (было 48 из 62). Сейчас — 62 из 62.

### 47. Мост в Telegram и MCP-сервер — ГОТОВО ✓

**Дата**: 2026-08-28

Обратная связь от тестировщиков собирается в группе Telegram, и читать её вручную
дорого. Заведён бот `@meshtrx_bot`: демон забирает сообщения группы в SQLite, MCP-сервер
даёт агенту читать переписку и отвечать в неё, `/ask` ищет ответ по документации
проекта.

С Telegram разговаривает **только демон**: длинный опрос отдаёт обновление ровно одному
клиенту, и два процесса начали бы отбирать сообщения друг у друга. Всё остальное
общается через базу — побочная польза в том, что отправка переживает перезапуск.

Токен лежит вне репозитория, в `~/.config/meshtrx/telegram.env` с правами 600.
Тон сообщений вынесен в `tools/tgbot/persona.md`: пишем как участник команды, без
подписей и канцелярита, но на прямой вопрос, кто отвечает, отвечаем честно.

### 48. v4.4.4 — предел речи и обратный отсчёт в продакшене — ГОТОВО ✓

**Дата**: 2026-08-28

Выпущено то, что накопилось после 4.4.3: предел речи в десять секунд (в приложении
и продублированный в прошивке), обратный отсчёт на кнопке передачи и в режиме
голосовой активации, снятый режим SOS, версия на экране настроек из сборки вместо
зашитой строки 4.3.1.

**Собрано**: три прошивки (V3, V4 rev 4.2, V4 rev 4.3) и APK `versionCode` 49.
Подпись сверена с выложенными 4.4.2 и 4.4.3 — отпечаток тот же,
`b7c5983e…`, обновление ставится поверх установленного.

**Стенд прогнать не удалось**: обе платы отключились от USB, портов в системе не
осталось. Проверка при этом не потеряна — код прошивки не менялся ни строкой с
коммита `9b79ec7`, на котором стенд дал 62 из 62; всё, что легло между ним и
релизом, касается моста в Telegram и документации. Бинарники собраны из
проверенного кода, но живого прогона именно этой сборки нет — стоит повторить,
когда платы вернутся на стол.

**Сайт**: `web/out/` выгружен на VPS, перед выгрузкой снят архив прежней версии
(`/root/meshtrx-backup-4.4.3-20260828-2046.tar.gz`, 31 МБ). Проверено: оба домена
отвечают 200, страница загрузки показывает 4.4.4, хеши четырёх выложенных файлов
совпадают с локально собранными. Прошлые версии на сервере оставлены — ссылки на
них уже разошлись по переписке.

**Changelog** описан последствиями: «одна передача длится не больше десяти секунд,
потому что пока говорит один, остальных не слышно вовсе». Заодно из записи 4.4.1
убрана калька «реклама Bluetooth» — по-русски устройство объявляет о себе в эфире.

### 49. v4.4.5 — настройки звука перестали пропадать — ГОТОВО ✓

**31.08.2026.** Релиз целиком вырос из одного вопроса в группе: «как настроить
модуляцию голоса и звук окончания передачи?».

**Модуляции нет и не будет**: голос идёт кодеком Codec2 на постоянных 3200 бит/с,
тембр там регулировать нечем. Так и ответили, добавив абзац в руководство — вопрос
повторится.

**Звук окончания передачи** был зашит намертво (`AudioEngine.playRogerBeep`). Кому-то
он нужен, чтобы отличить «договорил» от «связь оборвалась», кому-то мешает в
помещении — сделан переключатель в разделе «Аудио».

**Попутно вскрылись две вещи в том же месте.** Ни одна настройка звука не
переживала перезапуск: громкость приёма, PTT RMS, порог и задержка VOX жили только
в памяти, и подобранные под свой голос значения молча возвращались к заводским —
со стороны это выглядело как «VOX опять срабатывает не вовремя». А ползунки VOX
вообще никогда не заполнялись текущими значениями и всегда показывали 800 из
разметки, так что настройку правили вслепую. И третье: «Новое устройство (забыть
текущее)» делало `prefs.edit().clear()` — вместе с адресом ноды пропадали переписка,
история файлов, список абонентов и позывной, хотя человек в меню выбирал забыть
рацию, а не сбросить приложение.

**Прошивка не менялась ни строкой** — на сайте у неё осталась версия 4.4.4 и своя
дата (`VERSION.firmwareDate`), чтобы люди не перепрошивали рации впустую. В
changelog это сказано прямым текстом.

**Собрано и выложено**: APK `versionCode` 50, подпись `b7c5983e…` — та же, что у
4.4.2–4.4.4, обновление встаёт поверх. Хеш выложенного файла сверен со скачанным с
сайта, `meshtrx-latest.apk` указывает на него же, оба домена отвечают 200, старые
версии на месте. Перед выгрузкой снят архив
(`/root/meshtrx-backup-4.4.4-20260831-1800.tar.gz`, 42 МБ).

**Стенд прогнан в тот же день, после релиза**: 61 проверка из 62. Единственный
провал — «B отвечает на PING» в первом же блоке: стенд запустили сразу после
прошивки, и PING ушёл, пока плата ещё грузилась; повторный прогон на прогретых
платах дал отклик. Голос через ретранслятор снова показал ровно половину:
переслано 10 пакетов из 20 — это известное ограничение полудуплекса, не регрессия.

**Почему прогон не шёл 28.08 — диагноз тогда был неверный.** Дело не в
отвалившемся USB (порты действительно исчезали, но вернулись). Плата V4 rev 4.3
оставалась в **режиме ретранслятора** с прежних опытов: флаг лежит в NVS и
переживает перезагрузки, а в этом режиме прошивка не создаёт задачу LoRa
приложения — `INFO` показывает `lora=0`, `RX STATS` пуст, по радио тишина при живой
консоли. Со стороны стенда это выглядит как «плата есть, связи нет». Лечится
командой `REPEATER OFF` (перезагружает в обычный режим). За всё время в этой роли
плата переслала ноль пакетов — рядом никто не передавал.

### 50. v4.4.6 — устройство выключается кнопкой — ГОТОВО ✓

**31.08.2026.** Вопрос из группы: «как выключить ноду? она включена постоянно».
Ответ был неутешительный — выключателя на плате нет, выключения в прошивке не
было, оставалось отсоединять USB или аккумулятор.

**Как сделано.** Три секунды удержания кнопки в обычном режиме (восемь в режиме
ретранслятора — там удержания до трёх секунд заняты сбросом статистики и выходом
из режима), крупная надпись `SLEEP` на экране, дальше глубокий сон: BLE
остановлен, радио уведено настоящим `radio.sleep()`, усилитель обесточен, экран
погашен вместе с Vext. Пока кнопка нажата, идёт обратный отсчёт — без него человек
держит вслепую и отпускает раньше. Пробуждение той же кнопкой; выход из deep sleep
на ESP32 — полный старт, то есть ровно то, чего ждут от «включить».

**Механизм пробуждения выбран по факту.** `esp_deep_sleep_enable_gpio_wakeup` для
ESP32-S3 недоступна (`SOC_GPIO_SUPPORT_DEEPSLEEP_WAKEUP` не объявлен) — компилятор
это и сказал. Работает `ext0`, который на S3 поддерживается и принимает любой
RTC-вывод, каким GPIO0 является. Код возврата проверяется: уснуть без будильника —
это кирпич до отключения питания, поэтому при ошибке устройство не засыпает, а
показывает её на экране и перезапускается.

**Диагностика.** В строку `EVT BOOT` добавлена причина пробуждения. Повод был
личный: усыпив плату, я открыл порт заново, увидел загрузку и принял её за
пробуждение — а это был сброс по линиям DTR/RTS, `reason=POWERON`. Отличить одно
от другого без этой строки нельзя. Правильная проверка делается в одном непрерывном
сеансе и даёт `reason=DEEPSLEEP wake=BUTTON`.

**Проверено.** Вход в сон и пробуждение — на живой плате V3. Стенд: **62 из 62**
за 405 с, впервые полностью зелёный с 28.08. Голос через ретранслятор по-прежнему
10 пакетов из 20 — ограничение полудуплекса, не регрессия.

**Выложено.** Три прошивки, sha256 сверены со скачанными с сайта. Приложение
осталось 4.4.5 и на сайте показано отдельной версией со своей датой:
переустанавливать его не нужно, и в changelog это сказано прямым текстом.

### 51. Плата V4 rev 4.3 передавала мимо усилителя — ИСПРАВЛЕНО ✓

**02.09.2026.** Из группы пришла жалоба: две Heltec V4 rev 4.3 «не видят друг
друга, на десяти метрах связи нет». Разбор нашёл причину в нашей прошивке.

**Что было.** У KCT8103L (ревизия 4.3) управляющая линия CTX на GPIO5 — это
переключатель приём/передача, `HIGH` = передача. В коде она называлась
`PA_FEM_RX_MODE`, комментарий описывал её как «режим приёма», и поднималась она
никогда: блок переключения на время передачи стоял под `#ifdef PA_FEM_TX_MODE`,
который определён только для ревизии 4.2 с её GPIO46. То есть на 4.3 передача
уходила в антенну по приёмному тракту, мимо усилителя. Вдобавок прошивка
занижала мощность самого чипа, рассчитывая на усиление: `TX power → 14 dBm
effective (radio 8, PA +6)`.

**Замер.** Пара плат, одно расстояние, одна мощность, между прошивками платы не
трогали: было **−78 дБм**, стало **−20 дБм**. Пятьдесят восемь децибел — то есть
в эфир практически ничего не уходило. Повторный замер дал те же −20.

**Почему не поймали раньше.** На стенде пара V3 ↔ V4.3 лежит в полуметре, и
связь есть при любой мощности. Асимметрию в логах (V3 приходила на −56, V4.3 на
−72) видели и принимали за норму. Спецификация `docs/HELTEC_V4_SPECS.md` при этом
всё описывала верно: `LORA_PA_CTX`, `HIGH = TX`. Ошибка родилась при переносе
спецификации в код — и жила в комментарии, который выглядел объяснением.

**Что сделано.** Линия управления одна на обе ревизии (`PA_FEM_CTX`, GPIO46 у 4.2
и GPIO5 у 4.3): `HIGH` на время передачи, `LOW` в остальное время — что совпадает
и с приёмом через малошумящий усилитель, и с безопасным состоянием
strapping-пина GPIO46.

**Побочный эффект для стенда.** Сигнал стал настолько сильным, что калибровка не
попадает в рабочее окно даже на минимальных −9 дБм (−23 дБм при полуметре).
Стенд научен отличать это от отказа связи: слишком сильный сигнал засчитывается с
пометкой «платы стоят близко».

**Проверено.** Полный прогон 61 из 62; единственная непройденная проверка —
счётчик маяков ретранслятора, при отдельном прогоне блока проходит (2 из 2).

### 52. v4.4.7 — исправление передачи V4 rev 4.3 в продакшене — ГОТОВО ✓

**02.09.2026.** Выпуск ради одного исправления из записи 51: на ревизии 4.3
передача шла мимо усилителя, замер до и после — −78 дБм против −20 дБм.

Прошивка 4.4.7, приложение остаётся 4.4.5. Всем, у кого V4 rev 4.3, обновляться
обязательно: до этой версии рация отдавала в эфир доли процента мощности, и любые
их наблюдения о дальности до обновления смысла не имеют. V3 и V4 rev 4.2 правка
не касается — у них управление усилителем работало верно.

Собраны и выложены три образа, sha256 сверены со скачанными с сайта.

### 53. Приложение 4.4.6 — галочка доставки и телефон в стенде — ГОТОВО ✓

**06.09.2026.** Жалоба из группы после уличных тестов: «Не пишет в личном чате
доставку. Вернее, не определяет».

**Причина.** Подтверждение приходит с номером, под которым сообщение ушло в
эфир; само сообщение этот номер не хранило. Искали так: остаток от времени
отправки по модулю 256 сравнивали с номером — величины не связаны ничем, и
совпадение выпадало примерно раз на 256. Второе последствие оказалось хуже
первого: не дождавшись «своего» подтверждения, приложение повторяло сообщение
три раза, занимая общий полудуплексный канал вчетверо дольше нужного. Мешало это
всем в сети, а не только отправителю.

**Стенд научился видеть экран телефона.** Радио работало безупречно, стенд его и
проверял — а ломалось всё уже в приложении, в слепой зоне. Блок `[14]`:
телефон по adb подключается к плате B, шлёт адресное сообщение плате A и
проверяет галочку, приход подтверждения и отсутствие повторов. Три грабли,
найденные живьём: элементы искать по идентификаторам, а не координатам (диалог
PIN уезжает вверх с клавиатурой); на подключение есть 45 секунд, потом рация рвёт
связь с молчащим клиентом; PIN спрашивать у платы новой командой `PIN` и
сопоставлять по предпоследнему октету MAC — последний у BLE-адреса на единицу
больше, чем в имени.

**Замеры до и после:** было `00:15 → BSV ✗`, три повтора в журнале, адресат принял
три пакета; стало `00:20 → BSV ✓`, повторов нет, принято один пакет.

**Прогон:** 67 из 68 (проверок стало 68). Непройденная — таймаут события о
завершении файла при целом паттерне; при отдельном прогоне блока 21 из 21.

Приложение 4.4.6, прошивка остаётся 4.4.7. Подпись прежняя, `b7c5983e…`.

### 54. Приложение 4.4.7 — хвосты в тексте и галочка на голосовых — ГОТОВО ✓

**06.09.2026.** Оба дефекта нашли пользователи, и оба — в приложении, а не в
радио.

**Лишние символы в конце принятых сообщений.** Скриншоты из группы: на одной
рации хвост `mt`, на другой `с` и кракозябра; в тех же сообщениях отправитель
`TX-??` и уровень сигнала `0dBm`. Три симптома, причина одна. Прошивка шлёт в
телефон `[команда, RSSI, текст, 0, два байта адреса отправителя]`, а приложение
искало конец текста как первый нулевой байт — **с начала пакета**. При нулевом
RSSI найденным нулём оказывался он сам: граница уезжала в конец, к тексту
приклеивался адрес, а сам адрес читался за пределами пакета. Хвосты — буквально
адреса: `mt` = `6D 74` от MeshTRX-6D74, `с`+кракозябра = `63 D0` от MeshTRX-63D0.
Теперь конец ищем с третьего байта.

**Галочка на голосовых.** Текст ждёт подтверждения от рации и получает отметку, а
голосовое уходит файлом — и исход этой передачи до чата не доходил: сообщение
навсегда оставалось «отправляется». Теперь итог передачи переносится на
сообщение. Подтверждено на стенде: `11:45 → TX-C4C8 ✓`.

**Попутно снята ложная тревога.** Отправка файлов с телефона казалась сломанной —
приёмник вытягивал по одному чанку через NACK-раунды. После перезагрузки
платы-отправителя 13 передач подряд прошли за 2,66 с каждая, утечки памяти нет
(−100 байт за восемь передач). Виновато было состояние платы, сутки прожившей под
стендом, а не код: гипотезы про Bluetooth, мощность и перегрузку опровергнуты
замерами.

Приложение 4.4.7, `versionCode` 52, подпись прежняя. Прошивка остаётся 4.4.7.

### 55. Прошивка 4.4.8 — ретранслятор больше не возвращает сообщение автору — ГОТОВО ✓

**06.09.2026.** Из группы, сразу после появления третьей ноды в роли
ретранслятора: «сообщение в общий чат дублируется, видимо, репитером». Голос при
этом не двоился.

**Причина.** Ретранслятор переизлучает пакет как есть, меняя только TTL, и до
отправителя возвращается его собственное сообщение — приложение показывает его
входящим рядом с исходящим. Дедупликация по `(sender, seq)` бессильна: в её кеш
попадает принятое, а собственное мы отправляли, а не принимали.

**Исправление.** На приёме отбрасываем пакет с нашим адресом отправителя — и для
текста, и для голоса. Голос не двоился лишь потому, что во время своей передачи
рация не слушает эфир, но эхо через ретранслятор было возможно.

**Проверено** на стенде: broadcast 20/20, голос 100/100, ретранслятор пересылает
текст 5 из 5, «пакет не размножается — по одному повтору», маяки 2 из 2.

Прошивка 4.4.8, приложение остаётся 4.4.7.

### 56. Прошивка 4.4.9 — ретранслятор показывает, кого слышит — ГОТОВО ✓

**06.09.2026.** Предложение из группы: ноды и так шлют координаты, значит
ретранслятор может показать карту. Маяки он разбирал и раньше — брал адрес для
защиты от повторов, координаты выбрасывал.

**Что добавлено.** Таблица станций на 32 записи (позывной, координаты, RSSI,
заряд, время последнего маяка), выдача `/api/nodes`, страница `/map` с радаром и
картой на выбор. Радар рисуется в браузере и работает всегда; карта тянет тайлы
из интернета, поэтому грузится по нажатию и объясняет, если сети нет.

**Подключение к домашней сети со страницы**: поиск сетей, проверка пароля без
сохранения, и только потом «Подключить». Ретранслятор теперь работает
одновременно точкой доступа и клиентом (`WIFI_AP_STA`) — раньше при сохранённой
сети он уходил в чистого клиента, и если сеть не поднялась, попасть на страницу
было нечем.

**Три находки, которые дало живое устройство.** Страница висела белой полминуты:
библиотека карты грузилась из интернета, которого в режиме точки доступа нет.
Сканирование сетей блокировало веб-сервер целиком. А скрипт вовсе не выполнялся —
в двух местах кавычки внутри кавычек, и одна ошибка убивала весь код страницы.
Последнее теперь ловит `firmware/test/check_web_page.py`: собирает страницу из
литералов прошивки и проверяет через `node --check` за секунду, вместо часа с
телефоном и перепрошивками.

Прошивка 4.4.9, приложение остаётся 4.4.7.

### 57. Прошивка 4.4.10 — карта не сбрасывает масштаб — ГОТОВО ✓

**06.09.2026.** Через двадцать минут после выпуска 4.4.9 из группы: «карта
работает! только один момент, карта автоматически центруется и масштабируется по
некому таймауту — подвинул, увеличил, а она сбрасывается».

Причина прямая: страница обновляет данные каждые пять секунд, и `drawMap()` при
каждом обновлении звал `fitBounds()` по всем станциям. Теперь подгонка один раз,
при первом показе; дальше обновляются только метки. Общий охват возвращает
кнопка «Показать всех».

Прошивка 4.4.10, приложение остаётся 4.4.7.

### 58. Прошивка 4.4.11 — недопринятый голос не доигрывается шумом — ГОТОВО ✓

**07.09.2026.** Из группы: «через репитер голосовое проходит целиком, но фраза не
вся проходит, после нескольких слов — до конца записанного идёт просто шум. Без
репитера такого нет».

**Причина.** Потерянный кусок — это нули в буфере приёма, а Codec2 декодирует их
не в тишину, а в шипение. Прошивка отдавала телефону весь буфер: в коде прямо
стояло «воспроизвести в любом случае (даже битый)». Через ретранслятор потери
выше — он повторяет пакеты в том же полудуплексном канале.

**Исправление.** Голос, принятый не полностью, отдаётся по первую дыру: границу
берём из битовой карты кусков, которая и так велась для перезапросов. Если не
дошло ничего — не отдаём вовсе.

**Чего не удалось.** Воспроизвести обрезку на стенде: перезапросы дособирают файл
даже при 55 % потерь всех пакетов, а при 85 % передача не финализируется. Случай
«дошло, но с дырами» на платах в полуметре не получается — он и живёт именно на
ретрансляторе. Регрессий нет: файлы, голос, восстановление — 26 проверок из 26.

Прошивка 4.4.11, приложение остаётся 4.4.7.

### 59. Приложение 4.4.8 — крестик перестал врать про доставку — ГОТОВО ✓

**07.09.2026.** Из группы, при замерах дальности в одиночку: «не всегда корректно
определяется доставка. Пишет, что не дошло, а оно дошло. Поэтому не далеко
сегодня ушёл».

**Причина.** Приложение ждало подтверждения две секунды на попытку, делало три
попытки и рисовало крестик «не доставлено». Но оно знает лишь то, что не получило
ответа: сообщение могло дойти, а потеряться могло подтверждение — оно
возвращается тем же полудуплексным каналом, а через ретранслятор круг вдвое
длиннее. Повторы при этом уходили поверх ещё не пришедшего ответа, занимая тот
самый канал.

**Исправление.** Паузы растут: 3, 5, 8 секунд. По их исчерпании — отдельное
состояние «ушло, ответа нет» (↑); крестик остался за настоящим отказом отправки.
Позднее подтверждение ставит галочку задним числом — раньше оно игнорировалось,
потому что искало сообщения только в состоянии «ждём».

**Проверено на стенде с телефоном:** адресат уведён на другой канал — «↑» через
15 с вместо крестика; адресат на своём канале — галочка через 4 с.

Приложение 4.4.8, `versionCode` 53, подпись прежняя. Прошивка остаётся 4.4.11.

### 60. Поиск свободного канала — прошивка 4.4.12, приложение 4.4.9 — ГОТОВО ✓

**09.09.2026.** Замеры дальности показали, что голос сдаётся раньше текста, и
одной из вероятных причин был занятый канал: 868 МГц в городе делят домофоны,
метеостанции, счётчики, сигнализации. Проверить это было нечем — канал выбирался
наугад.

**Что сделано.** `loraScanChannels()` проходит по всем 23 каналам и меряет
уровень эфира (`getRSSI(false)` — шум, а не пакет). Уровень берётся как самый
громкий отсчёт серии, а не средний: помеха редко держится ровно, и по среднему
тихий на вид канал может оказаться непригодным. Команда `SCAN` в консоли стенда,
команда `0x34` по Bluetooth с ответом `0x35`, кнопка «Найти свободный канал» в
настройках приложения — три самых тихих канала с уровнями, самый шумный для
сравнения и напоминание сменить канал на всех устройствах, включая ретранслятор.

**Замер на столе:** тише всего CH 20 и CH 22 (−108 дБм), шумнее всего CH 3
(−93). Пятнадцать децибел разницы — помехи видны и измеримы.

Приём на время сканирования прерывается (радио одно), поэтому это действие по
команде человека, а не фоновая задача. Регрессий нет: текст, голос, смена
каналов — 17 проверок из 17.

Прошивка 4.4.12 и приложение 4.4.9 работают только в паре: сканирует рация.

### 61. Смена канала по эфиру — вся группа разом — ГОТОВО ✓

**10.09.2026.** Поиск свободного канала показывает, куда переходить, но
перейти нужно всем сразу: рация, оставшаяся на прежнем канале, для группы
исчезает. Обойти каждое устройство руками получается не всегда — часть раций в
этот момент в карманах у других людей, а ретранслятор может стоять на крыше.

**Что сделано.** Пакет `PKT_TYPE_CHANNEL_SET` (0xE7): новый канал и задержка
перехода. Команда идёт тремя копиями подряд — одиночный пакет в полудуплексе
теряется легко, а цена потери здесь высокая. Все, кто её услышал, включая
ретранслятор, переходят одновременно через 10 секунд; отправитель уходит
последним, пока команду ещё можно повторить.

**Возврат для отставших.** Нода, перешедшая на новый канал и не услышавшая там
никого за две минуты, сама возвращается на прежний. Чтобы «никого не слышно» не
означало «все просто молчат», после перехода каждая рация трижды отмечается
маяком с разбросом по времени. Собственная передача жизнью не считается —
для этого приём отделён от общей активности радио.

**Управление.** Кнопка «Сменить канал у всех» в настройках приложения (команда
`0x36` по Bluetooth) и кнопка `Set all` на странице ретранслятора. Команда
`CHALL <канал> [задержка]` в консоли стенда.

**Проверено на стенде:** две платы переходят с 10 на 12 и остаются вместе через
2,5 минуты; связь на новом канале работает; ушедшая в одиночку плата вернулась
сама. Ретранслятор переходит вместе с группой и остаётся на новом канале.

**Две ошибки по дороге.** Смена частоты не возобновляет приём — после
`setFrequency` нужен явный `startReceive()`, иначе рация уходит на новый канал
глухой. И номер канала в `main.cpp` живёт отдельно от радиомодуля: ретранслятор
переключался, а INFO и телефон показывали старый канал, пока эту переменную не
стали обновлять.

**Заодно исправлен стенд.** Блок проверки телефона считал, что телефон
подключится ко второй плате, а тот выбирает рацию сам. Когда он брал первую,
сообщение уходило самому себе, в эфире не появлялось ничего, и проверка
объявляла поломку связи. Теперь адресатом берётся та плата, к которой телефон
не подключён.

### 62. Смена канала: ретранслятор и рации перестали разбегаться — 4.4.14 ✓

**10.09.2026, вечер того же дня.** Из группы после выпуска 4.4.13: «на нодах
поменялся канал, на самом репитере — нет», следом — «нестабильно работает
смена каналов у всех».

**Причина одна на оба случая — возврат для отставших.** Он задуман для рации,
ушедшей на новый канал в одиночку, и меряет тишину двумя минутами. Но группа
может просто молчать: штатный маяк идёт раз в пять минут. Ретранслятор молчит
всегда — он только пересылает чужое, — поэтому уходил за группой и через две
минуты возвращался, оставляя ноды на новом канале. Воспроизведено на стенде:
команда с ретранслятора, нода уведена в сторону — откат через 2,3 минуты.

**Исправление.** Ретранслятор, разославший команду со своей страницы, не
возвращается вовсе: человек нажал кнопку осознанно. Ушедший по команде из
эфира ждёт десять минут. Столько же теперь ждёт и рация. После перехода
маяком отмечается и ретранслятор — без этого рация, ушедшая туда же,
считала, что осталась одна.

**Отвергнутая гипотеза.** Думал, команду просыпают рации без телефона: приём
урывками рассчитан на длинную преамбулу, а команда шла с обычной. Серия из
шести смен на спящей рации прошла и на прежней сборке — дело не в этом.
Длинную преамбулу оставил как страховку на дальности, но выигрыша на столе
не измерено.

**Заодно.** Страница ретранслятора показывает запланированный переход и
секунды до него: раньше она молча показывала прежний канал ещё десять секунд,
и это выглядело как несработавшая кнопка.

**Проверено:** рация, оставшаяся одна, держится через 2,5 минуты (прежняя
сборка уходила); пара «нода + ретранслятор» вместе через 2,7 минуты; три
смены подряд с обеих сторон; основные блоки 38/38.

### 63. Точка доступа ретранслятора гаснет при подключении к сети — 4.4.15 ✓

**10.09.2026, вечер.** Из группы: «на репитере нет потребности быть точкой
доступа, достаточно обычный вифи-клиент, а так, дополнительно вещает. А вифи,
всё-таки, шумит для ноды. Даже на уровне развязки платы».

Держать точку вместе с клиентом решили в записи 57 — ради доступа к странице,
если сеть не поднялась. Страховка нужная, но постоянно работающий передатчик
рядом с приёмником — цена, которую платить незачем.

**Что сделано.** Подключились к сети — точка гаснет, остаётся чистый клиент.
Сеть пропала дольше чем на полминуты — точка возвращается: полминуты выдержки
нужны, чтобы перезагрузка роутера не поднимала её каждый раз. Три минуты после
сохранения новой сети точка держится в любом случае: человек настраивает сеть,
сидя на самой точке, и вылетел бы ровно в тот момент, когда страница показывает
новый адрес.

**Мелочь, заметная в логе.** Наличие сохранённой сети теперь помним в памяти:
сторож спрашивал NVS каждые пять секунд и получал «ключа нет».

**Проверено:** без сохранённой сети точка поднимается, страница отвечает,
эфирные блоки стенда 25 из 25. Сценарий «подключился к сети — точка погасла»
на стенде не воспроизведён: нужна настоящая сеть с паролем.

**Ошибка прогона, стоившая десяти минут:** первый прогон стенда после правок
показал полное отсутствие связи. Причина была не в коде — плата осталась в
режиме ретранслятора с предыдущей ручной проверки и, разумеется, не отвечала
как обычная рация.

### 64. Клиент WiFi без сети глушил приём ретранслятора — 4.4.16 ✓

**11.09.2026.** Разделение режимов (запись 63) принесло regression: ретранслятор
без сохранённой сети стал подниматься как `WIFI_AP_STA` — точка плюс клиент,
которому некуда подключаться. Раньше в этом случае была чистая точка.

**Измерено на стенде.** С клиентом: голос через ретранслятор — 0 пересланных
пакетов из 20, один потерянный broadcast из двадцати, 20 проверок из 22. Без
клиента: 10 из 20, 20 из 20, 22 из 22. То есть включённая вхолостую клиентская
часть глушила приём — ровно то, о чём писали в группе: «вифи шумит для ноды,
даже на уровне развязки платы».

**Заодно.** В списке каналов на странице текущий канал помечен словом
«сейчас»: список показывает выбор человека, а не состояние рации, и по
присланному скриншоту это читалось как «ретранслятор путается в своём канале»
(в списке CH 16, в таблице CH 19). Проверил в браузере: выбор ничем не
затирается — ни при перезагрузке, ни при автообновлении страницы; ошибки в
прошивке не было.

**Урок.** Регрессия уехала в продакшен, потому что после правки режимов WiFi
я прогнал эфирные блоки на сборке, где сеть у ретранслятора не была сохранена,
и увидел 25 из 25 — а разница проявляется именно в блоке ретранслятора с
голосом, который в тот прогон не попал.

### 65. Вторая фраза подряд пропадала через ретранслятор — 4.4.17 ✓

**14.09.2026.** Разговор в группе о связке трёх ретрансляторов на высотках
начался с предложения «хранить идентификаторы уже переданных пакетов и не
повторять их». Механизм такой в ретрансляторе есть с самого начала — кольцевой
кеш на 64 записи, ключ «отправитель + номер + тип», окно 30 секунд. Проверка
показала, что ключ ненадёжен.

**Дефект.** Номер голосового пакета сбрасывался в ноль на каждом нажатии PTT.
Вторая фраза в пределах окна памяти ретранслятора совпадала с первой по всем
полям ключа и отбрасывалась целиком. Воспроизведено на стенде с редкими
пакетами, чтобы исключить потери полудуплекса: первая фраза 10 из 10, вторая
через пять секунд 0 из 10, отброшено все 10.

**Исправление.** Номер сквозной, начало фразы определяется по флагу
PTT_START. Память о голосе — три секунды вместо тридцати: восьмибитный номер
при двенадцати пакетах в секунду обходит круг за двадцать секунд, и в длинном
разговоре свежий пакет совпал бы со старой записью. Кеш 128 записей вместо 64.

**Почему это не решает задачу трёх ретрансляторов.** Посчитано время в эфире
для SF7 / 250 кГц / 4-7: голосовой пакет 39 байт занимает 53 мс при интервале
80 мс. Одна говорящая станция — 67% канала, с одним ретранслятором 133%, с
тремя 267%. Дедупликация убирает дубли, но не создаёт ёмкость: три
ретранслятора, слышащие друг друга, голос в одном канале не пронесут. Нужны
зоны и магистраль вне общего канала — по IP между ретрансляторами или вторым
радиомодулем. Это стоит в планах.

### 66. Главный экран: кнопка вниз, сводка наверх — 4.4.18 / приложение 4.4.11 ✓

**15.09.2026.** Из группы, со скриншотом главного экрана: «в основном, рации
заточены под левую руку, и кнопка сбоку, на телефоне такого нет. Кнопка вызова
слишком высоко, неудобно жать, можно ниже спустить, а вверху место под имя
ноды, текущий канал, состоит ли в группе, и есть ли репитер в группе. Время
последних движений с указанием RSSI и dB до получателя последнего, или, в
случае с репитером — уровень репитера».

**Что сделано.** Кнопка «Говорить» переехала вниз, под большой палец. Порядок
экрана: сводка, режимы приёма, список последних, кому говорим, статус, кнопка.
В сводке — число слышимых станций, ретранслятор с уровнем и последнее движение
в эфире с RSSI и SNR. Строка «минуту назад» стареет сама, поэтому
пересчитывается по таймеру, который снимается вместе с экраном.

**Чего не хватало в прошивке.** Ретранслятор ничем не отличался от обычной
рации: флаг BEACON_FLAG_REPEATER в протоколе был, флаги даже доезжали до
телефона в байте 27 сообщения о соседе, но прошивка их не выставляла, а
приложение не читало. Теперь выставляет и читает.

**Ошибка, которую поймал только скриншот.** Первая версия сводки дублировала
позывной и канал — они уже в шапке приложения строкой выше. Пока смотришь в
код, этого не видно: разметка фрагмента ничего не знает о шапке активности.
Установил сборку на телефон, снял экран — и дубль стал очевиден.

**Проверено:** на стенде обычная станция шлёт flags=00, ретранслятор flags=08,
эфирные блоки 23 из 23; на телефоне — «ретранслятора не слышно» сменилось на
«ретранслятор TX-C4C8 (-23 dBm)» при включении его на второй плате.

**Не сделано из просьбы:** «состоит ли в группе». Групп в приложении пока нет,
в коде заглушка с пустым списком. Вместо этого показывается число слышимых
станций.

### 67. Шифрование эфира — 4.4.19 / приложение 4.4.12 ✓

**16.09.2026.** Из группы: «жаль, что до сих пор нет приватности в переговорах
в виде шифрования». Первый этап плана из статьи «Шифрование в 39 байтах».

**Что сделано.** Шифруется нагрузка, заголовок открыт: по нему работают
ретранслятор и отбор «моё или не моё», и ключ ретранслятору не нужен — он
пересылает пакеты, не заглядывая внутрь. Шифр поточный (AES-256 CTR), длина
нагрузки не меняется; дописываются два байта эпохи и шесть байт подписи.
Голосовой пакет 39 → 47 байт, 53,4 → 60,5 мс в эфире: по округлению символов
LoRa шесть байт подписи стоят столько же, сколько четыре.

**Эпоха.** Счётчик пакетов восьмибитный и обходит круг за двадцать секунд
речи. Без эпохи поток шифровался бы одной гаммой по кругу — это раскрывает
содержимое без всякого ключа. Эпоха сдвигается на каждом обороте счётчика, а в
NVS пишется с запасом на 64 оборота: запись раз в двадцать секунд память бы не
пережила.

**Ключ из кодового слова.** Владелец спросил, нельзя ли обойтись более простым
шифром с коротким ключом. Ответ: длина ключа не влияет ни на размер пакета, ни
на эфирное время — ключ не передаётся, в эфир едут подпись и эпоха. Неудобен
был ввод 64 шестнадцатеричных символов, его и заменили кодовым словом: ключ
рация выводит сама, фраза в телефоне не хранится. Отпечаток из четырёх знаков
позволяет сверить ключ вслух.

**Два замера по дороге.** 120 000 проходов вывода ключа это 7,4 секунды —
столько человек не ждёт; взяли 50 000 (3,4 с) и честно написали в интерфейсе,
что от перебора защищает длина фразы, а не эти секунды. И длину фразы считаем в
символах: пять русских букв в байтах выглядели как восемь.

**Чего пока нет.** Файлы не шифруются: в пакете с куском файла нет адреса
отправителя, и счётчик шифра у двух говорящих может совпасть — это менять
формат пакета. Маяки тоже открыты, значит позывной и координаты видны. В
документации сказано прямо.

**Проверено:** текст и голос под общим ключом (20 из 20), без ключа и с чужим
ключом приёмник чужое не разбирает, ретранслятор без ключа пересылает как
обычно, ключ с телефона и фраза в консоли дают один отпечаток. Без ключа — 36
проверок из 36.

### 68. Флаг на карте ретранслятора — 4.4.20 ✓

**17.09.2026.** Из группы, второй раз: «уберите, плиз, флаг — ходить по городу
с антенной, которая связана с такой картой, задолбаюсь объяснять». Человек
написал повторно, потому что первая правка не работала.

**Почему не работала.** У Leaflet на флаг стоит `display:inline !important` с
тем же селектором, что добавили мы, а его стили грузятся динамически — позже
наших. При равной силе и равной специфичности выигрывает поздний.

**Исправление двумя средствами.** Селектор длиннее — специфичность выше, и
порядок загрузки больше не решает. И префикс подписи отключён вовсе: свой блок
вместо готового, в нём только источник карты.

**Проверено в браузере**, а не «по факту добавления строки»: было
«Leaflet | OpenStreetMap» с флагом, стало «OpenStreetMap».

**Про Яндекс.Карты.** Владелец спросил, нельзя ли перейти на них. Нельзя по
трём причинам: тайлы запрещено брать вне их API, ключ JS API привязывается к
домену, а у страницы ретранслятора домена нет — только адрес в локальной сети,
и наконец карта нужна там, где интернета нет вовсе. Выбор источника карты
решили не делать.

**Урок.** Правку, которая перебивает чужой стиль, проверять в браузере.

### 69. Нулевой уровень сигнала оказался верхом шкалы — 4.4.21 / 4.4.13 ✓

**17.09.2026.** «Почему RSSI иногда приходит нулевым» висело в открытых
вопросах с начала месяца. Повод разобраться дал скриншот из группы: у станции
рядом с ретранслятором стояло «0 dBm».

**Замер.** Мощность передатчика против уровня на соседней плате: −9 → −17,
−3 → −10, +3 → −4, а +8, +14, +20 и +22 дают ровно ноль. В библиотеке радио
уровень пакета считается как минус половина беззнакового числа, поэтому ноль —
верхняя граница измеримого. SNR при этом приходит нормальным, отсюда и
впечатление, что теряется именно RSSI.

**Значит бага не было.** Чинить нужно было показания: человек видит ноль и
читает «сигнала нет», хотя станция вплотную. Везде, где уровень выводится
человеку, теперь «≥0 dBm» — на странице ретранслятора, в сводке, в списке
абонентов, на радаре, в чате, в выборе адресата и на карте. В приложении это
одна функция вместо шести мест со скопированным форматированием.

**Практическое следствие для замеров.** Уровни выше −10 дБм неразличимы: при
измерениях в поле станции нельзя ставить вплотную, иначе разница мощностей в
эфире не видна вовсе.

### 70. Приложение узнаёт о выпусках, рация называет свою версию — 4.4.22 / 4.4.14 ✓

**18.09.2026.** Из группы: «добавьте, пожалуйста, функцию обновления в
приложении, чтобы не бегать каждый раз на сайт». Выпуски выходят по нескольку
раз в неделю, и человек узнавал о них, только если заходил на сайт сам.

**На сайте** появился latest.json: текущие версии и ссылки, собирается на этапе
сборки из тех же констант, что и страница загрузки, номер сборки берётся прямо
из build.gradle.

**В приложении** — строка о версиях и кнопка проверки; раз в сутки проверка
идёт сама. Без сети молчит: рация нужна там, где сети нет, и ругаться на это в
каждом запуске незачем. Установку APK Android подтверждает у человека, обойти
это нельзя, поэтому кнопка просто открывает файл.

**В прошивке** появилась версия. Её не было вовсе: понять, что стоит на рации,
можно было только вспомнив, чем её шили. Теперь она в version.h, рация называет
её по Bluetooth при подключении и по запросу, приложение показывает в строке
«Устройство» и сравнивает с сайтом.

**Защита от расхождения.** Версия записана в двух местах — в прошивке и в
константах сайта. Сборка сайта сверяет их и падает при несовпадении: проверено
сразу, подъём версии только в прошивке остановил сборку с указанием, какое
число где стоит.

**Сравнение версий** идёт по номеру сборки, а не по строке: «4.4.9» как строка
больше «4.4.13». Для прошивки, где номер только строкой, сравнение по числам
между точками; восемь случаев проверены, включая пустую строку и мусор.

**Проверено на телефоне в обе стороны:** на текущей версии «Установлена
последняя версия», на нарочно устаревшей сборке — «Вышло приложение 4.4.13, у
вас 4.4.12» и кнопка, открывающая браузер на файле. Заодно проверился случай
без сайта: файла ещё не было, и приложение честно сказало, что сайт недоступен.

### 71. Рация с ключом слушала открытый эфир — 4.4.23 ✓

**18.09.2026.** Из группы: «Heltec v3 при смене ключей шифрования (разные ключи
на разных нодах) устройства продолжают общаться будто всё по-прежнему».

**Причина моя.** Разные ключи отсекались правильно, а открытые пакеты рация с
ключом принимала — я сам это разрешил ради совместимости со старыми прошивками.
Получилось хуже, чем без шифрования: достаточно одной рации без ключа, и
разговор идёт мимо шифра, пока люди считают его закрытым. Ровно тот случай, про
который написано в нашей же статье: защита, работающая через раз, опаснее
отсутствующей, потому что на неё рассчитывают.

**Исправление.** При заданном ключе голос и текст без шифра отбрасываются.
Маяки и вызовы остаются открытыми и принимаются: иначе исчезает список
абонентов, а координаты и позывной и так не шифруются.

**Побочный эффект, о котором сказано в журнале изменений:** после обновления
рация перестанет слышать тех своих, у кого ключ не задан или прошивка старше
4.4.19. Это правильное поведение, но человек должен знать, почему связь
«пропала».

**Проверено семь сочетаний ключей**, включая маяк под ключом и работу без
ключей вовсе; полный прогон без шифрования 36 из 36.

### 72. Ключ шифрования не поднимался при старте — 4.4.24 ✓

**18.09.2026, вечер.** Из группы: «прописываю ключи, отпечатки одинаковые,
сохраняю настройки, рации не могут передать друг другу сообщения» и «после
завершения приложения ключи не сохраняются».

**Причина.** Вызов cryptoInit() при добавлении шифрования попал внутрь ветки
режима ретранслятора. Записывался ключ исправно, а поднимался при старте только
у ретранслятора — в обычном режиме рация после включения считала, что
шифрования нет.

Обе жалобы объясняются одним: пока рация не перезагружалась, всё работало и
отпечатки совпадали; после выключения одна оказывалась без ключа, и связь
пропадала — вторая, с ключом, открытый эфир уже не слушает (запись 71).

**Исправлено:** вызов перенесён до выбора режима; рация при подключении сама
сообщает телефону состояние ключа; запись ключа проверяется по числу байт.

**Урок.** Проверку «работает ли шифрование» я делал в одном сеансе, не
перезагружая платы. Всё, что хранится между включениями, надо проверять
перезагрузкой — иначе проверяется только оперативная память.

**Стенд:** связь под ключом, перезагрузка обеих, ключ на месте, текст и голос
ходят (20 из 20), снятие ключа у одной рвёт связь. Полный прогон 25 из 25.

### 73. Версия прошивки на самом устройстве — 4.4.25 ✓

**19.09.2026.** Из группы: «где можно посмотреть номер текущей версии прошивки
ноды?». Ответ был неудобный: нигде, кроме приложения, и только с 4.4.22.

Теперь версия показывается на экране рации при включении, строкой в таблице на
странице ретранслятора и в ответе INFO для стенда. Вопрос «что у меня стоит»
закрывается, не открывая телефон.

**Стенд:** INFO сообщает версию, 21 проверка из 21.

### 74. Версии приложения и прошивки — двумя строками — приложение 4.4.15 ✓

**19.09.2026.** Из группы: «отдельной строкой нужно бы вывести текущую версию
прошивки ноды, а не версию приложения, чтобы знать, актуальна ли её прошивка».

Замечание точное: версия прошивки была приписана к строке приложения и читалась
как одно целое. Теперь две строки, каждая со своим состоянием — «последняя
версия» или «вышла такая-то». Кнопка «Скачать» показывается только для
приложения: прошивку кнопкой не обновишь, она шьётся кабелем, и предлагать
обратное нечестно.

Отдельно предусмотрены честные ответы вместо пустого места: «рация не
подключена» и «не сообщает версию (старее 4.4.22)».

**Не проверено глазами.** Установка на стендовый телефон требует подтверждения
на самом устройстве, а хозяина рядом не было; проверено, что сборка проходит и
идентификаторы разметки совпадают. Экран посмотреть при первой возможности.

### 75. Видно, когда ключи разошлись — 4.4.26 / 4.4.16 ✓

**19.09.2026.** Из группы: «при применении ключей ноды перестают получать
сообщения друг друга, без ключей всё работает». У человека два разных телефона,
Android 15 и LineageOS, и две рации.

Самая частая причина такого — разошедшиеся фразы: клавиатура добавляет пробел
в конце или подменяет букву, ключ получается другой, и рации честно перестают
слышать друг друга. Снаружи это неотличимо от тишины.

**Что сделано.** Рация сообщает телефону, что слышит пакеты, но разобрать их
своим ключом не может; приложение показывает это строкой под отпечатком. То же
сообщение идёт, когда рядом говорят без шифрования, а у нас ключ задан.
Уведомление не чаще раза в три секунды, чтобы не залить канал при потоке
голоса.

**Вывод для интерфейса.** Там, где защита что-то отбрасывает, человек должен
видеть причину. Молчание после включения шифрования выглядит как поломка, и
первое, что делает человек, — выключает шифрование.

**Стенд:** при разных ключах «пакет не расшифрован: чужой ключ», при
одинаковых связь работает; прогон 17 из 17.

### 76. Текст с телефона уходил мимо шифрования — 4.4.27 / 4.4.17 ✓

**19.09.2026.** Из группы: «отпечатки совпадают, рации с ключом не принимают
сообщения». Отпечатки и правда совпадали — причина была не в ключах.

**У текста два пути отправки.** Через общую очередь (так шлёт стенд) и прямой
(так уходят сообщения из приложения). Зашифровал я только первый. Рация с
ключом законно отбрасывала открытые пакеты, и выглядело это как «шифрование
ломает связь». Тем же прямым путём уходил будящий пакет голоса — первый кадр
фразы.

**Почему не поймал сам.** Все мои проверки шли консолью стенда, то есть по
зашифрованному пути. Проверка «текст под ключом доходит» была зелёной, а
человек с телефоном видел обратное. Урок: проверять надо тем же путём, которым
пользуется человек, а не тем, который удобен стенду. Теперь в стенде есть
проверка отправки с телефона под ключом.

**Заодно:** приложение не видело ключ после перезапуска — рация сообщала
состояние раньше, чем телефон подписывался на уведомления. Теперь через
полторы секунды, плюс приложение спрашивает само.

**И ещё:** стенд через раз считал, что режим ретранслятора не включился.
Команда печатала ответ и сразу перезагружала плату, обрывая передачу. Теперь
ответ дожидается отправки — гонка, которая портила прогоны неделями.

**Стенд:** 25 из 25, отправка с телефона под ключом доходит.

### 77. Слышать открытый эфир — по выбору человека — 4.4.28 / 4.4.18 ✓

**19.09.2026.** Из группы: «связь с ключами работает. Есть неприятный момент:
если на одной ноде включено шифрование, она перестаёт видеть общий
незашифрованный чат».

Поведение было задумано намеренно (запись 71): рация с ключом не слушает
открытое, иначе одна рация без ключа сводит шифрование на нет. Но выбор должен
принадлежать человеку: кому-то нужен и общий чат, и свои под ключом.

**Сделано:** переключатель в настройках, по умолчанию выключен. Когда включён,
открытые сообщения видны и помечаются замком — защищённое и незащищённое не
должны выглядеть одинаково. Рация сообщает телефону отдельным байтом, было ли
сообщение зашифровано; старые прошивки его не шлют, и тогда пометки нет.

Настройка хранится в рации, а не в телефоне: она о том, что рация принимает из
эфира.

**Стенд:** по умолчанию открытое отбрасывается, после включения принимается,
шифрованное принимается всегда; прогон 17 из 17.

### 78. Очистка истории чата — приложение 4.4.19 ✓

**20.09.2026.** Из группы: «не хватает кнопки очистить историю чата».

Кнопка поставлена в самом чате, в строке фильтра, а не в настройках: её ищут
там, где читают переписку. Подтверждение обязательно и называет число
сообщений — удалённое не вернуть.

В тексте подтверждения прямо сказано, что переписка хранится только на этом
телефоне и у собеседников копии останутся: человек должен понимать, что
чистит у себя, а не у всех.

**Не проверено глазами.** На стендовом телефоне висит системное предупреждение
об установке, которое должен нажать человек; версия там осталась 4.4.13. Сборка
проходит, разметка и обработчик на месте.

### 79. Версия прошивки не доходила до телефона — 4.4.29 / 4.4.20 ✓

**21.09.2026.** Экран стендового телефона снова стал доступен, и первое же
включение показало то, чего не видно в коде: приложение писало «прошивка не
сообщает версию (старее 4.4.22)», хотя на рации стояла 4.4.28.

**Причина.** Рация отправляла версию и состояние ключа двумя уведомлениями
подряд. Стек BLE второе принимал, первое терялось — до телефона доходило
только состояние ключа. Разнёс отправку по времени: версия через полторы
секунды после подключения, ключ через две с небольшим. В журнале приложения
появилось «Прошивка рации: 4.4.28».

**Заодно** убран дубль: строка «Устройство» повторяла версии приложения и
прошивки, которые накануне вынесены отдельными строками.

**Проверено глазами** — то, ради чего и стоило дождаться телефона: кнопка
очистки чата на месте, подтверждение называет точное число («Удалено будет
125»), после очистки история пуста и остаётся пустой после перезапуска.
Раздел шифрования и переключатель «слышать открытый эфир» на месте.

**Отдельная находка.** Установки APK срывались не из-за человека: на телефоне
стояла отладочная сборка, а ставилась подписанная — Android отказывает при
разных подписях. Выглядело это как «подтверждение не нажали».

### 80. «Сменить канал у всех» и пометка «без шифра» — 4.4.30 / 4.4.21 ✓

**21.09.2026.** Две жалобы из группы, обе про то, что кнопка «делает вид».

**Кнопка «сменить канал у всех» молчала.** В приложении выбор канала сразу
переводит свою рацию, и человек жмёт «сменить у всех», уже стоя на нужном
канале. А прошивка в этот момент выходила из `broadcastChannelSet` по условию
`newChannel == currentChannel` — команда в эфир не уходила вовсе. Теперь совпадение
канала не отменяет рассылку: уходит команда, не планируется только собственный
переход (`alreadyHere`). То же исправлено в ретрансляторе. В приложении кнопка
открывает отдельный список каналов с пометкой «(сейчас)», а не переиспользует
текущий выбор.

**Замок у открытых сообщений читался наоборот.** 🔓 рядом с сообщением половина
понимала как «защищено». Заменено словами: «без шифра». Проверено на живом
телефоне — открытое сообщение приходит со строкой «11:16 −29dBm без шифра»,
зашифрованное с той же парой раций — просто «11:18 −29dBm».

**Ложная тревога.** Перед этим казалось, что открытое сообщение рация принимает,
а приложение его не показывает. Оказалось, проверочный текст слался на адрес
`FFFF`, а широковещательный адрес в протоколе — `0000`: пакет честно
отбрасывался как чужой. Ошибка была в проверке, а не в прошивке.

**Стенд:** 17/17 (ping, текст, голос 100/100, каналы, стабильность).

### 81. Бот убран: группу читаем от своего имени — 22.09.2026 ✓

**Как было.** С 15.09.2026 переписку группы читал собственный бот: на сервере
сайта круглосуточно работал `meshtrx-tgbot` — длинный опрос Telegram, SQLite с
перепиской и MCP-сервер, который Claude Code поднимал по ssh. Всё держалось на
одном ограничении Bot API: `getUpdates` хранит непрочитанное около суток,
поэтому демон обязан был работать всегда, а значит жить на сервере.

**Почему ушли.** В соседнем проекте та же задача решена без сервера:
пользовательский клиент MTProto (Telethon) от личного аккаунта. История группы
доступна за любой срок, поэтому непрерывно работающий процесс не нужен вовсе —
лента поднимается на время сессии и гаснет вместе с ней. Заодно отпадают три
вещи, каждая из которых уже отнимала время: токен бота на чужой машине,
подбор живого адреса `api.telegram.org` из России и молчаливая потеря
сообщений, когда два процесса делят один длинный опрос.

**Что стало.** Инструмент `~/.meshtrx-tg/tg-watch.py` — вне репозитория:
файл сессии это полный доступ к аккаунту, а репозиторий публичный. Чтение —
`pull`, лента в сессии — `watch-feed.sh` раз в 90 секунд, отправка — `send`
с текстом из файла, каждое отправленное пишется в `sent.jsonl`.

**Что потеряли осознанно.** Команда `/ask` и поиск ботом по документации. Люди
задают вопросы обычным сообщением, документация читается прямо из репозитория —
а отвечал на `/ask` всё равно не бот, а агент.

**Сообщения теперь уходят от имени владельца,** а не от бота. Это и было целью:
в маленькой группе разговор с живым человеком честнее, чем с ботом, за которым
стоит тот же человек. Цена — ошибка в тексте выглядит как его ошибка, поэтому
текст берётся из файла, а не из строки оболочки, и всё отправленное журналится.

**Сервер вычищен целиком:** сервис, юнит, `/opt/meshtrx` (717 МБ), пользователь
`meshtrx` и запись маршрута в `/etc/hosts`. Сайт на той же машине не затронут.

### 82. Уведомления о сообщениях — 4.4.31 / 4.4.22 ✓

**22.09.2026.** Просьба из группы: «что насчёт системных уведомлений о новых
сообщениях из личных чатов или даже всех». Случай очевидный — рация ловит
сообщение, когда телефон в кармане, и узнать об этом было нельзя.

**Чего не хватало в прошивке.** Телефон не мог отличить личное сообщение от
общего: в BLE-пакете `RECV_MESSAGE` никогда не передавался адрес получателя —
только текст, отправитель и RSSI. Рация проверяла адрес сама и молча решала,
показывать ли пакет, а телефону результат проверки не сообщала. Добавлен
признак «адресовано нам» последним байтом; заодно исправлен буфер, которому
при тексте в 85 символов не хватало одного байта.

**Как сделано в приложении.** Два канала уведомлений: личные — с высокой
важностью и звуком, общий чат — обычной и тихо. Разделение именно каналами, а
не полями уведомления: в Android важность задаётся каналу, и человек может
потом настроить каждый по-своему средствами системы.

Уведомление не показывается, пока приложение открыто: сообщать о том, что и так
на экране, — шум. Для этого в состояние добавлен признак видимости, который
выставляет главный экран.

Номер уведомления свой у каждого отправителя и отдельно у личного и общего:
иначе тихое сообщение в общий чат затирало личное от того же человека, что и
обнаружилось на первой проверке — второе уведомление просто заменило первое.

**Настройка** — «обо всех» (по умолчанию), «только о личных», «не уведомлять».
Телефонная, на рацию не уходит, поэтому сохраняется сразу, без «Применить».

**Проверено на живом телефоне,** все три режима: при открытом приложении
уведомлений нет; в свёрнутом приходят два разных — «TX-C4C8 — лично вам» со
звуком и «TX-C4C8 — в общий чат» тихо; в режиме «только о личных» общее
молчит; в «не уведомлять» молчат оба. Стенд 17/17.

### 83. Сообщения без телефона и честная галочка; Bluetooth в шторке — 4.4.32 / 4.4.23 ✓

**13.10.2026.** Две жалобы из группы (zloynub, 10.10).

**«Галочка есть, а сообщения нет».** Рация адресата подтверждала по эфиру любое
принятое адресное сообщение, не глядя, подключён ли к ней телефон. Без телефона
текст уходил в `bleSendNotify`, тот возвращал false, и сообщение пропадало, а
отправитель видел «доставлено». Буфера входящих не было вовсе.

Сделано:
- `inbox.cpp` — кольцевой буфер записей переменной длины (короткое сообщение
  занимает столько, сколько в нём текста). На V3 8 КБ в общей куче (~200
  сообщений), на V4 128 КБ в PSRAM. Кончилось место — вытесняются самые старые.
- Пока телефона нет или он ещё ничего не сказал в этом соединении, входящие идут
  в буфер; пока буфер не пуст — новые тоже туда, чтобы не перепутать порядок.
  Отдаются через 3 с после подключения, после версии и ключа, по одному с паузой
  150 мс. К пакету `RECV_MESSAGE` дописан возраст в секундах (4 байта) — в чате
  стоит время приёма, а не время подключения. Старое приложение хвост не читает.
- **Готовность телефона — не по PIN.** Знакомую рацию приложение при
  переподключении PIN не спрашивает, и `bleLinkAuthorized` остаётся false
  навсегда. Признак — `blePhoneSpoke`: телефон прислал хоть одну команду.
- LoRa `TEXT_ACK` получил восьмой байт `status`: 0 — отдано на телефон, 1 —
  принято нодой, ждёт в буфере. 7-байтовый ACK старой прошивки читается как
  «доставлено». BLE `MESSAGE_ACK` — третий байт с тем же смыслом.
- Убран лишний `MESSAGE_ACK`, который рация-получатель слала своему телефону с
  номером *принятого* сообщения: телефон находил по нему *своё* исходящее с тем же
  номером и ставил ему галочку.

В приложении новый статус `ACCEPTED` — «✓ принято нодой» янтарным: словами, а не
второй галочкой, она обещала бы больше, чем случилось. Повторы на нём
прекращаются — рация адресата сообщение уже держит.

**Bluetooth в шторке.** Приложение не следило за адаптером и узнавало о разрыве
только от GATT, а при выключении из шторки Android этот колбэк часто не шлёт.
Плюс несколько мест, где статус застревал на «соединение»: таймаут требовал
живой `bluetoothGatt` (при выключенном адаптере `connectGatt` даёт null),
`autoConnect` выходил по `return` после CONNECTING, при неверном PIN
`disconnect()` не сообщал о разрыве. Теперь: приёмник `ACTION_STATE_CHANGED`
(выключили — `dropLink`, включили — переподключение через 1,5 с), единая
`dropLink()` с одним `onDisconnected` на соединение, колбэки от прежнего GATT
игнорируются, отправка текста проверяет результат записи.

**Заодно — давняя ошибка сохранения.** `saveMessages()` звался сразу после
`postValue` и сохранял ещё старый список: после перезапуска галочки
откатывались к ⏳, а только что пришедшее могло не сохраниться. Список теперь
передаётся явно.

**Правки с Mac 24.09** (красное «без шифра», время, AGC) вышли в APK под старым
номером 4.4.22 — файл на сайте был просто заменён, и у кого 4.4.22 уже стоял,
приложение об обновлении не говорило. Они вошли в журнал выпуска 4.4.23.

**Проверено.** Новый `test_inbox.py` (эмулятор телефона по BLE): без телефона —
«принято нодой» и 3 записи в буфере; после подключения все три пришли по
порядку с возрастом 21–23 с, буфер пуст; с телефоном — «доставлено» без
возраста. 10/10. Живой телефон: блок `phone` 16/16, в чате «✓ принято нодой»,
после перезапуска приложения отметка сохранилась. Bluetooth плиткой в шторке:
выключили — «Отключено» сразу, поле ввода неактивно; включили — переподключение
через 2 с без нажатий. Полный стенд 66/68: «канал в рабочем окне» (платы рядом)
и «84 символа» — плата приняла все 84, обрезалась строка отчёта в USB CDC V4.

**Стенд:** `ttyUSB0` — V3 (`heltec_v3_dev`), `ttyACM0` — V4.3 (`heltec_v43_dev`).
Сборка V3 на V4.3 заливается без ошибок, но плата потом молчит в консоли.

**iOS** третий байт подтверждения и возраст пока не читает: показывает
«доставлено», как раньше, и время подключения.

### 84. iOS: сообщения с iPhone не доходили; «принято нодой» — iOS 1.0.1 ✓

**13.10.2026.** Взялись за поддержку «принято нодой» на iPhone — и выяснилось,
что адресные сообщения с iPhone не работали вообще. Пакет уходил без адреса
(рация брала за адрес первые два байта текста), окна выбора получателя не было,
подтверждения доставки не обрабатывались, признаки шифрования и «лично нам»
читались с чужих байтов, keepalive не доходил до прошивки — соединение без PIN
рвалось через минуту. Всё исправлено, подробности в `ios/DEV_LOG.md`.

Впервые iOS собирается удалённо: с Linux по SSH на Mac
(`~/bin/meshtrx-ios.sh`), там же установка на iPhone и сборка IPA. Проверено
на живом iPhone 11 и рациях стенда.

### 85. Голос на iPhone и сигнал конца передачи — 4.4.33 / 4.4.24 / iOS 1.0.2 ✓

**13.10.2026.** Сверка экранов iOS и Android (см. `ios/DEV_LOG.md`) и затем
живая проверка голоса iPhone ↔ Android на стенде, iPhone собирается по SSH на Mac.

**Почему на iPhone не было голоса совсем** — нашлось по слоям, каждый закрывал
следующий:
1. Пакет 8 кадров / 64 байта вместо 4 / 32, приём ждал 68 байт вместо 36.
2. Воспроизведение жило в движке микрофона — без PTT звучать было негде.
3. Срез `Data` в декодере ронял приложение на приёме записи.
4. `codec2_create(3200)` — передавался битрейт вместо номера режима (0).
5. **Главное:** в `project.pbxproj` стояло `CODEC2_MODE_EN_DEFAULT=0` без
   включения 3200 — `codec2_create` возвращал NULL при любом режиме. Нашлось
   так: та же библиотека на Linux/macOS создавала кодек, а на iPhone нет;
   разница — только в флагах сборки. Журнал iPhone через
   `devicectl … --console` + `print` (NSLog туда не идёт).

**Обрыв конца фразы с iPhone** — вход звука iOS запаздывает на 100–200 мс, а
микрофон выключался сразу; плюс закодированные кадры отбрасывались проверкой
«кнопка ещё нажата». Микрофон дописывает 0,25 с после отпускания.

**Тон конца передачи не доходил** — ошибка прошивки, не iPhone: `pttStop` слал
PTT_END напрямую и **открытым**, рация с ключом и без «слышать открытый эфир»
его выбрасывала. Касалось и Android ↔ Android с ключом. Теперь через очередь
речи: зашифрован и после последних кадров (4.4.33).

**Громкость и хрип** (обе платформы): громкость приёма — мягкое насыщение
(tanh) вместо умножения с обрезанием; AGC микрофона 4000 вместо 8000 (пики
речи обрезались до кодека); личная PTT-запись Android выравнивается по
громкости (была в 5–7 раз тише) и получила тон в конце; iOS — режим звука
`.default` и громкий динамик явно.

Проверено на слух владельцем: общий канал и личные записи в обе стороны,
фраза целиком, тон в конце.

### 86. Русский текст обрезался молча; падение при повторном открытии — Android 4.4.25 ✓

**13.10.2026.** Поле сообщения ограничивало 84 **символа**, а прошивка берёт
84 **байта** UTF-8: русская буква — два байта, и всё после ~42-й буквы рация
молча отбрасывала. Теперь фильтр ввода считает байты (вставка обрезается по
целым символам), рядом счётчик остатка, как на iPhone.

Попутно: приложение падало при повторном открытии поверх открытого —
`lastRxDeviceId.observe(viewLifecycleOwner) { _ -> }`: пустая лямбда — один
общий объект, и при двух экранах голоса LiveData бросала «Cannot add the same
observer with different lifecycles». Подписчик ничего не делал — убран.

Проверено на телефоне: 90 латинских букв → в поле 84, счётчик 0; двойной
запуск — приложение живо.

### 87. Падение при первом запуске на Android 14+ — Android 4.4.26 ✓

**19.10.2026.** RuStore отклонил 4.4.25: «не запускается» (Samsung A15 на
Android 16, Vivo V27e на Android 15). Причина: MainActivity сразу вызывала
`startForegroundService`, а служба — `startForeground(CONNECTED_DEVICE)`, пока
окно разрешений ещё открыто. При targetSdk 34 Android 14+ требует для этого
типа службы уже выданного BLUETOOTH_CONNECT/SCAN и бросает SecurityException.
У нас не проявлялось: на телефонах стенда разрешения давно выданы.

Теперь служба сразу только привязывается к экрану, а в фоновый режим уходит,
когда Bluetooth разрешён (`goForeground()` в onCreate/onStartCommand, вызов из
onRequestPermissionsResult). Без разрешения поиск рации не падает, а пишет
«разрешите Bluetooth в настройках».

Проверено на чистом эмуляторе Android 15: падение 4.4.25 повторено; 4.4.26 —
отказ во всех разрешениях и 1500 случайных нажатий без падений; «Разрешить» в
окне → служба в фоне (connectedDevice).

### 88. Платы V3 на 433 МГц — прошивка 4.4.34 / Android 4.4.27

**24.10.2026.** В группе есть желающий проверить MeshTRX на четырёх Heltec V3
в исполнении 433 МГц. Отдельная сборка `heltec_wifi_lora_32_V3_433`
(`-DBAND_433`): диапазон LPD 433,075–434,79 МГц, 5 каналов 433,225 + n×0,300
МГц по 250 кГц, мощность не выше 10 дБм. Сетка задаётся в `lora_radio.h`
(`BAND_BASE_KHZ`, `BAND_STEP_KHZ`, `NUM_CHANNELS`, `MAX_TX_POWER_DBM`); жёстко
прописанные 23 канала и 863,15 убраны и из веб-страницы ретранслятора.

Рация сообщает сетку новой командой `0x3E BAND_INFO` (база кГц, шаг, число
каналов, мощность) сразу после ответа на запрос версии. Android, iPhone и
программа для компьютера строят по ней список каналов и предел мощности;
без ответа (прошивки до 4.4.34) считают 868. Попутно: Android слал запрос
версии вплотную за запросом настроек, и запись терялась (запись без ответа
идёт одна за раз) — теперь с паузой 700 мс и с доспросом по keepalive.

Проверено на стенде: обе платы (868-е, на столе) прошиты сборкой 433 — старт
на 433,225 МГц, 10 дБм; прогон стенда 65/68, три провала разобраны: проверка
изоляции брала каналы 5 и 6, которых в сетке 433 нет (переведена на 1 и 2),
два других повторно прошли (19/19). Телефон показывает CH 0 · 433,225 MHz и
список из пяти каналов. На реальных платах 433 проверяет участник группы.
iPhone собрать не удалось — Mac был недоступен; код приложения обновлён.

### 89. Голосовые сообщения в общем канале — прошивка 4.4.35 / Android 4.4.28

**25.10.2026.** Алексей из группы попросил голосовые сообщения в чате, которые
можно переслушать. Они были, но только в личном чате: кнопка 🎤 показывалась
лишь при выбранном адресате, потому что прошивка принимала файл только на свой
адрес. В общий канал (где пишут чаще всего) голосовое отправить было нельзя.

Прошивка: файл с адресом 0000 — рассылка всем. Подтверждений нет (ответили бы
все разом), поэтому файл до 40 чанков (голосовое 10 с — 34) уходит двумя
проходами, FILE_END дважды; итог телефону — новый статус 6 «разослано». Приёмник
отдаёт принятое по FILE_END или по таймауту (голос — по первую дыру).

Попутно найдена старая ошибка: отдача принятого файла телефону идёт по 100 байт
с паузой (20 КБ — ~20 с), и начавшийся за это время новый приём освобождал
буфер, из которого ещё читали, а в конце освобождался уже новый — файл пропадал,
возможен и сбой. Теперь отдача забирает буфер себе.

Android/iPhone: кнопка 🎤 и при «Кому: Всем» (если прошивка ≥ 4.4.35), статус
6 → ↑. Мастер прошивки на сайте: «Стереть плату полностью» — у Рустама (V4.3
после Meshtastic) телефон подключался и сразу отключался; в группе подтвердили,
что помогает полное стирание.

Стенд: новая проверка «голосовое всем» в обе стороны 34/34, полный прогон 68/70
(два провала вызова, при повторе 17/17). С телефона: голосовое в общий канал
принято второй платой 13/13, входящее голосовое всем видно в чате с ▶.
Замечено: рация без телефона в режиме экономии принимает части файла с ошибками
(в тестовом режиме — без) — на деле не влияет, такая рация файлы не хранит.

### 90. Падение на Xiaomi через минуту после сворачивания — Android 4.4.29

**26.10.2026.** Рустам (Redmi Note 12 Pro, Android 13): приложение закрывается
примерно через минуту после сворачивания. По тексту ошибки из окна сбоя Xiaomi —
`IllegalStateException: Fragment VoiceFragment not attached` в таймере сводки
(«слышно N станций», раз в 15 с). Повторено на эмуляторе сменой темы: при
пересоздании окна MainActivity добавляла все вкладки заново поверх
восстановленных, таймер старого экрана «Голос» оставался в очереди
(`view.postDelayed` с отсоединённого view не снимается) и срабатывал на
уничтоженном фрагменте. HyperOS пересоздаёт окно свёрнутого приложения сама.

Исправлено: вкладки при пересоздании берутся восстановленные (по тегу), таймер
— на своём Handler с проверкой `isAdded`. Попутно: запись сбоев (CrashLog) с
предложением отправить отчёт при следующем запуске; карта osmdroid не
повторяется по вертикали и не отдаляется дальше всего мира.

Проверено на эмуляторе API 35: старая 4.4.28 падает тем же текстом через ~15 с
после смены темы; 4.4.29 — три пересоздания окна и 800 случайных нажатий без
падений, вкладка после пересоздания та же.

### 91. Мощность «сбрасывается на 14» — Android 4.4.30

**26.10.2026.** Рустам: мощность выше 14 дБм не держится. Экран настроек не
читал значения из рации: ползунок мощности открывался с 14 из разметки, Duty
Cycle — выключенным, маяк — «5 мин», а «Применить и сохранить» отправляло всё
это в рацию. Теперь ответ на запрос настроек разбирается в ServiceState
(deviceTxPower, deviceDutyCycle, deviceBeaconSec), экран выставляет их только
при смене значения (опрос раз в 15 с не перебивает ползунок под пальцем), после
прихода сетки мощность выставляется заново. Предел по умолчанию до BAND_INFO —
28 дБм, иначе V4 со старыми прошивками теряли мощность выше 22. То же в iOS
(не собрано: Mac недоступен).

Проверено на телефоне стенда: мощность 20 дБм, выставленная консолью в рации,
видна в приложении после переподключения.

### 92. Новое оформление — Android 4.4.31

**27.10.2026.** Новый знак (телефон, плата «RX», «T»-антенна) и цвета: основная
тема сине-жёлтая, дополнительная — «Хаки» (Настройки → «Оформление»). Цвета
заданы ролями `?attr/mtx_*` в двух темах, `Colors` переключает их при запуске
окна. Скругления 14dp, кнопка «Говорить» жёлтая (в «Хаки» — охра) в виде
стеклянной кнопки: ободок, светлый диск с окантовкой, блик. Новая иконка
(адаптивная, `mipmap-anydpi-v26`) и заставка: знак, «MeshTRX», подпись, без
камуфляжа.

Проверено на телефоне стенда и эмуляторе в обеих темах.

### 93. Счётчики непрочитанного — Android 4.4.32

**27.10.2026.** Просьба из группы: видеть, сколько сообщений и вызовов
пропущено. На вкладке «Чат» — число входящих (текст и голосовые), пришедших,
пока чат не был на экране; на «PTT» — пропущенные вызовы: вызов кончился
(рация прислала TIMEOUT/CANCELLED или экран вызова отсчитал 30 с), а его не
приняли и не отклонили. Один вызов не считается дважды (ключ отправитель +
номер + время). Счётчик сбрасывается при открытии вкладки, пересоздание окна
его не трогает.

Проверено на стенде: два сообщения с C4C8 → «2» на «Чате», открыли чат — 0;
общий вызов без ответа → «1» на «PTT», открыли — 0.

### 94. Адресный PTT: «не доставлено», хотя дошло, и прошлое вместо нового — Android 4.4.33, прошивка 4.4.36

**28.10.2026.** Артём: адресная передача кнопкой «Говорить» иногда пишет «не
доставлено», хотя собеседник слышал; иногда не доходит; однажды собеседнику
пришло прошлое сообщение вместо нового. Две причины.

Приложение ждало итога ровно 15 с (VoiceFragment), а служба и рация — до
таймаута файла; с переспросами доставка дольше, и на экране был красный
статус. Теперь ждём DONE/FAILED до 2 мин, кнопку возвращаем через 15 с.

Прошивка: в FILE_START номер сессии, размер, имя и отправитель переписывались
до проверки «занято». Если приёмник ещё ждал хвост прошлой передачи, а
отправитель уже сдался и начал новую, новые чанки ложились в старый буфер со
старой битовой картой — телефону уходила смесь, в основном прошлая запись.
Теперь при «занято» ничего не трогаем; новая сессия того же отправителя
закрывает зависшую прежнюю; приём не затирает файл, ещё не отданный телефону.

Стенд (оба на 4.4.36): файлы всех типов и размеров в обе стороны, рассылка
всем, досылка при 10/25/40% потерь — 24/24 и 27/27, четыре прогона.

### 95. Ключ шифрования применён, а приложение пишет «эфир открыт» — прошивка 4.4.37, Android 4.4.34, iOS 1.0.5

**01.11.2026.** Участник группы задал одинаковое кодовое слово на двух рациях,
нажал «Применить ключ» — фраза ушла из поля, но строка осталась оранжевой
«Эфир открыт», отпечатка не было. Он решил, что ключ не работает.

На стенде повторилось: рация вывела ключ (E500 за 2,9 с) и сразу перестала
отдавать открытый эфир — рация без ключа писала «пакет не расшифрован», — но
ответ KEY_STATE, посланный прямо из обработчика записи BLE после трёх секунд
вывода ключа, до телефона не дошёл. Отпечаток появлялся только после
переподключения. Теряется не каждый раз: повторная попытка на 4.4.36 прошла.

Прошивка: обработчик записи только запоминает фразу, вывод ключа и ответ —
в `loop()`. Android и iOS: через 5 с после «Применить ключ» переспрашивают
состояние ключа (GET_KEY_STATE) — помогает и со старой прошивкой. Десктоп
переспрашивал и раньше.

Стенд: 4.4.37 + старое приложение — отпечаток сразу; 4.4.36 + новое
приложение — отпечаток сразу и повторно через 5 с; сборка iOS проходит.

### 96. Рация по кабелю: USB на компьютере и OTG на Android — прошивка 4.4.38, Android 4.4.36, компьютер 1.2.0

**03–05.11.2026.** Просили в группе: Bluetooth плохо держится на части
телефонов, а с кабелем телефон можно держать в авиарежиме. Протокол тот же,
что по BLE, но в рамках `0xC1 SLIP(данные+CRC16) 0xC0` по USB-порту рядом с
журналом прошивки; пустая рамка раз в 5 с, связь живёт 15 с. PIN на кабеле не
нужен. Пока связь по кабелю жива, плата не объявляет о себе по Bluetooth.

Android — свои драйверы CP2102 (V3) и CDC-ACM (V4) без сторонних библиотек.
Найдено на стенде: служба смотрела на кабель только при запуске — теперь и при
каждом открытии окна; выключение Bluetooth гасило статус при живом кабеле.

Компьютер: открытие порта не трогает DTR/RTS — иначе плата перезагружается.
При выдёргивании V4 во время записи USB-контроллер ноутбука стенда (AMD xHCI
0000:03:00.3) умер целиком вместе с хабом и Bluetooth; поднимается
unbind/bind драйвера xhci_hcd.

Стенд: V3 и V4 по OTG на Huawei — текст в обе стороны, голос с телефона;
рабочие сборки 4.4.38 по USB отвечают версией и настройками.

### 97. Кнопка PTT на ноде и запуск программы для компьютера на старых macOS — прошивка 4.4.39, Android 4.4.37, компьютер 1.2.1

**06–07.11.2026.** В группе просили (Белый Махаон, Twentin Quarantino, Eli
Nomad) кнопку «Говорить» на самой ноде, чтобы телефон на кабеле лежал в
кармане. Кнопка замыкает GPIO47 на GND: вывод есть на гребёнке V3 и V4 и на
плате не занят (у V4 GNSS — 38/39). Нода шлёт телефону 0x3F [1/0], голос пишет
телефон — в общий канал, как экранная «Говорить» без адресата. Встроенная PRG
не годится: удержание 3 с выключает ноду. Android: службе добавлен тип
«микрофон» (с Android 11 без него запись с погасшим экраном запрещена) —
только когда микрофон уже разрешён, иначе Android 14 закроет приложение.
Стенд: команда PTTBTN на V3 → телефон по Bluetooth пишет 4 с → V4 принял 47
пакетов, с погасшим экраном (Android 10) — 49.

Issue #134 (Architeg): программа для компьютера 1.2.0 не запускалась на
Monterey и Ventura — QtGui из PySide6 6.10+ требует macOS 14.4, Codec2 из
Homebrew и numpy 2 на Apple M — версию сборочной машины. Для macOS: PySide6
<6.8, numpy <2, Codec2 из исходников с MACOSX_DEPLOYMENT_TARGET=11.0, шаг
сборки проверяет каждую библиотеку (в сборке 189 файлов Mach-O, все ≤ 11.0).
macos-14 GitHub больше не выдаёт — сборка для Apple M на macos-15.

### 98. Настройки сбрасывались при подключении — прошивка 4.4.40, Android 4.4.38

**08–09.11.2026.** Жалоба из группы (ash.FPV): «Beacon», «Список станций» и
«История файлов» при каждом подключении возвращаются к 5 мин / 60 мин / 30
дней. Три причины: прошивка в SET_SETTINGS не разбирала beacon_interval
(приложение слало с самого начала, нода молча пропускала — функция
beaconSetInterval была, но её никто не вызывал); срок в списке станций и
срок истории файлов нигде не хранились, а экран при открытии сам записывал
значения из разметки — и даже после сохранения в prefs экран успевал
создаться раньше, чем служба их загрузит, и перезаписывал; маяк уходил на
ноду только по «Применить и сохранить». Теперь маяк уходит сразу при выборе,
экран читает сохранённое прямо из prefs.

Стенд: 2 ч и 90 дней переживают перезапуск; «15 мин» → нода отвечает
beacon_interval 900; рабочая 4.4.40 на V4.3 по кабелю — 900 и обратно 300.
USB-контроллер ноутбука стенда завис второй раз (08.11, во время adb install
по кабелю) — поднят unbind/bind.

### 99. Кнопка Bluetooth-гарнитуры как PTT — Android 4.4.39

**10–11.11.2026.** Просил Вячеслав Федоров (кнопка гарнитуры, селфи-кнопка,
тангента Q2L). Сделана кнопка гарнитуры: MediaSession ловит HEADSETHOOK и
PLAY_PAUSE; гарнитура шлёт короткое нажатие, поэтому переключатель (нажал —
передача, ещё раз — конец), предел 10 с прежний, сигнал на старте. На время
передачи — голосовой канал гарнитуры (SCO; Android 12+ setCommunicationDevice,
раньше startBluetoothSco), AudioEngine пишет с preferredInput. Настройка
выключена по умолчанию: пока включена, пауза в музыке с гарнитуры не работает.
Стенд (Android 10, без гарнитуры, нажатие через `media dispatch play-pause`):
V4 принял 68 пакетов, с погасшим экраном — 74. Микрофон гарнитуры не проверен.
Тангенты вроде Q2L — свой протокол у каждой модели, не делали.

### 100. Кнопка гарнитуры не останавливала передачу — Android 4.4.40

**11.11.2026.** Вячеслав Федоров, Redmi AirDots 2: с включённым в гарнитуре
«Аудиоустройством телефона» передача по кнопке начинается, но второе нажатие
её не гасит — выскакивает Gemini, останавливает только предел 10 с. Без
этого пункта и с колонкой с кнопками — всё работает. Причина: для микрофона
гарнитуры включаем SCO, гарнитура уходит в звонковый режим, и кнопка идёт
телефону как вызов помощника (BVRA), а не AVRCP плей/пауза. Теперь по
умолчанию микрофон телефона; «Говорить в микрофон гарнитуры» — отдельная
настройка, выключена.

### 101. Память V3: стеки задач lora и usb — прошивка 4.4.41

**18.11.2026.** Стенд стал ронять проверку «A: память не утекла»: min_heap V3
46 936 байт при пороге 50 000. Утечки нет — минимум одинаков от прогона к
прогону и приходится на передачу файла 20 КБ при подключённом телефоне.
Сравнение на V3 с телефоном (тот же стенд): 4.4.37 — после загрузки 84 132,
минимум 56 816; 4.4.39 и 4.4.40 — 74 252 и 46 936. Разница 9 880 байт ровно
от задачи `usb` (4.4.38, связь по кабелю): её стек 8 КБ живёт всегда, даже
без кабеля. Отсюда и потолок файла на V3: прошивка берёт файл, только если
после буфера останется 30 КБ, — было ~54 КБ, стало ~44 КБ (в документации 100 КБ).

Стек `lora` 16 → 8 КБ (по стенду занято ~3 КБ, codec2 на ноде не вызывается),
`usb` 8 → 6 КБ (по кабелю идёт тот же обработчик команд, что по Bluetooth, где
ему хватает 5 КБ стека NimBLE). В `INFO_TASKS` добавлено поле `usb=` — запас.

**Стенд** (V3 + V4.3, телефон на V3): V3 после загрузки 85 260, минимум за
прогон 57 944 — проверка памяти проходит; V4.3 116 092. Запас стека: lora
5 208 из 8 192, usb 5 244 из 6 144 (кабельную связь стенд не гоняет), паник и
перезагрузок нет. 68/71: «голосовое B→всем», «без дублей» и «файл под встречным
трафиком» падают в первом прогоне сразу после прошивки B и проходят при повторе
(28/28) — так же и на неизменённой 4.4.40, к стекам не относится, не разобрано.

**Выпуск 4.4.41.** Приложение остаётся 4.4.40. Прошивки собраны на ноутбуке
стенда (pioarduino 55.03.311, Arduino 3.3.7 / IDF 5.5.0 — та же платформа, что
у прошлых выпусков; размеры файлов совпадают с 4.4.40 до сотен байт). На
dev-VPS `platform = …/stable` разрешилась в 55.03.312 (Arduino 3.3.12 / IDF
5.5.5), и прошивка там выходит на 37 КБ меньше — для выпуска её не брали,
платформу в platformio.ini стоит закрепить отдельно. Выпускные V3 и V4.3 на
стенде: V3 загрузилась, телефон подключился и видит «Прошивка рации: 4.4.41».
В руководстве и README потолок файла теперь по платам: V3 ~55 КБ, V4 ~85 КБ.

### 102. Разработка с VPS: стенд по сети, закреплённая платформа

**18.11.2026.** Проект ведётся на dev-VPS, ноутбук только держит железо: две
платы и телефон. Порты плат приходят на VPS через ssh-туннель по RFC2217
(`esp_rfc2217_server` на ноутбуке, только 127.0.0.1), adb-сервер телефона —
тем же туннелем. Стенд принимает адреса `rfc2217://` (`MESHTRX_BENCH_PORTS`,
`serial_for_url`); для сетевого порта DTR/RTS опускаются до открытия — с
поднятыми RTS V3 висит в сбросе. Прошивать по RFC2217 при ~100 мс до ноутбука
не вышло: esptool не меняет скорость, V4.3 без VID/PID не уходит в загрузчик —
готовый .bin прошивается esptool'ом на самом ноутбуке. APK собирается на VPS
(SDK, NDK 26.1, JDK 21) и ставится на телефон стенда.

Платформа закреплена: `stable` на VPS разрешилась в 55.03.312 (Arduino 3.3.12 /
IDF 5.5.5), прошивка выходила на 37 КБ меньше выпусков. Выпуски собраны на
55.03.37 с Arduino 3.3.7 / IDF 5.5.0; PlatformIO при смене платформы не меняет
уже скачанный фреймворк, поэтому он указан явно в `platform_packages`. Сборка
на VPS теперь того же размера, что 4.4.41, до байта (разница в 70 байтах — время
сборки и хэш ELF).

**Стенд с VPS:** 69/71, память V3 57 944, перезагрузок нет. «Файл под встречным
трафиком» — прежний провал первого прогона после прошивки. «Broadcast доставлен»
19/20 дважды подряд — и при чтении обеих плат прямо на ноутбуке тоже 19/20:
V4.3 теряет строки в выводе USB (целые строки пропадают, бывают склейки
`len=7EVT TEXT_STORED`), когда событий много подряд. Пакеты при этом приняты —
это вывод, а не эфир. Не разобрано; стоит проверить, не задевает ли это связь
по кабелю с телефоном на V4.3 — она идёт тем же USB.

### 103. V4: потери в USB — драйвер HWCDC Arduino 3.3.7, V4 переведены на 3.3.12

**18.11.2026.** Разобраны потери строк V4.3 из записи 102. Виноват не стенд и
не эфир, а драйвер встроенного USB ESP32-S3 (HWCDC) в Arduino 3.3.7: когда в
порт пишут с ядра 0, а прерывание USB обслуживается на ядре 1, часть байтов
теряется посреди строки. `Serial.write` при этом возвращает полный размер —
снаружи ошибку не видно. Ядро 0 — это задача радио, она и печатает принятые
пакеты, и отдаёт кадры в кабельную связь (`usbLinkSend`).

Проверка временной командой консоли (пачка из 200 строк, чтение прямо на
ноутбуке, 3.3.7): с ядра 1 — 200/200, две задачи на ядре 1 — 200/200, с ядра 0 —
134–145, ядро 0 + ядро 1 — 158–178; паузы 2–10 мс между строками почти убирают
потери. На 3.3.12 все варианты — 200/200. Кабельная связь (A шлёт `TX AUDIO 100
80`, кадры B разбираются на хосте): на 3.3.7 — 96, 99 и 100 голосовых кадров из
100, на 3.3.12 — 300/300. Битых CRC нет: кадры пропадают целиком, то есть
телефон или компьютер на кабеле с V4 молча теряли часть голоса и сообщений.

В апстриме исправлено в 3.3.9 — arduino-esp32 #12606 «fix(hwcdc): fix glitches
in writing»; по описанию там же устранено вечное зависание передачи в USB.

Касается только плат с `ARDUINO_USB_CDC_ON_BOOT=1` — V4 (4.2 и 4.3). V3 говорит
через CP2102, у него обычный UART. Переводить всех на 3.3.12 дорого: фреймворк
забирает ~7,4 КБ RAM, у V3 свободно стало 77 832 вместо 85 260, минимум 50 540
вместо 57 944 (порог стенда 50 000) — предел файла вернулся бы к ~48 КБ, а
4.4.41 только что поднял его до ~55 КБ. Поэтому в `platformio.ini` у V4 своя
платформа: `platform_v4` = 55.03.312 + Arduino 3.3.12 / IDF 5.5.5, все V3 — по-
прежнему 55.03.37 + 3.3.7. У V4 есть PSRAM, минимум кучи 108 616 — запас большой.

**Проверка после перевода** (V3 — dev на 3.3.7, V4.3 — dev на 3.3.12, стенд с
VPS): 71/71, «broadcast доставлен» прошёл; V3 heap 85 616, min_heap 57 944 — как
у 4.4.41; V4.3 min_heap 108 632. Кабельная связь — 100/100 голосовых кадров в
каждом прогоне, битых CRC нет. Выпускная сборка V3 совпадает с 4.4.41 по размеру
(1 400 384). PlatformIO держит один экземпляр фреймворка, поэтому при чередовании
сборок V3 и V4 он каждый раз переустанавливается — медленно, но верно.

### 104. Предел тока усилителя SX1262: 60 → 140 мА — прошивка 4.4.42

**19.11.2026.** Пользователь V3 (suso) написал в группе: при одинаковых 20 дБм,
частоте, BW 250, SF7, CR 4/5 Meshtastic мощнее «более чем в 5 раз». Причина у
нас: RadioLib 6.6 в `begin()` ставит предел тока усилителя (OCP) 60 мА, а мы его
не меняли. На 20–22 дБм SX1262 берёт больше 100 мА, при 60 мА срабатывает
защита, и мощность выходит примерно на 7 дБ ниже заданной — это и есть «в 5 раз».
Meshtastic ставит 140 мА. Теперь и мы: `setCurrentLimit(LORA_CURRENT_LIMIT_MA)`
сразу после `begin()`; `setOutputPower()` значение сохраняет (читает регистр OCP
и пишет обратно). Касается всех плат; у V4 SX1262 раскачивает внешний усилитель,
там потеря, видимо, меньше.

Стенд: `RADIO` теперь отдаёт `ocp=`, добавлена проверка «предел тока усилителя
140 мА» для обеих плат — 140/140. Прогон 72/73: «broadcast доставлен» 19/20, но
это эфир, а не USB: MSG-002 ушёл с A ровно когда B передавал свой маяк (полудуплекс).
Мощность на стенде не измерить — платы рядом и работают на −9 дБм, где предел тока
ни на что не влияет; подтверждение — у пользователя с прибором.

**Выпуск 4.4.42** (19.11.2026, приложение остаётся 4.4.40): записи 103 и 104.
V3 и V3 433 собраны на 3.3.7 (1 400 480 / 1 400 496), V4 и V4.3 — на 3.3.12
(обе по 1 360 000 — совпадение выравнивания, образы разные). Обе выпускные
прошивки поставлены на стенд и загрузились. Прошивается только приложение с
0x10000: загрузчик от IDF 5.5.0 на месте, и плата B на новом приложении работает
— на стенде было так же. Потолок файла на V4 теперь ~78 КБ вместо ~85 (свободно
108 936 после загрузки против ~116 000): руководство поправлено, V3 — прежние ~55 КБ.

### 105. Проверка дальности и качество голоса на приёме — прошивка 4.4.43

Пункты 1 и 2 плана «удобство и популяризация» (docs/ROADMAP.md, 13.12.2026).
Повод — группа: дальность меряют на глаз, а человек решил, что голос через
ретранслятор не проходит вовсе, хотя проходит половина, как и должно.

**Проверка дальности.** Новые пакеты 0xF0 (запрос, 8 байт) и 0xF1 (ответ,
11 байт), модуль `range_test.cpp`. Нода, которой адресован запрос, отвечает
сама, без телефона; отвечает и ретранслятор (у него своя петля приёма, ответ
вставлен до разбора на пересылку). Ответ несёт уровень, с которым услышан
запрос, уровень самого ответа меряет спрашивающий — видны обе стороны линии.
Ретрансляторы эти пакеты не повторяют: меряется прямая линия. Запрос идёт с
длинной преамбулой (`loraSendWake`) — нода без телефона в duty cycle иначе
отвечала бы через раз. BLE: 0x40 RANGE_PING [dest0, dest1, seq], 0x41
RANGE_RESULT. Приложение: `RangeTest` в службе (раз в 4 с, тайм-аут 3 с,
до 2000 проб, выгрузка CSV), вкладка «Дальность» на экране карты, точки
зелёные/красные. На OLED проверяемой ноды — `PING <id> #seq` и уровень.

**Качество голоса.** BLE AUDIO_RX 36 → 41 байт: за голосом seq, ttl, RSSI
(2 байта) и SNR пакета. Android, настольный клиент и iOS читали `>= 36` и
хвост не замечают. `RxQualityTracker` считает по сквозным номерам, сколько
пакетов фразы дошло, путь (TTL < 2 у большинства — через ретранслятор) и
средний уровень; под абонентом строка «дошло N% (x из y) · путь» и подсказка.
Флаг начала фразы несут два пакета подряд (будящий и первый голосовой) — их
не считаем началом новой фразы; хвост закрытой фразы от ретранслятора
(пришёл позже прямого) отсекается 3 с.

Попутно: один и тот же голосовой пакет, принятый напрямую и через
ретранслятор, приложение проигрывало дважды — голос растягивался. Теперь
повтор по номеру отбрасывается (при прошивке 4.4.43+).

Стенд: блок [5a] — 10/10 ответов, обе стороны (туда −23 / обратно −39 дБм),
на чужой адрес тишина; в [13] ретранслятор отвечает на проверку. Прогон
77/77. В поле ещё не проверялось.

**Выпуск 4.4.43** (13.12.2026, приложение и прошивка — обе 4.4.43, versionCode 86):
запись 105. V3 и V3 433 на 3.3.7 (по 1 401 360), V4 и V4.3 на 3.3.12 (по 1 360 848).
APK для сайта и для RuStore подписаны прежним ключом (b7c5983e…). Выпускные
прошивки поставлены на стенд: обе загрузились, A сразу приняла телефон по BLE и
слышит маяки B. Проверка дальности и строка качества требуют 4.4.43 на обеих
сторонах; со старой прошивкой приложение пишет об этом на вкладке «Дальность».

### 106. Карта сети на сайте: служба точек, админка, страница — шаг 1

Пункт 5 плана. Решения пользователя: точное место (только с согласия
владельца), только ретрансляторы, сайт остаётся статическим, координаты
принимаются напрямую сервером — без Telegram.

Служба `server/coverage/coverage_server.py` на сервере сайта (systemd
`meshtrx-coverage`, пользователь `meshtrx-coverage`, 127.0.0.1:8787, ~19 МБ,
ProtectSystem=strict). Данные — `/var/lib/meshtrx-coverage/state.json` (600),
публичный `/var/lib/meshtrx-coverage/public/coverage.json` nginx отдаёт как
`/coverage.json` на обоих доменах; выкладка сайта его не трогает.

Заявки `/api/coverage/submit` — ECDSA P-256/SHA-256 над строкой
`meshtrx-coverage-v1\nkind\nnode_id\nlat(.6f)\nlon(.6f)\nheight\nname\nplace\nts\nnonce`,
ключ SPKI DER в base64. Первая заявка ключа → очередь; после одобрения ключ
привязан к точке и обновляет её сам (`kind=point`) или отмечается живым
(`kind=alive`). ts строго растёт (повтор → 409), допуск часов 15 мин, 20
заявок в час с адреса. Админка `/admin/coverage/` + `/api/coverage/admin/*`
под паролем nginx; служба дополнительно сверяет заголовок X-Coverage-Admin
(секрет в /etc/meshtrx-coverage/env и в snippets/meshtrx-coverage.conf).
Пароль — /root/.config/meshtrx/coverage-admin.txt на сервере сайта.

Проверено: локально — подпись, подмена координат, повтор, одобрение,
обновление владельцем, `alive`, ключей нет в публичном файле; на сервере —
401 без пароля, 403 в обход nginx, точка из админки появляется в
/coverage.json и удаляется. Порт 80 по-прежнему уводит на HTTPS — для шага 3
(ретранслятор по HTTP) понадобится исключение для /api/coverage/submit.
Политика конфиденциальности дополнена разделом о карте сети.

### 107. Карта сети, шаг 2: кнопка «Добавить на карту сети» в приложении

Настройки → Ретранслятор → «Добавить на карту сети» (`ui/CoverageDialog.kt`,
`CoverageSubmit.kt`). Нода — услышанные ретрансляторы первыми, затем
подключённая (ID только из BLE-имени `MeshTRX-XXXX`; по кабелю там имя платы),
или «без ноды». Место — GPS телефона, обязательна галочка согласия. Введённое
запоминается (prefs `coverage`) для повторной заявки.

Подпись: ключ P-256 в AndroidKeyStore (алиас `meshtrx_coverage`, не
извлекается), `SHA256withECDSA` (DER), открытый ключ — X.509 SPKI. Координаты
уходят строками `%.6f` (Locale.US), чтобы подписанная строка совпадала с
серверной `canonical()` байт в байт.

Проверено на Huawei ART-L29N с боевым сервером: первая заявка → очередь,
одобрение в админке, повторная заявка с телефона → «Точка на карте
обновлена» (высота 12 → 15) без одобрения; тестовая точка удалена. Текст
«как добавить» на сайте и руководство (RU/EN) обновлены под 4.4.44 —
сайт выкладывать вместе с выпуском приложения.

### Выпуск 4.4.44 (2026-12-14)

Только приложение (versionCode 87), прошивка остаётся 4.4.43: кнопка
«Добавить на карту сети» (запись 107), в настройках «прошивка ноды» вместо
«прошивка рации». Подпись APK прежняя (b7c5983e…).

### 108. Карта сети: письмо о новой заявке

Новая заявка из приложения (в очередь) — письмо владельцу проекта с его ящика
mail.ru самому себе, как в obd-app/scout: название, нода, место, высота,
координаты со ссылкой на OSM и ссылка на админку. Отправка в отдельном потоке
(заявка не ждёт почту, сбой почты её не ломает), не больше 30 писем в сутки.
Ящик и пароль приложения — `/etc/meshtrx-coverage/mail.json` на сервере сайта
(640 root:meshtrx-coverage), install.sh копирует его один раз из
`~/.config/chekavto/scout/mail.json` без поля `via`. Обновления одобренной
точки владельцем и «жив» писем не шлют. Проверено: тестовая заявка → в журнале
«письмо … отправлено», заявка отклонена.

### 109. Карта сети, шаг 3: ретранслятор сам сообщает «жив», цвет точки

Прошивка 4.4.44, `firmware/src/coverage_ping.{h,cpp}`: в режиме ретранслятора
задача `covping` (стек 10 КБ) раз в 15 минут (первый — через минуту после
старта, без сети — повтор через минуту) шлёт `kind=alive` на
`https://meshtrx.ru/api/coverage/submit`. Ключ P-256 создаётся в ноде при
первом запуске (mbedtls 3.6, NVS `coverage/priv`), SPKI = фиксированный
префикс + 04‖X‖Y; подпись DER над canonical() с пустыми координатами/
названием/местом; время — NTP (`pool.ntp.org`). HTTPS с `setInsecure()` —
подлинность держит подпись, сертификат в прошивке однажды бы протух. Порт 80
не трогали (там certbot-редирект на уровне server). На странице ретранслятора
по Wi-Fi — ответ сайта и отпечаток ключа. Консоль стенда: `COVSIGN <ts>
<nonce>` (подпись без сети; строка длиннее буфера evt — пишется напрямую),
`WIFI <ssid> <pass>|FORGET` (пароль в ответ не пишется). Flash V3 1.40 → 1.56 МБ.

Сервер: `repeaters` в state (отпечаток → node_id, first/last_seen, fw,
point_id). Первый «жив» привязывается к точке с тем же node_id, у которой
ретранслятора ещё нет; ключ ретранслятора только отмечает точку живой, менять
её не может. Чужой ключ с тем же ID не перехватывает точку (202). Точка,
добавленная/одобренная позже, сразу подхватывает уже известный ретранслятор.
Админка: список ретрансляторов, привязать к точке, отвязать, забыть.
`last_seen` теперь только от ретранслятора (раньше — и от заявки из
приложения). Лимит «жив» отдельный: 60/ч с адреса.

Карта: цвет — зелёный (сигнал ≤ 1 ч), жёлтый (≤ 24 ч), красный (дольше),
серый (не шлёт); в окне и списке — «Добавлен», «Последний сигнал: N мин/ч/дн
назад»; легенда под картой.

Проверено: подпись с платы A (3 из 3) проходит `verify()` сервера, подмена
ts отвергается; плата B в режиме ретранслятора через Wi-Fi ноутбука —
«сервер ждёт точку» (202) → точка с node C4C8 в админке → привязалась сразу →
после перезагрузки «на карте отмечен» (200), last_seen на сайте обновился.
Стенд 73/75 (broadcast 19/20 — известный сбой; «ретранслятор выключается» —
потеря USB-консоли V4.3 после перезагрузки, повтор блока 4/4 OK). Тестовые
точка и ретранслятор удалены, Wi-Fi с платы B стёрт, B в обычном режиме.

**Выпуск прошивки 4.4.44** (14.12.2026, приложение тоже 4.4.44): запись 109 —
сигнал «жив» ретранслятора для карты сети. Собрано на dev-VPS по закреплённым
платформам: V3 1 544 160, V3 433 1 544 192, V4 1 505 968, V4.3 1 505 984 байт
(+~143 КБ к 4.4.43 — HTTPS-клиент). В выпускных сборках нет команд стенда
(COVSIGN, WIFI). На стенде: B (V4.3) загрузилась, LoRa/FEM/BLE/маяк в норме;
A (V3) приняла телефон по BLE, приложение видит прошивку 4.4.44.

### 110. Мастер первого запуска — Android, следующий выпуск

Раньше на новом телефоне приложение сразу просило все разрешения без
объяснений и открывало экран PTT, с которого к подключению ничто не вело:
поиск — в настройках. Выключенный Bluetooth, пустой поиск и неверный PIN
выглядели одинаково — ничего не происходило (служба писала причину в
`statusMessage`, которого ни один экран не показывает).

`SetupActivity`: прошивка → разрешения → поиск → PIN → позывной → проверка
связи (пакет RANGE_PING, телефон у второй ноды не нужен). Открывается из
Splash, если нет `setup_done`, сохранённой ноды и позывного, — у обновившихся
не появится; повторно — кнопкой в настройках. Язык первого запуска — от
телефона (был всегда русский).

Служба: `ServiceState.connectIssue` (нет разрешения / Bluetooth выключен / не
нашлась / неверный PIN), конец пустого поиска возвращает «отключено»,
`reconnectForPin()` — повтор PIN без нового поиска. Те же причины теперь
показывает и главный экран; его окна переведены на английский.

**Версия прошивки терялась после первого PIN.** Нода шлёт её сама через 1,5 с
после соединения, приложение стирало её в `onConnected` (после ввода PIN), а на
запрос приходила только сетка частот. Итог: проверка дальности на карте до
переподключения писала «обновите ноду». Теперь версия стирается в начале
соединения. Причина на стороне ноды — `notify()` без аргументов в
`bleSendNotify`: библиотека лишь помечает значение изменённым
(`ble_gatts_chr_updated`), и второй пакет подряд затирает первый; отказ при
этом не возвращается. Исправляется в прошивке отдельно.

Проверено на телефоне (Huawei, Android 10) с нодами стенда A и B: язык,
прошивка, отказ в разрешении и возврат из настроек, выключенный Bluetooth (и в
мастере, и окном на главном экране), выбор из двух нод, неверный PIN и повтор
без нового поиска, верный PIN, фильтр позывного (кавычка выброшена, 8 байт),
проверка связи — ответ (туда −24, обратно −13 dBm) и молчание второй ноды с
повтором, «нода не ответила» при подключении, вход из настроек при уже
подключённой ноде, повторный запуск без мастера. Экран «нода не нашлась» на
железе не показан: вторую ноду (V4.3) не выключить без esptool, а он роняет
USB-контроллер ноутбука.

### 111. Прошивка: пакеты к телефону подряд и падение при перерисовке экрана

**Второй пакет подряд затирал первый.** `bleSendNotify` вызывал `notify()`
без данных: NimBLE лишь помечает значение изменённым
(`ble_gatts_chr_updated`) и шлёт его позже, так что следующий `setValue`
успевал подменить содержимое. Отказ при этом не возвращался никогда — счётчик
`notify_fail` молчал. Заметно было на запросе версии: нода отвечает версией и
сразу сеткой частот, до телефона доходила только сетка (запись 110). Теперь
данные идут в сам `notify(data, len)`. На телефоне после прошивки на один запрос
приходят оба ответа (с разницей в 1 мс).

**Нода падала, когда экран рисовали две задачи разом.** На стенде B
перезагрузилась при приёме текста: `assert xTaskPriorityDisinherit` из
`TwoWire::endTransmission` ← `oledShowMain` в BLE-задаче, пока приём по LoRa
выводил своё. У u8g2 и общего буфера кадра защиты не было, транзакции I2C двух
задач перепутывались, и мьютекс шины отпускала не та задача. Ошибка старая, была
и в 4.4.44. Все функции `oled_display.cpp` теперь под одним рекурсивным
мьютексом.

### Выпуск 4.4.45 (2026-12-26)

Приложение (versionCode 88) — мастер первого запуска (запись 110). Прошивка —
пакеты к телефону подряд и падение при перерисовке экрана (запись 111). Стенд
на dev-сборке с обоими исправлениями: 77/77.

### 112. Прошивальщик: копия платы и возврат на Meshtastic / MeshCore

Пункт 8 плана: попробовать MeshTRX без риска остаться без привычной прошивки.
Сделано копией всей памяти, а не чужими сборками на сайте: копия возвращает и
прошивку, и каналы с ключами, и её не надо обновлять за чужими выпусками.

- «Прошить MeshTRX» → галочка «Сначала сохранить копию платы»: память
  читается целиком (8 МБ у V3, 16 у V4) и сохраняется файлом
  `heltec-<плата>-backup-<время>.bin`, потом прошивка в той же сессии.
  Копия без загрузчика в начале (0xE9) — признак сбоя, прошивка тогда не
  начинается.
- «Вернуть прежнюю прошивку» → выбрать файл копии, он пишется с адреса 0 как
  есть; размер обязан совпасть с памятью платы. Нет копии — ссылки на
  flasher.meshtastic.org и meshcore.io/flasher.

**esptool-js 0.5.7 → 0.8.0.** В 0.5.7 каждое чтение порта ставило
`reader.read()` наперегонки с таймаутом; проигравший `read()` оставался
висеть и потом съедал следующий кусок данных — пропадало начало пакета
(«Invalid head of packet»). Чаще всего после попыток синхронизации, то есть
и при обычной прошивке. В 0.8.0 один фоновый цикл чтения. Данные для записи
теперь `Uint8Array` — двоичная строка (`toBinaryString`) больше не нужна;
размер памяти — `detectFlashSize()`.

Читаем кусками по 256 КБ: `readFlash` склеивает пакеты копированием
накопленного, одним вызовом на 16 МБ это квадратичное время.

Проверено на ноде A (V3, CP2102) тем же кодом сайта в Node с прослойкой Web
Serial поверх node-serialport (смена скорости — на месте, без переоткрытия
порта): копия 8 МБ + прошивка 4.4.45 — 226 с; копия совпала с эталоном
esptool `read-flash` во всех разделах, кроме одного блока NVS (нода между
снятиями перезагрузилась); возврат из копии — 59 с, память после него совпала
с копией байт в байт; нода загрузилась с прежней прошивкой, позывным R7KIQ,
мощностью и PIN. Не проверено: настоящий Chrome (переоткрытие порта при смене
скорости) и V4 со встроенным USB.

## Спецификация

- `MESHTRX_SPEC.md` v2.0 — полная техническая спецификация
- `MESHTRX_DESIGN_SPEC.md` — дизайн UI/UX (тёмная тактическая тема)
- `MESHTRX_DESIGN_SPEC.md` — дизайн UI/UX (тёмная тактическая тема)

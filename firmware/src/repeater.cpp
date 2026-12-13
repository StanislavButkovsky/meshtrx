#include "repeater.h"
#include "lora_radio.h"
#include "oled_display.h"
#include "beacon.h"
#include "packet.h"
#include "crypto.h"
#include "debug.h"
#include "range_test.h"
#include <esp_mac.h>
#include <Arduino.h>
#include <Preferences.h>

static RepeaterNode nodes[REPEATER_NODES_MAX];
static uint8_t nodeCount = 0;

// Запомнить станцию по её маяку. Позывной и координаты обновляем каждый раз:
// человек мог переименоваться или уехать, и показывать первое, что услышали,
// было бы хуже, чем не показывать ничего.
static void noteNode(const LoRaBeaconPacket* b, int16_t rssi, int8_t snr) {
  int slot = -1;
  for (uint8_t i = 0; i < nodeCount; i++) {
    if (memcmp(nodes[i].id, b->device_id, 4) == 0) { slot = i; break; }
  }
  if (slot < 0) {
    if (nodeCount < REPEATER_NODES_MAX) {
      slot = nodeCount++;
    } else {
      // Список полон — вытесняем ту, о которой дольше всего не слышали
      uint32_t oldest = nodes[0].last_seen_ms;
      slot = 0;
      for (uint8_t i = 1; i < nodeCount; i++) {
        if (nodes[i].last_seen_ms < oldest) { oldest = nodes[i].last_seen_ms; slot = i; }
      }
      nodes[slot].beacons = 0;
    }
    memcpy(nodes[slot].id, b->device_id, 4);
  }
  RepeaterNode& n = nodes[slot];
  memcpy(n.call_sign, b->call_sign, 8);
  n.call_sign[8] = 0;
  n.has_gps = (b->flags & BEACON_FLAG_GPS_VALID) != 0;
  if (n.has_gps) { n.lat_e7 = b->lat_e7; n.lon_e7 = b->lon_e7; n.altitude_m = b->altitude_m; }
  n.battery = b->battery;
  n.rssi = rssi;
  n.snr = snr;
  n.last_seen_ms = millis();
  n.beacons++;
}

uint8_t repeaterGetNodes(const RepeaterNode** out) {
  *out = nodes;
  return nodeCount;
}

static DedupEntry dedupCache[DEDUP_CACHE_SIZE];
static uint8_t dedupHead = 0;
static RepeaterStats stats;
static bool repeaterMode = false;

// Последний пакет для OLED
static int16_t lastRssi = 0;
static int8_t lastSnr = 0;
static uint8_t lastTtlFrom = 0;
static uint8_t lastTtlTo = 0;
static char lastPktType[4] = "---";

static bool dedupCheck(const uint8_t* sender, uint8_t seq, uint8_t type) {
  uint32_t now = millis();
  uint32_t lifetime = (type == PKT_TYPE_AUDIO) ? DEDUP_AUDIO_MS : DEDUP_LIFETIME_MS;
  for (int i = 0; i < DEDUP_CACHE_SIZE; i++) {
    DedupEntry& e = dedupCache[i];
    if (e.timestamp == 0) continue;
    if ((now - e.timestamp) > lifetime) continue;
    if (e.sender[0] == sender[0] && e.sender[1] == sender[1] &&
        e.seq == seq && e.type == type) {
      return true;  // дубль
    }
  }
  return false;
}

static void dedupAdd(const uint8_t* sender, uint8_t seq, uint8_t type) {
  DedupEntry& e = dedupCache[dedupHead];
  e.sender[0] = sender[0];
  e.sender[1] = sender[1];
  e.seq = seq;
  e.type = type;
  e.timestamp = millis();
  dedupHead = (dedupHead + 1) % DEDUP_CACHE_SIZE;
}

// Смена канала по команде из эфира. Окно ожидания у ретранслятора длиннее,
// чем у рации: он сам молчит, а штатный маяк ноды подаёт раз в пять минут —
// за две минуты «тишина» означала бы всего лишь, что никто не говорил.
#define REPEATER_PROBE_MS 600000
static uint32_t chgAt = 0;
static uint32_t chgProbeUntil = 0;
static uint8_t  chgFrom = 0;
static uint8_t  chgTo = 0;
static bool     chgHeard = false;
// Команду разослал сам (человек нажал «Set all» на его странице) — тогда
// возврата быть не должно: это осознанное решение, а не догадка по эфиру.
static bool     chgSelf = false;
static uint8_t  chgSeq = 0;
// Свой номер канала main.cpp держит отдельно от радиомодуля, и по нему
// отвечают INFO и телефон: не обновить его — и снаружи кажется, что
// ретранслятор остался на старом канале.
extern uint8_t currentChannel;

static const char* pktTypeName(uint8_t type) {
  switch (type) {
    case PKT_TYPE_AUDIO:      return "AUD";
    case PKT_TYPE_TEXT:       return "TXT";
    case PKT_TYPE_FILE_START: return "FIL";
    case PKT_TYPE_FILE_CHUNK: return "FIL";
    case PKT_TYPE_FILE_END:   return "FIL";
    case PKT_TYPE_BEACON:     return "BCN";
    case PKT_TYPE_CHANNEL_SET: return "CHS";
    case PKT_TYPE_CALL_ALL:
    case PKT_TYPE_CALL_PRIVATE:
    case PKT_TYPE_CALL_GROUP:
    case PKT_TYPE_CALL_EMERGENCY:
    case PKT_TYPE_CALL_ACCEPT:
    case PKT_TYPE_CALL_REJECT:
    case PKT_TYPE_CALL_CANCEL:return "CLL";
    default:                  return "???";
  }
}

static void updateStats(uint8_t type) {
  stats.fwd_count++;
  switch (type) {
    case PKT_TYPE_AUDIO:      stats.audio_fwd++; break;
    case PKT_TYPE_TEXT:       stats.text_fwd++; break;
    case PKT_TYPE_FILE_START:
    case PKT_TYPE_FILE_CHUNK:
    case PKT_TYPE_FILE_END:   stats.file_fwd++; break;
    case PKT_TYPE_BEACON:     stats.beacon_fwd++; break;
  }
}

// Перевести всю сеть на другой канал. Ретранслятор — самая заметная точка
// сети: до него дотягиваются все, поэтому команду отсюда услышат те, кто
// друг друга напрямую не слышит.
// Запланирован ли переход и сколько секунд осталось. Страница молчала о том,
// что команда принята, показывая прежний канал ещё десять секунд, — со стороны
// это выглядело как «кнопка не сработала».
bool repeaterPendingSwitch(uint8_t* to, uint32_t* secLeft) {
  if (!chgAt) return false;
  uint32_t now = millis();
  if (to) *to = chgTo;
  if (secLeft) *secLeft = chgAt > now ? (chgAt - now + 999) / 1000 : 0;
  return true;
}

void repeaterBroadcastChannel(uint8_t newChannel, uint8_t delaySec) {
  if (newChannel >= NUM_CHANNELS) return;
  bool alreadyHere = (newChannel == loraGetChannel());
  uint8_t mac[6];
  esp_read_mac(mac, ESP_MAC_WIFI_STA);

  LoRaChannelSetPacket pkt;
  memset(&pkt, 0, sizeof(pkt));
  pkt.type = PKT_TYPE_CHANNEL_SET;
  pkt.channel = loraGetChannel();
  pkt.ttl = TTL_DEFAULT;
  pkt.sender[0] = mac[4];
  pkt.sender[1] = mac[5];
  pkt.seq = ++chgSeq;
  pkt.new_channel = newChannel;
  pkt.delay_sec = delaySec;
  // Трижды: одиночный пакет в полудуплексе легко пропадает, а цена пропажи —
  // рация, оставшаяся на прежнем канале в одиночестве.
  // Длинная преамбула: рация без телефона слушает эфир урывками и просыпается
  // только на неё — с обычной команду слышали лишь те, кто в разговоре.
  for (uint8_t i = 0; i < 3; i++) {
    loraSendWake((uint8_t*)&pkt, sizeof(pkt));
    vTaskDelay(pdMS_TO_TICKS(120 + (esp_random() % 120)));
  }
  loraStartReceive();

  if (!alreadyHere) {
    chgFrom = loraGetChannel();
    chgTo = newChannel;
    chgAt = millis() + (uint32_t)delaySec * 1000;
    chgSelf = true;
  }
}

void repeaterInit() {
  memset(dedupCache, 0, sizeof(dedupCache));
  memset(nodes, 0, sizeof(nodes));
  nodeCount = 0;
  memset(&stats, 0, sizeof(stats));
  stats.min_rssi = 0;
  stats.max_rssi = -150;

  Preferences prefs;
  prefs.begin("repeater", true);
  repeaterMode = prefs.getBool("mode", false);
  prefs.end();

  Serial.printf("[Repeater] Mode: %s\n", repeaterMode ? "ON" : "OFF");
}

void repeaterSetEnabled(bool enabled) {
  repeaterMode = enabled;
  Preferences prefs;
  prefs.begin("repeater", false);
  prefs.putBool("mode", enabled);
  prefs.end();
}

bool repeaterIsEnabled() {
  return repeaterMode;
}

void repeaterResetStats() {
  memset(&stats, 0, sizeof(stats));
  stats.min_rssi = 0;
  stats.max_rssi = -150;
  Serial.println("[Repeater] Stats cleared");
}

RepeaterStats repeaterGetStats() {
  return stats;
}

void repeaterTask(void* param) {
  Serial.println("[Repeater] Task started");
  loraStartReceive();

  uint8_t rxBuf[222];

  while (true) {
    // Отложенный переход на другой канал по команде из эфира
    if (chgAt && millis() >= chgAt) {
      chgAt = 0;
      loraSetChannel(chgTo);
      currentChannel = chgTo;
      Preferences prefs;
      prefs.begin("settings", false);
      prefs.putUChar("channel", chgTo);
      prefs.end();
      chgProbeUntil = chgSelf ? 0 : millis() + REPEATER_PROBE_MS;
      chgHeard = false;
      loraStartReceive();
      // Отметиться на новом канале: ретранслятор молчалив, и рация, ушедшая
      // сюда же, без его маяка решит, что осталась одна, и уйдёт обратно.
      beaconSendNow();
      loraStartReceive();
      LOG_F("[Repeater] канал %u -> %u%s\n", chgFrom, chgTo,
            chgSelf ? " (своя команда, возврата не будет)" : "");
    }
    // Никого не слышно на новом канале — вернуться, иначе ретранслятор
    // останется висеть там, куда за ним никто не пришёл.
    if (chgProbeUntil && millis() > chgProbeUntil) {
      chgProbeUntil = 0;
      if (!chgHeard) {
        loraSetChannel(chgFrom);
        currentChannel = chgFrom;
        Preferences prefs;
        prefs.begin("settings", false);
        prefs.putUChar("channel", chgFrom);
        prefs.end();
        loraStartReceive();
        LOG_F("[Repeater] на %u тихо — вернулся на %u\n", chgTo, chgFrom);
      }
    }

    if (!loraRxFlag) {
      vTaskDelay(pdMS_TO_TICKS(1));
      continue;
    }
    loraRxFlag = false;

    int len = radio.getPacketLength();
    if (len <= 0 || len > (int)sizeof(rxBuf)) {
      stats.drop_count++;
      loraStartReceive();
      continue;
    }

    int state = radio.readData(rxBuf, len);
    if (state != RADIOLIB_ERR_NONE) {
      stats.drop_count++;
      loraStartReceive();
      continue;
    }

    int16_t rssi = loraGetRSSI();
    int8_t snr = loraGetSNR();
    chgHeard = true; // кто-то в эфире есть — на новом канале не одни

    // Обновить RSSI min/max
    if (rssi < stats.min_rssi) stats.min_rssi = rssi;
    if (rssi > stats.max_rssi) stats.max_rssi = rssi;

    lastRssi = rssi;
    lastSnr = snr;

    uint8_t pktType = rxBuf[0];

    // Проверка дальности: на запрос, адресованный ретранслятору, он отвечает
    // сам — чаще всего меряют именно линию до него. Дальше такие пакеты не
    // идут: проверяется прямая линия, а не цепочка.
    if (pktType == PKT_TYPE_RANGE_PING || pktType == PKT_TYPE_RANGE_PONG) {
      if (pktType == PKT_TYPE_RANGE_PING) rangeAnswerPing(rxBuf, len, rssi, snr);
      loraStartReceive();
      continue;
    }

    // Не ретранслировать FILE_ACK и неизвестные типы
    if (pktType == PKT_TYPE_FILE_ACK) {
      loraStartReceive();
      continue;
    }

    // Проверить канал (байт 1 для большинства пакетов). Старший бит там —
    // признак «нагрузка зашифрована»: ретранслятор пересылает такой пакет как
    // есть, ключа у него нет и не должно быть.
    if (len >= 2 && (rxBuf[1] & PKT_CH_MASK) != loraGetChannel()) {
      stats.drop_count++;
      loraStartReceive();
      continue;
    }

    // Извлечь sender, seq, ttl в зависимости от типа
    uint8_t sender[2] = {0, 0};
    uint8_t seq = 0;
    int ttlOffset = -1;

    if (pktType == PKT_TYPE_AUDIO && len >= (int)sizeof(LoRaAudioPacket)) {
      LoRaAudioPacket* p = (LoRaAudioPacket*)rxBuf;
      sender[0] = p->sender[0]; sender[1] = p->sender[1];
      seq = p->seq;
      ttlOffset = offsetof(LoRaAudioPacket, ttl);
    } else if (pktType == PKT_TYPE_TEXT && len >= 6) {
      LoRaTextPacket* p = (LoRaTextPacket*)rxBuf;
      sender[0] = p->sender[0]; sender[1] = p->sender[1];
      seq = p->seq;
      ttlOffset = offsetof(LoRaTextPacket, ttl);
    } else if (pktType == PKT_TYPE_FILE_START && len >= (int)sizeof(LoRaFileHeader)) {
      LoRaFileHeader* p = (LoRaFileHeader*)rxBuf;
      sender[0] = p->sender[0]; sender[1] = p->sender[1];
      seq = p->session_id;
      ttlOffset = offsetof(LoRaFileHeader, ttl);
    } else if (pktType == PKT_TYPE_FILE_CHUNK && len >= 6) {
      LoRaFileChunk* p = (LoRaFileChunk*)rxBuf;
      seq = p->session_id;
      ttlOffset = offsetof(LoRaFileChunk, ttl);
    } else if (pktType == PKT_TYPE_FILE_END && len >= (int)sizeof(LoRaFileEnd)) {
      seq = rxBuf[1];
      ttlOffset = offsetof(LoRaFileEnd, ttl);
    } else if (pktType == PKT_TYPE_BEACON && len >= (int)sizeof(LoRaBeaconPacket)) {
      LoRaBeaconPacket* p = (LoRaBeaconPacket*)rxBuf;
      sender[0] = p->device_id[2]; sender[1] = p->device_id[3];
      seq = (uint8_t)(p->beacon_seq & 0xFF);
      // Запоминаем станцию до дедупликации: повтор того же маяка — это тоже
      // «слышу тебя сейчас», и время последнего появления обновить надо.
      noteNode(p, rssi, snr);
      // Beacon не имеет TTL поля — используем TTL_DEFAULT
      ttlOffset = -1;
    } else if (pktType == PKT_TYPE_CHANNEL_SET && len >= (int)sizeof(LoRaChannelSetPacket)) {
      LoRaChannelSetPacket* p = (LoRaChannelSetPacket*)rxBuf;
      sender[0] = p->sender[0]; sender[1] = p->sender[1];
      seq = p->seq;
      ttlOffset = offsetof(LoRaChannelSetPacket, ttl);
      // Ретранслятор уходит вместе со всеми: остался бы на старом канале —
      // и сеть, ради которой он поднят, распалась бы на две половины.
      if (p->new_channel < NUM_CHANNELS && p->new_channel != loraGetChannel()) {
        chgFrom = loraGetChannel();
        chgTo = p->new_channel;
        chgAt = millis() + (uint32_t)p->delay_sec * 1000;
        chgSelf = false;
      }
    } else if (pktType >= PKT_TYPE_CALL_ALL && pktType <= PKT_TYPE_CALL_CANCEL) {
      // Вызовы: ttl в байте 2
      ttlOffset = 2;
      if (len >= 7) {
        sender[0] = rxBuf[5]; sender[1] = rxBuf[6];
      }
      seq = rxBuf[2]; // используем ttl как часть ключа — не идеально, но для вызовов допустимо
    } else {
      // Неизвестный тип
      stats.drop_count++;
      loraStartReceive();
      continue;
    }

    // Дедупликация
    if (dedupCheck(sender, seq, pktType)) {
      stats.drop_count++;
      loraStartReceive();
      continue;
    }
    dedupAdd(sender, seq, pktType);

    // Проверка и декремент TTL
    uint8_t origTtl = 0;
    if (ttlOffset >= 0) {
      origTtl = rxBuf[ttlOffset];
      if (origTtl == 0) {
        stats.drop_count++;
        loraStartReceive();
        continue;
      }
      rxBuf[ttlOffset] = origTtl - 1;
    }

    lastTtlFrom = origTtl;
    lastTtlTo = origTtl > 0 ? origTtl - 1 : 0;
    strncpy(lastPktType, pktTypeName(pktType), 3);
    lastPktType[3] = 0;

    // Случайная задержка 10–50 мс (антиколлизия)
    vTaskDelay(pdMS_TO_TICKS(10 + (esp_random() % 41)));

    // TX
    oledRepeaterTxBlink(true);
    bool ok = loraSend(rxBuf, len);
    oledRepeaterTxBlink(false);

    if (ok) {
      updateStats(pktType);
    }

    loraStartReceive();

    // Обновить OLED
    oledShowRepeater(
      loraGetChannel(), loraGetFrequency(loraGetChannel()),
      loraGetTxPower(), loraIsDutyCycleEnabled(),
      lastRssi, lastSnr, lastTtlFrom, lastTtlTo, lastPktType,
      stats.fwd_count, stats.drop_count,
      (uint32_t)(esp_timer_get_time() / 1000000ULL)
    );
  }
}

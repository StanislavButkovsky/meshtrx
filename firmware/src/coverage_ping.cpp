#include "coverage_ping.h"
#include "version.h"
#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <HTTPClient.h>
#include <Preferences.h>
#include <esp_mac.h>
#include <esp_random.h>
#include <time.h>
#include <mbedtls/ecp.h>
#include <mbedtls/ecdsa.h>
#include <mbedtls/sha256.h>
#include <mbedtls/base64.h>

static const char* SUBMIT_URL = "https://meshtrx.ru/api/coverage/submit";

static mbedtls_ecp_keypair key;
static bool keyReady = false;
static uint8_t spki[91];          // SubjectPublicKeyInfo P-256, как ждёт сервер
static char nodeId[5];
static String lastStatus = "ещё не отправлял";
static SemaphoreHandle_t mtx = nullptr;

// Заголовок SPKI для P-256 (id-ecPublicKey + prime256v1), дальше 04||X||Y
static const uint8_t SPKI_PREFIX[26] = {
  0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2a, 0x86, 0x48, 0xce, 0x3d, 0x02, 0x01,
  0x06, 0x08, 0x2a, 0x86, 0x48, 0xce, 0x3d, 0x03, 0x01, 0x07, 0x03, 0x42, 0x00
};

// Аппаратный ГСЧ ESP32 (при включённом радио — настоящий)
static int rng(void*, unsigned char* out, size_t len) {
  esp_fill_random(out, len);
  return 0;
}

static String b64(const uint8_t* data, size_t len) {
  size_t olen = 0;
  mbedtls_base64_encode(nullptr, 0, &olen, data, len);
  String s;
  char* buf = (char*)malloc(olen + 1);
  if (!buf) return s;
  if (mbedtls_base64_encode((unsigned char*)buf, olen + 1, &olen, data, len) == 0) {
    buf[olen] = 0;
    s = buf;
  }
  free(buf);
  return s;
}

// Ключ: читаем из NVS, нет — создаём и сохраняем. Без него пинг не шлём.
static bool loadKey() {
  if (keyReady) return true;
  mbedtls_ecp_keypair_init(&key);
  Preferences prefs;
  prefs.begin("coverage", false);
  uint8_t d[32];
  bool have = prefs.getBytes("priv", d, sizeof(d)) == sizeof(d);
  int rc;
  if (have) {
    rc = mbedtls_ecp_read_key(MBEDTLS_ECP_DP_SECP256R1, &key, d, sizeof(d));
    if (rc == 0) rc = mbedtls_ecp_keypair_calc_public(&key, rng, nullptr);
  } else {
    rc = mbedtls_ecp_gen_key(MBEDTLS_ECP_DP_SECP256R1, &key, rng, nullptr);
    size_t dlen = 0;
    if (rc == 0) rc = mbedtls_ecp_write_key_ext(&key, &dlen, d, sizeof(d));
    if (rc == 0 && dlen == sizeof(d)) prefs.putBytes("priv", d, sizeof(d));
  }
  prefs.end();
  memset(d, 0, sizeof(d));

  size_t qlen = 0;
  memcpy(spki, SPKI_PREFIX, sizeof(SPKI_PREFIX));
  if (rc == 0) rc = mbedtls_ecp_write_public_key(&key, MBEDTLS_ECP_PF_UNCOMPRESSED, &qlen,
                                                 spki + sizeof(SPKI_PREFIX), 65);
  if (rc != 0 || qlen != 65) {
    Serial.printf("[Coverage] ключ не готов: %d\n", rc);
    mbedtls_ecp_keypair_free(&key);
    return false;
  }
  uint8_t mac[6];
  esp_read_mac(mac, ESP_MAC_WIFI_STA);
  snprintf(nodeId, sizeof(nodeId), "%02X%02X", mac[4], mac[5]);
  keyReady = true;
  Serial.printf("[Coverage] ключ %s, нода %s\n", coverageKeyFingerprint().c_str(), nodeId);
  return true;
}

String coverageKeyFingerprint() {
  if (!keyReady) return "";
  uint8_t h[32];
  mbedtls_sha256(spki, sizeof(spki), h, 0);
  char hex[17];
  for (int i = 0; i < 8; i++) sprintf(hex + i * 2, "%02x", h[i]);
  return String(hex);
}

String coverageLastStatus() {
  if (!mtx) return lastStatus;
  xSemaphoreTake(mtx, portMAX_DELAY);
  String s = lastStatus;
  xSemaphoreGive(mtx);
  return s;
}

static void setStatus(const String& s) {
  if (mtx) xSemaphoreTake(mtx, portMAX_DELAY);
  lastStatus = s;
  if (mtx) xSemaphoreGive(mtx);
  Serial.printf("[Coverage] %s\n", s.c_str());
}

// Тело заявки kind=alive. Строка для подписи — байт в байт как canonical()
// на сервере: пустые координаты, высота, название и место.
static String signedJson(uint32_t ts, const char* nonce) {
  if (!loadKey()) return "";
  String canon = String("meshtrx-coverage-v1\nalive\n") + nodeId +
                 "\n\n\n\n\n\n" + String(ts) + "\n" + nonce;
  uint8_t hash[32];
  mbedtls_sha256((const uint8_t*)canon.c_str(), canon.length(), hash, 0);

  mbedtls_ecdsa_context ctx;
  mbedtls_ecdsa_init(&ctx);
  uint8_t sig[MBEDTLS_ECDSA_MAX_LEN];
  size_t slen = 0;
  int rc = mbedtls_ecdsa_from_keypair(&ctx, &key);
  if (rc == 0) rc = mbedtls_ecdsa_write_signature(&ctx, MBEDTLS_MD_SHA256, hash, sizeof(hash),
                                                  sig, sizeof(sig), &slen, rng, nullptr);
  mbedtls_ecdsa_free(&ctx);
  if (rc != 0) {
    setStatus("подпись не вышла: " + String(rc));
    return "";
  }
  return String("{\"kind\":\"alive\",\"node_id\":\"") + nodeId +
         "\",\"ts\":" + String(ts) +
         ",\"nonce\":\"" + nonce + "\"" +
         ",\"fw\":\"" FW_VERSION "\"" +
         ",\"pubkey\":\"" + b64(spki, sizeof(spki)) + "\"" +
         ",\"sig\":\"" + b64(sig, slen) + "\"}";
}

#ifdef TEST_CONSOLE
String coverageSignedJson(uint32_t ts, const char* nonce) { return signedJson(ts, nonce); }
#endif

static void sendOnce() {
  time_t now = time(nullptr);
  if (now < 1700000000) {               // часы ещё не сверены по NTP
    setStatus("нет точного времени (NTP)");
    return;
  }
  char nonce[17];
  uint8_t r[8];
  esp_fill_random(r, sizeof(r));
  for (int i = 0; i < 8; i++) sprintf(nonce + i * 2, "%02x", r[i]);
  String body = signedJson((uint32_t)now, nonce);
  if (body.isEmpty()) return;

  WiFiClientSecure tls;
  // Сертификат не проверяем: подлинность пинга держится на подписи, а
  // секретов в нём нет. Хранить корневой сертификат в прошивке — значит
  // однажды получить ретрансляторы, которые молча перестали отзываться.
  tls.setInsecure();
  tls.setTimeout(15);
  HTTPClient http;
  http.setTimeout(15000);
  if (!http.begin(tls, SUBMIT_URL)) {
    setStatus("не открыть соединение");
    return;
  }
  http.addHeader("Content-Type", "application/json");
  int code = http.POST(body);
  String resp = code > 0 ? http.getString() : http.errorToString(code);
  http.end();

  struct tm t;
  localtime_r(&now, &t);
  char hhmm[16];
  strftime(hhmm, sizeof(hhmm), "%d.%m %H:%M", &t);
  if (code == 200) setStatus(String("на карте отмечен ") + hhmm + " UTC");
  else if (code == 202) setStatus(String("сервер ждёт точку на карте для ноды ") + nodeId +
                                  " (" + hhmm + " UTC)");
  else setStatus("ошибка " + String(code) + ": " + resp.substring(0, 80));
}

static void pingTask(void*) {
  configTime(0, 0, "pool.ntp.org", "time.google.com");
  uint32_t next = millis() + 60000;     // первый — через минуту после старта
  for (;;) {
    if ((int32_t)(millis() - next) >= 0) {
      if (WiFi.status() == WL_CONNECTED) {
        sendOnce();
        next = millis() + COVERAGE_PING_MS;
      } else {
        next = millis() + 60000;        // сети нет — заглянем через минуту
      }
    }
    vTaskDelay(pdMS_TO_TICKS(1000));
  }
}

void coveragePingStart() {
  if (!mtx) mtx = xSemaphoreCreateMutex();
  if (!loadKey()) return;
  // Стек с запасом: подпись ECDSA и рукопожатие TLS — самые глубокие вызовы
  xTaskCreatePinnedToCore(pingTask, "covping", 10240, nullptr, 1, nullptr, 1);
}

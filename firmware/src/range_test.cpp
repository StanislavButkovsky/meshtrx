#include "range_test.h"
#include "packet.h"
#include "lora_radio.h"
#include "ble_service.h"
#include "oled_display.h"
#include "crypto.h"
#include <Arduino.h>
#include <esp_mac.h>
#include <string.h>

static void myId(uint8_t out[2]) {
  uint8_t mac[6];
  esp_read_mac(mac, ESP_MAC_WIFI_STA);
  out[0] = mac[4];
  out[1] = mac[5];
}

bool rangeSendPing(const uint8_t dest[2], uint8_t seq) {
  LoRaRangePing p;
  p.type = PKT_TYPE_RANGE_PING;
  p.channel = loraGetChannel();
  p.seq = seq;
  myId(p.sender);
  p.dest[0] = dest[0];
  p.dest[1] = dest[1];
  p.tx_power = loraGetTxPower();
  // Длинная преамбула: проверяемая нода обычно без телефона, а такая слушает
  // эфир урывками и просыпается только на неё. С обычной она отвечала бы
  // через раз, и замер врал бы «нет связи» там, где связь есть.
  bool ok = loraSendWake((uint8_t*)&p, sizeof(p));
  loraStartReceive();
#ifdef TEST_CONSOLE
  Serial.printf("EVT RANGE_PING_TX seq=%u dest=%02X%02X ok=%d\n",
                seq, dest[0], dest[1], ok ? 1 : 0);
#endif
  return ok;
}

bool rangeAnswerPing(const uint8_t* data, int len, int16_t rssi, int8_t snr) {
  if (len < (int)sizeof(LoRaRangePing) || data[0] != PKT_TYPE_RANGE_PING) return false;
  const LoRaRangePing* p = (const LoRaRangePing*)data;
  if ((p->channel & PKT_CH_MASK) != loraGetChannel()) return false;
  uint8_t me[2];
  myId(me);
  if (p->dest[0] != me[0] || p->dest[1] != me[1]) return false;

  // Спрашивающий ещё переключается с передачи на приём — как у подтверждения
  // текста, иначе ответ уходит в пустоту.
  vTaskDelay(pdMS_TO_TICKS(30));
  LoRaRangePong r;
  r.type = PKT_TYPE_RANGE_PONG;
  r.channel = loraGetChannel();
  r.seq = p->seq;
  r.sender[0] = me[0];
  r.sender[1] = me[1];
  r.dest[0] = p->sender[0];
  r.dest[1] = p->sender[1];
  r.ping_rssi = rssi;
  r.ping_snr = snr;
  r.tx_power = loraGetTxPower();
  bool ok = loraSend((uint8_t*)&r, sizeof(r));
  loraStartReceive();
#ifdef TEST_CONSOLE
  Serial.printf("EVT RANGE_PING_RX seq=%u from=%02X%02X rssi=%d snr=%d pong=%d\n",
                p->seq, p->sender[0], p->sender[1], rssi, snr, ok ? 1 : 0);
#endif
  return true;
}

bool rangeHandlePong(const uint8_t* data, int len, int16_t rssi, int8_t snr) {
  if (len < (int)sizeof(LoRaRangePong) || data[0] != PKT_TYPE_RANGE_PONG) return false;
  const LoRaRangePong* r = (const LoRaRangePong*)data;
  if ((r->channel & PKT_CH_MASK) != loraGetChannel()) return false;
  uint8_t me[2];
  myId(me);
  if (r->dest[0] != me[0] || r->dest[1] != me[1]) return false;

  uint8_t msg[11];
  msg[0] = BLE_CMD_RANGE_RESULT;
  msg[1] = r->seq;
  msg[2] = r->sender[0];
  msg[3] = r->sender[1];
  msg[4] = (uint8_t)(r->ping_rssi & 0xFF);
  msg[5] = (uint8_t)((r->ping_rssi >> 8) & 0xFF);
  msg[6] = (uint8_t)r->ping_snr;
  msg[7] = (uint8_t)(rssi & 0xFF);
  msg[8] = (uint8_t)((rssi >> 8) & 0xFF);
  msg[9] = (uint8_t)snr;
  msg[10] = (uint8_t)r->tx_power;
  bleSendNotify(msg, sizeof(msg));
#ifdef TEST_CONSOLE
  Serial.printf("EVT RANGE_PONG seq=%u from=%02X%02X up_rssi=%d up_snr=%d "
                "down_rssi=%d down_snr=%d tx=%d\n",
                r->seq, r->sender[0], r->sender[1], r->ping_rssi, r->ping_snr,
                rssi, snr, r->tx_power);
#endif
  return true;
}

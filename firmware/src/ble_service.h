#pragma once
#include <NimBLEDevice.h>

// === BLE UUIDs (Nordic UART Service) ===
#define SERVICE_UUID  "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"
#define RX_CHAR_UUID  "6E400002-B5A3-F393-E0A9-E50E24DCCA9E"  // телефон→ESP32
#define TX_CHAR_UUID  "6E400003-B5A3-F393-E0A9-E50E24DCCA9E"  // ESP32→телефон

// === BLE команды ===
#define BLE_CMD_AUDIO_TX      0x01  // телефон→ESP: аудио для LoRa
#define BLE_CMD_AUDIO_RX      0x02  // ESP→телефон: аудио из LoRa
#define BLE_CMD_PTT_START     0x03
#define BLE_CMD_PTT_END       0x04
#define BLE_CMD_SET_CHANNEL   0x05
#define BLE_CMD_STATUS_UPDATE 0x06  // ESP→телефон
#define BLE_CMD_SEND_MESSAGE  0x07
#define BLE_CMD_RECV_MESSAGE  0x08  // ESP→телефон
#define BLE_CMD_MESSAGE_ACK   0x09  // ESP→телефон: [seq][status — с 4.4.32, TEXT_ACK_*]
#define BLE_CMD_SET_SETTINGS  0x0A
#define BLE_CMD_GET_SETTINGS  0x0B
#define BLE_CMD_SETTINGS_RESP 0x0C  // ESP→телефон
#define BLE_CMD_FILE_START    0x0D
#define BLE_CMD_FILE_CHUNK    0x0E
#define BLE_CMD_FILE_RECV     0x0F  // ESP→телефон
#define BLE_CMD_FILE_PROGRESS 0x10  // ESP→телефон
#define BLE_CMD_SET_TX_MODE   0x11
#define BLE_CMD_VOX_STATUS    0x12  // ESP→телефон
#define BLE_CMD_VOX_LEVEL     0x13
#define BLE_CMD_GET_LOCATION  0x14  // ESP→телефон
#define BLE_CMD_LOCATION_UPD  0x15
#define BLE_CMD_BEACON_SENT   0x16  // ESP→телефон
#define BLE_CMD_PEER_SEEN     0x17  // ESP→телефон
#define BLE_CMD_CALL_ALL      0x18
#define BLE_CMD_CALL_PRIVATE  0x19
#define BLE_CMD_CALL_GROUP    0x1A
#define BLE_CMD_CALL_EMERGENCY 0x1B
#define BLE_CMD_CALL_ACCEPT   0x1C
#define BLE_CMD_CALL_REJECT   0x1D
#define BLE_CMD_CALL_CANCEL   0x1E
#define BLE_CMD_INCOMING_CALL 0x1F  // ESP→телефон
#define BLE_CMD_CALL_STATUS   0x20  // ESP→телефон
#define BLE_CMD_GROUP_LIST    0x21
#define BLE_CMD_GROUP_LIST_RESP 0x22 // ESP→телефон
#define BLE_CMD_GROUP_SAVE    0x23
#define BLE_CMD_GROUP_DELETE  0x24
#define BLE_CMD_PIN_CHECK     0x25  // телефон→ESP: 4 байта PIN (uint32 LE)
#define BLE_CMD_PIN_RESULT    0x26  // ESP→телефон: байт 1: 0=FAIL, 1=OK
#define BLE_CMD_FILE_DATA     0x27  // ESP→телефон: чанк данных принятого файла
#define BLE_CMD_SET_REPEATER  0x28  // телефон→ESP: [enable, ssid...\0, pass...\0]
#define BLE_CMD_FILE_END     0x29  // телефон→ESP: [session_id, ttl] → отправить LoRa FILE_END
// === File Transfer v2 — буферизация на ESP32 ===
#define BLE_CMD_FILE_UPLOAD_START  0x30  // телефон→ESP: заголовок файла для загрузки в RAM
#define BLE_CMD_FILE_UPLOAD_DATA   0x31  // телефон→ESP: чанк данных файла
#define BLE_CMD_FILE_UPLOAD_STATUS 0x32  // ESP→телефон: статус загрузки/отправки
#define BLE_CMD_SCAN_PEERS         0x33  // телефон→ESP: попросить соседей отозваться
#define BLE_CMD_SCAN_CHANNELS      0x34  // телефон→ESP: прослушать все каналы
#define BLE_CMD_SCAN_RESULT        0x35  // ESP→телефон: [best, уровень канала 0..22]
#define BLE_CMD_SET_CHANNEL_ALL    0x36  // телефон→ESP: [канал] — сменить у всей группы
#define BLE_CMD_SET_KEY            0x37  // телефон→ESP: [32 байта ключа] или пусто — снять
#define BLE_CMD_KEY_STATE          0x38  // ESP→телефон: [есть ли ключ, 4 байта отпечатка]
#define BLE_CMD_GET_FW_VERSION     0x39  // телефон→ESP: назови свою версию
#define BLE_CMD_FW_VERSION         0x3A  // ESP→телефон: [строка версии]
// ESP→телефон: рядом говорят, но расшифровать нечем. Без этого человек видит
// тишину и не может отличить «никого нет» от «ключи разошлись».
#define BLE_CMD_CRYPTO_ALIEN       0x3B  // [сколько таких пакетов подряд]
#define BLE_CMD_GET_KEY_STATE      0x3C  // телефон→ESP: есть ли ключ и какой отпечаток
#define BLE_CMD_HEAR_PLAINTEXT     0x3D  // телефон→ESP: [0/1] слушать ли открытый эфир
// ESP→телефон, сразу после FW_VERSION: сетка частот этой прошивки.
// [база кГц u32 LE][шаг кГц u16 LE][число каналов u8][макс. мощность i8][мин. мощность i8]
// Старые прошивки его не шлют — приложение тогда считает сетку 868.
#define BLE_CMD_BAND_INFO          0x3E
// ESP→телефон: [1 — нажали, 0 — отпустили] внешняя кнопка PTT на ноде. Говорить
// начинает телефон: микрофон у него, нода только сообщает о кнопке.
#define BLE_CMD_PTT_BUTTON         0x3F
// Проверка дальности (с 4.4.43).
// телефон→ESP: [dest0, dest1, seq] — послать запрос ноде dest.
#define BLE_CMD_RANGE_PING         0x40
// ESP→телефон: [seq, from0, from1, up_rssi_lo, up_rssi_hi, up_snr,
//               down_rssi_lo, down_rssi_hi, down_snr, their_tx_power]
// up — как нода услышала запрос, down — как мы услышали её ответ.
#define BLE_CMD_RANGE_RESULT       0x41
// UPLOAD_STATUS values: 0=ACCEPTED, 1=BUSY, 2=SENDING, 3=DELIVERED, 4=FAILED, 5=NO_MEMORY

extern bool bleConnected;
extern volatile bool bleConnEvent;
// Статистика соединения (для диагностики разрывов)
extern volatile uint32_t bleConnCount;
extern volatile uint32_t bleDiscCount;
extern volatile int      bleLastDiscReason;
extern volatile uint32_t bleNotifyOk;
extern volatile uint32_t bleNotifyFail;
extern volatile uint32_t bleNotifyNoConn;
extern volatile uint32_t bleNotifyRetry;
extern volatile uint32_t bleAdvRestarts;
extern volatile uint32_t bleStaleLinks;
extern volatile uint32_t bleLastRxMs;
extern volatile uint32_t bleIdleDrops;
// Клиент прошёл проверку PIN — такое соединение считаем рабочим
extern volatile bool bleLinkAuthorized;
// Телефон прислал хоть одну команду в этом соединении — значит, он подписан на
// уведомления и слушает. По PIN этого не понять: знакомую рацию приложение
// при переподключении PIN не спрашивает, и флаг авторизации так и остаётся false.
extern volatile bool blePhoneSpoke;
extern volatile uint32_t bleLastConnMs;
extern volatile uint32_t bleLastDiscMs;  // выставляется в onConnect, сбрасывается в bleTask

void bleInit();
void bleStartAdvertising();
// Сколько молчания в соединении считаем признаком брошенного клиента.
// Живое приложение здоровается за секунды — шлёт PIN и запрашивает настройки,
// поэтому полминуты тишины означают, что на том конце уже никого нет.
#define BLE_IDLE_LINK_TIMEOUT_MS 45000

bool bleIsAdvertising();
bool bleEnsureAdvertising();
size_t bleConnectedCount();
void bleStopAdvertising();
bool bleSendNotify(uint8_t* data, size_t len);
bool bleIsConnected();
String bleGetDeviceName();
uint32_t bleGetPin();

// Callback — вызывается при получении данных от телефона
typedef void (*BleDataCallback)(uint8_t* data, size_t len);
void bleSetDataCallback(BleDataCallback cb);

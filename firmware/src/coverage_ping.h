#pragma once
#include <Arduino.h>

// Сигнал «жив» для карты сети meshtrx.ru/coverage. Ретранслятор, у которого
// есть интернет по Wi-Fi, раз в COVERAGE_PING_MS сообщает серверу, что
// работает. Сообщение подписано ключом P-256, который создаётся в самой ноде
// при первом запуске и не покидает её (NVS «coverage»). Координат в нём нет:
// место точки задаёт владелец из приложения или админка, ретранслятор только
// подтверждает, что он на связи. Сервер привязывает ключ к точке с тем же ID
// ноды. Подписываемая строка — server/coverage/coverage_server.py, canonical().

#define COVERAGE_PING_MS   (15UL * 60UL * 1000UL)

// Запустить фоновую задачу (только в режиме ретранслятора)
void coveragePingStart();

// Для страницы ретранслятора и журнала
String coverageKeyFingerprint();   // sha256(SPKI)[:16] — как key_fp на сервере
String coverageLastStatus();       // «ещё не отправлял», «принято 12:05», ошибка

#ifdef TEST_CONSOLE
// Подписать пинг с заданным ts без сети — для проверки подписи стендом
String coverageSignedJson(uint32_t ts, const char* nonce);
#endif

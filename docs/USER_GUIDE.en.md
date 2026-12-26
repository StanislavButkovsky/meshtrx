# MeshTRX — User Guide

> Android 4.4.44 | iPhone 1.0.4 | Desktop 1.2.1 | Firmware 4.4.44 | Updated: 2026-12-14

---

## Contents

1. [Overview](#overview)
2. [Hardware](#hardware)
3. [First connection](#first-connection)
3.1. [Connecting by cable](#4-connecting-by-cable-usb-and-otg)
3.2. [Desktop client](#desktop-client-windows-linux-macos)
4. [The main screen](#the-main-screen)
5. [Voice (PTT)](#voice-ptt)
6. [Listening modes](#listening-modes)
7. [Calls](#calls)
8. [Text messages](#text-messages)
9. [File transfer](#file-transfer)
10. [Map and radar](#map-and-radar)
11. [Settings](#settings)
11.1. [Traffic encryption](#traffic-encryption)
12. [Repeater mode](#repeater-mode)
13. [The button on the device](#the-button-on-the-device)
14. [Indicators](#indicators)
15. [Specifications](#specifications)

---

## Overview

**MeshTRX** is a decentralised voice mesh network over LoRa and BLE. Two or more Heltec WiFi LoRa 32 devices talk to each other over LoRa at ranges of 5 km and beyond. Each device connects over Bluetooth to a phone (Android or iPhone) or to a computer running the desktop client.

MeshTRX is an independent project, not affiliated with Meshtastic. The boards are the same but the protocol is different: MeshTRX radios do not see Meshtastic nodes, and the other way round.

```
[Phone A] <--BLE--> [Heltec A] <--LoRa 868 MHz--> [Heltec B] <--BLE--> [Computer B]
```

### What you can do

- Voice in PTT or VOX mode
- Text messages (up to 84 characters)
- Photos and files (up to 100 KB)
- Stations on a map and on a tactical radar
- Broadcast, private and group calls
- Repeater mode with WiFi monitoring
- 23 channels in the 863–870 MHz band (5 channels at 433 MHz on 433 MHz V3 boards)
- Use it from a phone (Android) or a computer (Windows, Linux, macOS)

---

## Hardware

### Device: Heltec WiFi LoRa 32 (V3 or V4)

| Parameter | Value |
|-----------|-------|
| MCU | ESP32-S3 (WiFi + BLE 5.0) |
| LoRa | Semtech SX1262 |
| Display | OLED 128x64 (I2C) |
| Band | 863–870 MHz (EU868); 433 MHz V3 — 433.075–434.79 MHz |
| Power | USB-C or LiPo battery |
| TX power | 1–22 dBm (configurable) |

Both board revisions are supported. Their firmware is **different** — take the file whose name matches yours:

| Board | What is inside | Firmware file |
|-------|----------------|---------------|
| V3 | SX1262, no external amplifier | `firmware-v3-<version>.bin` |
| V3 433 MHz | same, 433 MHz version | `firmware-v3-433-<version>.bin` |
| V4 rev 4.2 | GC1109 amplifier | `firmware-v4-<version>.bin` |
| V4 rev 4.3 | KCT8103L amplifier | `firmware-v4.3-<version>.bin` |

The revision is printed in small type on the back of the board, next to the GPS connector, as “HTIT-WB32LAF V4.3” or similar. Firmware for the wrong revision will boot, but the amplifier will be driven from the wrong pin: the device will hear poorly or will not transmit at all.

**433 MHz boards (since 4.4.34, beta).** Heltec V3 also comes in a 433 MHz version, and it has its own firmware, `firmware-v3-433`. It uses the LPD band: 5 channels from 433.225 to 434.425 MHz, 300 kHz apart, at no more than 10 dBm (10 mW). The app asks the radio for its band and shows the matching channels. Radios on 433 and on 868 MHz cannot hear each other, so the whole group needs boards of the same band. Use a 433 MHz antenna.

### What you need

- 2 or more Heltec WiFi LoRa 32 devices (V3 or V4)
- for each device — a phone with Android 8 or newer, an iPhone **or** a computer with the desktop client
- a USB-C cable for flashing
- an antenna for the board's band (868 or 433 MHz), screwed on before power is applied: transmitting without an antenna destroys the output stage
- optionally, a 3.7 V Li-Po battery with a JST 1.25 mm connector and a case. The board is the same one Meshtastic uses, so Meshtastic cases fit. For V3 the [H1 Case](https://www.printables.com/model/741974-h1-case-for-heltec-v3-running-meshtastic) works well — the project author uses it

---

## First connection

### 1. Flashing the device

The simplest way is to flash straight from the browser: open the [flashing page](/flash/) in Chrome or Edge, connect the device over USB and pick your board revision. If the board used to run Meshtastic or MeshCore, tick **“Erase the whole board”**: their leftovers in memory break the Bluetooth connection — the phone connects and drops at once. If that has already happened, flash with full erase, then remove the board in the phone's Bluetooth settings and connect from the app. Ready-made files are on the [download page](/download/) if you prefer to flash with your own tools (see the revision table above). From source:

```bash
cd firmware
pio run -e heltec_wifi_lora_32_V3  --target upload --upload-port /dev/ttyUSB0   # V3
pio run -e heltec_wifi_lora_32_V4  --target upload --upload-port /dev/ttyUSB0   # V4 rev 4.2
pio run -e heltec_wifi_lora_32_V43 --target upload --upload-port /dev/ttyUSB0   # V4 rev 4.3
```

**If the browser does not see the board** or flashing does not start, put the board into download mode: hold **PRG**, press and release **RST**, then release **PRG**. This matters most for V4: its USB is built into the processor, and a hung program on the board may not answer the computer. In this mode any board can be flashed, even one that "does not turn on" after a failed flash.

After updating the firmware, **update the app as well**: the two agree on a shared protocol, and the pair "new firmware + old app" may fail to find each other over Bluetooth.

**Flashing by hand, with esptool.** You will need this if the browser wizard does not suit you (no Chrome or Edge, flashing from another computer). The firmware file alone is not enough — after a full erase the board has neither a bootloader nor a partition table left, and it goes into an endless reboot loop. Four files are needed, each at its own address:

```bash
# esptool 5.x — the command and flags use dashes
esptool --chip esp32s3 --port COM3 --baud 921600 \
  write-flash -z --flash-mode dio --flash-freq 80m --flash-size 16MB \
  0x0     bootloader-v4.bin \
  0x8000  partitions-v4.bin \
  0xe000  boot_app0.bin \
  0x10000 firmware-v4.3-<version>.bin

# esptool 4.x — the same thing with underscores
esptool.py --chip esp32s3 --port COM3 --baud 921600 \
  write_flash -z --flash_mode dio --flash_freq 80m --flash_size 16MB \
  0x0     bootloader-v4.bin \
  0x8000  partitions-v4.bin \
  0xe000  boot_app0.bin \
  0x10000 firmware-v4.3-<version>.bin
```

`esptool version` tells you which one you have. In version 5 the commands and flags moved to dashes and the entry point became plain `esptool`; the old spelling is refused.

The two mistakes people make most often:

- **On the ESP32-S3 the bootloader goes to `0x0`, not `0x1000`.** `0x1000` is the address for the older ESP32; with it the board powers up and immediately reboots, over and over.
- **The V4 has 16 MB of flash**, hence `--flash_size 16MB`. The V3 has 8 MB and its own bootloader and partition table: `bootloader.bin` and `partitions.bin`.

All four files sit on the [download page](/download/), in the "Flashing a V4 by hand" block under the firmware buttons.


### 2. Installing the app

**Android.** Install MeshTRX from RuStore or download the APK from the [download page](/download/) and allow installation from unknown sources — Android will ask about this itself. Every release is signed with the same key, so an update installs over the previous one without uninstalling.

**iPhone.** The app is not in the App Store; it is installed through AltStore with a free Apple ID, step by step on the [MeshTRX for iPhone](/ios/) page. A free Apple ID signature lasts 7 days; AltStore renews it by itself when the computer running AltServer and the iPhone are on the same Wi-Fi.

From source:

```bash
cd android/MeshTRX
./gradlew assembleDebug
adb install -r app/build/outputs/apk/site/debug/app-site-debug.apk
```

### 3. Connecting over BLE

On first launch the app opens the **connection wizard**: it asks whether the node is flashed, explains the permissions, finds nodes nearby, asks for the PIN and your callsign, and checks the link with a second node if you have one. If something is wrong (Bluetooth is off, no node found, wrong PIN), the wizard says what it is and what to do. You can skip it at any step and open it again with **Connection wizard** in the settings. The language on first launch is taken from the phone; you can change it right there.

You can also connect without the wizard:

1. Open the MeshTRX app
2. Go to the **Settings** tab
3. Press **Connect** — scanning starts
4. The device appears as **MeshTRX-XXXX**
5. The PIN is shown on the device screen at power-on; if the screen has gone dark, hold **PRG** for more than a second and the PIN appears again
6. Enter the PIN in the app. It is asked once; after that the phone connects to this radio on its own
7. Settings show **Connected**, and the header shows the Bluetooth icon

**If the phone does not see the device in the Bluetooth list.** Check that both the phone and the device are on recent versions: before 4.4.3 the device went on air without a name, so the phone did not show it in the list. Update both sides — updating one will not help. If that does not help, power-cycle the device: it releases an abandoned connection on its own, but not instantly.

### 4. Connecting by cable (USB and OTG)

The radio can be connected to an Android phone by wire through an OTG adapter, and to a computer with an ordinary USB cable. You need firmware 4.4.38, the Android app 4.4.36 and the desktop program 1.2.0 or newer. The iPhone does not connect by cable.

**Phone.** Plug the radio in through the OTG adapter. The phone asks whether to open MeshTRX for it — answer "Yes" (you can tick "use by default", then it will not ask again). No PIN is needed: whoever holds the cable holds the radio. The cable takes priority over Bluetooth: if the phone was connected over Bluetooth, it switches to the wire on its own. The header shows **USB** instead of the Bluetooth icon, and the board model under the call sign.

While the radio is on the cable, you can turn Bluetooth off on the phone — the link stays up. The radio itself keeps quiet on Bluetooth while on the cable: it does not announce itself and does not accept connections. Unplug the cable, and 15 seconds later Bluetooth comes back on the radio and the phone connects over it as usual.

**Computer.** Connect the radio with a USB cable and press "Искать" (Search): the first line in the list is "MeshTRX по USB". No PIN here either. On Windows the V3 needs the Silicon Labs CP210x driver — Windows usually installs it itself; the V4 works without a driver.

**If the radio does not show up.** Some USB cables only charge and carry no data — use the one you flashed the radio with. Check that OTG is enabled in the phone settings, if there is such an option.

---

## Desktop client (Windows / Linux / macOS)

The computer gives you everything the phone does: voice, text and voice messages, calls, files, radar, map, air encryption, the free-channel finder, settings and the repeater, plus the Main and Khaki themes. There is also a diagnostics log the phone does not have. The computer connects to the radio over Bluetooth or a USB cable ([connecting by cable](#4-connecting-by-cable-usb-and-otg)); only one of them — the phone or the computer — can be connected to a radio at a time.

**Installing.** The [download page](https://meshtrx.com/download/#desktop) has ready-made apps for Windows, macOS (Apple M and Intel) and Linux — no Python or libraries needed.

- Windows: on first launch SmartScreen warns about an unknown publisher — "More info" → "Run anyway".
- macOS: unzip, then right-click MeshTRX → Open → Open; allow Bluetooth and microphone access.
- Linux: unpack and run `MeshTRX`; Bluetooth (BlueZ) must be on.

Numbers on the Voice and Messages tabs are missed calls and unread messages, as on the phone. A voice message records while you hold the microphone button; double-click a voice message to play it. The app reports a new version under Settings → Check for updates.

Running from source (for developers):

```bash
python3 -m venv .venv
.venv/bin/pip install -r desktop/requirements.txt
.venv/bin/python desktop/run.py
```

Run this way, the client needs the system Codec2 library (`libcodec2` on Linux and macOS, `codec2.dll` next to the program on Windows); the ready-made apps have it built in.

To transmit, hold the button with the mouse or press the space bar — with the same ten-second limit and the same countdown as on the phone. Details and a walk-through of the program are in [desktop/README.md](../desktop/README.md).

---

## The main screen

The screen is laid out around how a radio is actually used: you look at the top
and press at the bottom. So from top to bottom it goes network summary, listening
modes, recent calls, who you are talking to, status line — and only then the
**Talk** button, right at the bottom, under your thumb. Real radios put the
button on the side where it is pressed without looking; a phone has nothing like
that, and the one thing that can be done is not making you reach for the middle
of the screen.

### Network summary

Two lines above everything else answer the question "who am I actually in touch
with right now":

```
3 stations heard · repeater TX-C4C8 (-71 dBm)
last: ANDREY, 2 min ago · -88 dBm, SNR 7
```

- **stations heard** — those whose beacons or transmissions arrived within the
  peer lifetime from the settings (an hour by default). A station that went
  quiet long ago is not counted: it is no longer part of the network;
- **repeater** — on its own, with the signal level to it. That is the main thing
  worth knowing before you speak: if the repeater is audible, your voice will
  reach beyond your own coverage. A radio in repeater mode marks itself in its
  beacon, so nothing needs configuring in the app;
- **last movement on air** — who came on, how long ago, and at what level. The
  level tells you not just "heard" but "will the answer make it back":
  -60 dBm is margin, -110 dBm is the edge.

If you see **≥0 dBm** instead of a number, that is not a failure and not a
missing signal but the opposite: the station is so close that the scale ran out.
The receiver computes the level as minus half an unsigned number, so it cannot
go above zero — previously a bare zero was shown here, and people read it the
other way round.

Call sign and channel are deliberately absent here — they sit one line above, in
the app's header.

---

## Voice (PTT)

### Codec

**Codec2 at 3200 bps** — intelligible speech at minimal use of the radio channel.

| Parameter | Value |
|-----------|-------|
| Bitrate | 3200 bps |
| Frame | 20 ms / 8 bytes |
| Packet | 4 frames = 32 bytes = 80 ms |
| LoRa packet | 39 bytes (7 header + 32 audio) |
| Time on air | ~53 ms |

The delay comes from several places. The first cannot be removed: until 80 ms of
speech has accumulated there is nothing to send — that is the floor, set by the
packet size. On top of it come the Bluetooth hop to the device (connection
interval 30–50 ms), the packet's time on air, the Bluetooth hop back and the
playback buffer. We have not measured the end-to-end delay on real hardware, so
no figure is given here: a conversation goes the way it goes on a radio — speak,
release, wait for the answer.

### How long you may talk: the ten-second limit

A single transmission takes the whole channel. LoRa is half-duplex: while somebody is talking, the others can neither answer nor call for help — they simply are not heard. So speech is limited to **ten seconds** in every mode:

| Where | What happens at the tenth second |
|-------|----------------------------------|
| Holding the button (PTT) | transmission stops by itself, the button shows a countdown; to continue, release it and press again |
| Voice activation (VOX) | the same, with the same countdown; to continue, pause — transmission restarts with the new phrase |
| Voice message in chat | recording stops and the message is sent as it is |
| Addressed voice | the same: up to 10 seconds are recorded and sent as a file |

The limit is duplicated inside the device itself, not just in the app: if the phone freezes or the button sticks, the radio still falls silent at the tenth second and frees the channel. `LIMIT 10s` appears on the device screen.

To talk longer, simply press again. The pause between transmissions is useful in itself: it gives the other side time to answer and lets the network carry other people's messages and calls.

### PTT mode (push-to-talk)

1. Make sure the **PTT/VOX** switch is set to **PTT**
2. Press and **hold** the large round button
3. Speak — the status shows **● transmitting… N s left**
4. Release the button and transmission stops
5. The other side hears a short two-tone end-of-transmission signal (it can be turned off in Settings, the "Audio" section)

If you do not release it, transmission ends by itself at the tenth second.

### VOX mode (voice activation)

1. Set the **PTT/VOX** switch to **VOX**
2. Transmission starts automatically when speech is detected
3. States: `...` (attack) → `>>> TX <<<` (transmitting) → `TX (pause)` (hangtime)

**VOX settings** (Settings tab):
- **VOX threshold** (0–5000) — sensitivity; the lower the value, the more sensitive
- **VOX delay** (200–2000 ms) — the pause before transmission ends

### Loudspeaker

The speaker button (top right of the PTT button):
- **Green** — speaker on (default)
- **Grey** — speaker off (sound through the earpiece)

### Noise gate (PTT RMS)

The **PTT RMS** slider in the settings (0–1000):
- **0** — off (everything is transmitted, default)
- **50–300** — light filtering of background noise
- **300+** — aggressive filtering (loud speech only)

### Receive volume

The **Receive volume** slider in the settings (50%–300%, 200% by default).

---

## Listening modes

Two buttons at the top of the PTT screen:

| Mode | Description |
|------|-------------|
| **Listen all** | You hear every transmission on the channel |
| **My calls only** | You hear only calls addressed to you |

The selected mode is highlighted.

---

## Calls

### Who you talk to and who you call

Above the **Talk** button is the addressee line. The **@** button on the left opens the list of stations: pick a station or **General channel**. The addressee decides what the buttons next to it do:

| Addressee | Bell button | "Talk" button |
|-----------|-------------|---------------|
| **General channel** | broadcast call: everyone on the channel is alerted | voice to everyone at once, in real time |
| **A station** | private call to that station | a voice message to that station: up to 10 seconds, sent with a delivery mark |

An incoming call opens a separate screen with **ACCEPT** / **REJECT**. Groups are still in development.

### Recent calls

At the bottom of the PTT screen there is a scrollable list of recent calls:
- Shows unique entries (duplicates replace each other)
- Direction: → outgoing, ← incoming
- Colour by type: blue (broadcast), green (private), yellow (group)
- Tap to call again

### Tab counters

A red number on the **PTT** tab shows how many calls you missed: the call ended and you neither accepted nor declined it. The number on the **Chat** tab shows how many messages (text and voice) arrived while the chat was not open. The number goes away when you open the tab.

---

## Text messages

### Sending

1. Go to the **Chat** tab
2. Type your text (up to 84 characters)
3. Press the send button with the arrow
4. By default this is a broadcast to the channel

### Addressed messages

1. Press the **@** button next to the input field
2. Pick a recipient from the list
3. **To: [name]** appears above the input field
4. Only the addressee receives the message

An addressed message carries a mark next to its time:

| Mark | Meaning |
|---|---|
| ⏳ | waiting for the addressee's radio to answer |
| ✓ (green) | delivered: the message is on the addressee's phone |
| ✓ accepted by node | the addressee's radio took it, but their phone is not connected right now — the message waits on the radio and shows up once they connect |
| ↑ | sent over the air, no answer — the message may have arrived and the answer got lost |
| ✗ | did not even reach your own radio — tap the message to send it again |

### If the phone was disconnected from the radio

The radio keeps incoming messages while no phone is connected and hands them
over on connect, with the time they actually arrived. Space is limited: about
two hundred ordinary messages on a V3, several thousand on a V4. When it runs
out, the oldest are dropped first. The buffer lives in memory and is lost when
the radio is switched off. Requires firmware 4.4.32.

### Notifications

When the app is in the background, an incoming message raises a system
notification. Direct and group messages are kept apart: a message addressed to
you personally arrives with sound, one sent to everyone arrives quietly. Under
Settings, "Message notifications", you can choose all messages, direct only, or
switch them off.

While the app is open there are no notifications: the messages are already in
the chat.

The split needs firmware 4.4.31 — before it the radio never told the phone whom
a message was addressed to, so everything counts as a group message.

### Clearing the history

The bin button in the filter row deletes the whole conversation from this phone.
The app asks for confirmation.

Messages are stored on your phone only: your correspondents keep their copies,
and deleted ones cannot be recovered.


### Voice messages

The button with a microphone sits to the right of the input field. Hold it and speak, release it, and a recording of up to 10 seconds goes into the chat. It shows in the conversation with a ▶ button, and both you and the recipient can play it as many times as you like.

- **To: All** (since firmware 4.4.35) — every radio on the channel gets the recording. Nobody confirms it, so the radio sends a short recording twice. Radios with older firmware drop such a message, so update the whole group.
- **To: [name]** — only the addressee gets the recording, with a delivery mark, the same as for text.

### Filtering

Use the filter drop-down to show messages from one particular station or from everyone.

---

## File transfer

### Sending a photo

1. Go to the **Files** tab
2. Press **Photo** — the gallery opens
3. Pick a photo — the app scales it down to 320×426, re-encodes it as JPEG
   and strips the metadata; the result is usually 5–20 KB
4. Confirm sending
5. Progress is shown in the list

### Sending files

1. Press **File** — the file manager opens
2. Pick a file (100 KB max; about 55 KB on a V3 board)
3. The transfer starts automatically

### Transfer parameters

| Parameter | Value |
|-----------|-------|
| Max size | 100 KB in the app; V3 radio ~55 KB, V4 ~78 KB |
| Chunk size | 120 bytes |
| Interval | 100 ms |
| Throughput | ~1.2 KB/s |
| An 11 KB photo | ~10 seconds |

The hundred kilobytes is a ceiling for any file, not the size a photo is squeezed to: a photo prepared by the app takes 5–20 KB and goes out in about ten seconds. The ceiling exists for two reasons at once. First, the device's memory: the file is held whole in the radio's RAM, and the firmware keeps another 30 KB in reserve on top of it, so a request for more is refused outright rather than dropped halfway. The real limit depends on the board: a Heltec V3 (no PSRAM) takes files up to about 55 KB, a V4 up to about 78 KB (measured on firmware 4.4.42; on 4.4.38–4.4.40 the V3 was down to about 44 KB, and up to 4.4.41 the V4 took about 85 KB: since 4.4.42 the V4 is built on a newer framework that handles USB reliably but uses a little more memory). Second, the air: the channel is single and half-duplex, and for the whole transfer nobody else can talk or send a message. Hence the rule of thumb: the smaller the file, the less of the shared channel you take.

### What you can do with a file

Tap a file in the list:
- **Share** — send it to another app
- **Retry** — send it again
- **Delete** — remove it from the history

---

## Map and radar

### Map (OpenStreetMap)

- Shows your position and every station found
- Markers with call signs and signal level
- Dashed lines to the stations (colour by age)
- Buttons:
  - **Me** — centre on your position
  - **All** — show every station

### Radar (tactical)

- Works without internet: range rings on a dark background, colours follow the theme
- Compass orientation (true bearing)
- Stations are drawn relative to your position
- Zoom buttons +/− (100 m to 100 km)
- A contrast button (normal / bright for outdoors)
- Auto-zoom to the furthest station (5 km by default)
- Dot colour by age: heard less than 5 minutes ago — normal colour, 5–10 minutes — yellow, longer — red
- Brightness by signal level: the weaker, the paler
- Call sign on the dot, distance and signal level under it

### Range test

The third tab on the map screen is **Range**. Both nodes need firmware 4.4.43
or newer.

Pick a node and tap **Start**. Your node asks the selected one every 4 seconds
and it answers on its own: it needs no phone, so it can be a friend's node at
home or a repeater on a roof. Each probe becomes a dot where you were standing:
green — the node answered, red — it did not. Tap a dot to see the signal both
ways: "there" is how the node heard you, "back" is how you heard its answer.
The difference shows whose side is weaker: antenna, power or location.

The test keeps running with the screen off, so you can put the phone in your
pocket and walk. At the top you see how many probes were sent and how many got
an answer. **Export** gives the run as a CSV file: time, coordinates and levels
for every probe open in any spreadsheet. **Clear** starts over.

It tests the direct link: repeaters do not repeat these requests. Without GPS
probes are counted but not put on the map. The tested node's screen flashes
`PING` with the signal level on every request, so whoever holds it sees the
result too.

### GPS

Android LocationManager is used (works without Google services). Updates every 15 seconds. GPS status is shown on the map screen.

---

## Settings

### Connection
- **Connect / Disconnect** — control the BLE connection
- **New device** — forget the current one and find another

### Call sign
- Up to 8 characters, shown in the header and in the beacon

### Radio
- **Channel** (0–22) — the working frequency (863.15–869.75 MHz)
- **Find a free channel** — the radio walks through every channel, listens to the air and shows where it is quietest. The 868 MHz band is a crowded place in a city: door phones, weather stations, meters and alarms all live there, and a busy channel hits voice first — voice needs a dozen packets in a row, while text only needs one lucky gap. The scan takes a couple of seconds and reception pauses meanwhile
- **Switch channel for everyone** — moves the whole group to the selected channel at once: the radio broadcasts the command and everyone who hears it, the repeater included, switches together after 10 seconds. No need to walk up to each device — which is not always possible anyway, since some radios are in other people's pockets. A radio that misses the command stays where it was; a radio that switched but heard nobody on the new channel for two minutes returns to the old one on its own, so it is never left alone somewhere nobody followed it
- **TX power** (1–22 dBm) — transmission range
- **Duty cycle EU868** — the 1% limit for EU compliance

### Audio
- **Receive volume** (50–300%)
- **PTT RMS** (0–1000) — noise gate
- **End-of-transmission tone** — the short signal that ends someone else's speech. It can be turned off if it gets in the way; the setting is remembered (since version 4.4.5)
- **VOX threshold** (0–5000)
- **VOX delay** (200–2000 ms)

The timbre of the voice itself cannot be adjusted: it goes on air through Codec2 at a constant 3200 bps, and there is no separate "modulation" control. Intelligibility is changed with the receive volume and the PTT RMS threshold: the higher the threshold, the more quiet sound is cut off before transmission.

Since version 4.4.5 every setting in this section is remembered and survives an app restart. In earlier versions they were reset to factory values on every close — if a VOX threshold you had tuned "went back to 800 by itself", this was why.

### Beacon
- Beacon interval (Never / 1–60 min / 1 hour). Sent to the device as soon as you pick it and stored there (since firmware 4.4.40; before that the device ignored it and stayed at 5 minutes)

### Station list
- Timeout for removing inactive stations (15 min to 24 hours); stored on the phone, like the file history retention (since 4.4.38)

### File history
- Retention (7 / 14 / 30 / 90 days / Unlimited)

### Repeater
- See [Repeater mode](#repeater-mode)
- "Add to the network map" — see [Network map on the website](#network-map-on-the-website)

### Appearance
- Main (blue and yellow) / Khaki — the app redraws in the chosen colours right away

### Language
- Russian / English — switches instantly

### Apply and save
The button sends transmit power, Duty Cycle and the call sign to the device and stores them there. The beacon and the lists above apply right away and do not need the button.

---

### Background work and exit

While the app is connected to the radio it keeps working with the window closed: it receives voice, messages and calls. A permanent MeshTRX notification reminds you of that. To close the app completely, press **Exit** in that notification: the phone disconnects from the radio, the notification goes away and the app closes. On the next start it connects to the same radio by itself. The button appeared in 4.4.35; older versions could only be stopped from Android settings.

### Updates

At the bottom of Settings the app shows what has been released: **Check for
updates**. Once a day it asks the site on its own and, if a newer version
exists, says "App 4.4.13 is out, you have 4.4.12" and offers a **Download**
button. It opens the file on the site; the installation itself is still
confirmed by you in Android — that cannot be bypassed.

The firmware version is visible in three places: on the radio's screen at power
on, in the app's Settings (the "Device" line), and on the repeater page if the
radio runs as a repeater.

The same place in Settings shows which firmware your radio runs and which one is out. The
radio reports its own version on connect, starting with 4.4.22; on older
firmware that line is simply absent — those versions did not know their own
number.

Firmware is not updated by a button: it is still flashed from a computer. The
app only warns that a newer one exists.

With no internet the check quietly does nothing: a radio is needed exactly where
there is no network, and complaining about it on every launch is pointless.

---



By default the air is in the clear: anyone with the same radio on the same
channel hears the whole conversation. To change that, set a **group passphrase**
— Settings → Traffic encryption.

How it works:

- the radio itself derives a full key from the passphrase; the phrase is never
  transmitted and is not stored on the phone;
- the same phrase must be entered on **every** radio in the group, repeater
  included;
- a **fingerprint** appears below — four characters, identical on every device
  whose key matches, so the key can be verified out loud without saying it;
- deriving the key takes about three seconds; that delay is the protection
  against guessing. When the key is applied the phrase field clears and the
  fingerprint appears under it a few seconds later. With firmware before 4.4.37
  and an app older than 4.4.34 the fingerprint sometimes showed up only after
  reconnecting, although the key was already set;
- the phrase must be at least eight characters, and several words are better: a
  short one is cracked in an evening.

What is encrypted today: **voice and text messages**. Files and beacons still
travel in the clear, which means call signs and coordinates are visible to an
outsider. That is stated plainly so you do not count on more than there is.

**If someone nearby uses a different key**, the app says so: a line appears
under the fingerprint — "someone nearby uses a different key". That is the main
sign the phrases diverged, for instance because a keyboard added a trailing
space. Compare the fingerprint on every radio: it matches only where the phrase
matches.

**Also hear unencrypted traffic.** If you need both the open shared chat and
encrypted conversations with your own group, switch this on next to the
passphrase. Unencrypted messages become visible again and are marked with the words "unencrypted" in red
so that protected and unprotected do not look alike. It is off by default, and
here is why:

**A radio with a key does not listen to unencrypted traffic.** Once a passphrase
is set, unencrypted voice and messages are dropped — including from your own
people whose key is missing or whose firmware is older. Otherwise a single such
radio is enough for the conversation to bypass encryption while everyone
believes it is closed. So set the key on all radios at once and compare the
fingerprint: it matches only where the phrase matches.

The repeater needs no key: it forwards packets without looking inside. Even
somebody else's repeater will carry your conversation without hearing it.

**What encryption does not give you.** It does not protect against someone who
already has the key: there is one key per group, and when a person leaves it must
be changed everywhere. It does not protect against physical access to the board —
the key lives in its memory. And it does not hide the fact of transmission at
all: direction finding sees that someone came on air and for how long, without
understanding a word. The full reasoning is in
[Encryption in 39 bytes](https://meshtrx.com/articles/encryption-in-39-bytes/).

---

## Repeater mode

A device can work as a standalone repeater — it receives LoRa packets and forwards them, decrementing the TTL.

A running repeater marks itself in its beacon, so nearby stations see it on its
own line in the main screen summary: "repeater TX-C4C8 (-71 dBm)". Nothing needs
configuring, but the radios need firmware 4.4.18 or newer and app 4.4.11 or newer.

### How much voice gets through a repeater

About half the voice packets make it through a repeater, and that is not a
defect. It works in the same channel and the same half-duplex as everyone else:
while it repeats one packet, it cannot hear the next. A voice packet occupies
the air for about 53 ms and is sent every 80 ms — one talking station takes two
thirds of the channel, repeating doubles the load, and it no longer fits.

For speech that is tolerable: an 80 ms gap sounds like a click, not a hole. For
files it would be bad, which is why files travel with acknowledgements and
re-requests for the missing pieces.

The practical conclusion: a repeater increases coverage, not the capacity of the
air. Three repeaters that hear each other will not carry voice in one channel —
such a network needs zones and a separate link between repeaters, and that is
still on the roadmap.

After every received phrase a line appears under the call sign on the PTT
screen: how many packets arrived, whether the phrase came direct or through a
repeater, and in one sentence whether that is normal. 35–60% through a
repeater is normal; if it is lower, move closer to it or put it higher. Losses
on a direct link mean a weak signal or interference in the channel. Needs
firmware 4.4.43 or newer.

### What gets forwarded

| Packet type | Forwarded |
|-------------|-----------|
| Voice (0xA0) | Yes |
| Text (0xB0) | Yes |
| Files (0xC0, 0xC1, 0xC3) | Yes |
| Beacon (0xD0) | Yes |
| Calls (0xE0–0xE6) | Yes |
| File ACK (0xC2) | No |

### Turning it on

1. Go to **Settings** → the **Repeater** section
2. Optionally enter a **WiFi SSID** and password to join a network
3. Optionally enter a **static IP**
4. Press **ENABLE REPEATER**
5. Confirm in the dialog
6. The device reboots into repeater mode

### Network map on the website

[meshtrx.com/coverage](https://meshtrx.com/coverage/) shows where repeaters already stand. You can add yours right from the app: stand next to the repeater, open **Settings → Repeater → Add to the network map**, pick the node (heard repeaters come first), enter a name, place and height above ground and tick the consent box. The place is taken from the phone's GPS and shown on the map exactly.

A first request appears on the map after review. The request is signed with a key kept only on this phone, so only this phone can change the point later: moved the repeater or raised it — send again and the point updates right away. To remove a point, write to the group.

**"Alive" signal.** A repeater with firmware 4.4.44 connected to Wi-Fi with internet reports to the website every 15 minutes that it works. The message is signed with a key created inside the node; it carries no coordinates. It links to the map point by node ID (last 4 characters of the name, e.g. `C4C8`), so pick this very repeater when submitting from the app. Point colour on the map: green — signal within the last hour, yellow — within a day, red — silent for over a day, grey — sends no signals (no internet or older firmware). What the website answered to the last signal and the node key are on the repeater's Wi-Fi page.

### WiFi monitoring

Once enabled, the device brings up WiFi:
- **Without an SSID**: it creates the access point `MeshTRX-Repeater` (password: `meshtrx123`)
- **With an SSID**: it joins that network and shuts its own access point down — one transmitter next to the antenna is enough. Any network works, a phone hotspot included; the repeater only needs internet for the map tiles
- If the network stays gone for more than half a minute, the access point comes back on its own, so a phone next to the repeater can still reach the page. Right after a new network is saved the access point keeps running for three more minutes — otherwise you would be thrown off it exactly when the page shows you the new address

The web interface is available at:
- AP mode: `http://192.168.4.1`
- STA mode: at the address you set or received

### Web interface

The page refreshes every 5 seconds and shows:
- **Uptime** — how long it has been running
- **Channel** — the current one, with a drop-down to change it
- **TX power**
- **Forwarded / Dropped** — packet counters
- **By type**: audio, text, file, beacon
- **RSSI range** — minimum and maximum signal level
- **IP address**

### Changing the channel

The channel can be changed:
- from the **web interface**: the drop-down with **Set** changes the repeater itself, **Set all** moves the whole network
- from the **app** (connect over BLE and change it in the settings)

### Turning it off

- From the **app**: Settings → **Disable repeater** (BLE stays available in repeater mode)
- The device reboots into normal mode

### Deduplication

- A cache of 64 entries, a 30-second window
- The TTL is decremented on every retransmission
- Packets with TTL=0 are not forwarded
- A random delay of 10–50 ms avoids collisions

---

## The button on the device

### In normal mode

| Press | Action |
|-------|--------|
| Short (<1 s) | Turn the screen on for 30 s |
| Medium (>1 s) | Show the PIN and the device name for 10 s |
| Long (>3 s) | Turn the device off |

### In repeater mode

| Press | Action |
|-------|--------|
| Short | Turn the screen on |
| Medium (>1 s) | Reset the statistics |
| Long (>3 s) | Leave repeater mode |
| Very long (>8 s) | Turn the device off |

### Turning the device off and on

There is no power switch on the board, so the button plays that role. Hold it for three seconds: **SLEEP** appears on the screen in large type and the device goes to sleep — radio, amplifier and display lose power, consumption drops to microamps, and a battery lasts for months of standby.

The same button turns it back on; a short press is enough. Waking from this sleep is a full start, exactly as after applying power, so the link and the settings come back on their own. In the log it shows as `reason=DEEPSLEEP wake=BUTTON`.

In repeater mode the threshold is longer — eight seconds: there the shorter holds are already taken by resetting the statistics and leaving the mode. While you hold the button a countdown runs on the screen, so you are not holding it blind.

### External PTT button

You can wire your own talk button to the node: a plain tactile switch, the PTT from an old radio, or a button on the case. You need firmware 4.4.39 and app 4.4.37 or newer.

The button shorts **GPIO 47** to **GND**. Both pins are on the header of the V3 and the V4; the pull-up is enabled in the firmware, so no resistors are needed.

Hold the button and the phone records your voice and sends it to the general channel, just like holding Talk with no addressee; release it to end the transmission. The limit is the same 10 seconds. The phone has to be connected to the node — by cable or over Bluetooth — and its screen can be off. Without a phone the node shows `PTT no phone`. The built-in PRG button cannot do this: holding it turns the node off.

### Bluetooth headset button

On Android you can also talk with the button of a Bluetooth headset (app 4.4.39 and newer). Turn on **Headset button — PTT** in **Settings → Audio**.

A headset cannot "hold" its button, so it works as a toggle: press it — a short beep and the transmission starts; press again — it ends. After 10 seconds the transmission stops by itself, just like with holding. It works with the screen off too. By default the sound comes from the phone microphone. The **Speak into the headset microphone** switch takes it from the headset instead, but the headset then goes into "call" mode, and on some models (Redmi AirDots 2, for example) the button in that mode calls the voice assistant and does not stop the transmission — keep it off then. While the switch is on, the headset button does not pause music in other apps. Selfie buttons that send play/pause work as well.

---

## Indicators

### OLED display

**Normal mode**: channel, frequency, RSSI, SNR, TX power, BLE status, battery voltage (two decimals), VOX status.

**Repeater mode**: `** REPEATER **`, channel, frequency, FWD/DRP counters, last RSSI/SNR, TTL.

The screen turns itself off after 30 seconds.

### LED (GPIO35)

| Pattern | Meaning |
|---------|---------|
| Solid | Transmitting (TX) |
| Blinking ~300 ms | BLE waiting for a connection |
| Short flash every 5 s | BLE connected |
| Fast blinking | File transfer |
| Short pulse | Packet received (RX) |

### App header

| Element | Position | Description |
|---------|----------|-------------|
| Call sign | Top left | Large white text |
| Device name | Bottom left | Small grey text |
| Status | Top right | Bluetooth icon and the radio's battery voltage |
| Channel + frequency | Bottom right | "CH 5 · 864.65 MHz" in the accent colour |

### Bottom navigation

Five tabs: **PTT**, **Chat**, **Files**, **Map**, **Settings**. The active tab is highlighted in the accent colour.

---

## Specifications

### LoRa radio

| Parameter | Value |
|-----------|-------|
| Band | 863.15–869.75 MHz |
| Channels | 23 (300 kHz apart) |
| Bandwidth | 250 kHz |
| Spreading factor | 7 |
| Coding rate | 4/5 |
| Sync word | 0x34 |
| Power | 1–22 dBm |
| Range | up to 5+ km line of sight; measured in a city — voice ~1 km, text ~2 km; in open country — voice up to 2 km, text beyond that |

### Audio codec

| Parameter | Value |
|-----------|-------|
| Codec | Codec2 3200 bps |
| Sample rate | 8000 Hz |
| Frame | 160 samples = 20 ms = 8 bytes |
| Packet | 4 frames = 32 bytes = 80 ms |
| LoRa packet | 39 bytes (7 header + 32 audio) |

### BLE protocol

| Parameter | Value |
|-----------|-------|
| Service | Nordic UART Service (NUS) |
| MTU | 128 bytes |
| Commands | 60+ (0x01–0x3F) |
| Audio packet | 41 bytes (cmd + flags + sender + 32 payload + number, TTL, signal level; 36 before 4.4.43) |
| Authorisation | a 4-digit PIN (derived from the MAC) |

### LoRa packets

| Type | ID | Size |
|------|-----|------|
| Voice | 0xA0 | 39 bytes |
| Text | 0xB0 | up to 91 bytes |
| File (header) | 0xC0 | 36 bytes |
| File (chunk) | 0xC1 | up to 128 bytes |
| File (end) | 0xC3 | 6 bytes |
| Beacon | 0xD0 | 36 bytes |
| Calls | 0xE0–0xE6 | 8–47 bytes |

### Battery

| Parameter | Value |
|-----------|-------|
| ADC | GPIO1 through a divider |
| Control | GPIO37 enable |
| Calibration | multiplier 5.55 |
| Averaging | 8 samples |
| Range | 3.0 V (0%) – 4.2 V (100%) |

// Drayton RF test for the M5Stack CoreS3 SE with the RF433T and RF433R units
// both on Port A through a 1-to-3 Grove hub.
//
// It listens for Digistat thermostats, lets you pick one, and sends that
// thermostat's own on/off messages to its boiler receiver. It is a radio test,
// not a thermostat: it does not measure or control temperature.
#include <Arduino.h>
#include <M5Unified.h>
#include <Preferences.h>

#include "drayton.h"
#include "heat_test.h"

// Port A: the RF433T unit listens on the yellow wire, the RF433R unit drives the white one.
constexpr int PIN_TX = 2;
constexpr int PIN_RX = 1;

constexpr uint16_t NO_ID = 0xFFFF;
constexpr uint16_t SELF_TEST_ID = 0xA5A;
constexpr uint32_t ECHO_MARGIN_US = 5000;
constexpr uint32_t LINE_QUIET_US = 4000;
constexpr uint32_t SAME_BURST_MS = 1500;

// ---- Receiving -------------------------------------------------------------
// The interrupt stores the time of every edge. A task turns them into frames, so
// drawing the screen never makes us miss one.

struct Edge {
  uint32_t us;
  bool level;  // level after the edge
};
constexpr uint32_t RING = 4096;  // must be a power of two
static Edge ring[RING];
static volatile uint32_t ringHead = 0;
static volatile uint32_t edgeCount = 0;

struct Heard {
  drayton::Frame frame;
  uint32_t endedUs;
};
static QueueHandle_t heardQueue;

// Most recent pulses, for the serial 'r' command. Positive is high, negative is low.
constexpr uint32_t RAW = 512;
static int32_t rawRuns[RAW];
static volatile uint32_t rawHead = 0;

static void IRAM_ATTR onEdge() {
  uint32_t h = ringHead;
  ring[h & (RING - 1)] = {static_cast<uint32_t>(micros()), digitalRead(PIN_RX) == HIGH};
  ringHead = h + 1;
  edgeCount = edgeCount + 1;
}

static void decodeTask(void *) {
  // Attached here so the interrupt runs on this core, away from the display.
  attachInterrupt(digitalPinToInterrupt(PIN_RX), onEdge, CHANGE);
  drayton::Decoder decoder;
  Heard heard;
  uint32_t tail = 0;
  bool haveLast = false;
  Edge last{};
  for (;;) {
    uint32_t head = ringHead;
    if (head - tail > RING - 64) {  // fell behind: start again from now
      tail = head;
      haveLast = false;
      decoder.reset();
    }
    while (tail != head) {
      Edge e = ring[tail++ & (RING - 1)];
      if (haveLast) {
        uint32_t us = e.us - last.us;
        rawRuns[rawHead % RAW] = last.level ? int32_t(us) : -int32_t(us);
        rawHead = rawHead + 1;
        if (decoder.run(last.level, us, last.us, heard.frame, heard.endedUs)) {
          xQueueSend(heardQueue, &heard, 0);
        }
      }
      last = e;
      haveLast = true;
    }
    if (haveLast && ringHead == tail && uint32_t(micros()) - last.us > LINE_QUIET_US) {
      uint32_t quiet = uint32_t(micros()) - last.us;
      if (decoder.run(last.level, quiet, last.us, heard.frame, heard.endedUs) ||
          decoder.flush(heard.frame, heard.endedUs)) {
        xQueueSend(heardQueue, &heard, 0);
      }
      decoder.reset();
      haveLast = false;
    }
    vTaskDelay(pdMS_TO_TICKS(2));
  }
}

// ---- Sending ---------------------------------------------------------------

static bool txReady = false;
static uint32_t txStartUs = 0;
static uint32_t txEndUs = 0;
static bool haveSent = false;

static bool transmit(uint16_t id, bool on) {
  drayton::Frame f;
  f.id = id;
  f.data = on ? drayton::DATA_ON : 0;
  bool chips[drayton::FRAME_CHIPS];
  drayton::encode(f, chips);
  static_assert(drayton::FRAME_CHIPS % 2 == 0, "one RMT symbol holds two chips");
  rmt_data_t symbols[drayton::FRAME_CHIPS / 2];
  for (size_t i = 0; i < drayton::FRAME_CHIPS / 2; i++) {
    symbols[i].level0 = chips[2 * i];
    symbols[i].duration0 = drayton::CHIP_US;
    symbols[i].level1 = chips[2 * i + 1];
    symbols[i].duration1 = drayton::CHIP_US;
  }
  txStartUs = micros();
  bool ok = txReady && rmtWrite(PIN_TX, symbols, drayton::FRAME_CHIPS / 2, 200);
  txEndUs = micros();
  haveSent = true;
  Serial.printf("[%lu] TX id=%03X %s%s\n", millis(), id, on ? "ON" : "OFF", ok ? "" : "  ** FAILED **");
  return ok;
}

static bool isOwnEcho(uint32_t endedUs) {
  return haveSent && uint32_t(endedUs - txStartUs) <= uint32_t(txEndUs - txStartUs) + ECHO_MARGIN_US;
}

// ---- State -----------------------------------------------------------------

struct Stat {
  uint16_t id = NO_ID;
  drayton::Frame last;
  uint32_t lastMs = 0;
  uint32_t count = 0;
};
constexpr int MAX_STATS = 4;
static Stat stats[MAX_STATS];
static uint16_t selectedId = NO_ID;
static HeatTest heat;
static Preferences prefs;
static bool heatingSaved = false;
static bool selfTestWaiting = false;
static uint32_t selfTestAt = 0;
static uint32_t selfTestEdges = 0;
static uint32_t edgesPerSec = 0;
static String status = "Listening for thermostats...";
static M5Canvas canvas(&M5.Display);

static void setStatus(const String &s) {
  status = s;
  Serial.printf("[%lu] %s\n", millis(), s.c_str());
}

// Remembered so that a reset in the middle of a test is followed by an "off".
static void saveHeating(bool on) {
  if (on == heatingSaved) return;
  heatingSaved = on;
  prefs.putBool("heating", on);
}

static void startHeat() {
  if (selectedId == NO_ID) {
    setStatus("Tap a thermostat in the list first");
    return;
  }
  saveHeating(true);
  heat.start(millis());
  setStatus("Sending ON");
}

static void stopHeat() {
  if (selectedId == NO_ID) {
    setStatus("Tap a thermostat in the list first");
    return;
  }
  heat.stop(millis());
  setStatus("Sending OFF");
}

static void startSelfTest() {
  if (heat.busy()) {
    setStatus("Finish the heat test first");
    return;
  }
  selfTestWaiting = true;
  setStatus("Self test...");
  selfTestEdges = edgeCount;
  bool ok = transmit(SELF_TEST_ID, false);
  selfTestAt = millis();
  if (!ok) {
    selfTestWaiting = false;
    setStatus("Self test: could not start transmitter");
  }
}

static void selectStat(int i) {
  if (i < 0 || i >= MAX_STATS || stats[i].id == NO_ID) return;
  if (heat.busy()) {
    setStatus("Finish the heat test first");
    return;
  }
  selectedId = stats[i].id;
  prefs.putUShort("id", selectedId);
  char b[48];
  snprintf(b, sizeof b, "Selected thermostat %03X", selectedId);
  setStatus(b);
}

static void handleHeard(const Heard &h) {
  const drayton::Frame &f = h.frame;
  bool echo = isOwnEcho(h.endedUs);
  Serial.printf("[%lu] RX id=%03X %s%s%s%s\n", millis(), f.id, f.on() ? "ON" : "OFF",
                f.lowBattery() ? " LOW-BATTERY" : "", f.pairing ? " PAIRING" : "", echo ? " (our own signal)" : "");
  if (echo) {
    if (selfTestWaiting && f.id == SELF_TEST_ID) {
      selfTestWaiting = false;
      setStatus("Self test passed: radios working");
    }
    return;
  }

  int slot = -1;
  for (int i = 0; i < MAX_STATS && slot < 0; i++) {
    if (stats[i].id == f.id) slot = i;
  }
  for (int i = 0; i < MAX_STATS && slot < 0; i++) {
    if (stats[i].id == NO_ID) slot = i;
  }
  if (slot < 0) {  // full: reuse the one heard longest ago, but never the selected one
    uint32_t now = millis(), oldest = 0;
    for (int i = 0; i < MAX_STATS; i++) {
      if (stats[i].id != selectedId && now - stats[i].lastMs >= oldest) {
        oldest = now - stats[i].lastMs;
        slot = i;
      }
    }
    stats[slot] = Stat{};
  }
  Stat &s = stats[slot];
  if (s.count == 0 || millis() - s.lastMs > SAME_BURST_MS) s.count++;
  s.id = f.id;
  s.last = f;
  s.lastMs = millis();

  if (f.id == selectedId && heat.busy()) {
    heat.yield();
    saveHeating(false);
    setStatus(String("Test ended: thermostat sent ") + (f.on() ? "ON" : "OFF"));
  }
}

// ---- Screen ----------------------------------------------------------------

constexpr int ROW_Y = 30, ROW_H = 32, STATUS_Y = 162, BTN_Y = 190, BTN_H = 50, BTN_W = 104;

static void drawButton(int i, const char *label, uint16_t colour) {
  int x = 2 + i * 106;
  canvas.fillRoundRect(x, BTN_Y, BTN_W, BTN_H - 2, 8, colour);
  canvas.setTextColor(TFT_WHITE);
  canvas.setTextDatum(middle_center);
  canvas.drawString(label, x + BTN_W / 2, BTN_Y + BTN_H / 2 - 1, &fonts::FreeSansBold9pt7b);
}

static void draw() {
  uint32_t now = millis();
  char b[64];
  canvas.fillSprite(TFT_BLACK);
  canvas.setTextDatum(middle_left);
  canvas.setTextColor(TFT_WHITE);
  canvas.drawString("Drayton RF test", 6, 14, &fonts::FreeSansBold9pt7b);
  canvas.setTextColor(TFT_LIGHTGREY);
  canvas.setTextDatum(middle_right);
  snprintf(b, sizeof b, "receiver: %lu/s", (unsigned long)edgesPerSec);
  canvas.drawString(b, 314, 14, &fonts::Font2);

  for (int i = 0; i < MAX_STATS; i++) {
    int y = ROW_Y + i * ROW_H;
    const Stat &s = stats[i];
    bool sel = s.id != NO_ID && s.id == selectedId;
    canvas.fillRoundRect(2, y, 316, ROW_H - 3, 5, sel ? canvas.color565(0, 70, 130) : canvas.color565(30, 30, 30));
    canvas.setTextDatum(middle_left);
    if (s.id == NO_ID) continue;
    canvas.setTextColor(TFT_WHITE);
    snprintf(b, sizeof b, "%03X", s.id);
    canvas.drawString(b, 10, y + 14, &fonts::FreeSansBold9pt7b);
    if (s.count == 0) {
      canvas.drawString("selected, not heard yet", 60, y + 14, &fonts::Font2);
      continue;
    }
    canvas.setTextColor(s.last.on() ? TFT_ORANGE : TFT_CYAN);
    canvas.drawString(s.last.on() ? "ON" : "OFF", 60, y + 14, &fonts::FreeSansBold9pt7b);
    canvas.setTextColor(TFT_LIGHTGREY);
    snprintf(b, sizeof b, "%lus ago  x%lu%s%s", (unsigned long)((now - s.lastMs) / 1000), (unsigned long)s.count,
             s.last.lowBattery() ? "  LOW BATT" : "", s.last.pairing ? "  PAIRING" : "");
    canvas.drawString(b, 112, y + 14, &fonts::Font2);
  }

  canvas.setTextDatum(middle_left);
  canvas.setTextColor(TFT_YELLOW);
  String line = status;
  if (heat.active()) {
    uint32_t left = (heat.remainingMs(now) + 999) / 1000;
    snprintf(b, sizeof b, "HEAT ON for %03X, auto off in %lu:%02lu", selectedId, (unsigned long)(left / 60),
             (unsigned long)(left % 60));
    line = b;
  }
  canvas.drawString(line, 6, STATUS_Y + 12, &fonts::Font2);

  bool ready = selectedId != NO_ID;
  drawButton(0, "Self test", canvas.color565(70, 70, 70));
  drawButton(1, "Heat ON", ready ? canvas.color565(190, 70, 0) : canvas.color565(50, 50, 50));
  drawButton(2, "Heat OFF", ready ? canvas.color565(0, 90, 150) : canvas.color565(50, 50, 50));
  canvas.pushSprite(0, 0);
}

static void handleTouch() {
  if (!M5.Touch.getCount()) return;
  auto t = M5.Touch.getDetail();
  if (!t.wasPressed()) return;
  if (t.y >= BTN_Y) {
    int i = t.x / 107;
    if (i == 0) startSelfTest();
    else if (i == 1) startHeat();
    else stopHeat();
  } else if (t.y >= ROW_Y && t.y < ROW_Y + MAX_STATS * ROW_H) {
    selectStat((t.y - ROW_Y) / ROW_H);
  }
}

static void handleSerial() {
  while (Serial.available()) {
    if (Serial.read() != 'r') continue;
    uint32_t end = rawHead;
    uint32_t n = end < RAW ? end : RAW;
    Serial.printf("last %lu pulses in us (high +, low -):\n", (unsigned long)n);
    for (uint32_t i = end - n; i != end; i++) Serial.printf("%ld ", (long)rawRuns[i % RAW]);
    Serial.println();
  }
}

// ---- Arduino entry points --------------------------------------------------

void setup() {
  // Hold the transmitter silent before anything else.
  pinMode(PIN_TX, OUTPUT);
  digitalWrite(PIN_TX, LOW);

  auto cfg = M5.config();
  cfg.serial_baudrate = 115200;
  cfg.output_power = true;  // 5 V out on Port A, which powers the radios
  M5.begin(cfg);
  M5.Ex_I2C.release();  // Port A is used as two plain pins here, not I2C

  pinMode(PIN_RX, INPUT);
  txReady = rmtInit(PIN_TX, RMT_TX_MODE, RMT_MEM_NUM_BLOCKS_1, 1000000);

  M5.Display.setRotation(1);
  canvas.setColorDepth(16);
  canvas.setPsram(true);
  canvas.createSprite(320, 240);

  prefs.begin("drayton", false);
  selectedId = prefs.getUShort("id", NO_ID);
  if (selectedId != NO_ID) stats[0].id = selectedId;

  heardQueue = xQueueCreate(16, sizeof(Heard));
  xTaskCreatePinnedToCore(decodeTask, "decode", 4096, nullptr, 5, nullptr, 0);

  Serial.println("Drayton RF test. Send 'r' to print the latest raw pulses.");
  if (!txReady) setStatus("Transmitter setup failed");

  heatingSaved = prefs.getBool("heating", false);
  if (heatingSaved && selectedId != NO_ID) {
    heat.stop(millis());
    setStatus("Restarted during a test: sending OFF");
  }
}

void loop() {
  M5.update();
  handleTouch();
  handleSerial();

  Heard h;
  while (xQueueReceive(heardQueue, &h, 0)) handleHeard(h);

  bool wasActive = heat.active();
  HeatTest::Send send = heat.poll(millis());
  if (wasActive && !heat.active()) setStatus("10 minute limit reached: sending OFF");
  if (send != HeatTest::Send::None) {
    transmit(selectedId, send == HeatTest::Send::On);
    if (send == HeatTest::Send::Off && !heat.busy()) {
      saveHeating(false);
      setStatus("OFF sent");
    }
  }

  if (selfTestWaiting && millis() - selfTestAt > 1000) {
    selfTestWaiting = false;
    setStatus(edgeCount != selfTestEdges ? "Self test: not heard. Move radios apart" : "Self test: receiver silent. Check cables");
  }

  static uint32_t lastRate = 0, lastEdges = 0, lastDraw = 0;
  uint32_t now = millis();
  if (now - lastRate >= 1000) {
    uint32_t e = edgeCount;
    edgesPerSec = (e - lastEdges) * 1000 / (now - lastRate);
    lastEdges = e;
    lastRate = now;
  }
  if (now - lastDraw >= 200) {
    lastDraw = now;
    draw();
  }
  delay(5);
}

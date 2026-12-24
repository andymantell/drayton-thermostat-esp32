// Runs on a PC:  g++ -std=c++17 -Wall -Wextra -o /tmp/t test/host_test.cpp && /tmp/t
#include <cstdio>
#include <random>
#include <string>
#include <vector>
#include "../src/drayton.h"
#include "../src/heat_test.h"
using namespace drayton;
static int failures = 0;
#define CHECK(c) do { if (!(c)) { printf("FAIL line %d: %s\n", __LINE__, #c); failures++; } } while (0)

struct Run { bool level; uint32_t us; };
static std::vector<Run> toRuns(const std::string &chips) {
  std::vector<Run> r;
  for (char c : chips) {
    bool l = c == '1';
    if (!r.empty() && r.back().level == l) r.back().us += CHIP_US; else r.push_back({l, CHIP_US});
  }
  return r;
}
static std::string chipsOf(const Frame &f) {
  bool c[FRAME_CHIPS]; encode(f, c);
  std::string s; for (bool b : c) s += b ? '1' : '0';
  return s;
}
static std::vector<Frame> decodeAll(const std::vector<Run> &runs, bool flushEnd = true) {
  Decoder d; Frame f; uint32_t t = 0, e; std::vector<Frame> out;
  for (auto &r : runs) { if (d.run(r.level, r.us, t, f, e)) out.push_back(f); t += r.us; }
  if (flushEnd && d.flush(f, e)) out.push_back(f);
  return out;
}

int main() {
  // Captures published in ESPHome's source.
  const std::string on = "101010101010110001101001010101101001010101010101100101010101101001011001";
  const std::string off = "101010101010110001101001010101101001010101010101010101010110011001011001";
  CHECK(on == chipsOf({0x618, 0, 0x8}));
  CHECK(off == chipsOf({0x618, 0, 0x0}));
  auto a = decodeAll(toRuns(on)), b = decodeAll(toRuns(off));
  CHECK(a.size() == 1 && a[0].id == 0x618 && a[0].on());
  CHECK(b.size() == 1 && b[0].id == 0x618 && !b[0].on());
  // A different thermostat, captured separately by github.com/tul/drayton_controller.
  CHECK(pack({0x95A, 0, 0x8}) == 0x95A0837);
  CHECK(pack({0x95A, 0, 0x0}) == 0x95A0057);

  // Every ID, pairing flag and data value survives a round trip.
  int bad = 0;
  for (int id = 0; id < 4096; id++) for (int p = 0; p < 2; p++) for (int d = 0; d < 16; d++) {
    Frame f{uint16_t(id), uint8_t(p), uint8_t(d)};
    auto r = decodeAll(toRuns(chipsOf(f)));
    if (r.size() != 1 || r[0].id != id || r[0].pairing != p || r[0].data != d) bad++;
  }
  CHECK(bad == 0);

  // Realistic reception: noise before and after, pulses stretched, jitter and spikes.
  std::mt19937 rng(1);
  auto rnd = [&](int lo, int hi) { return std::uniform_int_distribution<int>(lo, hi)(rng); };
  int ok = 0, wrong = 0; const int N = 5000;
  for (int k = 0; k < N; k++) {
    Frame f{uint16_t(rnd(0, 4095)), 0, uint8_t(rnd(0, 1) * 8)};
    std::vector<Run> runs; int stretch = rnd(-120, 120);
    bool l = false;
    for (int i = 0; i < 200; i++, l = !l) runs.push_back({l, uint32_t(rnd(20, 900))});
    for (auto r : toRuns(chipsOf(f))) {
      uint32_t us = r.us + (r.level ? stretch : -stretch) + rnd(-60, 60);
      if (rnd(0, 39) == 0) {  // spike in the middle of a run
        runs.push_back({r.level, us / 2}); runs.push_back({!r.level, 40}); runs.push_back({r.level, us / 2 - 40});
      } else runs.push_back({r.level, us});
    }
    if (!runs.back().level) runs.back().us += 4000; else runs.push_back({false, 4000});
    l = true;
    for (int i = 0; i < 200; i++, l = !l) runs.push_back({l, uint32_t(rnd(20, 900))});
    for (auto &r : decodeAll(runs)) { if (r.id == f.id && r.data == f.data) ok++; else wrong++; }
  }
  printf("noisy frames decoded: %d/%d, wrong: %d\n", ok, N, wrong);
  CHECK(ok > N * 99 / 100); CHECK(wrong == 0);

  // Pure noise never produces a frame.
  { std::vector<Run> runs; bool l = false;
    for (int i = 0; i < 5000000; i++, l = !l) runs.push_back({l, uint32_t(rnd(300, 1700))});
    CHECK(decodeAll(runs).empty()); }

  // Heat test schedule, started just before millis() wraps round.
  { HeatTest h; uint32_t t0 = 0xFFFFF000u; int ons = 0, offs = 0; uint32_t lastOn = 0, firstOff = 0, prev = 0, maxGap = 0;
    CHECK(h.poll(t0) == HeatTest::Send::None);
    h.start(t0);
    for (uint32_t dt = 0; dt < 900000; dt += 20) {
      auto s = h.poll(t0 + dt);
      if (s == HeatTest::Send::On) { if (ons && dt - prev > maxGap) maxGap = dt - prev; prev = lastOn = dt; ons++; }
      if (s == HeatTest::Send::Off) { if (!offs) firstOff = dt; offs++; }
    }
    CHECK(ons == 11); CHECK(offs == 2); CHECK(maxGap <= 60020); CHECK(firstOff == 600000); CHECK(lastOn < firstOff); CHECK(!h.active() && !h.busy());
    h.start(5); CHECK(h.poll(5) == HeatTest::Send::On); h.yield();
    for (uint32_t t = 5; t < 700000; t += 20) CHECK(h.poll(t) == HeatTest::Send::None);
    h.start(9); h.poll(9); h.stop(10); CHECK(h.poll(10) == HeatTest::Send::Off); }

  puts(failures ? "FAILED" : "all passed");
  return failures != 0;
}

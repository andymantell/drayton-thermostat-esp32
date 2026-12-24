// Drayton Digistat RF protocol: encoder and streaming decoder.
// Plain C++ with no Arduino dependencies, so it can be tested on a PC.
//
// Frame, sent as on/off keying at 433.92 MHz, 500 us per half-bit ("chip"):
//   preamble 101010101010 | sync 1100 | 28 Manchester bits (1 = "10", 0 = "01")
// The 28 bits are: 12-bit thermostat ID, 4-bit pairing field, 4 data bits,
// 8-bit checksum. The format is documented in ESPHome's drayton_protocol.cpp.
#pragma once
#include <stddef.h>
#include <stdint.h>

namespace drayton {

constexpr uint32_t CHIP_US = 500;
constexpr uint32_t GLITCH_US = 120;     // shorter pulses are treated as noise spikes
constexpr size_t FRAME_CHIPS = 72;      // 12 preamble + 4 sync + 56 data
constexpr uint8_t DATA_ON = 0x8;
constexpr uint8_t DATA_LOW_BATTERY = 0x2;

struct Frame {
  uint16_t id = 0;      // 12-bit thermostat ID
  uint8_t pairing = 0;  // normally 0; 1 just after the thermostat's batteries go in
  uint8_t data = 0;
  bool on() const { return data & DATA_ON; }
  bool lowBattery() const { return data & DATA_LOW_BATTERY; }
};

inline uint8_t reverseBits(uint8_t v, int width) {
  uint8_t r = 0;
  for (int i = 0; i < width; i++) {
    if (v & (1u << i)) r |= 1u << (width - 1 - i);
  }
  return r;
}

// Checksum over the 20 payload bits, one nibble at a time, least significant bit first.
inline uint8_t checksum(uint32_t payload20) {
  uint16_t sum = 0;
  for (int shift = 16; shift >= 0; shift -= 4) {
    sum = (sum << 1) + reverseBits((payload20 >> shift) & 0xF, 4);
  }
  if (sum > 0x7F) sum += 1;
  return reverseBits(static_cast<uint8_t>(sum << 1), 8);
}

inline uint32_t pack(const Frame &f) {
  uint32_t payload = (uint32_t(f.id & 0xFFF) << 8) | (uint32_t(f.pairing & 0xF) << 4) | (f.data & 0xF);
  return (payload << 8) | checksum(payload);
}

inline bool unpack(uint32_t bits28, Frame &out) {
  uint32_t payload = bits28 >> 8;
  if (checksum(payload) != (bits28 & 0xFF)) return false;
  out.id = (payload >> 8) & 0xFFF;
  out.pairing = (payload >> 4) & 0xF;
  out.data = payload & 0xF;
  return true;
}

// Fills chips[] with the 72 on/off levels of a frame.
inline void encode(const Frame &f, bool chips[FRAME_CHIPS]) {
  size_t n = 0;
  for (int i = 0; i < 12; i++) chips[n++] = (i % 2) == 0;
  chips[n++] = true;
  chips[n++] = true;
  chips[n++] = false;
  chips[n++] = false;
  uint32_t bits = pack(f);
  for (int i = 27; i >= 0; i--) {
    bool one = (bits >> i) & 1;
    chips[n++] = one;
    chips[n++] = !one;
  }
}

// Feed it every run of constant level, in order. It keeps the last 64 chips and
// checks them against a whole frame after each new one, so it finds a frame
// wherever it starts and needs no gap before or after it.
class Decoder {
 public:
  // level and length of a run, and the time it started. Returns true when a frame completes.
  bool run(bool level, uint32_t us, uint32_t startedAt, Frame &out, uint32_t &endedAt) {
    if (!havePending_) {
      setPending(level, us, startedAt);
      return false;
    }
    if (us < GLITCH_US || level == pendingLevel_) {
      pendingUs_ += us;
      return false;
    }
    bool found = commit(out, endedAt);
    setPending(level, us, startedAt);
    return found;
  }

  // Call when the line has stayed at one level for a while, so the last chips of a
  // frame are not left waiting for the next edge.
  bool flush(Frame &out, uint32_t &endedAt) {
    if (!havePending_) return false;
    bool found = commit(out, endedAt);
    reset();
    return found;
  }

  void reset() {
    havePending_ = false;
    chips_ = 0;
    count_ = 0;
  }

 private:
  void setPending(bool level, uint32_t us, uint32_t startedAt) {
    havePending_ = true;
    pendingLevel_ = level;
    pendingUs_ = us;
    pendingStart_ = startedAt;
  }

  bool commit(Frame &out, uint32_t &endedAt) {
    endedAt = pendingStart_;
    uint32_t units = (pendingUs_ + CHIP_US / 2) / CHIP_US;
    if (units == 0) {
      clearChips();
      return false;
    }
    if (units > 3) {
      // Too long to be inside a frame, but a silence can hold the frame's last low chip.
      bool found = !pendingLevel_ && push(false, out);
      clearChips();
      return found;
    }
    for (uint32_t i = 0; i < units; i++) {
      if (push(pendingLevel_, out)) {
        clearChips();
        return true;
      }
    }
    return false;
  }

  void clearChips() {
    chips_ = 0;
    count_ = 0;
  }

  bool push(bool level, Frame &out) {
    chips_ = (chips_ << 1) | (level ? 1 : 0);
    if (count_ < 64) count_++;
    // The window is 4 preamble chips, 4 sync chips and 56 data chips.
    if (count_ < 64 || (chips_ >> 56) != 0xAC) return false;
    uint32_t bits = 0;
    for (int i = 27; i >= 0; i--) {
      uint8_t pair = (chips_ >> (i * 2)) & 3;
      if (pair != 1 && pair != 2) return false;
      bits = (bits << 1) | (pair == 2 ? 1 : 0);
    }
    return unpack(bits, out);
  }

  uint64_t chips_ = 0;
  int count_ = 0;
  bool havePending_ = false;
  bool pendingLevel_ = false;
  uint32_t pendingUs_ = 0;
  uint32_t pendingStart_ = 0;
};

}  // namespace drayton

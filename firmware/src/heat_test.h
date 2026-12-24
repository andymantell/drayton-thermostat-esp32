// Decides when to send on/off during a heat test. No Arduino dependencies.
#pragma once
#include <stdint.h>

class HeatTest {
 public:
  static constexpr uint32_t REPEAT_MS = 5UL * 1000;         // second copy of each command
  static constexpr uint32_t REFRESH_MS = 60UL * 1000;       // keep-alive while on
  static constexpr uint32_t MAX_ON_MS = 10UL * 60 * 1000;   // always switches off after this

  enum class Send { None, On, Off };

  void start(uint32_t now) {
    active_ = true;
    startedAt_ = now;
    schedule(now);
  }

  void stop(uint32_t now) {
    active_ = false;
    offCopies_ = 2;
    schedule(now);
  }

  // The real thermostat has spoken: stop sending anything and leave it in charge.
  void yield() {
    active_ = false;
    offCopies_ = 0;
    pending_ = false;
  }

  bool active() const { return active_; }
  bool busy() const { return pending_; }
  uint32_t remainingMs(uint32_t now) const {
    uint32_t gone = now - startedAt_;
    return (!active_ || gone >= MAX_ON_MS) ? 0 : MAX_ON_MS - gone;
  }

  // Call often. Returns what to transmit now, if anything.
  Send poll(uint32_t now) {
    if (active_ && now - startedAt_ >= MAX_ON_MS) stop(now);
    if (!pending_ || now - setAt_ < wait_) return Send::None;
    if (active_) {
      bool first = wait_ == 0;
      setAt_ = now;
      wait_ = first ? REPEAT_MS : REFRESH_MS;
      return Send::On;
    }
    offCopies_--;
    pending_ = offCopies_ > 0;
    setAt_ = now;
    wait_ = REPEAT_MS;
    return Send::Off;
  }

 private:
  void schedule(uint32_t now) {
    pending_ = true;
    setAt_ = now;
    wait_ = 0;
  }

  bool active_ = false;
  bool pending_ = false;
  uint8_t offCopies_ = 0;
  uint32_t startedAt_ = 0;
  uint32_t setAt_ = 0;
  uint32_t wait_ = 0;
};

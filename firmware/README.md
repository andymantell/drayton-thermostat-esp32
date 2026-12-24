# Drayton RF test firmware

Test firmware for an M5Stack CoreS3 SE. It listens for Drayton Digistat RF
thermostats, lets you pick one, and sends that thermostat's own on/off messages to
its boiler receiver (Digistat SCR).

It is a radio test, not a thermostat. It does not read or control temperature.

## Parts and wiring

- M5Stack CoreS3 SE
- M5Stack Unit RF433T (transmitter)
- M5Stack Unit RF433R (receiver)
- M5Stack 1-to-3 Grove hub

Plug the hub into the CoreS3 SE's Port A, then both radios into the hub, in any
order. The transmitter uses the yellow wire (G2) and the receiver the white one (G1),
so they do not clash. Keep the radios as far apart as the cables allow.

The pins are set at the top of `src/main.cpp`.

## Flashing

With [PlatformIO](https://platformio.org/): `pio run -t upload`, from this folder.

If the board is not found, hold the reset button on the bottom until the green light
comes on, then release it to enter download mode.

## Running the test

The existing thermostats and receivers stay as they are. No re-pairing is needed.

1. **Self test.** Tap *Self test*. The receiver should hear the transmitter. A failure
   can also mean the radios are too close together, so move them apart and retry.
2. **Listen.** Turn one thermostat's setting up until it calls for heat, then back
   down. Its ID should appear in the list as ON, then OFF. Do the same for the other.
   A neighbour's Drayton could show up too, so only use IDs that react to your own
   thermostat.
3. **Take over.** Tap the thermostat's row to select it, then *Heat ON*. Its receiver's
   green "On" light should come on and the heating should start. *Heat OFF* stops it.

*Heat ON* works like this:

- The command is repeated after 5 seconds, then every minute.
- It switches off by itself after 10 minutes.
- If the real thermostat sends anything, the test ends and the thermostat is back in
  charge. Users report that thermostats transmit about every 5 minutes, so expect this.
- If the CoreS3 SE restarts during a test, it sends OFF when it comes back.

If the CoreS3 SE loses power while the heating is on, nothing sends OFF. The author of
[drayton_controller](https://github.com/tul/drayton_controller) found that their SCR
switches off by itself when the messages stop, but gives no exact time. Stay nearby
during the test. You can also check this: switch on, unplug the CoreS3 SE, take the
batteries out of that thermostat and time how long the green light stays on. Press the
receiver's override button if you need to switch it off.

## If no thermostat appears

Connect a serial monitor (115200 baud) and send `r` just after changing the
thermostat. It prints the latest raw pulse lengths, which show whether a signal is
arriving. Drayton pulses are multiples of 500 us.

## Tests

The encoder, decoder and heat-test timing have no hardware dependencies:

    g++ -std=c++17 -Wall -Wextra -o /tmp/drayton_test test/host_test.cpp && /tmp/drayton_test

They are checked against captured messages from two different Digistat thermostats,
published by ESPHome and by drayton_controller.

## Protocol

The message format comes from the notes in ESPHome's
[drayton_protocol.cpp](https://github.com/esphome/esphome/blob/dev/esphome/components/remote_base/drayton_protocol.cpp).
See the top of `src/drayton.h` for a summary.

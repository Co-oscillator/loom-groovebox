# Bluetooth MIDI (BLE-MIDI)

Loom Android can pair with BLE-MIDI controllers and keyboards from **Settings → MIDI → Bluetooth MIDI → PAIR**.

## How it works

Android's platform MIDI service already implements the BLE-MIDI transport
(service `03B80E5A-EDE8-4B33-A751-6CE34EC4C700`). Loom only has to:

1. Scan for that service (`BluetoothLeScanner`).
2. Call `android.media.midi.MidiManager.openBluetoothDevice()`.
3. Keep the returned `MidiDevice` alive.
4. Let the existing MIDI registry open its ports and feed the normal router.

There is no app-side GATT client or BLE-MIDI packet parser. A BLE device is a
normal `MidiDevice` once opened, so per-device routing, channel filters, the
MIDI monitor, clock, and MIDI-learn work unchanged.

Device ids are stable across reconnects: `ble:<Bluetooth address>`.

## Permissions

- Android 12+ (`API 31`): `BLUETOOTH_SCAN` (with `neverForLocation`) and
  `BLUETOOTH_CONNECT`.
- Android 8–11 (`API 26–30`): legacy `BLUETOOTH`/`BLUETOOTH_ADMIN` plus
  runtime `ACCESS_FINE_LOCATION`; the system Location switch must also be on
  for BLE scans to return results.

The pairing dialog requests these when needed.

## Reconnect behaviour

The last successfully opened controller is remembered in
`SharedPreferences("loom_ble_midi")`. On the next launch (once permission is
granted) Loom tries to reopen it silently. Tapping **DISCONNECT** forgets the
device so the next launch does not auto-connect.

## Limitations

- **Control only.** BLE-MIDI carries no audio; the phone still makes the sound.
- Latency depends on the controller and phone connection interval (typically a
  few milliseconds to ~20 ms). Fine for knobs/pads, usable for keys, but not
  as tight as USB.
- MIDI clock over BLE is jitter-prone; prefer USB for clock-critical setups.
- If a controller does not appear, pair it once in Android's Bluetooth
  settings first. Some controllers only advertise while in pairing mode.
- Some OEM Bluetooth stacks are quirky. Opening the controller with a
  third-party BLE-MIDI pairing app also works: once Android's MIDI service has
  it open, Loom's normal device discovery picks it up.
- The Android emulator has no Bluetooth, so this needs a real phone.

## Note routing

Incoming notes use the normal per-track MIDI input settings. Pad controllers
that default to **MIDI channel 10** (including the Donner StarryPad Mini) are
supported: channel 10 is not treated as an internal/ghost channel. Only
low-velocity notes (1–16) inside the on-screen pad range are ignored as ghost
input.

## Test checklist

1. Put the controller in pairing mode.
2. Settings → MIDI → Bluetooth MIDI → PAIR → SCAN.
3. Tap **CONNECT** on the device.
4. Play keys/pads; confirm the Settings MIDI monitor shows the input bytes.
5. Move a knob/CC; confirm the assigned parameter responds.
6. Send clock/notes from Loom; confirm the controller receives them (if supported).
7. Kill and relaunch Loom; confirm the saved device reconnects.
8. Tap **DISCONNECT**; confirm the device disappears and does not auto-connect
   after the next launch.

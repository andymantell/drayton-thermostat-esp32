# AWS link design

How the Android app and the thermostats exchange settings and status through AWS IoT
Core. Nothing has been deployed or tested on real hardware. The AWS part is written in
[`infra/`](../infra/README.md), which lists the exact notification messages.

## Summary

- Each thermostat (an M5Stack CoreS3 SE) opens one outgoing encrypted connection to AWS.
  Nothing at home accepts connections from the internet.
- The thermostat keeps its own copy of the weekly schedule and makes every heating
  decision. AWS only passes on settings and status.
- The app always sends the whole week, not patches. Short-term changes go in a separate
  override that expires, and a change to one future date replaces that date only.
- Settings and status are held in [AWS IoT Device Shadows][shadows], which are small JSON
  documents that stay available while the thermostat is offline.
- The app can graph the last 48 hours of temperature and humidity for each floor. The
  thermostat records them and uploads them as a third shadow, so no database is needed.
- One master switch stops both thermostats from ever calling for heat, and they carry on as
  temperature monitors.
- Both phones are notified of an override, with a button to go back to the schedule. This
  uses web push, which Google delivers free and without a Firebase project.
- Estimated AWS cost is about $0.22 a month for two thermostats.

```mermaid
flowchart LR
    app[Android app] -- "HTTPS, Cognito sign-in" --> shadow[(Device Shadows<br/>settings, status, history)]
    esp[Thermostat] -- "outgoing MQTT over TLS,<br/>device certificate" --> shadow
    esp -- 433 MHz --> scr[Drayton SCR receiver]
    scr --> boiler[Boiler]
```

## Decisions

Agreed by Andy on 24 December 2026:

- One thermostat per floor, each with its own CoreS3 SE.
- 16 °C is held when the time is unknown.
- Two people use the app, on two Android phones, each with their own login.
- All the parts are bought in one go. See [Hardware](#hardware).
- Temperatures can be changed on the thermostat as well as in the app. Turning one up on
  the thermostat lasts until the scheduled bedtime change.
- One master switch turns the heating off on both floors, for the summer. After that it
  never comes on, and the system only monitors temperature.
- There is no frost protection. Instead, if the heating is off and a room drops below
  10 °C, both phones get a warning.
- For holidays, Away holds one temperature on both floors, 15 °C unless changed, until a
  chosen date and time.
- Both phones are told if a temperature sensor fails or a thermostat stays offline, whether
  the heating is on or off.
- When a temperature is overridden, both phones get a notification with a button to go back
  to the schedule.
- Andy's existing AWS account, in the London region (`eu-west-2`).

Still to settle:

- **What the SCR does when messages stop.** This needs a test on the real receivers, and
  the result can change the design. See
  [If the thermostat fails while heating](#if-the-thermostat-fails-while-heating).

Defaults chosen for details Andy hasn't specified:

| Situation | Default |
|---|---|
| Turned **down** rather than up | Same rule: it lasts until bedtime. |
| Changed **after bedtime** | Lasts until the next scheduled change, normally the morning, so it doesn't run through the next day. |
| App and thermostat both make a change | The most recent one wins, even if the thermostat was offline. |
| Master switch is off | The thermostat shows "Heating off" and its temperature buttons do nothing. Only the app can switch the heating back on. |
| Who is notified of an override | Both phones, including the one that set it. |
| Temperature changed during Away | It lasts as long as usual, then Away resumes. |
| Ending Away early | In the app only, on either phone. |
| Away and notifications | No notification. Both apps show Away until it ends. |
| Cold warning repeats | Once a day while the room stays cold. |
| Cold warnings stop | At 10.5 °C, or when the heating is switched on. |
| Fault messages | One each time: straight away for a failed sensor, or after 6 hours for an offline thermostat. |
| One date is changed on the graph | No notification. Those are for overrides only. |
| Bedtime is moved while an override is running | The override keeps its original end time. |

## Hardware

The CoreS3 SE's [documentation][cores3se] lists no temperature sensor. Its only Grove
socket, Port A, has two signal wires, and the radios use both: G2 to transmit and G1 to
receive. An I2C sensor also needs two, so it can't join them on the hub.

M5Stack units stack through the M5-Bus connector underneath, which brings out more pins.
A base stacked there adds two more Grove sockets, Port B and Port C.

**Recommendation:** stack an M5Stack [Base DIN][base-din] under each thermostat and plug
an [ENV III][env3] sensor into its Port C.

| Socket | Used for | Yellow wire | White wire |
|---|---|---|---|
| Port A | Both radios, through the hub, as in the radio test | G2, transmit | G1, receive |
| Port B | Spare | G9 | G8 |
| Port C | ENV III sensor | G17, I2C data | G18, I2C clock |

- **No clash with the radios or the built-in chips.** The screen's touch panel, clock and
  power chips share a separate I2C bus on G11 and G12. The ESP32-S3 has
  [two I2C controllers][i2c], so the sensor gets its own.
- **Accuracy:** the ENV III's SHT30 is typically within ±0.2 °C and ±2% relative
  humidity. Heating decisions use only the temperature. Humidity is for display.
- **Placement:** use the 20 cm cable to keep the sensor away from the case, because the
  screen and processor give off heat. Compare it with a room thermometer.
- **Mounting:** the base comes with ears for fixing it to a wall.
- **Battery:** the base also has a 500 mAh battery, which could keep the thermostat and
  its clock running through a short power cut. How long it lasts is unknown.

M5Stack's [Stack Compatibility tool][stack] offers this base for the CoreS3 SE and flags no
conflict, and The Pi Hut [suggests it][pihut-se] too. The combination has not been tried
here.

Alternatives considered:

- **[M5GO Bottom3][bottom3]:** the same tool also offers it for the SE. It has the same two
  sockets on the same pins and the same size battery, but adds lights, an infrared
  transmitter and a magnetic charging connector instead of wall-mounting ears.
- **[Base BTC][btc]:** this has the sensor built in, but the tool does not offer it for
  the SE. It would also keep the sensor close to the warm electronics.
- **Radios on Ports B and C, sensor on Port A:** this works on paper too, but the radio
  test's pins would have to change for no gain.

**Parts to buy for both thermostats:** 2 CoreS3 SE, 2 Base DIN, 2 ENV III, 2 RF433T
transmitters, 1 RF433R receiver and 1 Grove hub. Andy's existing CoreS3 SE is in use
elsewhere, so it can be borrowed for testing but is not one of the two.

The finished thermostat only needs the transmitter. The receiver is for the radio test
and for reading the existing thermostats' IDs, so one receiver and one hub can be moved between the two.
Without a receiver, the sensor still can't share Port A, because the transmitter occupies
one of its two signal wires.

## Settings and status format

Each thermostat is one AWS IoT "thing", named `upstairs` or `downstairs`, with three named
shadows:

| Shadow | Written by | Contains |
|---|---|---|
| `settings` | App (`desired`), thermostat (`reported`) | Mode, schedule, override, fallback temperature |
| `status` | Thermostat (`reported`) | Current temperature and humidity, whether it is calling for heat, faults |
| `history` | Thermostat (`reported`) | The last 48 hours of temperature and humidity |

They are separate because every write raises a shadow's version number. The app uses that
number to avoid overwriting someone else's change, and frequent status updates in the
same shadow would cause false conflicts.

### Settings

```json
{
  "state": {
    "desired": {
      "schema": 1,
      "mode": "auto",
      "fallback": 160,
      "week": [
        [["06:30", 200], ["08:30", 170], ["17:00", 205], ["22:30", 160, "bed"]],
        [["06:30", 200], ["08:30", 170], ["17:00", 205], ["22:30", 160, "bed"]],
        [["06:30", 200], ["08:30", 170], ["17:00", 205], ["22:30", 160, "bed"]],
        [["06:30", 200], ["08:30", 170], ["17:00", 205], ["22:30", 160, "bed"]],
        [["06:30", 200], ["08:30", 170], ["17:00", 205], ["23:00", 160, "bed"]],
        [["08:00", 200], ["23:00", 160, "bed"]],
        [["08:00", 200], ["22:30", 160, "bed"]]
      ],
      "dates": [
        ["2026-12-31", [["08:00", 200], ["17:00", 210], ["23:45", 160, "bed"]]]
      ],
      "override": { "target": 210, "until": 1798221600, "setAt": 1798214400, "by": "app" },
      "away": { "target": 150, "until": 0 }
    }
  }
}
```

| Field | Meaning |
|---|---|
| `schema` | Format number. A thermostat rejects a number it doesn't know. |
| `mode` | `auto` follows the schedule. `off` never calls for heat. See [Master switch](#master-switch). |
| `fallback` | Temperature to hold when the time is unknown. |
| `week` | Seven days, Monday first. Each entry is a local start time and a temperature, in time order. A temperature runs until the next entry, across midnight if needed. Each day has 1 to 10 entries. `"bed"` marks a bedtime change, and a week needs at least one. |
| `dates` | Up to seven replacement days, in date order. Each is a UK date and a list of entries like those in `week`. Empty if there are none. See [Changing one date](#changing-one-date). |
| `override` | Hold `target` until `until`. `setAt` is when it was requested. `by` is `app` or `device`, so that the app can show where it was set. |
| `away` | Hold `target` until `until`, underneath any override. 0 in `until` means not away. See [Away](#away). |

- **Temperatures are whole tenths of a degree** (`205` is 20.5 °C). Decimals can be
  rounded differently on each side, and AWS would then report a difference that never clears.
- **Override times are UTC epoch seconds. Schedule times are UK local time.** The
  thermostat applies GMT and BST itself, so 06:30 stays 06:30 when the clocks change.
- **The week is one array on purpose.** AWS [replaces arrays whole][document] but merges
  objects key by key. An array can't end up as a mix of two schedules.
- **Bedtime is marked, not guessed.** The last change of the day isn't always bedtime, and
  a late one can fall after midnight, in the next day's list. The app marks the last
  change of each day by default, and people can move the marker.
- **`dates` is also an array,** so removing a date changes the array and the thermostat is told.
  Check early in the build that AWS keeps an empty array and reports it as a difference.
- **An override or Away is cancelled by setting `until` to 0, not by deleting it.** AWS leaves
  fields that exist only in `reported` out of the difference it sends, so the thermostat
  would not be told about a deletion.

The thermostat checks every field before using a document. Temperatures must be between
5 and 30 °C. If anything is invalid it keeps its current settings and adds `settings` to
`error` in its status. There is one exception: `"mode": "off"` is obeyed even if the rest of the document
is invalid.

### Confirming a change

`reported` in the `settings` shadow holds exactly what the thermostat is running. The app
shows a change as "sent" until `reported` matches `desired`, then as "active".

### Status

```json
{
  "state": {
    "reported": {
      "temp": 193,
      "humidity": 47,
      "target": 205,
      "source": "schedule",
      "calling": true,
      "error": "",
      "cold": 0,
      "uptime": 86400,
      "rssi": -61,
      "fw": "0.1.0"
    }
  }
}
```

- `humidity` is a whole percentage.
- `source` is `schedule`, `override`, `away`, `fallback`, `off`, `waiting` (no settings yet) or `fault`.
- `calling` means the thermostat is asking for heat. The Drayton radio link is one-way,
  so the app must not claim that the boiler is on.
- `error` is a list of codes separated by commas, or empty. `sensor` means the temperature
  sensor has failed, and both phones are told. `settings` means the settings from AWS were
  invalid, and shows in the app only.
- `cold` is 0 normally. It counts the cold warnings that are due, and is explained under
  [Cold warnings](#cold-warnings).
- Status is sent every 5 minutes, and straight away when `target`, `source`, `calling`,
  `error` or `cold` changes.
- "Last seen" comes from the timestamp that AWS puts on `uptime`, so it doesn't rely on
  the thermostat's clock. The app shows the thermostat as offline after 15 minutes.

AWS also describes a [connected flag][app-shadows] driven by a disconnect message. It
needs an extra rule, and AWS warns that those messages can arrive out of order. "Last seen"
is simpler and also catches a thermostat that is connected but stuck.

### History

The other shadows hold only the current state, so past readings need their own. A
shortened example, with three readings missing in the middle:

```json
{
  "state": {
    "reported": {
      "schema": 1,
      "start": 1798041600,
      "step": 600,
      "temp": "193,194,195,,,,188,189",
      "humidity": "47,47,48,,,,52,52"
    }
  }
}
```

- **Recording:** the thermostat averages its readings over each 10 minutes and keeps the
  last 288 averages, which is 48 hours. `start` is the UTC time of the first one and
  `step` is the gap in seconds, so each reading's time comes from its position.
- **Uploading:** it sends the whole 48 hours every 10 minutes. As with the schedule, a
  missed upload is put right by the next one.
- **Gaps:** a missing reading is an empty place between commas. The lists are text because
  AWS [doesn't allow empty values][document] in arrays. The app leaves a break in
  the line and never draws across a gap.

| Situation | Effect on the graph |
|---|---|
| Internet, AWS or Wi-Fi down for under 48 hours | No gap. The thermostat keeps recording and uploads everything when it reconnects. Until then the graph stops at the last upload. |
| Offline for longer | The most recent 48 hours are kept. |
| Restart | The thermostat reads its own history back from AWS and carries on, leaving a gap for the time it was off. |
| Restart while offline | Readings since the last upload are lost, and show as a gap. |
| Time unknown after a power cut | Readings are kept with the time since starting, and dated once the clock is set. |
| Sensor fault | A gap until it is fixed. |

**Drawing the graph:** the past comes from `history`. The future target, in grey, is worked
out by the app from `settings`: the weekly schedule, any replacement days, any active override,
Away and the mode. It needs no extra data. The past target isn't recorded, so the graph can't show what the
setting used to be.

**Keeping more than 48 hours:** a shadow has room for about a week at most. Months of history
would need a database, such as DynamoDB fed by an AWS IoT rule. That can be added later
without changing the other shadows.

### Size

The example settings above are well under 1 KB. A week with the maximum 70 entries plus
seven full replacement days, held in both `desired` and `reported`, is about 4.7 KB. A full 48 hours of
history is about 2.1 KB. The [limit][quotas] is 8 KB per shadow.

## Keeping in step

On every connection, the thermostat:

1. Subscribes to its `settings` replies and change notices.
2. Fetches the whole `settings` document and checks it.
3. Keeps whichever override has the later `setAt`, its own or the one from AWS.
4. Saves and applies the result, and reports what it is now running. If its own override
   won, it writes that to `desired` too.

A change notice (`delta`) is only a prompt to repeat steps 2 to 4. It is not applied
directly, so a lost or out-of-order notice does no harm. AWS does not guarantee the
[order of these messages][shadows].

It also fetches the document once a day. This is the daily full sync from the original
idea, kept as a safety net.

**Two people editing at once:** the app sends the version number that it last read. If
the settings have changed since, AWS rejects the write with a [409 conflict][errors]. The
app then reloads. If only the override had changed, it sends the edit again by itself.
Otherwise it asks the person to try again.

## Changing one date

People can drag the future part of the graph to change temperatures. The app then asks
whether the change is for "Just this once" or, for example, "Every Thursday".

| Choice | What is stored |
|---|---|
| Every Thursday | The dragged change goes into Thursday in `week`. If that date had its own replacement day, it is removed. |
| Just this once | A replacement day for that date goes into `dates`. `week` isn't touched. |

An override can't do the second job, because it always starts straight away. A replacement
day is a full copy of that day's entries with the change made, so a whole day can be
reshaped at once.

- **Which list applies:** the thermostat uses a date's replacement day if there is one, and
  the weekday from `week` otherwise. The last temperature of a day still runs on
  until the first entry of the next day.
- **Changes that cross midnight** create a replacement day for each date they touch.
- **Later weekly edits** don't alter a date that has already been replaced. The app marks
  replaced days and offers to return them to normal.
- **Bedtime:** the markers are copied with the day and move if their entry is dragged. A
  temperature set on the thermostat lasts until the bedtime of the day that applies, so in
  the example above it would last until 23:45 on 31 December.
- **Expiry:** the thermostat ignores a date once it has passed. The app deletes it the next
  time it saves, but not until the following day is over, because its last temperature may
  still be running after midnight.

**With an override:** a running override comes first, and the replacement day applies when it
ends. If someone drags a part of today that a running override covers and picks "Just this
once", the app writes what the graph shows, including the override's temperature, into
today's replacement day and cancels the override in the same update. With "Every Thursday",
only the dragged change is stored and the override carries on.

**With an offline thermostat:** replacement days that it already has work without the
internet. A new one waits in AWS, and the app shows it as "sent" until the thermostat
confirms. If the date passes first, the change never happens.

**With the master switch off:** replacement days are kept but do nothing. Any still in the
future apply when the heating is switched back on.

## Away

Away holds one temperature on both floors until a chosen date and time. It starts straight
away, and the app suggests 15 °C.

The app writes `away` to both thermostats and cancels any running override in the same
update. Both apps then show "Away until 3 January, 16:00" with the option to end it. As with
the master switch, the app retries if one write fails, and shows any floor that hasn't
confirmed.

- **It has its own field, separate from `override`.** If someone turns a floor up during
  Away, that floor holds the new temperature until bedtime and then goes back to Away. If Away
  were an ordinary override, the change would replace it, and an empty house would go back to
  its normal schedule.
- **Order:** an override comes before Away, and Away comes before the weekly schedule and
  replacement days. Those are kept, and apply again when Away ends.
- **Buttons:** during Away, "Back to schedule" reads "Back to Away", on the thermostat and
  in notifications.
- **The graph** shows the Away temperature in grey until it ends. Dragging is turned off for
  that period, because the schedule underneath isn't what is running.
- **Ending:** each thermostat ends Away by itself at the chosen time, even without internet,
  and the schedule resumes. The house starts warming up then, so the time should be
  a little before people get home.
- **An offline thermostat** that hasn't received Away carries on with its schedule. One that
  has received it carries on with Away, and can't be told about an early end until it
  reconnects.
- **After a power cut** the fallback of 16 °C applies until the time is known, as usual.
- **Master switch:** switching the heating off also ends Away.

## Changes made on the thermostat

Buttons on the screen raise or lower the target in 0.5 °C steps, between 5 and 30 °C. This
creates an override and never edits the weekly schedule or a replacement day.

**How long it lasts:**

- Before bedtime, it lasts until the next change marked `"bed"`.
- If the current schedule entry is itself marked `"bed"`, it lasts until the next
  scheduled change.
- If no bedtime falls in the next 24 hours, it lasts until the next scheduled change.

For example, with bedtime at 22:30 and a 06:30 morning change, turning it up to 21 °C at
18:00 holds 21 °C until 22:30, straight through any changes in between. Doing the same at
23:00 holds it until 06:30.

The thermostat works out the end time once and stores it in `until`. A "Back to schedule"
button cancels an override, including one set in the app. An override set in the app uses
the same end time unless the person picks another.

**How it reaches the app:** the thermostat applies the change at once, then writes the
override to both `desired` and `reported`. An open app shows it at its next check, within
about 10 seconds. While the thermostat is offline the app can't know about the change.

**If both change it:** the later `setAt` wins, and a cancellation counts as a change. For
example, if someone sets 21 °C on an offline thermostat at 18:00 and someone else sets
19 °C in the app at 19:00, the thermostat switches to 19 °C when it reconnects. This is the
same result as if it had been online. If the winning override has already ended, the
schedule resumes.

- When writing to `desired`, the thermostat sends the version number it last read. If
  AWS rejects it, the thermostat fetches the document and compares again, so it can't
  overwrite a newer change from the app.
- `setAt` from the app relies on the phone's clock. The thermostat treats a time in the
  future as "now", so a wrong clock can't block later changes. If the times are equal, the
  copy in AWS wins.

**If the time is unknown:** the end time can't be worked out, so the chosen temperature
replaces the fallback temperature for up to 12 hours. When the clock is set, it becomes a
normal override, dated from when the button was pressed. A restart before then loses it.

## Master switch

The app has one switch for the whole house. Switching it off sets `mode` to `off` for both
thermostats and cancels any override or Away. From then on neither thermostat calls for heat:

| Situation | Why it stays off |
|---|---|
| Time unknown | Mode is checked before anything else, so the 16 °C fallback isn't used. |
| Restart or power cut, with or without internet | The mode is saved in flash and loaded before the first decision. |
| Someone uses the thermostat's screen | The temperature buttons do nothing. |
| An override arrives late, for example from a phone that was offline | It is ignored. |
| The room gets very cold | There is no frost protection, only a [cold warning](#cold-warnings) on both phones. |
| New, replaced or wiped thermostat with no saved settings | It never heats until it has received its settings from AWS. |
| An app with old information saves a schedule | Only the master switch writes `mode`, so a schedule change can't turn the heating back on. |

While off, each thermostat keeps repeating "off" to its SCR. Readings, history and sensor
faults carry on. The app hides the temperature controls and the grey future line, and the
weekly schedule is kept. Switching back on sets `mode` to `auto`, clears any old override
and resumes the schedule.

**If a thermostat is offline when it is switched off,** it can't know, and it may keep
heating to its saved schedule until it reconnects. It then switches off straight away. The
app keeps the two floors separate, using each thermostat's own `reported` mode:

- "Heating off" appears only when both thermostats have confirmed.
- Until then it shows, for example, "Upstairs off. Downstairs not confirmed, last seen
  14:20. It may still heat."
- If only one of the app's two writes reaches AWS, it keeps retrying the other.

To be certain while a thermostat is offline, switch the heating off at the boiler.

**What this can't control:** the override button on the SCR itself, an old Drayton
thermostat that is still paired and has batteries, and the boiler's own controls.

## Override notifications

When an override takes effect, both phones show a notification, such as "Upstairs: 21 °C
until 22:30. Set on the thermostat." It has a **Back to schedule** button. There is
one notification per floor, and a further change updates it without another sound.

```mermaid
flowchart LR
    t[Thermostat reports<br/>its override] --> s[(settings shadow)]
    s --> rule[AWS IoT rule] --> fn[Lambda function] --> push[Google's<br/>push servers] --> p[Both phones]
    p -- Back to schedule --> s
```

**Reaching a closed app:** Android apps can't hold their own connection open when closed,
so messages go through the connection that Google Play services already keeps open. They are sent
as web push, the standard that websites use. AWS signs each message with its own key pair, so
there is no Firebase project, Google account or Google key to manage.

1. The thermostat writes its override to `reported`, whether it was set on its screen or in
   the app. Both cases take the same route from here.
2. An AWS IoT rule passes the change to a small Lambda function.
3. The function sends a high-priority message to each phone. Google [tries to deliver
   these immediately][fcm-priority], even if the phone is asleep.
4. The app builds the notification itself, because it needs the button and the end time.

Using `reported` means a notification describes what the thermostat is really doing. If
the thermostat is offline, the notification comes when it reconnects, or not at all if the
override has already ended.

**The button:** it works without opening the app. The app cancels the override in the
`settings` shadow, exactly as its own screen does, and the thermostat picks that up in the
usual way. If the phone has no signal, the app retries when it does. The notification
shows "Going back to schedule" until the thermostat confirms. If someone has set a newer
override since, the app shows that one instead of cancelling it.

**When it clears:**

| Event | How it clears |
|---|---|
| The override reaches its end time | The phone [removes it by itself][notif-timeout] at that time, so no message is needed. |
| Cancelled in either app, by the button or on the thermostat | The thermostat reports the cancellation, and the function tells both phones to clear it. This message has normal priority, so a sleeping phone may clear it late. |
| Master switch turned off | The same, because this cancels the override. |
| Swiped away | It is removed from that phone only. The override carries on. |

Messages can arrive twice or out of order, so each carries `setAt` and the app ignores any
older than the last one it saw. Android can still delay or drop a message, so the app's own
screen is always the reference.

**Setup it needs:**

- A key pair for signing messages, made by a script. The private key is kept encrypted in AWS
  Systems Manager Parameter Store and never in this repository. The app contains the public key.
- The [UnifiedPush][unifiedpush] library in the app, which gets the phone's address from Google
  Play services using that public key.
- Permission on each phone: Android 13 and later [ask before showing
  notifications][notif-permission].
- A list of the two phones. Each app registers its address and encryption keys in a shadow
  named `phones`, on a third "thing" named `household`, along with the person's Cognito
  identity ID. The script that removes a person's login uses that ID to remove their phones too.
  The format is in the [infrastructure README](../infra/README.md#registering-a-phone).

Google delivers the messages but can't read them, because each is encrypted for one phone.

**Tested** on Andy's phone (Android 17) on 24 December 2026, with a small separate app and no
Firebase project. Three messages each arrived within 0.3 seconds, two of them with the screen
off. The phone was not in Android's deepest sleep for any of them, so that is still to be seen.

**The risk:** Google documents web push without a Firebase project for websites, not for Android
apps, so it could stop working. The fallback is Firebase Cloud Messaging with a free Firebase
project. That would change how the app registers and how the function sends, but nothing else.
Amazon SNS doesn't avoid this, because it also [needs a Firebase project][sns-fcm] for Android.

## Cold warnings

With the heating switched off, both phones get a warning if a room drops below 10 °C, such as
"Downstairs is 9.8 °C and the heating is off." Tapping it opens the app, where the heating can
be switched on. Nothing heats automatically.

It uses the same route as the override notifications: IoT rule, Lambda function, web push. It has
its own Android notification category, so that it can have a different sound.

- **When it is sent:** the thermostat decides. After 10 minutes below 10 °C with its mode
  `off`, it sets `cold` to 1. The rule passes any change in `cold` to the function.
- **Repeats:** while the room stays cold, the thermostat adds 1 every 24 hours, and each
  change sends the warning again. Swiping it away therefore hides it until the next day. The
  count is saved in flash, so a restart doesn't send an extra warning.
- **Clearing:** `cold` returns to 0 at 10.5 °C or when the heating is switched on, and the
  function clears the warning on both phones. The half-degree gap stops repeated warnings when
  the temperature hovers around 10 °C.
- **If a warning is missed:** the function records the last count it sent, so its hourly
  check can send it again.
- **Each floor** is separate.

This is a warning, not protection. It won't arrive if AWS or Google has a fault, or if a phone
is off, has no signal or blocks the app's notifications. A thermostat that is offline or has
no working sensor can't send it either, which the next section covers.

## Fault messages

Both phones are told about these faults whether the heating is on or off. The wording says
what the fault means at the time:

| Fault | Heating on | Heating off |
|---|---|---|
| Temperature sensor failed | "Downstairs can't read the temperature, so it has stopped heating." | "Downstairs can't read the temperature, so it can't warn you if it gets cold." |
| Thermostat offline for 6 hours | "Downstairs has been offline since 14:20. It may still be heating to its saved schedule, but changes won't reach it." | "Downstairs has been offline since 14:20, so it can't warn you if it gets cold." |

- **Failed sensor:** the thermostat is still online, so the rule passes a change in its
  `error` to the function straight away. Only the `sensor` code sends a message. `source`
  can't be used for this, because it stays `off` while the heating is off.
- **Offline:** AWS can't tell whether the cause is power, Wi-Fi, the internet or the
  thermostat itself. A second trigger runs the function every hour to check when each
  thermostat was last seen.
- **On or off** is taken from the setting that the app asked for, because an offline
  thermostat may not have received it. If it was switched off but never confirmed, the
  message adds that it may still be heating.
- **Each is sent once** and clears when the sensor or connection recovers. Switching the
  heating on or off doesn't send it again. The function records what it has sent in a shadow
  named `alerts` on the `household` thing.
- **After recovery:** if a thermostat reconnects to a cold room with the heating off, the cold
  warning follows.

## Screen

- The screen turns off after 30 seconds without a touch. Heating, the radio and the AWS
  connection carry on as normal.
- A tap wakes it. That first tap only wakes the screen, so it can't change the
  temperature by accident.
- It also wakes by itself if a fault appears, then turns off again as usual. The fault
  stays on display the next time it is woken, until it clears.

M5Stack's display library [switches off the backlight's supply][m5gfx] at brightness 0,
and the touch panel is a separate chip, so touch should keep working with the backlight
off. This has not been tried on the hardware. A dark screen should also put less heat near the sensor.

## Behaviour offline and after a restart

The latest valid settings are saved in flash whenever they change. The thermostat works
down this list and uses the first line that applies:

1. Mode is `off`: never call for heat.
2. No saved settings: don't call for heat, and show that it is waiting for settings.
3. No valid temperature reading: stop calling for heat and show a fault.
4. Time unknown: hold the fallback temperature, or one just set on the screen.
5. An override is active: hold its target.
6. Away is active: hold the Away temperature.
7. Otherwise: follow the schedule, using the replacement day if today has one.

| Situation | What happens |
|---|---|
| Master switch is off | No heat in any of the situations below. |
| Internet or AWS down | Heating carries on from the saved schedule, including any override already received. App changes wait in the shadow. |
| Wi-Fi down | The same. The thermostat keeps retrying, with increasing gaps between attempts. |
| Restart without losing power | Saved settings load. The ESP32-S3's internal clock [survives any reset except a power-on reset][time], so the schedule resumes at once. |
| Power cut, internet back afterwards | The fallback temperature is held until the time arrives from the internet, then the schedule resumes. |
| Power cut, internet still down | The fallback temperature is held until the internet returns. |
| First start, or saved settings lost | No heat until settings arrive from AWS. Holding 16 °C here could turn the heating on in summer. |
| Temperature sensor fails | No heat until it is fixed. The fault shows on the screen and in the app, and both phones get a [message](#fault-messages). |

**The clock:** the CoreS3 SE has a clock chip (BM8563), but its [documentation][cores3se]
shows no battery and doesn't say whether the chip has backup power. Assume that it
forgets the time in a power cut until this has been tested. The recommended base's battery
may avoid the problem, but the behaviour above doesn't rely on it. The time must also be set
before connecting to AWS, because checking AWS's certificate depends on it.

### If the thermostat fails while heating

Each on or off message to the SCR is repeated every minute. If the thermostat dies while
calling for heat, it can't send "off".

The author of [drayton_controller][tul] reports that their SCR switches off when messages
stop, but gives no time, and Drayton's guide doesn't mention it. **Measure this on
Andy's own receivers before the system runs unattended.** The [firmware README][fw]
describes a test. A simpler one needs no new parts: with the heating on, take the
batteries out of the existing thermostat and time how long the receiver stays on. If the
SCR doesn't switch off by itself, the design needs an independent
way to cut the call for heat.

In either case, a hardware watchdog restarts the thermostat if its software hangs. It then
sends the correct state as soon as it has a temperature reading, or "off" if it has none.

## Signing in

### Thermostats

- Each has its own X.509 certificate and private key. A setup script creates the key on
  the computer, requests the certificate from AWS, and loads both over USB.
- It connects outwards using MQTT over TLS on [port 8883][protocols], with a 60-second
  keep-alive.
- Its policy uses the [thing name][thing-policy], so `upstairs` can only reach the shadows
  of `upstairs`. The connection's client ID must match the thing name.
- If one is lost or stolen, its certificate is deactivated in AWS. The other keeps working.
- A person holding the device could read the key from flash. The ESP32-S3 can
  [encrypt this storage][nvs] without full flash encryption, but that permanently uses one
  of the chip's one-time key slots. Leave it until the firmware is stable.

### App

- People sign in with an Amazon Cognito user pool. Public sign-up is off, and Andy creates
  two accounts, one per person. Both can change either floor. Removing one doesn't affect
  the other.
- A Cognito identity pool swaps that sign-in for temporary AWS credentials. Guest access
  is off.
- Those credentials can read all six thermostat shadows (three each) but update only the two
  `settings` shadows. They can also read and update the `phones` list. They cannot delete
  shadows, manage certificates or reach anything else in the account.
- AWS says signed-in Cognito users need [two permissions][cognito-iot]: an IAM policy on
  the identity pool's role, and an IoT policy attached to each user's identity. Its
  [authorization table][iot-auth] lists only the IAM policy for plain HTTPS calls. Set up
  both. The script that creates each person's login also attaches the IoT policy, so the app never has permission to grant access.
- People stay signed in for 30 days by default. [Cognito allows][refresh] up to 10 years.
  Suggested setting: 1 year.

The app uses plain HTTPS requests. It reads settings and status on opening, every 10
seconds while the screen is showing, and every 2 seconds for a short time after a change.
It reads history on opening and every 10 minutes while the graph is showing. Live updates would need MQTT
over WebSockets in the app, which can be added later without changing the format.

### Secrets

This repository is public. Certificates, private keys and
Wi-Fi details must never be committed. The setup script should write them only to a folder listed in `.gitignore`.

## Cost

London prices from [AWS's price list][prices], published 3 October 2026, before tax and
ignoring any free tier:

| Item | Monthly use, two thermostats | Price per million | Cost |
|---|---|---|---|
| Connection | 86,400 minutes | $0.096 | $0.01 |
| Messages | about 86,000 | $1.20 | $0.10 |
| Shadow operations | about 68,000 | $1.50 | $0.10 |
| Notifications | see below | Web push, [stored key][ssm-price] and [hourly timer][eb-price] free; IoT rule $0.18, Lambda $0.20 | $0.01 |
| Cognito | 2 users | [free up to 10,000 users][cognito-price] | $0.00 |
| **Total** | | | **about $0.22** |

Usage is an estimate:

- **Status:** about 20,000 updates.
- **History:** 8,640 uploads, each counted as four shadow operations because AWS
  [bills shadows per 1 KB][iot-price]. This adds about $0.09 a month, including the app's reads.
- **App:** 5,000 operations for settings and status, and 8,000 for history.
- **Notifications:** a rule check on each of the 20,000 status updates, and an hourly check
  that reads about four shadows each time.

Each update is counted as three messages, in case AWS bills its replies. A billing alert at
a few dollars would catch a fault such as a reconnection loop.

## What gets built

Suggested layout, each part in its own pull request:

| Folder | Contents |
|---|---|
| `firmware/` | Thermostat firmware, growing from the radio test |
| `infra/` | AWS CDK: things, policies, Cognito pools, app role, notification rules, function and hourly timer, billing alert |
| `android/` | Android app |

Suggested order:

1. Run the radio test, including the signal-loss measurement.
2. Deploy `infra/`, then exchange settings and status with one CoreS3 SE that controls
   nothing.
3. Add the temperature sensor, schedule and offline behaviour, and compare its decisions
   with the existing thermostat for a week.
4. Build the app.
5. Take over one floor, then the other.

Not covered yet: starting Away on a future date, updating firmware over the internet, how Wi-Fi details are entered, the
heating control method (such as how far the temperature may drift before switching), and
history beyond 48 hours.

[shadows]: https://docs.aws.amazon.com/iot/latest/developerguide/iot-device-shadows.html
[document]: https://docs.aws.amazon.com/iot/latest/developerguide/device-shadow-document.html
[app-shadows]: https://docs.aws.amazon.com/iot/latest/developerguide/device-shadow-comms-app.html
[quotas]: https://docs.aws.amazon.com/general/latest/gr/iot-core.html
[errors]: https://docs.aws.amazon.com/iot/latest/developerguide/device-shadow-error-messages.html
[time]: https://docs.espressif.com/projects/esp-idf/en/stable/esp32s3/api-reference/system/system_time.html
[cores3se]: https://docs.m5stack.com/en/core/CoreS3-SE
[base-din]: https://docs.m5stack.com/en/base/Base_DIN
[pihut-se]: https://thepihut.com/products/m5stack-cores3-se-iot-controller-without-battery-bottom
[bottom3]: https://docs.m5stack.com/en/base/Base_M5GO_Bottom3
[btc]: https://docs.m5stack.com/en/base/Base_BTC
[stack]: https://docs.m5stack.com/en/compatible_stack?host=K128-SE
[m5gfx]: https://github.com/m5stack/M5GFX/blob/0.3.2/src/M5GFX.cpp#L529-L553
[iot-price]: https://aws.amazon.com/iot-core/pricing/
[fcm-priority]: https://firebase.google.com/docs/cloud-messaging/android-message-priority
[unifiedpush]: https://unifiedpush.org/kdoc/embedded_fcm_distributor/
[ssm-price]: https://aws.amazon.com/systems-manager/pricing/
[notif-timeout]: https://developer.android.com/reference/android/app/Notification.Builder#setTimeoutAfter(long)
[notif-permission]: https://developer.android.com/develop/ui/views/notifications/notification-permission
[sns-fcm]: https://docs.aws.amazon.com/sns/latest/dg/sns-fcm-authentication-methods.html
[eb-price]: https://aws.amazon.com/eventbridge/pricing/
[env3]: https://docs.m5stack.com/en/unit/envIII
[i2c]: https://docs.espressif.com/projects/esp-idf/en/stable/esp32s3/api-reference/peripherals/i2c.html
[tul]: https://github.com/tul/drayton_controller
[fw]: ../firmware/README.md
[protocols]: https://docs.aws.amazon.com/iot/latest/developerguide/protocols.html
[thing-policy]: https://docs.aws.amazon.com/iot/latest/developerguide/thing-policy-variables.html
[nvs]: https://docs.espressif.com/projects/esp-idf/en/latest/esp32s3/api-reference/storage/nvs_encryption.html
[cognito-iot]: https://docs.aws.amazon.com/iot/latest/developerguide/cognito-identities.html
[iot-auth]: https://docs.aws.amazon.com/iot/latest/developerguide/iot-authorization.html
[refresh]: https://docs.aws.amazon.com/cognito/latest/developerguide/amazon-cognito-user-pools-using-the-refresh-token.html
[prices]: https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AWSIoT/current/eu-west-2/index.json
[cognito-price]: https://aws.amazon.com/cognito/pricing

# Run schedules, logs and the time with serve

Do this to make a `bacnet serve` device change a setpoint at given times, keep a history of its values, and send the time to
other devices. You need a `serve` file that works; see
[Publish the value of a script](../tutorials/publish-a-script-value.md).

The schedule and the time use the clock and the time zone of this computer. Synchronize the computer first.

## Add a schedule and a history

1. Add a Calendar, a Schedule and the logs to `objects`:

   ```yaml
   device: { instance: 4100, name: Heating }
   objects:
     - { id: "analog-value,1", name: Setpoint, units: degrees-celsius, value: 18 }
     - { id: "analog-input,1", name: Room temperature, units: degrees-celsius, source: { file: room.txt } }
     - id: calendar,1
       name: Holidays
       calendar: { dates: ["****-12-25", "****-01-01"] }
     - id: schedule,1
       name: Office hours
       schedule:
         targets: ["analog-value,1"]
         default: 16
         weekly:
           monday: ["07:00 21", "19:00 null"]
           friday: ["07:00 21", "17:00 null"]
         exceptions:
           - { calendar: "calendar,1", priority: 5, times: ["00:00 14"] }
     - { id: "trend-log,1", name: Setpoint changes, log: { object: "analog-value,1", on-change: true } }
     - id: trend-log-multiple,1
       name: Room history
       log: { objects: ["analog-input,1", "analog-value,1"], every: 15m }
   state-dir: state
   ```

2. Make the directory `state` next to the file. The records then stay after a stop.
3. Check the file:

   ```
   bacnet serve serve.yaml --check
   ```

4. Start `serve`. From another computer of the network, read the schedule, the value and the history:

   ```
   bacnet schedule show 4100 schedule:1
   bacnet read 4100 av:1
   bacnet trend 4100 tl:1
   bacnet trend 4100 tlm:1 --last 20
   ```

When a target has an `on-write` program, the schedule also runs it. A program that fails sets Reliability.

## Drive a value on another device

A schedule of `serve` writes only objects of its own device. To drive a value on another device, let an `on-write` program
send it. This example writes `analog-value,2` of the device at 192.0.2.30.

First, find out if the value has a priority array:

```
bacnet --bind 192.0.2.10 priority 192.0.2.30 av:2
```

| Answer | How the program must write |
|---|---|
| "has no priority array" | Without `--priority`. Some devices, for example devices built on BACnet4J, refuse a write with a priority there: `write-access-denied`. |
| The slots of the array | With `--priority N`. The command refuses the write without it. |

Then:

- Make the program `send.sh` next to the file, and make it executable. This one writes without a priority:

  ```sh
  #!/bin/sh
  exec bacnet --bind 192.0.2.10 --port 0 --yes write -- 192.0.2.30 av:2 "$BACNET_VALUE"
  ```

  `--port 0` takes a free port, because `serve` uses 47808. `--yes` is necessary: no person can confirm. `--` lets the value
  be negative.

- Add a local object with this program, and make it the target of the schedule:

  ```yaml
  device: { instance: 4100, name: Heating }
  objects:
    - id: analog-value,10
      name: Boiler setpoint relay
      units: degrees-celsius
      writable: true
      on-write: { exec: [./send.sh], timeout: 20s }
    - id: schedule,2
      name: Boiler hours
      schedule:
        targets: ["analog-value,10"]
        default: 16
        weekly:
          monday: ["07:00 21", "19:00 16"]
  ```

- Give `default` a value. Without it, the schedule sends `null`, and a value without a priority array cannot take `null`.
- Know who can write the local object. `on-write` needs `writable: true`. Without `writes.allow-from`, no client can write it.
  With it, a permitted client can, and the program sends the value of this client too.
- Start `serve`. It sends the value at the start and at each change. Check it:

  ```
  bacnet --bind 192.0.2.10 --port 0 read 192.0.2.30 av:2
  ```

If the program fails, the Reliability of `analog-value,10` is `unreliable-other`. `serve` does not run the program again before
the next change of the schedule. If the other device can be off, repeat the write in the program, within its `timeout`.

## Let an operator change the schedule

5. Set `writable: true` on the schedule, and put the address of the operator in `writes.allow-from`.
6. From the computer of the operator, write the schedule to a file. Then change the times in the file, look at the difference,
   and send it:

   ```
   bacnet --output table schedule show 4100 schedule:1 > week.yaml
   bacnet --dry-run schedule set 4100 schedule:1 week.yaml
   bacnet schedule set 4100 schedule:1 week.yaml
   ```

Nobody can change a log from the network.

## Send the time

This sets the clocks of real devices. Only one device of a network must do it.

7. Compare the clocks first:

   ```
   bacnet --read-only time-sync 1001 --check
   ```

8. Add `time-master` to `device`, and name each recipient:

   ```yaml
   device:
     instance: 4100
     name: Heating
     time-master:
       every: 1h
       align: 5m
       utc-recipients: ["device:1001"]
   objects:
     - { id: "analog-value,1", name: Setpoint, value: 18 }
   ```

9. Restart `serve`: a reload does not apply a change of `device`.
10. After the next message, at 5 minutes past the hour, compare the clocks again.

Use `recipients` in place of `utc-recipients` for a device without a correct `UTC_Offset`: it then gets the local time of this
computer.

## When it does not work

- **A device refuses the value with `write-access-denied`**: the program sends a priority to a value without a priority array.
  See [Drive a value on another device](#drive-a-value-on-another-device).
- **The target keeps another value**: something wrote it at a more urgent priority. Run `bacnet priority 4100 av:1`.
- **The schedule has the wrong hour**: check the time zone of this computer, or the variable `TZ` in a container.
- **A device keeps its old time**: read the lines of `serve`. An `event:` line tells when it found no address for a recipient.

Every key is in [Configuration of serve](../reference/serve-configuration.md#schedule).

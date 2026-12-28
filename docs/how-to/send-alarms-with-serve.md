# Send alarms with serve

Do this to make `bacnet serve` send an alarm to a supervisor when a value leaves its limits. You need a `serve` file
that works; see [Publish the value of a script](../tutorials/publish-a-script-value.md).

The examples use a supervisor with the address 192.0.2.10.

## Add the alarm

1. Add a Notification Class to `objects`. It names the recipient, and what a person must acknowledge:

   ```yaml
   device: { instance: 4100, name: Server room }
   alarms:
     acknowledge-from: [192.0.2.10]
   objects:
     - id: nc:1
       name: Room alarms
       notify:
         priorities: [80, 100, 200]
         ack-required: [to-offnormal]
         recipients:
           - { to: 192.0.2.10, process-id: 1 }
     - id: ai:1
       name: Rack inlet temperature
       units: degrees-celsius
       source: { exec: [./inlet.sh], every: 30s }
       alarm: { class: 1, high: 30, deadband: 1, delay: 1m }
     - { id: el:1, name: Alarm history }
   ```

2. Add `alarm` to the object, as for `ai:1` above. `class` is the instance of the Notification Class.
3. Let the supervisor acknowledge: put its address in `alarms.acknowledge-from`. Without it, `serve` refuses every
   acknowledgement.
4. Check the file:

   ```
   bacnet serve serve.yaml --check
   ```

## Try it on one computer

5. In `recipients`, put `127.0.0.1:47810` for the test, and add `127.0.0.1` to `alarms.acknowledge-from`. Then start
   `serve` on the loopback interface:

   ```
   bacnet --bind 127.0.0.1 --port 47809 --broadcast 127.0.0.1:47810 serve serve.yaml
   ```

6. In a second terminal, listen:

   ```
   bacnet --bind 127.0.0.1 --port 47810 --broadcast 127.0.0.1:47809 listen --duration 10m
   ```

7. Make the script give a value above the limit. After `delay`, the notification arrives.
8. In a third terminal, read the active alarm, acknowledge it, and read the history:

   ```
   bacnet --bind 127.0.0.1 --port 47811 --broadcast 127.0.0.1:47809 alarms 127.0.0.1:47809
   bacnet --bind 127.0.0.1 --port 47811 --broadcast 127.0.0.1:47809 ack 127.0.0.1:47809 ai:1 to-offnormal
   bacnet --bind 127.0.0.1 --port 47811 --broadcast 127.0.0.1:47809 event-log 127.0.0.1:47809 el:1
   ```

9. Put the address of the supervisor back in the file.

## Other alarms

- **A contact or a mode**: `alarm: { class: 1, states: [active] }`.
- **An output that the equipment does not follow**: `feedback` names the input that shows the real state.
- **A second limit, a distance from a set point, a fault, a full log**: add an Event Enrollment with
  [watch](../reference/serve-configuration.md#watch).
- **A message of your program**: add an Alert Enrollment, and write a line on the standard input of `serve` with
  [alert](../reference/serve-configuration.md#alert).
- **Supervisors that come and go**: add a Notification Forwarder, put the own device of `serve` in the recipients of the
  class (`device:4100`), and let the supervisors subscribe with `alarms.recipients-from`.

## When nothing arrives

- Read the lines of `serve`. An `event:` line tells when a notification reached no recipient.
- Check the address and the port in `recipients`. A `device:N` recipient must answer Who-Is.
- Keep the recipients that clients add: set `state-dir`. The list of the state then takes the place of the list of the
  file.

Every key is in [Configuration of serve](../reference/serve-configuration.md#alarm).

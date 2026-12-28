# Receive alarm notifications

Do this to see on your computer the alarm and event notifications of a device. You add your computer to a
Notification Class, listen, and remove your computer again.

The examples use device 1001, Notification Class 10, and a computer with the address 192.0.2.10.

## Find the class and its destinations

1. Read the Notification Class of the object:

   ```
   bacnet --site plant read 1001 ai:1 notification-class
   ```

2. Show the destinations of that class:

   ```
   bacnet --site plant recipients show 1001 10
   ```

## Add your computer

3. Show the change. It sends nothing:

   ```
   bacnet --site plant --dry-run recipients add 1001 10 192.0.2.10 --process-id 7
   ```

4. Send it. The command asks for a confirmation:

   ```
   bacnet --site plant recipients add 1001 10 192.0.2.10 --process-id 7
   ```

   For an address with another UDP port, give `192.0.2.10:47809`. Add `--transitions to-offnormal` to receive
   only one kind of change. Add `--confirmed` to ask for confirmed notifications. Some devices send no confirmed
   notification to an address that they did not learn before. For working hours only, add
   `--days mon,tue,wed,thu,fri --from 08:00 --to 18:00`: the device uses its own clock.

## Or subscribe to a forwarder for a time

A Notification Forwarder can take your computer for a number of minutes, then remove it by itself. You then have
nothing to remove:

```
bacnet --site plant recipients subscribe 1002 nf:1 192.0.2.10 --process-id 7 --for 2h
```

To continue, send the command again before the time ends. To stop earlier, use `recipients unsubscribe 1002 nf:1
192.0.2.10`.

## Listen

5. Listen on the UDP port of the destination:

   ```
   bacnet --site plant listen --duration 10m
   ```

   The command stops after `--duration` (60 s by default), after `--count` notifications, or with Ctrl+C.

6. To acknowledge an alarm while `listen` runs, use a second terminal, another port and the address of the device:

   ```
   bacnet --site plant --port 47809 alarms 192.0.2.30
   bacnet --site plant --port 47809 ack 192.0.2.30 ai:1 to-offnormal
   ```

## Remove your computer

7. Remove the destination. The device keeps it until you do:

   ```
   bacnet --site plant recipients remove 1001 10 192.0.2.10
   ```

## Notifications that are not from the class itself

- **A forwarder.** A destination `device:N` can be a device that passes the alarms on. Its Notification Forwarder has a
  list of its own. `recipients show 1002 nf:1` shows it, and `recipients add` and `remove` change it. In the output of
  `listen`, `device` is the device that detected the event: acknowledge the alarm there.
- **An alert.** A notification of an `alert-enrollment` object has the event type `extended` and goes from `normal` to
  `normal`. It is information: there is nothing to acknowledge.

## Read what you missed

A device with an Event Log keeps the notifications that it sent or received:

```
bacnet --site plant event-log 1002 el:1 --last 50
bacnet --site plant event-log 1002 el:1 --from 2026-12-21T08:00 --to 2026-12-21T12:00
```

## See the other messages of the devices

`listen --messages` also shows text messages, vendor services, group writes, requests for an identity and audit
notifications:

```
bacnet --site plant --output jsonl listen --messages --duration 10m
```

## When nothing arrives

- Check the event: `bacnet alarms 1001`. Without a change of the event state, the device sends nothing.
- Check the address, the port, the transitions, the days and the time window of the destination.
- Check the firewall of your computer.

See [Commands](../reference/commands.md) for every option.

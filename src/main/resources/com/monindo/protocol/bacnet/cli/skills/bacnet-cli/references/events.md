# Alarms and event notifications

## How a device reports an event

- An object detects the event. It has `event-state`, and it names a Notification Class with `notification-class`.
  An Event Enrollment object can watch another object and do the same.
- The Notification Class gives the priority, the need for an acknowledgement, and the destinations: its
  `recipient-list`.
- A destination has a recipient (an address or a device), a process identifier, confirmed or unconfirmed, the
  transitions, the days and a time window. The device sends nothing outside them.

- A `notification-forwarder` object passes on the notifications that its device receives. Its destinations are in
  `recipient-list` (permanent) and `subscribed-recipients` (for a number of minutes).
- An `event-log` object keeps the notifications that its device sent or received.
- An `alert-enrollment` object sends alerts: event type `extended`, from `normal` to `normal`. An alert is information.
  Never acknowledge it. The object that it is about is in `present-value` of the `alert-enrollment` object.

## Commands

| Command | What it does | Changes a device |
|---|---|---|
| `alarms` | Active events and events that wait for an acknowledgement. | no |
| `enrollments DEVICE` | The objects that report events, with type, state, priority and class. Many devices do not have this service (exit code 4). | no |
| `recipients show DEVICE OBJECT` | The destinations of a Notification Class (`10` or `nc:10`) or of a forwarder (`nf:1`), and the subscriptions of the forwarder. `NOTE` marks a broadcast address. | no |
| `event-log DEVICE EVENT-LOG` | The records of an event log: `--last N`, or `--from` and `--to`. | no |
| `listen` | Prints each notification that arrives; `--messages` adds the other messages. It acknowledges confirmed notifications on the network. | no |
| `recipients add DEVICE OBJECT RECIPIENT` | Adds a destination, with `--days`, `--from` and `--to` for a time window. | yes |
| `recipients remove DEVICE OBJECT RECIPIENT` | Removes the destinations of a recipient. | yes |
| `recipients subscribe DEVICE FORWARDER RECIPIENT` | Subscribes a recipient to a forwarder, 1 hour or `--for`. It ends by itself. | yes |
| `recipients unsubscribe DEVICE FORWARDER RECIPIENT` | Ends the subscriptions of a recipient. | yes |
| `ack DEVICE OBJECT TRANSITION` | Tells the device that an operator saw the alarm. | yes |

## Receive the notifications

A recipient is a change to the device. Ask the human first, and remove the entry when you are done.

1. Read the list: `bacnet recipients show 1001 10`.
2. Make the plan, with the address of this computer:
   `bacnet --dry-run recipients add 1001 10 192.0.2.10 --process-id 7`.
3. Ask for approval. Then send the same command with `--yes`.
4. Listen on the same port as in the entry (47808 by default): `bacnet --output jsonl listen --duration 10m`.
5. Remove the entry: plan `bacnet --dry-run recipients remove 1001 10 192.0.2.10`, approval, `--yes`.

- While `listen` holds the port, give another command its own port: `--port 47809`, and the device by its
  address.
- Give this computer as an address. `device:N` is for a BACnet device that answers Who-Is, and `bacnet` does not.
- `add` and `remove` read the list and write it back. Another tool that changes the list at the same time can
  lose its change.
- Prefer unconfirmed destinations. Some devices send no confirmed notification to an address that they did not
  learn before.
- Never add a broadcast address. The command refuses it.
- In the output of `listen`, `device` is the device that detected the event, also when a forwarder sent the
  notification. Run `alarms` and `ack` on that device.

## Forwarders

When the device has a Notification Forwarder, prefer a subscription: it ends by itself, so nothing stays on the site.

1. Read the lists: `bacnet recipients show 1002 nf:1`.
2. Plan: `bacnet --dry-run recipients subscribe 1002 nf:1 192.0.2.10 --process-id 7 --for 2h`.
3. After the approval, send the same command with `--yes`. Send it again before the time ends to continue.

A forwarder with `out-of-service` true passes nothing on. `process-identifier-filter` can limit what it takes.

## Event logs

```
bacnet --read-only --output json event-log 1002 el:1 --last 50
bacnet --read-only --output json event-log 1002 el:1 --from 2026-12-21T08:00 --to 2026-12-21T12:00
bacnet --read-only --output json read 1002 el:1 enable record-count total-record-count stop-when-full
```

- `kind` is `notification` for an event. `log-status` and `time-change` are about the log itself.
- `device` and `object` are the source of the event. The log can hold the events of other devices.
- Exit code 6: the read stopped at `--limit`, or some records did not decode (`undecoded`). Say so.
- Many logs overwrite the oldest records. An event that is not in the log can still have happened.

## Acknowledge

An acknowledgement says that a person saw the alarm. Never acknowledge an alarm to make a list empty. It does not
change the event state: the value stays in alarm until the cause ends.

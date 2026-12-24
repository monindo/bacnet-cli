# Alarms and event notifications

## How a device reports an event

- An object detects the event. It has `event-state`, and it names a Notification Class with `notification-class`.
  An Event Enrollment object can watch another object and do the same.
- The Notification Class gives the priority, the need for an acknowledgement, and the destinations: its
  `recipient-list`.
- A destination has a recipient (an address or a device), a process identifier, confirmed or unconfirmed, the
  transitions, the days and a time window. The device sends nothing outside them.

## Commands

| Command | What it does | Changes a device |
|---|---|---|
| `alarms` | Active events and events that wait for an acknowledgement. | no |
| `enrollments DEVICE` | The objects that report events, with type, state, priority and class. Many devices do not have this service (exit code 4). | no |
| `recipients show DEVICE CLASS` | The destinations of a Notification Class. `NOTE` marks a broadcast address. | no |
| `listen` | Prints each notification that arrives. It acknowledges confirmed notifications on the network. | no |
| `recipients add DEVICE CLASS RECIPIENT` | Adds a destination. | yes |
| `recipients remove DEVICE CLASS RECIPIENT` | Removes the destinations of a recipient. | yes |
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

## Acknowledge

An acknowledgement says that a person saw the alarm. Never acknowledge an alarm to make a list empty. It does not
change the event state: the value stays in alarm until the cause ends.

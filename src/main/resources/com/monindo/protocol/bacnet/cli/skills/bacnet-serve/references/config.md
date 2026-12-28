# The serve file, in short

## Top level

| Key | Value |
|---|---|
| `device` | `instance` (0 to 4194302), `name`, `vendor-id`, `description`, `location`, `time-master` |
| `device.time-master` | sends the time of this computer: `every` (`1m` to `30d`, required), `align` (such as `5m`: at 5 minutes past; `every` must divide a day), `recipients` (local time) and `utc-recipients` (UTC), each a list of `broadcast`, `device:N`, an IPv4 address or `net:NETWORK:MAC`. No client can change it. Ask the user before you add it: it sets the clocks of real devices |
| `objects` | the objects of the device |
| `gateway` and `devices` | a gateway (`instance`, `name`, `network`, `virtual-network`) and a list of `{device, objects}` |
| `writes.allow-from` | the IP addresses that may write; empty: every write is refused |
| `writes.allow-secure-connect` | `true`: over BACnet/SC, every node of the hub may write; default `false` |
| `alarms` | `acknowledge-from` and `recipients-from`: the IP addresses that may acknowledge, and that may change the recipients or subscribe; `acknowledge-secure-connect` and `recipients-secure-connect`: every node of the hub. Default: nobody |
| `object-management` | `allow-from`, `allow-secure-connect`, `max-objects` (100): who may create analog, binary and multi-state values, and delete those. Default: nobody |
| `device-control` | `allow-from`, `allow-secure-connect`, `password` (`{file: PATH}` or `{env: NAME}`): who may silence and restart one device. Default: nobody |
| `state-dir` | a directory that keeps the accepted writes, the changed schedules, the alarm states, the Trend Log and Event Log records, the writable files and the created objects |
| `limits` | `scripts` (4), `output-bytes` (65536), `http-bytes` (1048576), `stdin-lines-per-second` (100) |
| `network`, `foreign-device`, `secure-connect` | as in a site profile |

## Objects

| Key | Applies to | Value |
|---|---|---|
| `id`, `name` | all | required; the name is unique in the device |
| `units`, `cov-increment`, `min`, `max` | analog | a unit name or number; `min` and `max` together |
| `states` | multi-state | the state texts, in order |
| `active-text`, `inactive-text` | binary | the two texts, together |
| `value` | inputs, outputs, values | the first value |
| `source` | inputs, and values that are not writable | one kind: `static`, `exec`, `file`, `http`, `stdin`, `generator` |
| `writable`, `priorities`, `on-write` | outputs and values | a client may write Present_Value, at these priorities, and a script carries out the write |
| `file` | File objects (`file,1`) | `path`, `type`, `max-size`; with `writable: true`, the requesters of `writes` write the content, and `path` is optional. `serve` never writes to `path` |
| `schedule` | Schedule (`schedule,1`) | `targets` (outputs or values of the same device, required), `weekly`, `exceptions` (the text of `bacnet schedule show`), `default`, `from`, `until`, `priority` (16). With `writable: true`, the requesters of `writes` change it |
| `calendar` | Calendar (`calendar,1`) | `dates`: a list of dates in quotes, `{from, to}` or `{week-n-day}`. With `writable: true`, as above |
| `log` | Trend Log | `object` (of the same device), `every` (1m) or `on-change` (`true`, or the smallest change), `buffer` (1440) |
| `log` | Trend Log Multiple (`tlm`) | `objects` (1 to 32 of the same device), `every` (1m), `buffer` (1440) |

## Sources

| Key | Value |
|---|---|
| `exec` | the program and its arguments, as a list; a path with `/` starts at the directory of the file |
| `file` | a path |
| `http` | an http or https address; `json-pointer`, such as `/current/temperature` |
| `stdin` | `true`; lines such as `{"object": "analog-input,1", "value": 12.5}` |
| `generator` | `ramp`, `walk`, `sine` or `square`; analog inputs only |
| `every` | 1s to 1d; default 10s |
| `timeout` | `exec` 5s, `http` 10s |
| `parse` | `number`, `boolean`, `state` or `json` |
| `scale`, `offset` | the value is `number × scale + offset` |

## Alarms

| Key | Applies to | Value |
|---|---|---|
| `alarm` | inputs, outputs, values | `class`, `delay`, `delay-normal`, `type` (`alarm` or `event`), `transitions`, and the condition: analog `high`, `low`, `deadband`; binary and multi-state inputs and values `states` (and `fault-states`); binary and multi-state outputs `feedback` |
| `notify` | `nc` | `priorities` (three, 0 is the highest), `ack-required`, `recipients` |
| `watch` | `ee` | `object`, `class`, and one condition: `high`/`low` (with `setpoint`: a distance), `states`, `feedback`, `change`, `flags`, `records` |
| `log` | `el` | `buffer` (1440), `stop-when-full`, `local-only`; the records stay after a stop with `state-dir` only |
| `forward` | `nf` | `recipients`, `process-id`, `local-only` |
| `alert` | `ae` | `class`; a line `{"alert": "ae:1", "type": 12, "object": "ai:1", "values": [3, "text"]}` on standard input sends an alert |

- `class` is the instance of an `nc` object of the same device.
- A recipient: `to` (`device:N`, an IPv4 address with an optional port, or `net:NETWORK:MAC`), `process-id`, `confirmed`,
  `transitions`, `days`, `from` and `until` (`"08:00"`). No broadcast address.
- With `state-dir`, the recipients that a client changed take the place of the list of the file.
- Nobody can change a limit from the network. Change the file, then reload it.

## Schedules, logs and the time

- The schedules and `time-master` use the clock and the time zone of the computer.
- An entry of a schedule is `"HH:MM VALUE"`. It ends at midnight. `null` means: take `default`. When `default` is also `null`,
  the schedule releases its priority.
- A target is an output, or a value without a `source`. Its `on-write` program also runs for the schedule.
- A schedule never writes another device. For that, its target is a local `writable` value whose `on-write` program runs
  `bacnet --bind ADDRESS --port 0 --yes write -- DEVICE_ADDRESS av:2 "$BACNET_VALUE"`. If `bacnet priority` says that the
  other object has no priority array, give no `--priority`: some devices refuse it with `write-access-denied`. Give the
  schedule a `default`, because such an object cannot take `null`. This changes a real device: ask the human first.
- A client changes a schedule only when it is `writable`, and adds a target only when it may write this target.
- Nobody can change a log or `time-master` from the network.
- A change of `time-master` needs a restart of `serve`. A schedule or a log changes with a reload.
- Without `state-dir`, the records of the logs are lost at the stop.

## Reliability of a failure

| Cause | Reliability |
|---|---|
| a timeout, an HTTP error, no connection | `communication-failure` |
| an exit status that is not 0, an output that does not parse, a missing file, an output over the limit | `unreliable-other` |
| a number above `max` or below `min` | `over-range` or `under-range` |

The last good value stays. The next good value clears the fault.

## on-write

| Key | Value |
|---|---|
| `exec` | the program and its arguments |
| `timeout` | 100ms to 55s; default 2s |
| `on-failure` | `revert` (default): the client gets an error and the value stays; `keep`: the write is applied |

Environment: `BACNET_DEVICE`, `BACNET_OBJECT`, `BACNET_PROPERTY`, `BACNET_VALUE` (a number, `active`,
`inactive`, a state number, or `null`), `BACNET_PRIORITY`, `BACNET_SOURCE`. Standard input: the write as one line of
JSON. A failure sets Reliability to `unreliable-other`.

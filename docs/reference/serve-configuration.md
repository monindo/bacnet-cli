# Configuration of serve

`bacnet serve FILE` publishes BACnet devices from a YAML file. This page gives every key of the file, the values that
the sources accept, the variables of the programs, the lines that `serve` writes and its metrics. The options of the
command are in [commands.md](commands.md#bacnet-serve); the limits are in [limits.md](limits.md).

## The file

- The file is YAML, at most 1 MiB. Anchors, aliases and tags are refused.
- A key that this page does not give is an error. Each error gives the file, the line and the column.
- `serve --check FILE` reads the file, checks each rule, runs each source once and opens no socket.
- A relative path in the file starts at the directory of the file.
- In a map written on one line, `{...}`, YAML ends a value at a comma. Put an identifier in quotes there
  (`{id: "analog-input,1"}`), or use its short form (`{object: ai:1}`).

One device:

```yaml
device: { instance: 4100, name: Server room }
writes:
  allow-from: [192.0.2.10]
objects:
  - id: analog-input,1
    name: Rack inlet temperature
    units: degrees-celsius
    source:
      exec: [/opt/sensors/inlet.sh]
      every: 30s
  - id: binary-output,1
    name: Fan boost
    writable: true
    on-write:
      exec: [/opt/plant/fan-boost.sh]
```

Several devices behind a gateway:

```yaml
gateway: { instance: 4000, name: Sensor gateway, network: 1, virtual-network: 4001 }
devices:
  - device: { instance: 4101, name: Room 101 }
    objects:
      - { id: "analog-input,1", name: Temperature, source: { file: room101.txt } }
  - device: { instance: 4102, name: Room 102 }
    objects:
      - { id: "analog-input,1", name: Temperature, source: { file: room102.txt } }
```

## Top-level keys

| Key | Value | Default |
|---|---|---|
| `device` | the device, without a gateway (below) | required without `gateway` |
| `objects` | the objects of `device`: a list, 1 to 10000 | required without `gateway` |
| `gateway` | a gateway device with a virtual network (below) | none |
| `devices` | with `gateway`: a list of 1 to 1000 entries, each with `device` and `objects` | required with `gateway` |
| `writes.allow-from` | the IP addresses that may write, at most 32. It has no effect over BACnet/SC: a node of a hub has no IP address | empty: every write is refused |
| `writes.allow-secure-connect` | `true`: over BACnet/SC, every node that the hub accepts may write. It has no effect over BACnet/IP | `false`: every write over BACnet/SC is refused |
| `alarms` | who may acknowledge alarms and change who receives them ([alarms](#alarms)) | nobody |
| `object-management` | who may create and delete objects ([object-management](#object-management)) | nobody |
| `device-control` | who may silence and restart a device ([device-control](#device-control)) | nobody |
| `state-dir` | an existing directory: each device keeps in `<instance>.state.json` the writes that it accepted, the states of its alarms, the records of its logs, the schedules and calendars that clients changed, the content of its writable files, and the objects that clients created | none: all of it is lost at the stop |
| `limits` | the limits of the sources and programs (below) | the defaults below |
| `network` | the network settings, as in a site profile | the site profile, then the defaults |
| `foreign-device` | registration with a BBMD, as in a site profile | the site profile |
| `secure-connect` | BACnet/SC, as in a site profile; relative paths start at the directory of the file. The device then has a Network Port object, `network-port,1`, and the File objects 1 to 4 for its certificates, all read-only | the site profile |

The global options of the command (`--bind`, `--port`, `--broadcast`, `--bbmd`, `--sc-profile`) come before the
sections of the file. A section of the file takes the place of the same section of the site profile. The keys of
these sections are in [configuration.md](configuration.md#site-profile).

## device

| Key | Value | Default |
|---|---|---|
| `instance` | 0 to 4194302 | required |
| `name` | the Object_Name of the Device object | required |
| `vendor-id` | 0 to 65535 | 999 |
| `description` | text | none |
| `location` | text | none |
| `time-master` | who gets the time of this computer ([time-master](#time-master)) | nobody |

The vendor name is `bacnet-cli` and the model name is `bacnet serve`.

### time-master

The device sends the time of this computer to other devices. Without this section, it sends no time.

```yaml
device:
  instance: 4100
  name: Server room
  time-master:
    every: 1h
    align: 5m
    recipients: [broadcast]
    utc-recipients: ["device:1001"]
```

| Key | Value | Default |
|---|---|---|
| `every` | the interval: whole minutes, `1m` to `30d` | required |
| `align` | the time after the start of the hour or of the day, `0m` to `1d`, in local time. With `1h` and `5m`: at 00:05, 01:05, 02:05. `every` must then divide a day | none: the first message goes at the start |
| `recipients` | who gets TimeSynchronization, with the local time: at most 32 | none |
| `utc-recipients` | who gets UTCTimeSynchronization: at most 32 | none |

Give one of the two lists at least. A recipient is:

- `device:N`: `serve` finds its address with Who-Is;
- an IPv4 address with an optional port, or `net:NETWORK:MAC`, as in [notify](#notify);
- `broadcast`: every device of the local network. Behind a gateway, it is the network of the gateway.

The local time uses the time zone of this computer. Put a device in one list only: in `utc-recipients` when it supports
UTCTimeSynchronization and has a correct `UTC_Offset`.

A wrong clock of this computer makes each recipient wrong, so synchronize it first. A recipient never answers: check it with
`bacnet time-sync --check`. When `serve` finds no address for a recipient in 30 seconds, it writes an `event:` line.

The Device object has the settings as properties that clients can read. No client can change them.

## gateway

| Key | Value | Default |
|---|---|---|
| `instance` | the instance of the gateway device, 0 to 4194302; no device of `devices` may use it | required |
| `name` | the name of the gateway device | `Gateway` |
| `vendor-id` | 0 to 65535 | 999 |
| `network` | the number of the network of the gateway, 1 to 65534 | required |
| `virtual-network` | the number of the network of the devices, 1 to 65534, not `network` | required |

The gateway routes to the devices of `devices`. A client reaches them through it, as through any BACnet router.

## objects

| Key | Applies to | Value | Default |
|---|---|---|---|
| `id` | all | the object identifier: `analog-input,1`, `ai:1` or `AI1` | required |
| `name` | all | the Object_Name, unique in the device, at most 256 characters | required |
| `description` | all | text | none |
| `units` | analog | a unit name, such as `degrees-celsius`, or its number | none |
| `cov-increment` | analog | a number, 0 or more | none |
| `min`, `max` | analog | the range of the value; give both | none |
| `states` | multi-state | the text of each state, in order; each text once | required |
| `active-text`, `inactive-text` | binary | the texts of the two states; give both | none |
| `value` | inputs, outputs, values | the first Present_Value (see [Values](#values)) | 0, inactive or state 1 |
| `source` | inputs, and values that are not `writable` | where the value comes from (below) | none: the value stays |
| `writable` | outputs, values, File, Schedule and Calendar objects | `true`: a client may write Present_Value, the content of the file, or the configuration of the schedule or the calendar (see [writes](#writes)) | `false` |
| `priorities` | `writable` outputs and values | the priorities that a client may use, 1 to 16 | all 16 |
| `on-write` | `writable` outputs and values | a program that carries out each write (below) | none |
| `log` | Trend Log and Trend Log Multiple objects | what the log records ([log](#log)) | required |
| `file` | File objects | the content of the file ([file of a File object](#file-of-a-file-object)) | required |
| `schedule` | Schedule objects | the times and the objects to write ([schedule](#schedule)) | required |
| `calendar` | Calendar objects | the dates ([calendar](#calendar)) | no date |
| `alarm` | inputs, outputs and values | when the value is an alarm ([alarm](#alarm)) | none |
| `notify` | Notification Class objects | the priorities and the recipients ([notify](#notify)) | no recipient |
| `watch` | Event Enrollment objects | an alarm on another object ([watch](#watch)) | required |
| `log` | Event Log objects | the size of the log ([log of an Event Log](#log-of-an-event-log)) | the defaults |
| `forward` | Notification Forwarder objects | the recipients ([forward](#forward)) | no recipient |
| `alert` | Alert Enrollment objects | the class of the alerts ([alert](#alert)) | required |

`serve` publishes analog, binary and multi-state inputs, outputs and values, Trend Log, Trend Log Multiple, File, Schedule and Calendar objects, and the objects for
alarms: Notification Class (`nc`), Event Enrollment (`ee`), Event Log (`el`), Notification Forwarder (`nf`) and Alert
Enrollment (`ae`). An output and a
`writable` value are commandable: they have a priority array. So is a value that a schedule writes. An input, and a value that is not `writable`, take
their value from their source.

### Values

| Object | `value`, `static` and the text of a source |
|---|---|
| analog | a decimal number |
| binary | `active`, `inactive`, `true`, `false`, `on`, `off`, `1`, `0`, or the `active-text` and `inactive-text` |
| multi-state | the state number, 1 to the number of states, or the text of a state |

Letter case does not matter for the words and the texts.

Before the first value of its source, an object has `value`. Without `value`, an object with limits or alarm states takes
a value that is not an alarm. For `setpoint` and `change` of `watch`, give `value`: the step from 0 to the first value of
the source can send a notification.

## source

Give one kind of source for each object.

| Key | Kind | Value |
|---|---|---|
| `static` | the value of the file | a value, as above |
| `exec` | the standard output of a program | the program and its arguments, as a list |
| `file` | the content of a file | a path |
| `http` | the body of an HTTP or HTTPS answer | an address |
| `stdin` | lines of JSON on the standard input of `serve` | `true` |
| `generator` | test values on an analog input | `ramp`, `walk`, `sine` or `square` |

The other keys of `source`:

| Key | Applies to | Value | Default |
|---|---|---|---|
| `every` | `exec`, `file`, `http`, `generator` | the period, 1s to 1d | 10s; 5s for `generator` |
| `timeout` | `exec`, `http` | the longest run, 100ms to 10m | 5s for `exec`, 10s for `http` |
| `parse` | `exec`, `file`, `http` | `number`, `boolean`, `state` or `json` | `number` for analog, `boolean` for binary, `state` for multi-state; `json` for `http` with `json-pointer` |
| `scale`, `offset` | `exec`, `file`, `http` | numbers: the value is `number × scale + offset` | 1 and 0 |
| `json-pointer` | `http` | an RFC 6901 pointer into the JSON answer, such as `/current/temperature` | the whole answer |
| `seed` | `generator` | the start of the `walk` sequence, 0 to 2147483647 | 1 |

### exec

- The list is the program and its arguments. No shell runs it, so `|`, `>`, `$` and `*` have no special meaning.
- A program path with a `/` starts at the directory of the file. A name without `/` is found on `PATH`.
- The environment holds only `PATH`, `HOME` and `LANG` of `serve`, and `BACNET_DEVICE` and `BACNET_OBJECT`.
- Standard input is closed. Standard output is the value: one line, or JSON with `parse: json`. The first line of
  standard error is the cause of a failure.
- A program that runs longer than `timeout`, or writes more than `limits.output-bytes`, is stopped with the
  processes that it started.
- A run that is still busy at the next period is not started again: the period is skipped and counted.

### file

The file is read at each period, up to `limits.output-bytes`.

### http

- GET only. A redirect is not followed. HTTPS checks the certificate with the trust store of Java.
- The answer is read up to `limits.http-bytes`. The timeout covers the whole request.
- An address has no user name and no fragment.

### parse

| `parse` | The text gives |
|---|---|
| `number` | a decimal number on one line |
| `boolean` | `true`, `false`, `on`, `off`, `1`, `0`, `active` or `inactive` |
| `state` | a number, or a state text or a binary text |
| `json` | a JSON number, boolean or string; or an object `{"value": …, "reliability": "<name>"}` |

The object form of `json` lets the source give a Reliability, such as `{"value": 130, "reliability": "over-range"}`.
Without `value`, the last value stays and the Reliability is set.

### Reliability

A source that fails keeps the last good value and sets Reliability. The fault flag of Status_Flags follows. The next
good value sets Reliability back to `no-fault-detected`.

| Cause | Reliability |
|---|---|
| `exec`: the program ran longer than its timeout | `communication-failure` |
| `http`: no answer in time, no connection, an HTTP status that is not 2xx | `communication-failure` |
| `exec`: an exit status that is not 0, more output than the limit, a program that cannot start | `unreliable-other` |
| `file`: a missing file, a file that cannot be read, a file longer than the limit | `unreliable-other` |
| an output that does not parse, a JSON pointer that finds nothing, an answer longer than the limit | `unreliable-other` |
| a number above `max` | `over-range`; the last value stays |
| a number below `min` | `under-range`; the last value stays |
| `parse: json` with a `reliability` | that Reliability |

### stdin

Each line of standard input is one JSON object:

```json
{"object": "analog-input,1", "value": 12.5}
{"device": 4102, "object": "Temperature", "value": 21.0, "reliability": "no-fault-detected"}
```

| Key | Value |
|---|---|
| `object` | the identifier or the name of an object with `source: {stdin: true}` |
| `device` | the device instance; required when the file has more than one device |
| `value` | the value, as for `parse: json` |
| `reliability` | a Reliability name or number |

A line that is not valid is refused with a line on standard output. At most `limits.stdin-lines-per-second` lines
are read in one second; the others are dropped and counted. At the end of the input, the values stay.

A line can also issue an alert: see [alert](#alert).

### generator

A generator changes the value of an analog input at each period, between `min` and `max`, or 0 and 100.

## writes

A write needs two locks:

1. The address of the client is in `writes.allow-from`. Over BACnet/SC, `writes.allow-secure-connect` is `true`.
2. The object is `writable: true`, the property is Present_Value, and the priority is in `priorities`.

For a `writable` Schedule, the property can also be Weekly_Schedule, Exception_Schedule, Effective_Period,
Schedule_Default, List_Of_Object_Property_References, Priority_For_Writing or Out_Of_Service. For a `writable` Calendar, it
is Date_List. A client that adds an object to the list of a schedule needs both locks for that object too. The priority of
a schedule can only become less urgent than the one of the file.

The server refuses every other write with `security`/`write-access-denied`. A value outside `min` and `max` is
refused with `property`/`value-out-of-range`. A write without a priority has priority 16.

BACnet/IP has no authentication: a device on the network can send a request with another address. Use
`writes.allow-from` on a network that you trust.

Over BACnet/SC, `serve` cannot tell the nodes of a hub apart: a node chooses its own VMAC. The hub decides who connects,
with the certificates that it trusts. So `allow-secure-connect` allows all the nodes of the hub, or none. A device
behind a router on another network cannot write.

## on-write

The program carries out each accepted write of the object. The server waits for it before it answers the client.

| Key | Value | Default |
|---|---|---|
| `exec` | the program and its arguments, as for `source.exec` | required |
| `timeout` | the longest run, 100ms to 55s | 2s |
| `on-failure` | `revert`: refuse the write; `keep`: apply the write | `revert` |

The environment of the program:

| Variable | Value |
|---|---|
| `BACNET_DEVICE` | the device instance, such as `4100` |
| `BACNET_OBJECT` | the object, such as `binary-output,1` |
| `BACNET_PROPERTY` | `present-value` |
| `BACNET_VALUE` | the value: a number (a REAL always with a decimal point, such as `55.0`), `active`, `inactive`, a state number, or `null` for a relinquish |
| `BACNET_PRIORITY` | the priority, 1 to 16 |
| `BACNET_SOURCE` | the IP address of the client, or the schedule that wrote the object, such as `schedule,1` |

`PATH`, `HOME` and `LANG` of `serve` are kept; no other variable is. Standard input is one line of JSON:

```json
{"device":4100,"object":"binary-output,1","property":"present-value","value":{"type":"enumerated","value":1},"priority":8,"source":"192.0.2.10","time":"2026-12-21T10:15:30Z"}
```

| Result of the program | Answer to the client | Present_Value | Reliability |
|---|---|---|---|
| exit status 0 | the write is accepted | the new value | `no-fault-detected` |
| failure, `on-failure: revert` | `device`/`operational-problem` | unchanged | `unreliable-other` |
| failure, `on-failure: keep` | the write is accepted | the new value | `unreliable-other` |

A failure is an exit status that is not 0, a timeout or a program that cannot start. At most `limits.scripts`
programs run at the same time. A write that cannot start its program within one second is refused with
`device`/`operational-problem`, and the program does not run.

The program also runs when a [schedule](#schedule) writes the object. The value is then in the object already: a failure
sets Reliability, and `on-failure` has no effect. The program waits for a free place, and the programs of one object run in
the order of the writes.

## log

| Key | Value | Default |
|---|---|---|
| `object` | Trend Log: an input, output or value of the same device | required |
| `objects` | Trend Log Multiple: 1 to 32 different inputs, outputs or values of the same device | required |
| `every` | the log interval, 1s to 1d, a multiple of 10ms | 1m |
| `on-change` | Trend Log, in place of `every`: `true`, or the smallest change of an analog value | not set |
| `buffer` | the number of records, 1 to 10000 | 1440 |

```yaml
device: { instance: 4100, name: Rooms }
objects:
  - { id: "analog-value,1", name: Room temperature, units: degrees-celsius, value: 21 }
  - { id: "binary-value,1", name: Fan, value: active }
  - { id: "trend-log,1", name: Temperature changes, log: { object: "analog-value,1", on-change: 0.5 } }
  - { id: "trend-log-multiple,1", name: Room log, log: { objects: ["analog-value,1", "binary-value,1"], every: 15m } }
```

A Trend Log records Present_Value of one object at each interval, or at each change with `on-change`. For an analog object,
`on-change: true` uses its `cov-increment`. A change of the status flags also makes a record. A Trend Log Multiple records
Present_Value of all its objects at the same time, in one record. A client cannot change what a log records.

With `state-dir`, the records stay after a stop: the
newest ones, up to 256 KiB. `serve` stores them once a minute and at the stop, so a crash can lose the last minute. The
first record after a start says that the log was interrupted.

## schedule

A Schedule object calculates its value from the date and the time of this computer, and writes it to other objects of the
same device.

```yaml
device: { instance: 4100, name: Heating }
objects:
  - { id: "analog-value,1", name: Setpoint, units: degrees-celsius, value: 18 }
  - id: calendar,1
    name: Holidays
    calendar:
      dates: ["****-12-25", "****-01-01", { from: "2027-07-05", to: "2027-07-16" }]
  - id: schedule,1
    name: Office hours
    schedule:
      targets: ["analog-value,1"]
      default: 16
      priority: 14
      weekly:
        monday: ["07:00 21", "19:00 null"]
        tuesday: ["07:00 21", "19:00 null"]
        wednesday: ["07:00 21", "19:00 null"]
        thursday: ["07:00 21", "19:00 null"]
        friday: ["07:00 21", "17:00 null"]
      exceptions:
        - calendar: calendar,1
          priority: 5
          times: ["00:00 14"]
```

| Key | Value | Default |
|---|---|---|
| `targets` | 1 to 32 outputs, or values without a `source`, of the same device, with the same kind of value. For another device, see [Drive a value on another device](../how-to/run-schedules-logs-and-time-with-serve.md#drive-a-value-on-another-device) | required |
| `default` | the value when no entry applies, or `null` | `null` |
| `weekly` | the entries of `monday` to `sunday` | no entry |
| `exceptions` | the special days (below) | none |
| `from`, `until` | the first and the last date of the schedule, `"YYYY-MM-DD"` | always |
| `priority` | the priority of the writes in the targets, 1 to 16 | 16 |
| `value-type` | `real`, `enumerated` or `unsigned`: the type that the targets take | from the targets |

`weekly`, `exceptions` and `value-type` have the text that `bacnet schedule show` writes.

An entry is `"HH:MM VALUE"`. It applies from this time until the next entry of the day, and not after midnight. The value is
a number for an analog object, `active` or `inactive` for a binary object, a state number for a multi-state object.
`null` means no value: `default` then applies. When `default` is also `null`, the schedule releases its priority.

An exception has `priority`, 1 (first) to 16, `times`, a list of entries, and one of:

| Keys | The exception applies |
|---|---|
| `date` | on this date; `*` matches any value, such as `"****-12-25"` |
| `from`, `to` | on each date from the first to the last |
| `week-n-day` | in this month, week of the month and day of the week: `"5,1,1"` is the first Monday of May |
| `calendar` | on the dates of this Calendar object of the device |

On a special day, the exception with the lowest priority number that has a value applies, then the entries of the week.

The schedule writes its targets when its value changes, and at the start of `serve`. Reliability is `configuration-error`
when an object of the list cannot take the value.

With `state-dir`, what a client changed in a `writable` schedule or calendar stays after a restart in place of the settings
of the file.

## calendar

| Key | Value | Default |
|---|---|---|
| `dates` | a list: each entry is a date in quotes, or a map with `date`, with `from` and `to`, or with `week-n-day`, as in an exception of [schedule](#schedule) | empty |

Present_Value is true on these dates.

## file of a File object

A client reads the file with `bacnet file get`, or with the file function of a supervisor.

```yaml
device: { instance: 4100, name: Server room }
writes: { allow-from: [192.0.2.10] }
state-dir: /var/lib/bacnet
objects:
  - { id: "file,1", name: Operating manual, file: { path: manual.pdf, type: application/pdf } }
  - { id: "file,2", name: Shift notes, writable: true, file: { max-size: 65536 } }
```

| Key | Value | Default |
|---|---|---|
| `path` | a regular file of this computer; `serve` reads it at the start and at each reload | required; for a `writable` object, none: the file starts empty |
| `type` | the File_Type, such as `text/plain` | `application/octet-stream` |
| `max-size` | `writable` objects: the most bytes, 1 to 1048576 | 1048576 |

`serve` never writes to `path`, or to any other file that a client names. What a client writes stays in memory and, with
`state-dir`, in the state file. It then takes the place of the content of `path` at the next start.
A client can also make a `writable` file shorter, with a write of File_Size: `bacnet file put` does this before it writes.

## alarm

An object with `alarm` changes its event state, and its Notification Class sends the notifications.

```yaml
device: { instance: 4100, name: Server room }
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
    source: { file: inlet.txt }
    alarm: { class: 1, high: 30, deadband: 1, delay: 1m }
  - id: bi:1
    name: Water detector
    source: { file: water.txt }
    alarm: { class: 1, states: [active] }
  - id: bi:2
    name: Fan running
    source: { file: fan.txt }
  - id: bo:1
    name: Fan
    writable: true
    alarm: { class: 1, feedback: bi:2, delay: 10s }
```

| Key | Applies to | Value | Default |
|---|---|---|---|
| `class` | all | the instance of a Notification Class object of the same device | required |
| `high`, `low` | analog | the limits; give one or both | none |
| `deadband` | analog | how far the value must come back from the limit, 0 or more | 0 |
| `states` | binary and multi-state inputs and values | the states that are an alarm; for a binary object, one state | required, or `fault-states` |
| `fault-states` | multi-state inputs and values | the states that are a fault | none |
| `feedback` | binary and multi-state outputs | the object that shows the state of the equipment: the same kind of value, with a source | required |
| `delay` | all | how long the condition must hold, 0 to 1d, in whole seconds | 0 |
| `delay-normal` | all | how long the return to normal must hold | `delay` |
| `type` | all | the notify type: `alarm` or `event` | `alarm` |
| `transitions` | all | the changes that are sent: `to-offnormal`, `to-fault`, `to-normal` | all three |

A source that fails gives a fault: the object then sends a `to-fault` notification.

## notify

| Key | Value | Default |
|---|---|---|
| `priorities` | three numbers, 0 (the highest) to 255: to offnormal, to fault, to normal | `[127, 127, 127]` |
| `ack-required` | the changes that a person must acknowledge: `to-offnormal`, `to-fault`, `to-normal` | none |
| `recipients` | at most 32 recipients (below) | none |

A recipient:

| Key | Value | Default |
|---|---|---|
| `to` | `device:N`; an IPv4 address with an optional port (47808); or `net:NETWORK:MAC`, the MAC address in hexadecimal | required |
| `process-id` | the process identifier that the notifications carry, 0 to 4294967295 | 0 |
| `confirmed` | `true`: confirmed notifications | `false` |
| `transitions` | the changes to send | all three |
| `days` | `mon`, `tue`, `wed`, `thu`, `fri`, `sat`, `sun` | every day |
| `from`, `until` | the time window, in quotes, such as `"08:00"` | the whole day |

A broadcast or multicast address is refused. In a Notification Class, the device itself (`device:N` with its own
instance) stands for the Notification Forwarder objects of the device.

With `state-dir`, a client that is permitted can change the recipients, and its list stays after a restart in place of
the list of the file.

## watch

An Event Enrollment watches an object of the same device. `class`, `delay`, `delay-normal`, `type` and `transitions` are
as in [alarm](#alarm).

```yaml
device: { instance: 4100, name: Server room }
objects:
  - { id: nc:1, name: Room alarms }
  - { id: av:1, name: Set point, value: 21, writable: true }
  - { id: ai:1, name: Room temperature, value: 21, source: { file: room.txt } }
  - { id: ee:1, name: Far from set point, watch: { object: ai:1, class: 1, setpoint: av:1, high: 3, low: 3 } }
  - { id: ee:2, name: Sensor fault, watch: { object: ai:1, class: 1, flags: [fault] } }
```

`object` is required. Give exactly one condition:

| Keys | `object` | Condition |
|---|---|---|
| `high`, `low`, `deadband` | analog | the value is outside the limits |
| `setpoint` with `high`, `low`, `deadband` | analog | the value is more than `high` above, or `low` below, the value of the object `setpoint` |
| `states` | binary, multi-state | the value is one of these states |
| `feedback` | binary, multi-state | the value differs from the value of the object `feedback` |
| `change` | analog | the value moved by this number; each notification goes to `normal` |
| `flags` | input, output, value | one of these status flags is set: `in-alarm`, `fault`, `overridden`, `out-of-service` |
| `records` | Trend Log, Event Log | the log has this number of new records; each notification goes to `normal` |

## log of an Event Log

An Event Log records the notifications that the device sends and receives.

| Key | Value | Default |
|---|---|---|
| `buffer` | the number of records, 4 to 10000 | 1440 |
| `stop-when-full` | `true`: the log stops when it is full; `false`: the oldest record goes | `false` |
| `local-only` | `true`: only the events of this device | `false` |

With `state-dir`, the records stay after a stop. Each log keeps its newest records, up to 256 KiB. The first record after
a start is a log status, `log-interrupted`. Without `state-dir`, the records are lost at the stop. A log does not record the notification that says that it has new
records (`records` of [watch](#watch)): another Event Log does.

## forward

A Notification Forwarder passes on the notifications that the device receives.

| Key | Value | Default |
|---|---|---|
| `recipients` | as in [notify](#notify); not the device itself | none |
| `process-id` | forward only what was sent to this process identifier | all |
| `local-only` | `true`: only the events of this device | `false` |

A client can also subscribe for a time, when `alarms.recipients-from` permits it.

## alert

An Alert Enrollment sends messages from a line of [standard input](#stdin). `alert.class` is the instance of its
Notification Class.

```json
{"alert": "alert-enrollment,1", "type": 12, "object": "analog-input,1", "values": [3, "change the filter"]}
```

| Key | Value |
|---|---|
| `alert` | the identifier or the name of an Alert Enrollment object |
| `device` | the device instance; required when the file has more than one device |
| `type` | the number of this kind of alert, 0 to 4294967295; you choose the meaning |
| `object` | the object that the alert is about; the Device object without it |
| `values` | at most 64 numbers, texts and booleans that the notification carries |

An alert is information: it has no alarm state, and there is nothing to acknowledge.

## alarms

Who may act on the alarms of the devices of the file. Nobody may by default, and `writes` does not change that.

| Key | Value | Default |
|---|---|---|
| `alarms.acknowledge-from` | the IP addresses that may acknowledge an alarm, at most 32 | empty: refused |
| `alarms.acknowledge-secure-connect` | `true`: over BACnet/SC, every node of the hub may acknowledge | `false` |
| `alarms.recipients-from` | the IP addresses that may change the recipients of the Notification Class and Notification Forwarder objects, and subscribe to a forwarder, at most 32 | empty: refused |
| `alarms.recipients-secure-connect` | the same for every node of the hub | `false` |

A client that may change the recipients can send your alarms elsewhere, or stop them. The limits of an alarm cannot
change from the network.

## object-management

Who may create objects in the devices of the file, and delete them. Nobody may by default.

| Key | Value | Default |
|---|---|---|
| `object-management.allow-from` | the IP addresses that may, at most 32 | empty: refused |
| `object-management.allow-secure-connect` | `true`: over BACnet/SC, every node of the hub may | `false` |
| `object-management.max-objects` | the objects that clients may have in one device at one time, 1 to 1000 | 100 |

- A client creates analog, binary and multi-state values only.
- A client deletes only the objects that clients created. An object of the file stays.
- Who may write is still the choice of `writes`: a requester of `writes` can write each object that a client created.
- With `state-dir`, the objects stay after a stop.
- A reload that adds an object with the identifier of such an object needs a restart.

## device-control

Who may silence a device (DeviceCommunicationControl) and restart it (ReinitializeDevice). Nobody may by default.

| Key | Value | Default |
|---|---|---|
| `device-control.allow-from` | the IP addresses that may, at most 32 | empty: refused |
| `device-control.allow-secure-connect` | `true`: over BACnet/SC, every node of the hub may | `false` |
| `device-control.password` | `{file: PATH}` or `{env: NAME}`: where the password is, 1 to 20 characters | none: no password is needed |

- A warm start and a cold start do the same: this one device stops, then starts again as at the start of `serve`. The
  other devices, and `serve` itself, continue. Its values come from the file, its sources and `state-dir`.
- A silenced device answers nothing except a request to enable it or to restart it. Its sources continue to run.
- Backup, restore and the activation of changes are refused.
- BACnet/IP sends the password as clear text. It stops a mistake, not an attacker on the network.

## limits

| Key | Value | Default |
|---|---|---|
| `scripts` | the programs that run at the same time, sources and `on-write` each, 1 to 64 | 4 |
| `output-bytes` | the most bytes of a program output or a file, 1024 to 16777216 | 65536 |
| `http-bytes` | the most bytes of an HTTP answer, 1024 to 67108864 | 1048576 |
| `stdin-lines-per-second` | the lines of standard input read in one second, 1 to 10000 | 100 |

## Lines

`serve` writes one line on standard output for each fact. A line never holds the output of a program or the text of
an answer, except the first line of standard error, with its control characters escaped.

| Line | When |
|---|---|
| `start:`, `mode:`, `device N:`, `writes:`, `state:` | at the start |
| `metrics: http://…/metrics` | at the start, with `--metrics` |
| `reload: …` | at the start, then at each reload |
| `hub: …; next try in …` | when no BACnet/SC hub answers at the start |
| `running: stop with Ctrl+C` | when the devices answer |
| `source: device N, OBJECT: RELIABILITY: CAUSE` | when the Reliability of a source changes |
| `on-write: device N, OBJECT: CAUSE; the write is refused` | when an `on-write` program fails |
| `stdin: …` | for a refused line, for lines over the rate, at the end of the input |
| `alarms: …` | at the start, with an alarm or an event object: who may acknowledge and who may change the recipients |
| `objects: …`, `device control: …` | at the start, with `object-management` or `device-control`: who may |
| `restart: device N: …` | when a client restarts a device: the request, the end, or the cause of a failure and the time of the next try |
| `alert: …` | for each alert that a line of standard input issues |
| `event: …` | for each event of the servers: writes accepted and refused, state changes, notifications that reached no recipient |
| `stopped` | at the end |

## Start over BACnet/SC

When no hub answers at the start, `serve` tries again after 1 second, then waits twice as long each time, at most 60
seconds. With `--duration`, it stops with exit code 1 when the time is over. No device answers and no source runs before
the connection.

`serve` stops at once, with exit code 1, when it cannot read a certificate or a key, or when one side refuses the
certificate of the other. After the start, a lost connection is opened again.

## Reload

`serve` reads the file again on SIGHUP, and with `--watch-config` when its content changes.

- The new file must pass every check. A file that fails keeps the running configuration, with a `reload: refused:`
  line.
- The objects that changed are made again, with their first value. The objects that did not change keep their
  values. The write rules, and the addresses of `alarms`, `object-management` and `device-control`, change at once.
- A File object that is not `writable` gets the content of its `path` again.
- An Event Enrollment is made again with the objects that it watches.
- A value that a schedule starts or stops to write is made again.
- A change of `gateway`, of a `device` section, of the list of devices, of the network sections, of `state-dir`,
  of `limits`, of the password or of `object-management.max-objects`, and the first permission of `object-management`,
  needs a restart: `serve` keeps the running configuration.
- One reload runs at a time, and one more can wait. A request that comes while one waits gives a
  `reload: … a reload already waits` line: the waiting reload reads the newest file.

## Metrics

`serve --metrics ADDRESS:PORT` answers `GET /metrics` with Prometheus text. It has no authentication. Give a loopback
address, or an address of a management network.

This computer can always read the metrics. An address that is not loopback needs `--metrics-allow-from`. Name each
client, or its network, such as `192.0.2.50` or `192.0.2.0/24`, at most 32. Every other client gets the status 403.

The endpoint answers one request at a time. A client that takes more than 5
seconds loses its connection.

| Metric | Type | Value |
|---|---|---|
| `bacnet_serve_up` | gauge | 1 |
| `bacnet_server_*_total{device="N"}` | counter | the counters of the server of each device, such as `requests_served`, `writes_accepted`, `writes_denied`, `event_notifications_sent`, `scheduled_writes`, `scheduled_writes_failed`, `time_synchronizations_sent`, `time_synchronizations_failed` |
| `bacnet_server_objects{device="N"}` | gauge | the objects of the device |
| `bacnet_server_active_subscriptions{device="N"}` | gauge | the COV subscriptions |
| `bacnet_serve_source_runs_total{device="N"}` | counter | the values that the sources gave |
| `bacnet_serve_source_failures_total{device="N"}` | counter | the runs that gave a fault |
| `bacnet_serve_objects_in_fault{device="N"}` | gauge | the objects whose source gives a fault now |
| `bacnet_serve_source_skipped_total` | counter | the periods skipped because the run before was busy |
| `bacnet_serve_on_write_runs_total`, `_failures_total`, `_busy_total` | counter | the `on-write` programs |
| `bacnet_serve_stdin_lines_total`, `_dropped_total`, `_refused_total` | counter | the lines of standard input |
| `bacnet_serve_restarts_total` | counter | the restarts of devices that clients asked for |
| `bacnet_serve_reloads_total`, `bacnet_serve_reload_failures_total` | counter | the reloads |

## The output of --check

`serve --check` writes a table, or the JSON document `bacnet-cli/serve-check/1` (see [output.md](output.md)). Exit
code 0: every source gave a value; 6: a source gave a fault; 2: the file breaks a rule.

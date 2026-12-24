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
| `state-dir` | an existing directory: each device keeps its accepted writes in `<instance>.state.json` | none: writes are lost at the stop |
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

The vendor name is `bacnet-cli` and the model name is `bacnet serve`.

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
| `writable` | outputs and values | `true`: a client may write Present_Value (see [writes](#writes)) | `false` |
| `priorities` | `writable` objects | the priorities that a client may use, 1 to 16 | all 16 |
| `on-write` | `writable` objects | a program that carries out each write (below) | none |
| `log` | Trend Log objects | what the log records (below) | required |

`serve` publishes analog, binary and multi-state inputs, outputs and values, and Trend Log objects. An output and a
`writable` value are commandable: they have a priority array. An input, and a value that is not `writable`, take
their value from their source.

### Values

| Object | `value`, `static` and the text of a source |
|---|---|
| analog | a decimal number |
| binary | `active`, `inactive`, `true`, `false`, `on`, `off`, `1`, `0`, or the `active-text` and `inactive-text` |
| multi-state | the state number, 1 to the number of states, or the text of a state |

Letter case does not matter for the words and the texts.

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

### generator

A generator changes the value of an analog input at each period, between `min` and `max`, or 0 and 100.

## writes

A write needs two locks:

1. The address of the client is in `writes.allow-from`. Over BACnet/SC, `writes.allow-secure-connect` is `true`.
2. The object is `writable: true`, the property is Present_Value, and the priority is in `priorities`.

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
| `BACNET_SOURCE` | the IP address of the client |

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

## log

| Key | Value | Default |
|---|---|---|
| `object` | an input, output or value of the same device | required |
| `every` | the log interval, 1s to 1d, a multiple of 10ms | 1m |
| `buffer` | the number of records, 1 to 10000 | 1440 |

The Trend Log records Present_Value of the object at each interval.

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
| `event: …` | for each event of the servers: writes accepted and refused, state changes |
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
  values. The write rules change at once.
- A change of `gateway`, of a `device` section, of the list of devices, of the network sections, of `state-dir` or
  of `limits` needs a restart: `serve` keeps the running configuration.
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
| `bacnet_server_*_total{device="N"}` | counter | the counters of the server of each device, such as `requests_served`, `writes_accepted`, `writes_denied` |
| `bacnet_server_objects{device="N"}` | gauge | the objects of the device |
| `bacnet_server_active_subscriptions{device="N"}` | gauge | the COV subscriptions |
| `bacnet_serve_source_runs_total{device="N"}` | counter | the values that the sources gave |
| `bacnet_serve_source_failures_total{device="N"}` | counter | the runs that gave a fault |
| `bacnet_serve_objects_in_fault{device="N"}` | gauge | the objects whose source gives a fault now |
| `bacnet_serve_source_skipped_total` | counter | the periods skipped because the run before was busy |
| `bacnet_serve_on_write_runs_total`, `_failures_total`, `_busy_total` | counter | the `on-write` programs |
| `bacnet_serve_stdin_lines_total`, `_dropped_total`, `_refused_total` | counter | the lines of standard input |
| `bacnet_serve_reloads_total`, `bacnet_serve_reload_failures_total` | counter | the reloads |

## The output of --check

`serve --check` writes a table, or the JSON document `bacnet-cli/serve-check/1` (see [output.md](output.md)). Exit
code 0: every source gave a value; 6: a source gave a fault; 2: the file breaks a rule.

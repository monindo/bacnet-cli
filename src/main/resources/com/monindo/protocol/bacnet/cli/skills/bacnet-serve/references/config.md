# The serve file, in short

## Top level

| Key | Value |
|---|---|
| `device` | `instance` (0 to 4194302), `name`, `vendor-id`, `description`, `location` |
| `objects` | the objects of the device |
| `gateway` and `devices` | a gateway (`instance`, `name`, `network`, `virtual-network`) and a list of `{device, objects}` |
| `writes.allow-from` | the IP addresses that may write; empty: every write is refused |
| `writes.allow-secure-connect` | `true`: over BACnet/SC, every node of the hub may write; default `false` |
| `state-dir` | a directory that keeps the accepted writes |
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
| `log` | Trend Log | `object` (of the same device), `every` (1m), `buffer` (1440) |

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

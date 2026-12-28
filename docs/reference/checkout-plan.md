# Checkout plan

The file of `bacnet checkout`: the points to command and to check. YAML 1.2, at most 1 MiB and 10000 points. An
unknown key, a key given two times, or a value out of range is a usage error with the line and the column.

```yaml
site: plant
defaults: { priority: 8, settle: 10s, tolerance: 0.5 }
points:
  - name: "AHU-1 heating valve"
    command: { device: 1001, object: analog-output:1, value: 50 }
    expect:  { device: 1001, object: analog-input:7, min: 40, max: 60 }
    settle: 30s
  - name: "AHU-1 supply fan"
    command: { device: 1001, object: binary-output:1, value: active }
    expect:  { device: 1001, object: binary-input:1, value: active }
  - name: "AHU-1 mode"
    command: { device: 1001, object: multi-state-value:1, value: Manual, priority: 12 }
    expect:  { value: Manual }
  - name: "Outside temperature"
    read:    { device: 1001, object: analog-input:1 }
    expect:  { min: -30, max: 50 }
```

## Keys

| Key | Value | Default |
|---|---|---|
| `site` | The site profile that the plan is for. The command refuses to run it with another site. | none |
| `defaults.priority` | The write priority of the commands, 1 to 16. | 8 |
| `defaults.settle` | The time to wait for the expectation after a command, 0s to 1h. | 10s |
| `defaults.tolerance` | The difference allowed between a number and the `value` of an expectation, 0 or more. | 0 |
| `points` | The points, in the order of the run. | required |

Each point has `command` or `read`, not both.

| Key of a point | Value |
|---|---|
| `name` | The name of the point in the reports. Optional. |
| `command` | `device`, `object`, `property` (default `present-value`), `value` (required), `priority` (default: `defaults.priority`). The object must have a priority array, because the run relinquishes the command at the end. |
| `read` | `device`, `object`, `property` (default `present-value`). |
| `expect` | The check, below. Required with `read`. |
| `settle` | The wait of this point, with `command` only. |

| Key of `expect` | Value |
|---|---|
| `device`, `object`, `property` | The object to read. Without them, the object of the point. |
| `value` | The expected value. |
| `tolerance` | With `value`: the difference allowed. Default: `defaults.tolerance`. |
| `min`, `max` | The range of a number. Give `value`, or `min` and `max`, not both. |

A device is an instance, `@Name`, an alias of the site or an address. An object is `analog-output:1`, `ao:1` or its
name. In a `{ }` mapping, YAML splits `analog-output,1` at the comma: write `analog-output:1`, or put it in quotes.

## Values

| Object | Value of `command` and `expect` |
|---|---|
| analog | A number: `50`, `21.5`. |
| binary | `active` or `inactive`. |
| multi-state | The state text, such as `Manual`, or the number of the state. |
| other | The text form of the value. Texts are compared without the case of the ASCII letters. |

## The run

1. The command finds every device and object of the plan before it sends anything. An object that it cannot find
   stops the run, with the number of the point and its line.
2. `--dry-run` prints each command and stops. Without `--yes`, a terminal asks one question for the whole plan.
3. For each point: the command is written at its priority. The expectation is read every second until it passes or
   the settle time ends.
4. At the end, each command is relinquished, in the reverse order. This also happens when a point fails, and when
   Ctrl+C stops the run. A command that the device refused is not relinquished.
5. Each request goes to the audit trail.

## Reports

| Option | File |
|---|---|
| `--output json` | `bacnet-cli/checkout/1` on standard output: the counts, each point and each relinquish. |
| `--report FILE` | HTML for a person. It has no script, and the texts of the devices are escaped. |
| `--junit FILE` | JUnit XML for a test tool: one test case for each point, and one for the relinquish of the commands. |

Each point has the status `pass`, `fail`, `error` (no value could be read) or `not-run` (the run stopped before it).
The exit code is 0 when every point passes and every command is relinquished, else 6.

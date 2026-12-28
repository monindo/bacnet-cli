# Checkout plan

A plan is a YAML file. At most 10000 points.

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

| Key | Meaning |
|---|---|
| `site` | Optional. The plan runs only with this site profile. |
| `defaults.priority` | The write priority, 1 to 16. Default: 8. |
| `defaults.settle` | How long to wait for the feedback after a command, at most 1h. Default: 10s. |
| `defaults.tolerance` | The difference allowed between a number and the expected value. Default: 0. |
| `points[].name` | Optional. The name of the point in the reports. |
| `points[].command` | The object to command: `device`, `object`, `property` (default `present-value`), `value`, and an optional `priority`. The object must have a priority array: the plan relinquishes the command at the end. |
| `points[].read` | The object to read: `device`, `object`, `property`. A point has `command` or `read`, not both. |
| `points[].expect` | The check. Without `device` and `object`, it reads the object of the point. It has `value` (and an optional `tolerance`), or `min` and `max`. A `read` point needs it. |
| `points[].settle` | With `command`: the wait of this point. |

## Values

- A number: `50`, `21.5`.
- A binary state: `active` or `inactive`.
- A multi-state value: the state text, such as `Manual`, or its number.
- A text of the device is compared without the case of the ASCII letters.

## How a point runs

1. The command is written at its priority.
2. The expectation is read every second until it passes, or until the settle time ends.
3. At the end of the plan, each command is relinquished in the reverse order. A command that the device refused
   is not relinquished: it was not applied.

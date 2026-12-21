# Object types and their properties

Each BACnet object has a type and an instance, such as `analog-input,1`. Each object has these properties:
`object-identifier`, `object-name`, `object-type`, and usually `description`, `status-flags`, `event-state`,
`reliability` and `out-of-service`.

| Type | Short form | What it is | Main properties |
|---|---|---|---|
| `analog-input` | `ai` | a measured value, such as a temperature | `present-value` (a real number), `units`, `min-pres-value`, `max-pres-value`, `cov-increment` |
| `analog-output` | `ao` | a command to equipment, such as a valve position | `present-value` (commandable), `priority-array`, `relinquish-default`, `units` |
| `analog-value` | `av` | a value of the controller, such as a setpoint | `present-value` (commandable on many devices), `units` |
| `binary-input` | `bi` | an on or off state, such as a pump status | `present-value` (`active` or `inactive`), `polarity`, `active-text`, `inactive-text` |
| `binary-output` | `bo` | an on or off command | `present-value` (commandable), `priority-array`, `relinquish-default`, `minimum-on-time`, `minimum-off-time` |
| `binary-value` | `bv` | an on or off value of the controller | `present-value`, `active-text`, `inactive-text` |
| `multi-state-input` | `mi` | one state of several, such as a mode | `present-value` (1 to `number-of-states`), `state-text` |
| `multi-state-output` | `mo` | a command with several states | `present-value` (commandable), `priority-array`, `state-text` |
| `multi-state-value` | `mv` | a state of the controller | `present-value`, `number-of-states`, `state-text` |
| `device` | `dev` | the device itself | `object-list`, `vendor-name`, `model-name`, `firmware-revision`, `application-software-version`, `protocol-revision`, `system-status`, `max-apdu-length-accepted`, `segmentation-supported` |
| `schedule` | | a weekly program and its exceptions | `present-value`, `weekly-schedule`, `exception-schedule`, `effective-period` |
| `trend-log` | | a log of the values of another object | `log-buffer`, `record-count`, `log-interval`, `enable` |
| `notification-class` | | the receivers of alarms and events | `priority`, `ack-required`, `recipient-list` |

## Values

- An analog `present-value` is a real number in the `units` of the object.
- A binary `present-value` is `active` or `inactive`. `active-text` and `inactive-text` give their meaning, such
  as "On" and "Off". With `polarity` `reverse`, the physical state is the opposite of the value.
- A multi-state `present-value` is a number from 1 to `number-of-states`. `state-text` gives the text of each
  state: the first text is state 1.
- When `out-of-service` is true, `present-value` does not come from the equipment or the program. A person can
  write it for a test. Report it: the value is not the real value.

## Commands

- `bacnet objects DEVICE --values` gives the objects with their value, status flags and reliability.
- `bacnet props DEVICE OBJECT` gives all the properties of one object.
- `bacnet describe --output md --page names` gives the short form of each object type.

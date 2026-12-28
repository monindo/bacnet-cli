# Priorities

A commandable property, such as the `present-value` of an output, has a priority array of 16 slots. Slot 1 is
the highest priority. The device uses the value of the highest slot that has a value. When all slots are empty
(`null`), the device uses `relinquish-default`.

| Priority | Usual use |
|---|---|
| 1 | manual life safety |
| 2 | automatic life safety |
| 3, 4 | available |
| 5 | critical equipment control |
| 6 | minimum on and off times of binary outputs |
| 7 | available |
| 8 | manual operator |
| 9 to 16 | available; control programs often write at one of these priorities |

## Rules

- Never write at priority 1 or 2: they are for life safety.
- Do not choose the priority yourself. Ask the human, or use the default priority of the site profile
  (`bacnet site add NAME --default-priority 8` sets one).
- A value written at a priority higher than the priority of the program overrides the program until it is
  relinquished. A value written at a lower priority has no effect while a higher slot has a value.
- The value stays after your task ends. Relinquish what you wrote when the human approves:
  `bacnet --dry-run relinquish 1001 ao:1 --priority 8`, then the same command with `--yes`.
- An object without a priority array (`bacnet priority` finds none) has no slots. Write it without `--priority`: some
  devices refuse a priority there with `write-access-denied`. The new value replaces the old one, and `relinquish` does
  not bring it back. Note the value before, and write it back when the human asks.
- A binary output can keep its value for a minimum on or off time. The device holds it at priority 6.

## Commands

- `bacnet priority 1001 ao:1` shows the 16 slots, `relinquish-default`, and the slot in control.
- `bacnet --dry-run write 1001 ao:1 50 --priority 8` shows the change and the value before it, and sends nothing.

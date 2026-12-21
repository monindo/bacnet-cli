# Status flags, reliability and event states

A read can work and give a value that is not correct. These three properties tell you whether you can trust a
value. Read them with the value: `bacnet read 1001 ai:1 pv sf reliability event-state`.

A table shows the name of a reliability or an event state. JSON gives the number: find its name below.

## Status flags (`status-flags`, short form `sf`)

Four flags. Each is true or false.

| Flag | When it is true |
|---|---|
| `in-alarm` | `event-state` is not `normal` |
| `fault` | `reliability` is not `no-fault-detected`: the value is not reliable |
| `overridden` | a local means, such as a hand switch at the device, forces the value; BACnet cannot change it |
| `out-of-service` | the object is not connected to the equipment or the program; a person can write the value for a test |

Report each value that has `fault`, `overridden` or `out-of-service`: it is not the real value of the process.

## Reliability (`reliability`)

| Number | Name | Meaning |
|---|---|---|
| 0 | `no-fault-detected` | no fault: the value is reliable |
| 1 | `no-sensor` | no sensor is connected |
| 2 | `over-range` | the sensor gives a value above its range |
| 3 | `under-range` | the sensor gives a value below its range |
| 4 | `open-loop` | the circuit of the sensor or of the output is open |
| 5 | `shorted-loop` | the circuit of the sensor or of the output is shorted |
| 6 | `no-output` | the output is not connected |
| 7 | `unreliable-other` | the device finds a fault of another type |
| 8 | `process-error` | the process gives a value that is not possible |
| 9 | `multi-state-fault` | the inputs of a multi-state object give a state that is not possible |
| 10 | `configuration-error` | the configuration of the object is not correct |
| 12 | `communication-failure` | the device cannot get the value from another device |
| 13 | `member-fault` | a member of the object has a fault |
| 14 | `monitored-object-fault` | the object that this object monitors has a fault |
| 15 | `tripped` | a protection device has tripped |
| 16 | `lamp-failure` | a lamp has failed |
| 17 | `activation-failure` | an activation has failed |
| 18 | `renew-dhcp-failure` | the device cannot renew its DHCP lease |
| 19 | `renew-fd-registration-failure` | the device cannot renew its foreign-device registration |
| 20 | `restart-auto-negotiation-failure` | the network port cannot restart its auto-negotiation |
| 21 | `restart-failure` | a restart has failed |
| 22 | `proprietary-command-failure` | a command of the vendor has failed |
| 23 | `faults-listed` | the faults are listed in another property of the object |
| 24 | `referenced-object-fault` | an object that this object refers to has a fault |

## Event states (`event-state`)

| Number | Name | Meaning |
|---|---|---|
| 0 | `normal` | no alarm |
| 1 | `fault` | the object has a fault: see `reliability` |
| 2 | `offnormal` | the value is not in its normal state |
| 3 | `high-limit` | the value is above its high limit |
| 4 | `low-limit` | the value is below its low limit |
| 5 | `life-safety-alarm` | a life safety alarm |

# Survey report

## Template

Write the report in this order. Keep it short. Give numbers, not adjectives.

1. **Summary**: the site, the date, the number of devices, networks and objects, and the three most important
   findings.
2. **Network**: the networks, the routers, the BBMDs. Note each device that two addresses announce.
3. **Devices**: one line for each device: instance, name, vendor, model, firmware, address.
4. **Findings**: one line for each finding: device, object, finding, evidence, fix, who applies the fix.
5. **Overrides**: the objects at a manual priority, with the value and the priority.
6. **Alarms**: the active alarms, the events that are not acknowledged, and the destinations of each
   Notification Class.
7. **Not read**: the devices and objects that did not answer, with the error.

## Findings

| Finding | Meaning | Usual fix |
|---|---|---|
| `silent` | The device does not answer. | Check its power and its network. Use the `bacnet-troubleshoot` skill. |
| `slow` | The device answers slower than the limit (`--slow`, default 1 s). | Check the load of the device and of its router. |
| `time-drift` | The clock of the device differs from this computer by more than `--drift` (default 60 s). | Set the time of the device, or fix its time synchronization. |
| `two-addresses` | One device instance answers from two addresses. | Find the duplicate instance, or the device with two network paths. |
| `network-routers` | Two routers announce the same network, or a network has no router that answers. | Check the network numbers of the routers. |
| `object-list` | The object list of the device cannot be read. | Note it. Read the objects one by one if the human needs them. |
| `object-list-too-long` | The device has more objects than the limit of the survey. | Survey that device alone with a higher limit. |
| override | A commandable object has a value at a flagged priority. | Ask the owner of the site if the override must stay. Never relinquish it without approval. |
| out of service | `out-of-service` is true: the value does not come from the equipment. | Ask why. It is often left after a test. |
| fault | `status-flags` has fault, or `reliability` is not `no-fault-detected`. | Check the sensor, the wiring or the configuration. |
| no destination | A Notification Class has an empty `recipient-list`: its alarms reach nobody. | Ask who must receive them. |
| broadcast destination | A destination is a broadcast address: each alarm goes to every host of the subnet. | Give the address of the alarm server. |
| forwarder with no destination | The class sends to a device whose `notification-forwarder` has empty lists: the alarms stop there. | Ask who must receive them. |
| unknown destination | Nobody knows the recipient. | Ask the owner of the site. Never remove it without approval. |

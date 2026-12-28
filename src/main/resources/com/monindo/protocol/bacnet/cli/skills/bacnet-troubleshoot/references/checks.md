# Symptoms and causes

| Symptom | Possible causes | Check |
|---|---|---|
| The command lists the interfaces and stops | no `--bind` and no site profile | give `--bind` and `--broadcast`, or `--site` |
| `discover` finds no device | wrong interface or broadcast address; devices on another subnet with no BBMD; another UDP port; a firewall | `bacnet --read-only doctor`; ask one device with `ping ADDRESS` |
| `discover` finds the devices of the local subnet only | no BBMD, or no foreign-device registration | `--bbmd ADDRESS --ttl 300` |
| The BBMD refuses the registration | the BBMD does not accept foreign devices, or its table is full | report it to the network administrator |
| `discover` finds a device, but a read gives exit code 3 | NAT; a firewall that lets broadcasts pass but not answers; a slow router | read by address; a longer `--timeout` |
| One request gives a timeout, the others work | the device refuses it with an error that has a wrong service number, which the command ignores; devices built on BACnet4J do this | run it again with `--anomaly-reports`; `SERVICE_MISMATCH` says that the device did answer |
| Some reads work, large reads give an abort | APDU size or segmentation of the device or of a router | read fewer properties; look at `maxApdu` and `segmentation` |
| Values come from the wrong device | two devices with the same instance or the same address | the warnings of `discover` |
| A device behind a router disappears | two networks with the same number; a router that is off | `discover --network N` |
| Exit code 1, "broadcast failed" | the interface has no broadcast address, such as the loopback interface | on loopback, `--broadcast 127.0.0.1:<port of the other program>`; or read the device by its address |
| BACnet/SC: no connection to the hub | a certificate out of date; a wrong certificate authority; a wrong hub address | `doctor` gives the dates and the checks of each certificate |
| A value is there, but it is wrong | `fault`, `overridden` or `out-of-service` in the status flags | read `status-flags` and `reliability` |

## Facts

- BACnet/IP uses UDP. The default port is 47808.
- A Who-Is broadcast stays in its IP subnet. A BBMD on each subnet forwards broadcasts between subnets.
- A foreign device registers with a BBMD for a time to live, then must register again before the end of it.
- A network number names a BACnet network. Each network of a site must have a different number.
- A device that does not support segmentation can send only one APDU. Its size is `max-apdu-length-accepted`.

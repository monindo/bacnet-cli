# Check the command with your device

Use this guide to see how `bacnet` works with a device that you have on a test bench, and to send us the result. We
test the command against third-party software. Your report shows how it works with a real device.

Two commands make the checks:

| Command | What it does to the device |
|---|---|
| `probe` | Reads only. It makes short COV subscriptions, then cancels them. |
| `probe-write` | Writes other values to the objects that you name, then puts back the state from before. **The outputs move.** |

Do not use them on an installation in production.

## Run the read checks

1. Find the device, with the interface of your computer or with a site profile:

```
bacnet --bind 192.0.2.10 discover
```

2. Run the checks:

```
bacnet --bind 192.0.2.10 --read-only probe 1001
```

```
probe of device 1001: changes no value and no configuration
CHECK                       OUTCOME         REQUESTS  DETAIL
discovery                   pass            1
device-identity             pass            16
...
cov                         pass            8
trend-logs                  not-applicable  0         the device has no Trend Log, Trend Log Multiple or Event Log object
time                        pass            2
7 not-applicable, 20 pass
report written: probe-20261226-3fa94c11.json
It holds the address, the object names and the values of the device.
Please help us: send it to dev@monindo.com, also when every check passes.
The command did not send the report.
```

To make no subscription in the device, add `--no-cov`.

| Outcome | Meaning |
|---|---|
| `pass` | The answer is the expected one. |
| `variant` | The device does it in another way, and the command works with it. |
| `fail` | A difference to look at, in the device or in the command. |
| `not-applicable` | The device does not have the function. |
| `no-answer` | No answer after the retries, or an answer that the command had to ignore. |

Some devices, for example devices built on BACnet4J, send some errors with a wrong service number. The command ignores
such an answer, so a request that the device refused shows as a timeout. To see the difference, run the same request
with `--anomaly-reports`: a line with `SERVICE_MISMATCH` says that the device did answer.

## Compare ten values

A `pass` says that the answer is valid. It does not say that the value is right.

3. Read ten points of the device:

```
bacnet --bind 192.0.2.10 --read-only objects 1001 --values
```

4. Compare the values, the units and the states with a tool that you trust, or with the display of the device.

## Run the write checks

Do this only on a test bench, with outputs that move no equipment.

5. List the objects. This command writes nothing:

```
bacnet --bind 192.0.2.10 probe-write 1001
```

```
objects of device 1001 that can be checked:
OBJECT           NAME   WRITE                      IN CONTROL
analog-output,1  Valve  commandable, slot 8 empty  relinquish-default
binary-output,1  Pump   commandable, slot 8 empty  relinquish-default
Nothing was sent. Choose objects that move no equipment, then run:
  bacnet probe-write 1001 --object analog-output,1 --priority 8 --dry-run
```

6. Choose the objects and an empty priority slot. See each value that the command will write:

```
bacnet --bind 192.0.2.10 probe-write 1001 --object ao:1 --object bo:1 --priority 8 --dry-run
```

7. Run the same command without `--dry-run`. Read the plan, then answer `yes`.

Each object changes several times. At the end, the command reads each object again and puts back the state from before.
It does this also after a failure and after Ctrl+C.

If the exit code is 6, something was not put back. The command and the report (`notRestored`) say which object and why.
For example, another client changed the value during the checks, or the network was lost. Look at the object, then
correct it by hand:

```
bacnet --bind 192.0.2.10 priority 1001 ao:1
```

## Run more checks

These checks do more than change a value. Each one has its own option, and some of them cannot be taken back. Do them only on a
test bench. Leave out each one that you do not want. [Safety rules](../explanation/safety.md#checks-that-write) says what each
option does.

8. Check new objects, a Notification Class and a Schedule. The command puts all of them back:

```
bacnet --bind 192.0.2.10 probe-write 1001 --allow-objects --object nc:1 --object schedule:1 --dry-run
```

9. If the device can restart now, check its clock, its communication control, its backup and its restart. Give the password
   of the device in `BACNET_DEVICE_PASSWORD`, if it has one:

```
bacnet --bind 192.0.2.10 probe-write 1001 --time-sync --communication-control --backup --restart --dry-run
```

10. Run each command again without `--dry-run`. Read the warnings and the plan, then answer `yes`.

`--restore` writes the backup into the device again. A failure can leave the device without a configuration. Use it only if you
can load the configuration with the tool of the vendor.

## Send the report

11. Open the JSON file and read it. It holds the address, the object names and the values of the device. If something must
   stay private, do not send the file.

12. Send the file to [dev@monindo.com](mailto:dev@monindo.com), **also when every check passes**. Do not change it. Say in the e-mail:

- the vendor, the model and the firmware of the device, if the report does not have them;
- how the device is connected: the same subnet, a router, a BBMD, or BACnet/SC;
- the result of the ten values, and the tool that you compared with;
- what you saw on the device during the write checks.

The command sends nothing itself. Do not put the report in a public issue.

## Related

- [Report a protocol anomaly](report-a-protocol-anomaly.md): when a command cannot decode an answer.
- [Snapshot, reports of the checks and backup set](../reference/files.md#probe-report): each field of the reports.
- [Safety rules](../explanation/safety.md#checks-that-write): what `probe-write` refuses.

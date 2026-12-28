# Report a protocol anomaly

Use this guide when `bacnet` cannot decode the answer of a device, or when the device works with other tools only.
Collect the evidence and send it to the maintainers of the BACnet libraries.

Two reports help them:

| Report | From | Where it goes |
|---|---|---|
| Anomaly report: one line of JSON, without passwords, texts and IP addresses | any command with `--anomaly-reports` | a public issue |
| Probe report: a file with the address, the object names and the values of the device | `bacnet probe` | an e-mail |

## Get an anomaly report

1. Run the command that failed again, with `--anomaly-reports`:

```
bacnet --read-only --anomaly-reports read 1001 ai:1 all
```

2. Each anomaly gives one line on standard error. It starts with `BACnet anomaly report`, gives the link of the
   issue form, and ends with the report in JSON. A warning of the command that ends with `(report 85b386ed)` names
   the report of the same anomaly.

A line that says "possible security issue" must not go to a public issue. Send it privately, as the line says.

## File the issue

3. Read the line. Numbers stay in it, such as object identifiers and values.

4. Open the link of the line.

5. Fill the form: paste the line, and give the vendor, the model, the firmware, and what you did.

The maintainers make a test from the report and decide from the BACnet standard.

## Send a probe report

6. Run the read-only checks on the device:

```
bacnet --read-only probe 1001
```

7. Read the file that the command wrote. Send it to [dev@monindo.com](mailto:dev@monindo.com), with the link of your issue. Do not
   attach it to the issue: it shows the address, the names and the values of the device.

## Related

- [Check the command with your device](check-the-command-with-your-device.md): the checks on a test bench.
- [Snapshot, reports of the checks and backup set](../reference/files.md#probe-report): each field of the probe report.

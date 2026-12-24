# Report a protocol anomaly

Use this guide when `bacnet` cannot decode the answer of a device, or when the device works with other tools only.
Collect the evidence and send it to the maintainers of the BACnet libraries. Two reports help them: an anomaly report
and a probe report. Both are JSON, and both leave out the texts and the addresses of the site.

## Get an anomaly report

1. Run the command that failed again, with `--anomaly-reports`:

```
bacnet --read-only --anomaly-reports read 1001 ai:1 all
```

2. Each anomaly gives one line on standard error. It starts with `BACnet anomaly report`, gives the link of the
   issue form, and ends with the report in JSON. A warning of the command that ends with `(report 85b386ed)` names
   the report of the same anomaly.

A line that says "possible security issue" must not go to a public issue. Send it privately, as the line says.

## Get a probe report

3. Probe the device. The probe runs read-only checks of the protocol and writes one report:

```
bacnet --read-only probe 1001 --file probe.json
```

```
probe of device 1001: read-only checks
CHECK                       OUTCOME  REQUESTS  DETAIL
discovery                   pass     1
device-identity             pass     1
...
large-property-identifiers  fail     5         device,1001 property 4096: failed (protocol-error)
14 pass, 1 fail, 1 not-applicable; 1 anomaly reports
report 3fa94c11: read it, then attach it to an issue of https://github.com/monindo/bacnet-java-client/issues/new?template=protocol-anomaly.yml
```

The report has the vendor, the model and the firmware of the device, and the versions of the command. It has no
object names, no values and no address. Give `--include-values` only when you accept to send them too.

## File the issue

4. Read the reports.

5. Open the link of the anomaly line, or the link that `probe` gives.

6. Fill the form: paste the anomaly line or the probe report, and give the vendor, the model, the firmware, and
   what you did.

The maintainers make a test from the report and decide from the BACnet standard.

## Related

- [Snapshot, probe report and backup set](../reference/files.md): each field of the probe report.

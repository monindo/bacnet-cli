# Issue and e-mail for a protocol problem

## Issue, for an anomaly report

The issue form has these fields. Fill each one. Leave a field empty when you do not know the value; do not guess.

| Field | Content |
|---|---|
| Title | The text that the link of the anomaly line gives. |
| Anomaly report | The whole line of each anomaly report, in a code block. |
| Vendor | The vendor name of the device: `peer.vendorName` of the probe report. |
| Model | `peer.modelName` of the probe report. |
| Firmware | `peer.firmwareRevision` and `peer.applicationSoftwareVersion` of the probe report. |
| Context | What you did, what you expected, what happened. Give the commands. Say if other tools read the device. |

## Links

- Client library: https://github.com/monindo/bacnet-java-client/issues/new?template=protocol-anomaly.yml
- Server library: https://github.com/monindo/bacnet-java-server/issues/new?template=protocol-anomaly.yml
- Common library: https://github.com/monindo/bacnet-java-common/issues/new?template=protocol-anomaly.yml

Use the link of the anomaly line when there is one. It names the library that found the anomaly.

## E-mail, for a probe report

To: dev@monindo.com. Attach the JSON file. The human sends the e-mail. Never put a probe report in an issue: it holds the
address, the object names and the values of the device.

| Part | Content |
|---|---|
| Subject | "Probe of <vendor> <model>", then the checks that fail, or "every check passes" |
| Device | The vendor, the model and the firmware, if the report does not have them |
| Connection | The same subnet, a router, a BBMD, or BACnet/SC |
| Values | If the human compared some values with another tool: the tool and the result |
| Issue | The link of the issue, if there is one |

## Before you give the text

- Remove every password, user name, site name and address that the human did not approve.
- Keep the reports whole: the maintainers check them. A report that was changed cannot be checked.
- Write facts. Do not say that the device is wrong: the maintainers decide from the standard.

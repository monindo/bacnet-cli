# Snapshot, reports of the checks and backup set

The files that `snapshot`, `probe`, `probe-write` and `backup` write. Each JSON file has a `schema` field. A new field keeps the
number of the schema; a field that changes its meaning or goes away gives a new number.

## Snapshot

`bacnet snapshot` writes a `bacnet-snapshot/1` document. `diff` compares two of them, or one with the live site.
`sim --from` simulates the devices of one.

```json
{
  "schema": "bacnet-snapshot/1",
  "taken": "2026-12-21T09:30:00Z",
  "site": "plant",
  "devices": [
    {
      "device": 1001,
      "address": "192.0.2.30:47808",
      "error": null,
      "truncated": false,
      "objects": [
        {
          "object": "analog-input,1",
          "method": "all",
          "properties": {"object-name": {"type": "character-string", "value": "Supply temperature"}},
          "errors": {"proprietary-512": "property:unknown-property"}
        }
      ]
    }
  ]
}
```

| Field | Content |
|---|---|
| `taken` | When the snapshot was taken, in UTC. |
| `site` | The site profile of the run, or `null`. |
| `devices[].device`, `address` | The device instance and its address, as `discover` gives it: `192.0.2.30:47808`, or `192.0.2.1:47808/net 6/mac 0003e9` behind a router. |
| `devices[].error` | Why the device could not be read, or `null`. |
| `devices[].truncated` | `true` when the device has more objects than `--max-objects`. |
| `objects[].method` | How the properties were read: `all` (ReadPropertyMultiple of ALL), `property-list`, or `common` (the properties that every object has). |
| `objects[].properties` | The values, by property name, in the JSON form of [Output](output.md#values). |
| `objects[].errors` | The properties that the device did not give: `class:code` of its error. |

Rules:

- A file has at most 64 MiB.
- `diff` always ignores `local-date` and `local-time`. `--ignore` adds other properties.
- `sim --from` simulates analog, binary and multi-state inputs, outputs and values with their alarms, and Notification
  Class, Event Enrollment, Alert Enrollment, Event Log, Notification Forwarder, Schedule, Calendar, Trend Log and Trend Log
  Multiple objects. It reports each other object and property that it cannot simulate.
- It leaves out an Event Enrollment that watches another device, or an object that is not simulated. An Event Log, a
  Trend Log and a Trend Log Multiple start empty.
- A log records the simulated objects of its own device. It leaves out a logged property of another device. It has at most
  10000 records, and an interval of 1 second to 1 day.
- The recipients are left out, except with `--keep-recipients`; a broadcast recipient always is.
- A simulated device keeps the instance and the name of the device, and the names, values and texts of its points.
  Its vendor, model, firmware and services are those of the simulator: a simulated device does not claim to be the
  product of a vendor. `--vendor-id` changes the vendor identifier.

## Probe report

`bacnet probe` writes a `bacnet-probe/2` report: the result of checks that change nothing in one device.
`bacnet probe-write` writes a `bacnet-probe-write/1` report: the result of checks that write to one device and restore it.
Each command always writes a file, `probe-DATE-ID.json` or `probe-write-DATE-ID.json` in the working directory, or the
file of `--file`. With `--output json`, the report also goes to standard output.

| Field | Content |
|---|---|
| `id` | 8 hexadecimal digits, random. |
| `time` | When the command ran, in UTC, to the second. |
| `tool` | The versions of `bacnet-cli`, `bacnet-common` and `bacnet-client`. |
| `java`, `os` | The Java runtime and the operating system. |
| `dataLink` | `bip`, `bip6` or `sc`. |
| `settings` | `timeoutMs` and `retries`. For `probe`: `maxObjects`, and `cov`, `false` with `--no-cov`. For `probe-write`: `priority`, `stopped`, `true` when the run stopped before its end, and one field for each option that permits more checks, such as `allowObjects` or `restart`. |
| `peer` | The device: instance, address, vendor identifier, maximum APDU, segmentation, protocol revision, vendor name, model name, firmware and application version. |
| `checks` | One entry for each check, below. |
| `points` | The objects that the checks read: `object`, `object-name`, `present-value`, and for `probe` also `status-flags` and `units`. |
| `anomalies` | The anomaly reports (`bacnet-anomaly/1`) that the checks caused. |
| `notRestored` | `probe-write` only: each object that does not have its state from before, with the `reason`. For a value: `slot`, `before` and `written`. For another change: `what`, such as the new objects of the device or the content of a file. Empty when all is restored. |

Each check:

| Field | Content |
|---|---|
| `check` | The name of the check, such as `object-list` or `write-priority`. |
| `outcome` | `pass`, `variant` (the device does it in another way, and the command works with it), `fail`, `not-applicable` (the device does not have the function) or `no-answer`. |
| `expected` | What the check expects, in one sentence. |
| `reason` | Why the check is `not-applicable` or `no-answer`, or what it left out. |
| `requests` | The number of requests that the check sent. |
| `facts` | Values that the check found, such as the segmentation of the device. |
| `findings` | For a `fail` or a `variant`: `where`, `problem`, and `actual`, the normalised outcome of the request. |
| `moreFindings` | The number of findings that were left out after the first ones. |

The checks of `probe`, in their order: `discovery`, `device-identity`, `capabilities`, `who-has`, `routers`,
`wildcard-instance`, `object-list`, `array-bounds`, `unknown-object`, `unknown-property`, `large-property-identifiers`,
`read-property-multiple`, `read-batch`, `all-properties`, `property-list`, `object-properties`, `segmentation`, `cov`,
`cov-multiple`, `monitor`, `events`, `trend-logs`, `files`, `schedules`, `audit-logs`, `bbmd-tables`, `time`.

The checks of `probe-write`, in their order: `write-priority`, `relinquish`, `write-no-priority`, `write-value`,
`write-value-priority`, `write-wrong-datatype`, `write-read-only`, `write-multiple`, `write-multiple-error`, `write-group`.
They are there when `--object` names an object with a present value. An option adds its own checks after them:

| Option | Checks |
|---|---|
| `--allow-objects` | `create-by-type`, `create-by-identifier`, `create-with-values`, `delete-object`, `add-list-element`, `remove-list-element`, `schedule-week`, `schedule-day` |
| `--acknowledge` | `acknowledge-alarm` |
| `--allow-file` | `write-file` |
| `--time-sync` | `time-sync-utc`, `time-sync-local` |
| `--communication-control` | `communication-control` |
| `--backup`, `--restore` | `backup`, `restore` |
| `--restart` | `restart` |

A run that stops before its first check has one check, `run`.

A normalised outcome is one of `ok`, `error`, `reject`, `abort`, `timeout`, `device-not-found`, `protocol-error`,
`overload`, `transport-error` and `harness-error`, with the error class and code or the reason when there is one.

Privacy: both reports hold the address, the object names and the values of the device. They can name a site or a person.
Read a report before you send it, and do not publish it. No option leaves these data out. The command sends the report to
nobody.

## Backup set

`bacnet backup` writes a directory: a manifest `backup.json` and one file for each configuration file of the device.
`bacnet restore` reads it.

```json
{
  "schema": "bacnet-backup/1",
  "device": 1001,
  "time": "2026-12-21T09:30:00Z",
  "vendorIdentifier": 999,
  "databaseRevision": 12,
  "vendorName": "Example vendor",
  "modelName": "Example controller",
  "firmwareRevision": "1.2.3",
  "applicationSoftwareVersion": "4.5",
  "files": [
    {"object": "file,1", "access": "stream", "size": 4096,
     "sha256": "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08", "file": "file-1.bin"}
  ]
}
```

| File | Content |
|---|---|
| `backup.json` | The manifest: the device, the time, the identity of the device and its database revision, and one entry for each file. |
| `file-N.bin` | The content of File object N, with stream access. |
| `file-N.records.json` | The records of File object N, with record access: `bacnet-cli/file-records/1`, each record in Base64. |

Rules of `restore`:

- It checks the SHA-256 of each file before it sends anything. A file that changed stops the restore.
- It refuses a set of another device.
- It refuses a file name that is not `file-N.bin` or `file-N.records.json`.
- Each file must be in the Configuration_Files of the device.

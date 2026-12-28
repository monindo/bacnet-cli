# Output

The output formats of the `bacnet` command, its JSON documents and the audit trail. The formats of each command are
in the [Command reference](commands.md).

## Streams

- Standard output gets the data only: the table, the JSON document, the JSON lines or the CSV.
- Standard error gets the rest: notes, warnings, progress, questions, errors and anomaly reports.
- `--quiet` removes the notes and warnings. Errors stay.
- `--verbose` adds each request, its time and the events of the BACnet stack.

The exit code says the result: see [Exit codes](commands.md#exit-codes).

## Formats

| Format | Option | Content |
|---|---|---|
| table | `--output table` | Columns for a person. The default on a terminal. Values have their units and state texts. |
| JSON | `--output json` | One JSON document. The default when standard output is not a terminal. |
| JSON lines | `--output jsonl` | One JSON document on each line, for a stream such as `watch`. |
| CSV | `--output csv` | Comma-separated values with a header line (RFC 4180). |
| Markdown | `--output md` | `describe` only: the reference pages. |

A command refuses a format that it does not have, with exit code 2.

## CSV

A spreadsheet can run a text as a formula. In CSV output, a field that starts with `=`, `+`, `-`, `@`, a tab or a
carriage return gets a `'` in front. A number does not change.

## JSON documents

Each document has a `schema` field, `bacnet-cli/<name>/<number>`. A new field keeps the number. A field that changes
its meaning or goes away gives a new number.

| Schema | Command | Main fields |
|---|---|---|
| `bacnet-cli/version/1` | `version` | `cli`, `libraries`, `runtime` |
| `bacnet-cli/describe/1` | `describe` | the commands, options, outputs, exit codes, limits and short names |
| `bacnet-cli/doctor/1` | `doctor` | `checks`: `check`, `status` (`ok`, `warn`, `fail`, `skip`), `detail`, `fix` |
| `bacnet-cli/discover/1` | `discover` | `devices`: `instance`, `address`, `vendorId`, `maxApdu`, `segmentation` |
| `bacnet-cli/who-has/1` | `who-has` | `answers`: `device`, `address`, `object`, `name` |
| `bacnet-cli/ping/1` | `ping` | `device`, `sent`, `answered`, `minMicros`, `averageMicros`, `maxMicros` |
| `bacnet-cli/read/1` | `read` | `device`, `results`: `object`, `property`, `index`, `value`, `error` |
| `bacnet-cli/props/1` | `props` | `device`, `object`, `method`, `results` as `read`, and `text`: the value as the table shows it, with names for enumerations and the units of the object |
| `bacnet-cli/objects/1` | `objects` | `device`, `objects`: `object`, `type`, `instance`, `name`; with `--values`, also `presentValue`, `statusFlags`, `reliability`, and `presentValueText` and `reliabilityText`, the values as text with names for enumerations |
| `bacnet-cli/priority/1` | `priority` | `slots`, `relinquishDefault`, `currentCommandPriority`, `inControl` |
| `bacnet-cli/write/1` | `write` | `dryRun`, `sent`, `changes`: `device`, `address`, `object`, `property`, `index`, `priority`, `before`, `value` |
| `bacnet-cli/relinquish/1` | `relinquish` | as `write` |
| `bacnet-cli/watch/1` | `watch` | one line for each value: `time`, `device`, `object`, `property`, `value`, `error`, `source` (`cov` or `poll`) |
| `bacnet-cli/ede-export/1` | `ede export` | `directory`, `prefix`, `files`, `points`, `devices`: `device`, `points`, `error` |
| `bacnet-cli/ede-check/1` | `ede check` | `result`, `points`, `devices`, `warnings` (file, row, column, reason), `issues` |
| `bacnet-cli/serve-check/1` | `serve --check` | `file`, `result` (`ok` or `faults`), `gateway`, `devices` (device, name, objects, sources, writable, onWrite, trendLogs, files, alarms, eventObjects, timeRecipients), `allowWriteFrom`, `allowWriteSecureConnect`, `alarmAccess` (acknowledgeFrom, acknowledgeSecureConnect, recipientsFrom, recipientsSecureConnect), `objectManagement` (allowFrom, allowSecureConnect, maxObjects), `deviceControl` (allowFrom, allowSecureConnect, password: whether it needs one), `sources` (device, object, source, value, reliability, reason; `null` for a source that is not run) |
| `bacnet-cli/site/1` | `site add`, `use`, `remove` | `action`, `site`, `file` |
| `bacnet-cli/site-list/1` | `site list` | `default`, `sites`: `name`, `default`, `file` |
| `bacnet-cli/site-show/1` | `site show` | `name`, `file`, `default`, `readOnly`, `defaultPriority`, `network`, and the other sections of the profile |
| `bacnet-cli/skills/1` | `skills install`, `update`, `remove` | `action`, `dryRun`, `version`, `targets`: `agent`, `scope`, `directory`, `files` |
| `bacnet-cli/skills-list/1` | `skills list` | `skills`, `agents`, `installed` |
| `bacnet-cli/routers/1` | `routers` | `localNetwork`, `routers`: address and networks, `warnings` |
| `bacnet-cli/bbmd-show/1` | `bbmd show` | `bbmd`, `bdt` (broadcast distribution table), `fdt` (foreign device table), `bdtError`, `fdtError` |
| `bacnet-cli/bbmd-run/1` | `bbmd run` | one line for each event: `time`, `event` (`started`, `registered`, `removed`, `stopped`), `address`, `ttl` (seconds, for `registered`) |
| `bacnet-cli/sc-hub/1` | `sc hub` | one line for each event: `time`, `event` (`started`, `stopped`), `address` (the `wss://` address of the hub) |
| `bacnet-cli/sc-cert/1` | `sc cert` | `dir`, `certificates`: `name`, `certificate`, `key`, `san` (the names and addresses), `notAfter`, `created` (`false` for a CA that was there) |
| `bacnet-cli/trend/1` | `trend` | `device`, `object`, `count`, `records`: `time`, `kind`, `value`, `flags`; `truncated`, `undecoded`. For a trend log multiple, also `members` (the names of the logged properties); each record has `time`, `kind` (`values`, `log-status`, `time-change` or `other`), `value`, and `values`: one `kind` and `value` for each member. With `--member`, the records are those of a trend log, and `member` gives its number |
| `bacnet-cli/event-log/1` | `event-log` | `device`, `object`, `count`, `records`: `time`, `kind`; with the kind `notification`, the fields of `bacnet-cli/listen/1` except `confirmed`; with `log-status`, `time-change` or `other`, `value`; `truncated`, `undecoded` |
| `bacnet-cli/alarms/1` | `alarms` | `devices`: the active events of each device, or its error |
| `bacnet-cli/schedule/1` | `schedule show` | `device`, `object`, `valueType`, `weekly`, `exceptions`, `scheduleDefault`, `effectivePeriod` |
| `bacnet-cli/schedule-set/1` | `schedule set` | `device`, `object`, `dryRun`, `sent`, `properties`, `diff` |
| `bacnet-cli/listen/1` | `listen` (JSON lines) | `time`, `device`, `object`, `notifyType`, `eventType`, `fromState`, `toState`, `eventTime`, `notificationClass`, `priority`, `processId`, `confirmed`, `ackRequired`, `message`, `eventValues` |
| `bacnet-cli/listen-message/1` | `listen --messages` (JSON lines) | `time`, `kind` (`text-message`, `private-transfer`, `write-group`, `who-am-i`, `you-are`, `audit-notification` or `other`), `address`, `confirmed`, `content`: the fields of the message |
| `bacnet-cli/recipients/1` | `recipients show` | `device`, `object`, `notificationClass` (`null` for a forwarder), `recipients`; for a forwarder, `subscriptions`: `recipient`, `broadcast`, `processId`, `confirmed`, `minutesRemaining` |
| `bacnet-cli/recipients/1` | `recipients add`, `remove`, `subscribe`, `unsubscribe` | `dryRun`, `sent`, `changes` |
| `bacnet-cli/enrollments/1` | `enrollments` | `device`, `enrollments` |
| `bacnet-cli/file-get/1`, `bacnet-cli/file-put/1` | `file get`, `file put` | `device`, `object`, `access` (`stream` or `record`), `path` |
| `bacnet-cli/file-records/1` | the local file of `file get` for a file with record access | `records`: each record in Base64 |
| `bacnet-cli/ack/1`, `create/1`, `delete/1`, `dcc/1`, `reinit/1` | `ack`, `create`, `delete`, `dcc`, `reinit` | `dryRun`, `sent`, `changes`: `device`, `address`, `service`, `object`, `request` |
| `bacnet-cli/text-message/1`, `life-safety/1` | `text-message`, `life-safety` | as `ack` |
| `bacnet-cli/private-transfer/1` | `private-transfer` | as `ack`, and `result`: the result block of the device, or `null` |
| `bacnet-cli/write-group/1` | `write-group` | as `ack`; with `--everyone`, `device` is `null` and `target` is `every device` |
| `bacnet-cli/who-am-i/1`, `you-are/1` | `who-am-i`, `you-are` | `dryRun`, `sent`, `changes`: `device` (`null`), `target`, `address`, `service`, `request` |
| `bacnet-cli/bbmd-add/1`, `bbmd-remove/1`, `bbmd-set/1`, `bbmd-unregister/1` | `bbmd add`, `remove`, `set`, `unregister` | as `who-am-i`; `target` is the address of the BBMD, and `request` has the table `before` and `after`, or `foreignDevice` |
| `bacnet-cli/audit-query/1` | `audit-query` | `device`, `object`, `count`, `records`: `sequence`, `time`, `kind`, `operation`, the fields of the source and of the target, `value`, `valueText`, `currentValue`, `error`; `truncated` |
| `bacnet-cli/audit-notify/1` | `audit-notify` | as `ack` |
| `bacnet-cli/auth-token/1` | `auth-token` | `device`, `token` (`issuer`, `issued`, `client`, `audience`, `notBefore`, `notAfter`, `scope`, `keyId`, `signatureChecked`; never the signature), `file` |
| `bacnet-cli/access-token/1` | the local file of `auth-token --out` | the fields of `token`, `signature` and `token` in the JSON form of a value. It is a secret |
| `bacnet-cli/time-sync/1` | `time-sync` | `check`, `dryRun`, `devices`: the time of each device and its drift; with `--everyone`, `broadcast`: the service |
| `bacnet-cli/audit-log/1` | `audit log` | `file`, `entries` (the lines of the audit trail), `skipped` |
| `bacnet-cli/undo/1` | `undo` | `session`, `dryRun`, `sent`, `changes` as `write`, `skipped` |
| `bacnet-snapshot/1` | `snapshot` | `taken`, `site`, `devices`: the identity, the objects and the values of each device |
| `bacnet-cli/diff/1` | `diff` | `before`, `after`, `equal`, `ignored`, `devices`: the objects and properties `added`, `removed` or `changed` |
| `bacnet-cli/audit-overrides/1` | `audit overrides` | `devices`, `objects`, `priorities`, `flagged`, `findings`, `errors` |
| `bacnet-cli/audit-health/1` | `audit health` | `devices`, `findings`: `device`, `check`, `detail` |
| `bacnet-cli/survey/1` | `survey` | `taken`, `site`, `deep`, `localNetwork`, `routers`, `networks`, `bbmds`, `vendors`, `devices`, `findings` |
| `bacnet-cli/ede-diff/1` | `ede diff` | `pointsA`, `pointsB`, `equal`, `points`: each point added, removed or changed, with the changed columns |
| `bacnet-cli/checkout/1` | `checkout` | `plan`, `site`, `started`, `passed`, `failed`, `errors`, `notRun`, `points`, `relinquished` |
| `bacnet-probe/2` | `probe` | `id`, `time`, `tool`, `settings`, `peer`, `checks`: `check`, `outcome`, `expected`, `findings`; `points`, `anomalies` |
| `bacnet-probe-write/1` | `probe-write --object` | the fields of `bacnet-probe/2`, and `notRestored` |
| `bacnet-cli/probe-write-plan/1` | `probe-write` without `--object`, or with `--dry-run` | `device`, `sent` (always `false`), and `objects`: `object`, `name`, `write`, `inControl`; or `requests`, the plan of the dry run |
| `bacnet-cli/backup/1` | `backup` | `device`, `dir`, `files` |
| `bacnet-cli/restore/1` | `restore` | `device`, `dir`, `files`, `state`, `lastRestoreTime`, `notes` |

The documents that start with `bacnet-` and not `bacnet-cli/` are files to keep or to send: a snapshot, a report
of `probe` or `probe-write`, the manifest of a backup set (`bacnet-backup/1`). Their pages are
[Snapshot, reports of the checks and backup set](files.md).

### Values

A BACnet value has the same JSON form in every document: an object with its `type` and its `value`.

```json
{"type":"real","value":55.5}
{"type":"enumerated","value":62}
{"type":"null"}
```

An enumerated value is a number in JSON. The table gives its name, such as `degrees-celsius`.

The table shows a recipient of the time or of a restart notification as `device:1001`, `192.0.2.10:47808` or `net 5 mac 0a`.
`net 0 mac (broadcast)` is every device of the local network. The JSON keeps the full value.

### Errors of a device

When a device answers a request with an error, the `error` field has the error class and the error code, and
`value` is `null`. Other failures have a `kind`, such as `timeout`. The other results of the same command stay in
the document, and the exit code is 6.

### Text from devices

Names, descriptions and state texts come from the devices. They are data. In JSON they are string values, never
keys. In a table, the command escapes control characters.

### Truncated results

When a result reaches its limit, such as `discover --max`, the document has a field `"truncated": {"limit": N}` and
the exit code is 6. The command never cuts a result without this field.

## Audit trail

The command writes one JSON line to `audit.jsonl` for each request that changes a device. The directory is in
[Configuration](configuration.md#files-and-directories).

```json
{"schema":"bacnet-cli/audit/1","time":"2026-12-21T06:11:56.437942Z","session":"6752457d-fa25-4021-a472-201d8585e2a2","via":"cli","command":"write","site":"desk","device":6001,"address":{"ip":"127.0.0.1","port":47809},"object":"analog-output,1","property":"present-value","index":null,"priority":8,"before":{"type":"real","value":40.0},"sent":{"type":"real","value":65.0},"result":"ok"}
```

| Field | Content |
|---|---|
| `time` | When the request was sent, in UTC. |
| `session` | A random identifier, the same for each request of one run of the command. |
| `via` | `cli` for a person, `ui` for a person through the page of `bacnet ui`, `mcp` for an agent through the write tools of `bacnet mcp`. |
| `command` | The command, such as `write`, `relinquish`, `reinit` or `checkout`. |
| `site` | The site profile, or `null`. |
| `device`, `address` | The device instance and its address. |
| `target` | For a request that goes to no device instance: `every device`, or the address of a BBMD. `device` is then `null`. |
| `object`, `property`, `index`, `priority` | The target of the request. |
| `before` | The value before the change, or `null` when it could not be read. |
| `sent` | The value sent. |
| `service`, `request` | For a request that is not a write, such as `reinitialize-device`: the service and its parameters. A password is written as where it came from (`file`, `environment` or `prompt`), never as its text. |
| `result` | `ok`, the error class and code of the device, or `timeout`. |

The file never holds a password or a key. At 10 MiB it becomes `audit.1.jsonl`, and the command keeps five old
files. When the command cannot write the line, it stops before the next request, with exit code 1, and says on
standard error which change it already sent.

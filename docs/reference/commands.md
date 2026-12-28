# Command reference

This page lists every command of `bacnet`, its options and its output formats, and the exit codes.
`bacnet describe` gives the same content in JSON, for programs and agents.
`bacnet describe --output md` writes this page.

## `bacnet`

Discover, read and write BACnet devices, be a device, simulate a site, and work with AI agents.

```text
bacnet [--help] [--version] [GLOBAL OPTIONS] COMMAND
```

| Option | Value | Description |
|---|---|---|
| `-o`, `--output` | `FORMAT`: `table`, `json`, `jsonl`, `csv`, `md` | Output format: table, json, jsonl, csv or md, as the command allows. Default: table on a terminal when the command has a table, else json. Global: it applies to every command. |
| `--site` | `NAME` | The site profile to use. Default: the BACNET_SITE environment variable, else the site of 'bacnet site use'. Global: it applies to every command. |
| `--bind` | `ADDRESS` | The local IP address of BACnet/IP or BACnet/IPv6; 0.0.0.0 is every interface and needs --broadcast. No default: without it and without a site profile, the command lists the interfaces and stops. Global: it applies to every command. |
| `--port` | `PORT` | The local UDP port, 0 to 65535. Default: 47808, or the port of the site profile. Global: it applies to every command. |
| `--broadcast` | `ADDRESS[:PORT]` | The broadcast address, and the UDP port of broadcasts when it is not the local port. Default: the broadcast address of the interface. Global: it applies to every command. |
| `--bbmd` | `HOST[:PORT]` | Register as a foreign device with this BBMD, to reach the devices of another subnet. Global: it applies to every command. |
| `--ttl` | `SECONDS` | The time to live of the foreign-device registration, 30 to 65535 seconds; it is renewed at half. Default: 300. Global: it applies to every command. |
| `--sc-profile` | `FILE` | A YAML file with the BACnet/SC settings of the node (the secure-connect section of a site profile): the node connects to a hub in place of BACnet/IP. Global: it applies to every command. |
| `--timeout` | `DURATION` | The APDU timeout, 100ms to 60s. Default: 3s, or the timeout of the site profile. Global: it applies to every command. |
| `--retries` | `N` | The retries of a confirmed request, 0 to 10. Default: 2. Global: it applies to every command. |
| `--yes` |  | Confirm the change without a question. Needed to change a device when no terminal can ask. Global: it applies to every command. |
| `--dry-run` |  | Show the requests that would change a device and the values before; send no change. Global: it applies to every command. |
| `--read-only` |  | Refuse every change, with exit code 5. Also BACNET_READ_ONLY=1, or read-only: true in the site profile. Global: it applies to every command. |
| `--refresh` |  | Do not use the cache of devices and object names; replace it with what the network gives. Global: it applies to every command. |
| `--anomaly-reports` |  | Write a report of each protocol anomaly of a device on standard error, as one JSON line. Global: it applies to every command. |
| `--verbose` |  | Write each request and its time on standard error. Global: it applies to every command. |
| `--quiet` |  | Write the data only: no notes and no warnings on standard error. Errors stay. Global: it applies to every command. |
| `-h`, `--help` |  | Show this help message and exit. |
| `-V`, `--version` |  | Print version information and exit. |

## `bacnet ack`

Acknowledge one transition of an event of an object (AcknowledgeAlarm). The time stamp to acknowledge comes from GetEventInformation. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail.

```text
bacnet ack [--help] [--state=STATE] [--source=TEXT] [--process-id=N] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE OBJECT TRANSITION
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/ack/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `OBJECT` | The object of the event: analog-input,1, ai:1, AI1 or its name. |
| `TRANSITION` | The transition to acknowledge: to-offnormal, to-fault or to-normal. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--state` | `STATE` | The event state that you acknowledge, such as high-limit. Default: fault for to-fault, normal for to-normal, and for to-offnormal the state of the object when it is not normal, else offnormal. |
| `--source` | `TEXT` | Who acknowledges: the name of an operator or a process, 1 to 64 characters. Default: bacnet-cli. |
| `--process-id` | `N` | The identifier of the acknowledging process, 0 to 4294967295. Default: 0. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet alarms`

List the events of devices that are not normal or not acknowledged, with GetEventInformation; GetAlarmSummary when the device does not execute it. With --all, the devices come from a discovery.

```text
bacnet alarms [--help] [--all] [--wait=DURATION] [GLOBAL OPTIONS] [DEVICE...]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/alarms/1`.

| Parameter | Description |
|---|---|
| `DEVICE` (optional) | The devices: instances (1001), @Name, aliases of the site, or addresses. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--all` |  | Every device that answers a discovery. |
| `--wait` | `DURATION` | With --all: how long to wait for the answers of the discovery, 1s to 60s. Default: 3s. |

## `bacnet audit`

Show the audit trail of the changes that this computer sent.

```text
bacnet audit [--help] [COMMAND]
```

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet audit health`

Check the devices: silent devices, slow answers, time drift, devices that answer from two addresses (one instance used twice, or a device that moved), networks reached through several routers, and devices that cannot segment but have an Object_List too long for one answer.

```text
bacnet audit health [--help] [--all] [--wait=DURATION] [--slow=DURATION] [--drift=DURATION] [GLOBAL OPTIONS] [DEVICE...]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/audit-health/1`.

| Parameter | Description |
|---|---|
| `DEVICE` (optional) | The devices: instances (1001), @Name, aliases of the site, or addresses. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--all` |  | Every device that answers a discovery, and the devices of the cache of the site that do not answer. |
| `--wait` | `DURATION` | With --all: how long to wait for the answers, 1s to 60s. Default: 3s. |
| `--slow` | `DURATION` | An answer slower than this is a finding, 100ms to 60s. Default: 1s. |
| `--drift` | `DURATION` | A clock that differs more than this is a finding, 1s to 1d. Default: 60s. |

## `bacnet audit log`

Show the requests that changed a device, from the audit trail: one line for each request, the last ones first in a table, in the order of the file in JSON.

```text
bacnet audit log [--help] [--session=ID] [--last=N] [--all-files] [GLOBAL OPTIONS]
```

Output formats: `table`, `json`, `jsonl`. JSON schema: `bacnet-cli/audit-log/1`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--session` | `ID` | Only the requests of this session. |
| `--last` | `N` | The number of requests to show, the last ones, 1 to 10000. Default: 100. |
| `--all-files` |  | Read the old files of the audit trail too. |

## `bacnet audit overrides`

List each occupied priority slot, each object out of service, and each object whose Status_Flags show a fault or an override. A slot at a priority of --priorities (default: 8, the manual operator), an object out of service, a fault and an override are flagged.

```text
bacnet audit overrides [--help] [--all] [--wait=DURATION] [--priorities=LIST] [--max-objects=N] [GLOBAL OPTIONS] [DEVICE...]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/audit-overrides/1`.

| Parameter | Description |
|---|---|
| `DEVICE` (optional) | The devices: instances (1001), @Name, aliases of the site, or addresses. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--all` |  | Every device that answers a discovery. |
| `--wait` | `DURATION` | With --all: how long to wait for the answers, 1s to 60s. Default: 3s. |
| `--priorities` | `LIST` | The priorities to flag, 1 to 16, separated by commas. Default: 8. |
| `--max-objects` | `N` | The most objects of one device, 1 to 100000. Default: 10000. |

## `bacnet audit-notify`

Report one operation to a device that keeps an audit log (ConfirmedAuditNotification or UnconfirmedAuditNotification): who did what, on which device. The device records what you give, and cannot check it: report only what happened. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail.

```text
bacnet audit-notify [--help] --operation=NAME --source=N --target=N [--object=OBJECT] [--property=PROPERTY] [--priority=N] [--value=VALUE] [--error=CLASS:CODE] [--comment=TEXT] [--user=N] [--role=N] [--unconfirmed] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/audit-notify/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device that keeps the audit log: an instance (1001), @Name, an alias of the site, or an address. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--operation` | `NAME` | What was done: read, write, create, delete, life-safety, acknowledge-alarm, device-disable-comm, device-enable-comm, device-reset, device-backup, device-restore, subscription, notification, auditing-failure, network-changes or general. |
| `--source` | `N` | The instance of the device that asked for the operation, 0 to 4194302. |
| `--target` | `N` | The instance of the device that the operation was on, 0 to 4194302. |
| `--object` | `OBJECT` | The object of the target: analog-value,10 or av:10. |
| `--property` | `PROPERTY` | With --object: the property. |
| `--priority` | `N` | The priority of a write, 1 to 16. |
| `--value` | `VALUE` | The value that was written: 21.5, active, null, unsigned:3, text:On and the other forms of write-group. |
| `--error` | `CLASS:CODE` | The operation failed with this error, such as property:write-access-denied. Default: it succeeded. |
| `--comment` | `TEXT` | A comment of the source, 1 to 256 characters. |
| `--user` | `N` | The number of the user, 0 to 65535. |
| `--role` | `N` | The number of the role of the user, 0 to 255. |
| `--unconfirmed` |  | Send the unconfirmed service: the device does not answer. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet audit-query`

Ask an Audit Log object of a device who did what (AuditLogQuery): the operations on one target device, or those of one source device. It changes nothing. The records of the changes that this program made are in 'bacnet audit log'.

```text
bacnet audit-query [--help] [--target=N] [--source=N] [--object=OBJECT] [--property=PROPERTY] [--priority=N] [--operation=NAME] [--result=RESULT] [--from-sequence=N] [--limit=N] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE AUDIT-LOG
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/audit-query/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `AUDIT-LOG` | The audit log: audit-log,1 or its name. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--target` | `N` | Show the operations on the device with this instance. |
| `--source` | `N` | Show the operations that the device with this instance asked for. |
| `--object` | `OBJECT` | Only the operations on this object of the target, or of this object of the source: analog-value,10 or av:10. |
| `--property` | `PROPERTY` | With --target: only this property. |
| `--priority` | `N` | With --target: only this write priority, 1 to 16. |
| `--operation` | `NAME` | Only these operations: read, write, create, delete, life-safety, acknowledge-alarm, device-disable-comm, device-enable-comm, device-reset, device-backup, device-restore, subscription, notification, auditing-failure, network-changes or general. |
| `--result` | `RESULT` | Only the operations with this result: all, succeeded or failed. Default: all. |
| `--from-sequence` | `N` | Start at the record with this sequence number. Default: the first record. |
| `--limit` | `N` | The most records to read, 1 to 100000. Default: 1000. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet auth-token`

Ask the authorization server of a BACnet network for an access token (AuthRequest). The token goes to a file that only you can read; its signature is never shown. With --verify-with or --verify-from, the command checks the signature, and keeps no token that fails. It changes nothing in the device.

```text
bacnet auth-token [--help] --client=N --audience=N [--scope-bit=N] [--extended-scope=TEXT] [--verify-with=FILE] [--verify-from=DEVICE] [--out=FILE] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/auth-token/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--client` | `N` | The instance of the device that will use the token, 0 to 4194303. |
| `--audience` | `N` | Who the token is for, at most 64: the instances of devices, or groups as negative numbers. -1 is every device: write --audience=-1. |
| `--scope-bit` | `N` | The standard scopes to ask for: their bit numbers, 0 to 23. Default: none. |
| `--extended-scope` | `TEXT` | A scope of a vendor to ask for. Repeat it, at most 32. |
| `--verify-with` | `FILE` | Check the signature with this public key of the authorization server, in PEM or DER. |
| `--verify-from` | `DEVICE` | Check the signature with the key that this device trusts: its Authorization_Server property. Give a device that the token is for. This shows that the device can accept the token; only --verify-with with a file that you trust shows who made it. |
| `--out` | `FILE` | Write the token, with its signature, to this new file. Without it, the command only shows that the server gives a token. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet backup`

Back up the configuration of a device into a directory: start-backup, wait until the device is ready, read each of its Configuration_Files, then end-backup, also after a failure and on Ctrl+C. Writes backup.json and one file for each File object. The password comes from the site profile, the environment variable BACNET_DEVICE_PASSWORD or a prompt. Asks for confirmation; --dry-run shows the requests and sends nothing.

```text
bacnet backup [--help] --dir=DIR [--force] [--max-size=BYTES] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/backup/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--dir` | `DIR` | The directory of the backup. It must be empty or not exist, unless --force is given. |
| `--force` |  | Write into a directory that holds files, and replace them. |
| `--max-size` | `BYTES` | The largest backup, all files together, in octets. Default: 67108864 (64 MiB). At most 1073741824. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet bbmd`

Read or change the tables of a BBMD, or run a BBMD for a test network.

```text
bacnet bbmd [--help] [COMMAND]
```

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet bbmd add`

Add BBMDs to the broadcast distribution table of a BBMD. The CLI reads the table, then writes all of it: a change that somebody else makes in between is lost. Asks for confirmation; --dry-run shows both tables. The request goes to the audit trail.

```text
bacnet bbmd add [--help] [GLOBAL OPTIONS] ADDRESS[:PORT] PEER[:PORT][/MASK]...
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/bbmd-add/1`.

| Parameter | Description |
|---|---|
| `ADDRESS[:PORT]` | The IPv4 address of the BBMD, and its UDP port when it is not 47808. |
| `PEER[:PORT][/MASK]` | The entries: the IPv4 address of each BBMD, its UDP port when it is not 47808, and its broadcast distribution mask, 255.255.255.255 by default. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet bbmd remove`

Remove BBMDs from the broadcast distribution table of a BBMD. The CLI reads the table, then writes all of it: a change that somebody else makes in between is lost. Asks for confirmation; --dry-run shows both tables. The request goes to the audit trail.

```text
bacnet bbmd remove [--help] [GLOBAL OPTIONS] ADDRESS[:PORT] PEER[:PORT][/MASK]...
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/bbmd-remove/1`.

| Parameter | Description |
|---|---|
| `ADDRESS[:PORT]` | The IPv4 address of the BBMD, and its UDP port when it is not 47808. |
| `PEER[:PORT][/MASK]` | The entries: the IPv4 address of each BBMD, its UDP port when it is not 47808, and its broadcast distribution mask, 255.255.255.255 by default. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet bbmd run`

Run a BBMD on this computer, for a test network, until Ctrl+C. It forwards broadcasts between its subnet, the BBMDs of --peer and the foreign devices that register, and reports each foreign device that registers or goes. Nobody can change its tables from the network. BACnet/IP has no authentication: do not run it on a site network.

```text
bacnet bbmd run [--help] [--peer=ADDRESS[:PORT][/MASK]] [--foreign-devices=N] [--allow-foreign=ADDRESS[/BITS]] [--max-broadcasts=N] [--duration=DURATION] [GLOBAL OPTIONS]
```

Output formats: `table`, `jsonl`. JSON schema: `bacnet-cli/bbmd-run/1`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--peer` | `ADDRESS[:PORT][/MASK]` | Another BBMD of the BACnet network, for the broadcast distribution table. The mask is 255.255.255.255 by default: the BBMD sends to the peer, which forwards to its subnet. Repeat it for each peer, at most 127. |
| `--foreign-devices` | `N` | The most foreign devices registered at the same time, 0 to 128. 0 registers none. Default: 16. |
| `--allow-foreign` | `ADDRESS[/BITS]` | Register foreign devices only from this IPv4 address or network, such as 192.0.2.0/24. Repeat it, at most 32. Default: any sender. |
| `--max-broadcasts` | `N` | The most broadcasts that the BBMD forwards each second, 1 to 10000. Default: 100. |
| `--duration` | `DURATION` | Stop after this time, 1s to 30d. Default: run until Ctrl+C. |

## `bacnet bbmd set`

Replace the broadcast distribution table of a BBMD. Give each BBMD of the network, this one too. The CLI reads the table, then writes all of it: a change that somebody else makes in between is lost. Asks for confirmation; --dry-run shows both tables. The request goes to the audit trail.

```text
bacnet bbmd set [--help] [GLOBAL OPTIONS] ADDRESS[:PORT] PEER[:PORT][/MASK]...
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/bbmd-set/1`.

| Parameter | Description |
|---|---|
| `ADDRESS[:PORT]` | The IPv4 address of the BBMD, and its UDP port when it is not 47808. |
| `PEER[:PORT][/MASK]` | The entries: the IPv4 address of each BBMD, its UDP port when it is not 47808, and its broadcast distribution mask, 255.255.255.255 by default. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet bbmd show`

Read the broadcast distribution table (BDT) and the foreign device table (FDT) of a BBMD. A BBMD that does not answer one of them gives an error line for that table.

```text
bacnet bbmd show [--help] [GLOBAL OPTIONS] ADDRESS[:PORT]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/bbmd-show/1`.

| Parameter | Description |
|---|---|
| `ADDRESS[:PORT]` | The IPv4 address of the BBMD, and its UDP port when it is not 47808. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet bbmd unregister`

Delete a foreign device from the table of a BBMD (Delete-Foreign-Device-Table-Entry). The device then gets no broadcasts until it registers again. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail.

```text
bacnet bbmd unregister [--help] [GLOBAL OPTIONS] ADDRESS[:PORT] DEVICE-ADDRESS[:PORT]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/bbmd-unregister/1`.

| Parameter | Description |
|---|---|
| `ADDRESS[:PORT]` | The IPv4 address of the BBMD, and its UDP port when it is not 47808. |
| `DEVICE-ADDRESS[:PORT]` | The foreign device, as 'bacnet bbmd show' gives it. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet checkout`

Run a point-to-point checkout plan: command each point, wait for the expected feedback, read the other points, then relinquish every command that it sent, also after a failure and on Ctrl+C. Asks for confirmation once; --dry-run shows the plan and sends nothing. Writes an HTML report and a JUnit report on request.

```text
bacnet checkout [--help] [--report=FILE] [--junit=FILE] [--force] [GLOBAL OPTIONS] PLAN
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/checkout/1`.

| Parameter | Description |
|---|---|
| `PLAN` | The checkout plan, a YAML file. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--report` | `FILE` | Write an HTML report to this file. |
| `--junit` | `FILE` | Write a JUnit XML report to this file. |
| `--force` |  | Replace the report files if they exist. |

## `bacnet completion`

Print the completion script of a shell: bash, zsh, fish or powershell. The script completes the commands, the options, the site names, and the devices and objects in the cache of the site; it never reads the network. Load it in bash with: source <(bacnet completion bash).

```text
bacnet completion [--help] [GLOBAL OPTIONS] SHELL
```

Output formats: `table`.

| Parameter | Description |
|---|---|
| `SHELL` | The shell: bash, zsh, fish or powershell. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet create`

Create an object in a device (CreateObject), with the initial values of a YAML file. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail.

```text
bacnet create [--help] [--instance=N] [--name=TEXT] [--props=FILE] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE TYPE
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/create/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `TYPE` | The object type: analog-value, av, … |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--instance` | `N` | The instance of the new object, 0 to 4194302. Default: the device chooses it. |
| `--name` | `TEXT` | The Object_Name of the new object. |
| `--props` | `FILE` | A YAML file of initial values: a property name, then its value as for 'bacnet write'; the JSON form of a value is a text that starts with { or [. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet dcc`

Enable or disable the communication of a device (DeviceCommunicationControl). A disabled device answers only this service and ReinitializeDevice. The password comes from the site profile, the environment variable BACNET_DEVICE_PASSWORD or a prompt, never from the command line. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail, never the password.

```text
bacnet dcc [--help] [--duration=MINUTES] [--instance=N] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE STATE
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/dcc/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `STATE` | enable, disable or disable-initiation. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--duration` | `MINUTES` | How long the state lasts, 1 to 65535 minutes; then the device enables itself. Default: no limit. |
| `--instance` | `N` | The instance of the device at the address DEVICE, 0 to 4194302: the command then asks the device nothing before the request. A device whose communication is disabled needs it. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet delete`

Delete an object of a device (DeleteObject). Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail. 'bacnet undo' cannot bring the object back.

```text
bacnet delete [--help] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE OBJECT
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/delete/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `OBJECT` | The object: analog-value,10, av:10 or its name. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet describe`

Describe every command, its options and outputs, the exit codes, the limits and the short names: in JSON for programs and agents, or as the Markdown reference pages.

```text
bacnet describe [--help] [--page=PAGE] [GLOBAL OPTIONS]
```

Output formats: `json`, `md`. JSON schema: `bacnet-cli/describe/1`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--page` | `PAGE` | With --output md: the page to write: commands (the command reference), limits, or names (the short forms of object types and properties). Default: commands. Default: `commands`. |

## `bacnet diff`

Compare two snapshots, or a snapshot and the same devices now (--live): the devices, objects and properties added, removed or changed. Local_Date and Local_Time are always left out.

```text
bacnet diff [--help] [--live] [--ignore=PROPERTY] [GLOBAL OPTIONS] BEFORE [AFTER]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/diff/1`.

| Parameter | Description |
|---|---|
| `BEFORE` | The first snapshot file. |
| `AFTER` (optional) | The second snapshot file. Not with --live. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--live` |  | Compare with the devices of the first snapshot, read now. |
| `--ignore` | `PROPERTY` | Leave out this property, such as present-value; repeat it. |

## `bacnet discover`

Find the devices: send a Who-Is and list the devices that answer. Warns about duplicate instances and addresses. Fills the cache.

```text
bacnet discover [--help] [--network=N] [--deep] [--max=N] [--wait=DURATION] [GLOBAL OPTIONS] [LOW-HIGH]
```

Output formats: `table`, `json`, `csv`. JSON schema: `bacnet-cli/discover/1`.

| Parameter | Description |
|---|---|
| `LOW-HIGH` (optional) | Only the instances in this range, such as 1000-1999, or one instance. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--network` | `N` | Ask only the devices of this remote network, 1 to 65534, through its routers. |
| `--deep` |  | Also read the name, vendor, model, firmware, application version, protocol revision, location and description of each device. |
| `--max` | `N` | The most devices in the output, 1 to 100000. Default: 5000; beyond it, exit code 6. |
| `--wait` | `DURATION` | How long to collect the answers, 1s to 60s. Default: 3s. |

## `bacnet doctor`

Check the settings, the socket, the discovery of devices, the foreign-device registration and the BACnet/SC certificates. One line for each check, with its fix. Exit code 6 when a check fails.

```text
bacnet doctor [--help] [--wait=DURATION] [GLOBAL OPTIONS]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/doctor/1`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--wait` | `DURATION` | How long the discovery check waits for answers, 1s to 60s. Default: 3s. |

## `bacnet ede`

Write and check EDE files: the point lists of BACnet devices, in CSV.

```text
bacnet ede [--help] [COMMAND]
```

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet ede check`

Check an EDE set: read its four files, then import it as bacnet sim does. Report each warning of the reader, with its file, row and column, and each row or column that the import does not keep. Exit code 0: the set is clean; 6: warnings or issues; 2: the set is refused.

```text
bacnet ede check [--help] [--charset=NAME] [--strict] [GLOBAL OPTIONS] DIR PREFIX
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/ede-check/1`.

| Parameter | Description |
|---|---|
| `DIR` | The directory of the EDE files. |
| `PREFIX` | The prefix of the file names, as in PREFIX_EDE.csv. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--charset` | `NAME` | The character set of the files. Default: UTF-8. |
| `--strict` |  | Refuse the set at the first row or column that cannot be kept. |

## `bacnet ede diff`

Compare two EDE sets: the points added, removed or changed. A point is one object of one device; a change lists each field that differs, with the state texts of the point.

```text
bacnet ede diff [--help] [--charset=NAME] [GLOBAL OPTIONS] SET-A SET-B
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/ede-diff/1`.

| Parameter | Description |
|---|---|
| `SET-A` | The first set: DIR/PREFIX, or the path of its PREFIX_EDE.csv file. |
| `SET-B` | The second set, in the same form. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--charset` | `NAME` | The character set of the files. Default: UTF-8. |

## `bacnet ede export`

Write the EDE set of devices: read the objects of each device, then write the four files PREFIX_EDE.csv, PREFIX_StateTexts.csv, PREFIX_Units.csv and PREFIX_ObjTypes.csv. It only reads the devices. Exit code 6 when a device fails; the others are in the files.

```text
bacnet ede export [--help] [--all] [--wait=DURATION] --dir=DIR --prefix=PREFIX [--max-points=N] [--force] [GLOBAL OPTIONS] [DEVICE...]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/ede-export/1`.

| Parameter | Description |
|---|---|
| `DEVICE` (optional) | The devices: an instance (1001), @<name>, a site alias, or an address (192.0.2.30). |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--all` |  | Every device that answers a Who-Is, instead of a list. |
| `--wait` | `DURATION` | With --all: how long to collect the answers, 1s to 60s. Default: 3s. |
| `--dir` | `DIR` | The directory of the files; it is made when it does not exist. |
| `--prefix` | `PREFIX` | The prefix of the file names, as in PREFIX_EDE.csv. |
| `--max-points` | `N` | The most objects read from one device, 1 to 100000. Default: 10000; a device with more fails. |
| `--force` |  | Write over the files of the set when they exist. |

## `bacnet enrollments`

List the objects of a device that report events, with their event type, state, priority and Notification Class (GetEnrollmentSummary). Many devices do not execute this optional service. It changes nothing.

```text
bacnet enrollments [--help] [--acknowledgment=FILTER] [--class=N] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/enrollments/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--acknowledgment` | `FILTER` | all, acked or not-acked. Default: all. |
| `--class` | `N` | Only this Notification Class. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet epics`

Write an EPICS-style description of a device from what it answers: its identity, the services that it executes, its object types, and each object with its properties. It is not a conformance statement: what the device initiates, its BIBBs and its fail times need the statement of the vendor.

```text
bacnet epics [--help] [--file=PATH] [--force] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE
```

Output formats: `table`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--file` | `PATH` | Write the text to this file instead of the standard output. |
| `--force` |  | With --file: replace the file if it exists. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet event-log`

Read the records of an event log with ReadRange, in pages: the event notifications that the device sent or received. All of them, the last ones, or a time range. It changes nothing.

```text
bacnet event-log [--help] [--from=TIME] [--to=TIME] [--last=N] [--limit=N] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE EVENT-LOG
```

Output formats: `table`, `json`, `csv`. JSON schema: `bacnet-cli/event-log/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `EVENT-LOG` | The event log: event-log,1, el:1 or its name. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--from` | `TIME` | The first time, in the local time of the device: 2026-12-21 or 2026-12-21T08:00. |
| `--to` | `TIME` | With --from: the last time, in the local time of the device. |
| `--last` | `N` | Read only the last N records, 1 to 10000000. |
| `--limit` | `N` | The most records to read, 1 to 10000000. Default: 100000. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet file`

Copy the content of a File object from a device, or to it.

```text
bacnet file [--help] [COMMAND]
```

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet file get`

Read the content of a File object with AtomicReadFile into a local file. A file with stream access gives its octets; a file with record access gives a JSON document with the records in Base64.

```text
bacnet file get [--help] [--force] [--max-size=OCTETS] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE FILE-OBJECT PATH
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/file-get/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `FILE-OBJECT` | The File object: file,1 or its name. |
| `PATH` | The local file to write. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--force` |  | Replace the local file if it exists. |
| `--max-size` | `OCTETS` | The largest file to read, 1 to 1073741824 octets. Default: 67108864 (64 MiB). |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet file put`

Write a local file into a File object with AtomicWriteFile: the device empties the file first, then gets the new content. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail.

```text
bacnet file put [--help] [--max-size=OCTETS] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE FILE-OBJECT PATH
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/file-put/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `FILE-OBJECT` | The File object: file,1 or its name. |
| `PATH` | The local file: octets for stream access, the JSON document of 'bacnet file get' for record access. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--max-size` | `OCTETS` | The largest file to write, 1 to 1073741824 octets. Default: 67108864 (64 MiB). |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet life-safety`

Silence or reset life safety objects of a device (LifeSafetyOperation): one object, or every object that the operation applies to. Such a device protects people: do this only when the person who is responsible for it asked for it. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail.

```text
bacnet life-safety [--help] [--source=TEXT] [--process-id=N] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE OPERATION [OBJECT]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/life-safety/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `OPERATION` | silence, silence-audible, silence-visual, unsilence, unsilence-audible, unsilence-visual, reset, reset-alarm, reset-fault, or a number. |
| `OBJECT` (optional) | The object: life-safety-zone,1, lsz:1 or its name. Default: every object that the operation applies to. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--source` | `TEXT` | Who asks: the name of an operator or a process, 1 to 64 characters. Default: bacnet-cli. |
| `--process-id` | `N` | The identifier of the process that asks, 0 to 4294967295. Default: 0. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet listen`

Receive the alarm and event notifications that devices send to this computer: one line for each. A device sends them only when the Recipient_List of a Notification Class names this computer (see bacnet recipients). With --messages, also the text messages, vendor services, channel group writes, requests for an identity and audit notifications. The command changes nothing; it acknowledges confirmed notifications on the network. Stops after --duration or --count, or with Ctrl+C.

```text
bacnet listen [--help] [--duration=DURATION] [--count=N] [--device=DEVICE] [--messages] [--network=N] [--mac=HEX] [GLOBAL OPTIONS]
```

Output formats: `table`, `jsonl`. JSON schema: `bacnet-cli/listen/1`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--duration` | `DURATION` | Stop after this time, 1s to 1d. Default: 60s. |
| `--count` | `N` | Stop after N notifications, 1 to 1000000. Default: no limit. |
| `--device` | `DEVICE` | Show only the notifications of this device: an instance, @Name or an alias. |
| `--messages` |  | Also show the other messages that devices send: text messages, vendor services, WriteGroup, Who-Am-I, You-Are and audit notifications. Each one is a JSON line with the schema bacnet-cli/listen-message/1. It does not go with --device: a message has only an address. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet mcp`

Serve the tools of the CLI to an AI agent with the Model Context Protocol (MCP), on standard input and output. The tools are read-only, unless --allow-write is given. Stops when standard input closes.

```text
bacnet mcp [--help] [--allow-write] [--validate-each-write] [GLOBAL OPTIONS]
```

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--allow-write` |  | Also serve the tools write and relinquish. They change only the objects, at the priorities, that the mcp.writable list of the site profile names; any other change is refused. Needs a site profile that is not read-only. |
| `--validate-each-write` |  | With --allow-write: the person confirms each write in the agent's application (MCP elicitation) before it is sent. A client that cannot ask cannot write. |

## `bacnet objects`

List the objects of a device with their names; with --values, also their present value, status flags and reliability. Fills the cache of names.

```text
bacnet objects [--help] [--type=TYPE] [--max=N] [--values] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE
```

Output formats: `table`, `json`, `csv`. JSON schema: `bacnet-cli/objects/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--type` | `TYPE` | Only the objects of this type: a name (analog-input), an abbreviation (ai) or a number. |
| `--max` | `N` | The most objects in the output, 1 to 100000. Default: 10000; beyond it, exit code 6. |
| `--values` |  | Also read present-value, status-flags and reliability. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet ping`

Read the Object_Name of a device several times, and show the minimum, average and maximum time of an answer, and the losses.

```text
bacnet ping [--help] [--count=N] [--interval=DURATION] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/ping/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--count` | `N` | The number of reads, 1 to 10000. Default: 4. |
| `--interval` | `DURATION` | The time between the start of two reads, 0s to 60s. Default: 1s. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet priority`

Show the 16 slots of the priority array of a commandable object, the relinquish default, and the slot in control.

```text
bacnet priority [--help] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE OBJECT
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/priority/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `OBJECT` | The commandable object: analog-output,1, ao:1, AO1 or its name. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet private-transfer`

Call a service of a vendor in a device (ConfirmedPrivateTransfer or UnconfirmedPrivateTransfer), and show the result block of the device. Only the documentation of the vendor says what the service does: treat each one as a change. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail.

```text
bacnet private-transfer [--help] [--params=JSON] [--unconfirmed] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE VENDOR SERVICE
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/private-transfer/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `VENDOR` | The vendor identifier of the service, 0 to 65535. |
| `SERVICE` | The number of the service, 0 to 4294967295. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--params` | `JSON` | The parameters of the service, in the JSON form of a value. |
| `--unconfirmed` |  | Send the unconfirmed service: the device does not answer. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet probe`

Check how the command works with one device, on a test bench, and write a report to a file: discovery, identity, arrays, error answers, grouped reads, the objects, COV, events, logs, files, schedules, routers and time. Changes no value and no configuration. Makes short COV subscriptions, then cancels them; --no-cov leaves them out. The report holds the address, the object names and the values of the device. The command sends it to nobody.

```text
bacnet probe [--help] [--max-objects=N] [--wait=DURATION] [--no-cov] [--file=FILE] [--force] [GLOBAL OPTIONS] DEVICE
```

Output formats: `table`, `json`. JSON schema: `bacnet-probe/2`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: its instance, or its name in the site profile. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--max-objects` | `N` | Check at most N analog, binary and multi-state objects, 1 to 5000. Default: 200. |
| `--wait` | `DURATION` | How long to wait for the I-Am of the device, 1s to 60s. Default: 3s. |
| `--no-cov` |  | Make no COV subscription: the command then adds no state to the device. |
| `--file` | `FILE` | Write the report to this file. Default: probe-DATE-ID.json in the working directory. |
| `--force` |  | Replace the file if it exists. |

## `bacnet probe-write`

Check the writes to one device, on a test bench only, and write a report to a file. THE OUTPUTS MOVE: the command writes a value that differs from the present one to each object of --object, several times, checks the effect, then puts back the state from before, also on a failure and on Ctrl+C. Without --object, it lists the objects and writes nothing. More options permit more checks: new objects, a file, an alarm, the clock, communication control, a backup, a restore, a restart. The confirmation and --dry-run show each request. The report holds the address, the object names and the values. The command sends it to nobody.

```text
bacnet probe-write [--help] [--object=OBJECT] [--priority=N] [--allow-objects] [--allow-file] [--acknowledge=OBJECT] [--time-sync] [--communication-control] [--backup] [--restore] [--restart] [--file=FILE] [--force] [GLOBAL OPTIONS] DEVICE
```

Output formats: `table`, `json`. JSON schema: `bacnet-probe-write/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: its instance, or its name in the site profile. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--object` | `OBJECT` | An object to write, such as ao:1, at most 16. Repeat the option for more. An input gets a write of its present value only. A Notification Class and a Schedule need --allow-objects, a File needs --allow-file. |
| `--priority` | `N` | The write priority, 1 to 16 but not 6, for the commandable objects. The slot must be empty. The default priority of the site does not count here. |
| `--allow-objects` |  | Create objects and delete them again. Also add a destination to each Notification Class of --object and remove it, and write the week of each Schedule of --object back. |
| `--allow-file` |  | Write the present content of each File of --object back, at most 64 KiB each. |
| `--acknowledge` | `OBJECT` | Acknowledge one transition of the event of this object. Nothing can take this back. |
| `--time-sync` |  | Set the clock of the device to the time of this computer. Nothing can take this back. |
| `--communication-control` |  | Disable the initiation of the device for a moment, at most one minute, then enable it. The password comes from the site profile, the environment variable BACNET_DEVICE_PASSWORD or a prompt, also for a backup, a restore and a restart. |
| `--backup` |  | Run the backup procedure of the device, and read its configuration files. |
| `--restore` |  | With --backup: restore the device from this backup. A FAILURE CAN LEAVE THE DEVICE WITHOUT A CONFIGURATION. The backup stays in the directory probe-write-backup-DEVICE-DATE. |
| `--restart` |  | Restart the device (warm start), and wait until it answers. The outputs can move. |
| `--file` | `FILE` | Write the report to this file. Default: probe-write-DATE-ID.json in the working directory. |
| `--force` |  | Replace the file if it exists. |

## `bacnet props`

Read every property of an object: ReadPropertyMultiple of ALL; if the device refuses it, each property of its Property_List; without Property_List, the common properties.

```text
bacnet props [--help] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE OBJECT
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/props/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `OBJECT` | The object: analog-input,1, ai:1, AI1 or its name. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet read`

Read properties of an object (default: present-value), or the points of a file. Several properties go in one request when the device can.

```text
bacnet read [--help] [--index=N] [--points=FILE] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE [OBJECT] [PROPERTY...]
```

Output formats: `table`, `json`, `csv`. JSON schema: `bacnet-cli/read/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address (192.0.2.30[:port]). |
| `OBJECT` (optional) | The object: analog-input,1, ai:1, AI1 or its name. Not with --points. |
| `PROPERTY` (optional) | The properties: names (present-value), short forms (pv, sf, pa, name, desc) or numbers. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--index` | `N` | The array index, 0 to 4294967295, with one property: 0 gives the size of the array. |
| `--points` | `FILE` | Read the points of a file: CSV (object,property) or YAML (.yaml), at most 10000 points. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet recipients`

Show or change who receives the alarm and event notifications: the destinations of a Notification Class or of a Notification Forwarder, and the timed subscriptions of a forwarder.

```text
bacnet recipients [--help] [COMMAND]
```

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet recipients add`

Add a destination to a Notification Class or to a Notification Forwarder. The command reads the list and writes it back with the new entry. Asks for confirmation; --dry-run shows the write and sends nothing. The write goes to the audit trail.

```text
bacnet recipients add [--help] [--process-id=N] [--confirmed] [--transitions=LIST] [--days=LIST] [--from=HH:MM] [--to=HH:MM] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE OBJECT RECIPIENT
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/recipients/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `OBJECT` | The Notification Class: its instance (10) or nc:10; or a Notification Forwarder: nf:1. |
| `RECIPIENT` | device:INSTANCE, an IPv4 address with an optional port (192.0.2.10 or 192.0.2.10:47808), or net:NETWORK:MAC for an address on another network (net:5:0a, the MAC in hexadecimal). |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--process-id` | `N` | The process identifier that the notifications carry, 0 to 4294967295. Default: 0. |
| `--confirmed` |  | Ask for confirmed notifications. Default: unconfirmed. |
| `--transitions` | `LIST` | Comma-separated: to-offnormal, to-fault, to-normal. Default: all three. |
| `--days` | `LIST` | Comma-separated: mon, tue, wed, thu, fri, sat, sun. Default: every day. |
| `--from` | `HH:MM` | The start of the time window, in the local time of the device. Default: 00:00. |
| `--to` | `HH:MM` | The end of the time window, not before --from. Default: the end of the day. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet recipients remove`

Remove the destinations of a recipient from a Notification Class or from a Notification Forwarder. The command reads the list and writes it back without them. Asks for confirmation; --dry-run shows the write and sends nothing. The write goes to the audit trail.

```text
bacnet recipients remove [--help] [--process-id=N] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE OBJECT RECIPIENT
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/recipients/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `OBJECT` | The Notification Class: its instance (10) or nc:10; or a Notification Forwarder: nf:1. |
| `RECIPIENT` | device:INSTANCE, an IPv4 address with an optional port (192.0.2.10 or 192.0.2.10:47808), or net:NETWORK:MAC for an address on another network (net:5:0a, the MAC in hexadecimal). |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--process-id` | `N` | Remove only the entry with this process identifier. Default: every entry of the recipient. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet recipients show`

Show the destinations of a Notification Class or of a Notification Forwarder, and the subscriptions of the forwarder. It changes nothing.

```text
bacnet recipients show [--help] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE OBJECT
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/recipients/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `OBJECT` | The Notification Class: its instance (10) or nc:10; or a Notification Forwarder: nf:1. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet recipients subscribe`

Subscribe a recipient to a Notification Forwarder for a time. The forwarder removes it when the time ends; send the command again before that to continue. Sends AddListElement. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail.

```text
bacnet recipients subscribe [--help] [--for=DURATION] [--process-id=N] [--confirmed] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE FORWARDER RECIPIENT
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/recipients/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `FORWARDER` | The Notification Forwarder: nf:1. |
| `RECIPIENT` | device:INSTANCE, an IPv4 address with an optional port (192.0.2.10 or 192.0.2.10:47808), or net:NETWORK:MAC for an address on another network (net:5:0a, the MAC in hexadecimal). |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--for` | `DURATION` | How long, 1m to 7d, in whole minutes. Default: 1h. |
| `--process-id` | `N` | The process identifier that the notifications carry, 0 to 4294967295. Default: 0. |
| `--confirmed` |  | Ask for confirmed notifications. Default: unconfirmed. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet recipients unsubscribe`

Remove the subscriptions of a recipient from a Notification Forwarder. Sends RemoveListElement. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail.

```text
bacnet recipients unsubscribe [--help] [--process-id=N] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE FORWARDER RECIPIENT
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/recipients/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `FORWARDER` | The Notification Forwarder: nf:1. |
| `RECIPIENT` | device:INSTANCE, an IPv4 address with an optional port (192.0.2.10 or 192.0.2.10:47808), or net:NETWORK:MAC for an address on another network (net:5:0a, the MAC in hexadecimal). |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--process-id` | `N` | Remove only the subscription with this process identifier. Default: every one of the recipient. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet reinit`

Restart a device, or move it through the states of backup and restore (ReinitializeDevice). The password comes from the site profile, the environment variable BACNET_DEVICE_PASSWORD or a prompt, never from the command line. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail, never the password. Use 'bacnet backup' and 'bacnet restore' for the whole procedures.

```text
bacnet reinit [--help] [--instance=N] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE STATE
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/reinit/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `STATE` | coldstart, warmstart, activate-changes, start-backup, end-backup, start-restore, end-restore or abort-restore. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--instance` | `N` | The instance of the device at the address DEVICE, 0 to 4194302: the command then asks the device nothing before the request. A device whose communication is disabled needs it. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet relinquish`

Release the command of an object at one priority: write null to its present-value there. The next slot with a value, or the relinquish default, takes control. Asks for confirmation; each request goes to the audit trail.

```text
bacnet relinquish [--help] [--priority=N] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE OBJECT
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/relinquish/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `OBJECT` | The commandable object: analog-output,1, ao:1, AO1 or its name. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--priority` | `N` | The priority to release, 1 to 16. Needed, unless the site has a default priority. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet restore`

Restore the configuration of a device from a directory that 'bacnet backup' wrote: check the files against backup.json, start-restore, wait until the device is ready, write each file, then end-restore. After a failure, and on Ctrl+C, sends abort-restore. The password comes from the site profile, the environment variable BACNET_DEVICE_PASSWORD or a prompt. Asks for confirmation; --dry-run shows the requests and sends nothing.

```text
bacnet restore [--help] --dir=DIR [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/restore/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--dir` | `DIR` | The directory of the backup, with its backup.json. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet routers`

Find the routers to other networks (Who-Is-Router-To-Network) and the number of the local network. Warns when two routers reach the same network.

```text
bacnet routers [--help] [--wait=DURATION] [GLOBAL OPTIONS]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/routers/1`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--wait` | `DURATION` | How long to wait for the answers, 1s to 60s. Default: 3s. |

## `bacnet sc`

BACnet/SC tools for a test network: a hub, and test certificates.

```text
bacnet sc [--help] [COMMAND]
```

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet sc cert`

Make test certificates for a BACnet/SC test network: a CA, unless DIR has one (ca.pem and ca-key.pem), then a private key and a certificate signed by the CA for each NAME. EC P-256 keys, ECDSA with SHA-256, for TLS servers and clients. Never use them on a site network.

```text
bacnet sc cert [--help] [--days=N] [--ca-name=TEXT] [GLOBAL OPTIONS] DIR NAME[=ADDRESS,...]...
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/sc-cert/1`.

| Parameter | Description |
|---|---|
| `DIR` | The directory of the files; made when missing. |
| `NAME[=ADDRESS,...]` | A node or a hub: its name (letters, digits, '.', '-', '_'), then its IP addresses and more DNS names after '=', separated by commas, such as hub=192.0.2.10,hub.example. The files are NAME.pem and NAME-key.pem. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--days` | `N` | The validity of the certificates, 1 to 825 days. Default: 30. |
| `--ca-name` | `TEXT` | The name of a new CA. Default: bacnet test CA. |

## `bacnet sc hub`

Run a BACnet/SC hub on this computer, for a test network, until Ctrl+C. Nodes connect to it with TLS 1.3 and a certificate that a --ca certificate signed. The hub is also a BACnet device: read the sc-hub-function-connection-status of its Network Port to see the nodes. Use it on a test network only.

```text
bacnet sc hub [--help] --listen=ADDRESS:PORT --ca=FILE [--device=INSTANCE] [--name=TEXT] [--max-connections=N] [--duration=DURATION] [GLOBAL OPTIONS] CERTIFICATE KEY-FILE
```

Output formats: `table`, `jsonl`. JSON schema: `bacnet-cli/sc-hub/1`.

| Parameter | Description |
|---|---|
| `CERTIFICATE` | The certificate file of the hub (PEM). |
| `KEY-FILE` | The file of the private key of the hub (PEM, PKCS#8 or SEC 1). Keep it readable by you only. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--listen` | `ADDRESS:PORT` | The address and TCP port where the hub listens, such as 192.0.2.10:4443, or 127.0.0.1:0 for a free port. 0.0.0.0 listens on every interface. |
| `--ca` | `FILE` | A CA certificate (PEM) that signs the certificates of the nodes. Repeat it for more CAs, at most 8. |
| `--device` | `INSTANCE` | The device instance of the hub, 0 to 4194302. Default: 4194302. |
| `--name` | `TEXT` | The device name of the hub. Default: BACnet/SC hub. |
| `--max-connections` | `N` | The most nodes connected at the same time, 1 to 1000. Default: 100. |
| `--duration` | `DURATION` | Stop after this time, 1s to 30d. Default: run until Ctrl+C. |

## `bacnet schedule`

Show the weekly schedule and the exception schedule of a Schedule object as text, or write them from a file of that text.

```text
bacnet schedule [--help] [COMMAND]
```

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet schedule set`

Write the weekly schedule, the exception schedule or both of a Schedule object from a file in the text of 'bacnet schedule show'. Shows the difference, then asks for confirmation; --dry-run shows it and sends nothing. Each request goes to the audit trail.

```text
bacnet schedule set [--help] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE SCHEDULE FILE
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/schedule-set/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `SCHEDULE` | The Schedule object: schedule,1 or its name. |
| `FILE` | The text of the schedule, as 'bacnet schedule show' writes it. A part that the file does not have (weekly or exceptions) does not change. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet schedule show`

Show the weekly schedule and the exception schedule of a Schedule object, as the text that 'bacnet schedule set' reads.

```text
bacnet schedule show [--help] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE SCHEDULE
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/schedule/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `SCHEDULE` | The Schedule object: schedule,1 or its name. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet serve`

Publish values as BACnet objects, as a configuration file sets them: from a program, a file, an HTTP address, standard input or a generator. A source that fails keeps the last value and sets Reliability. A write needs both writes.allow-from and writable: true; its on-write program runs before the answer. BACnet/IP has no authentication. It runs until Ctrl+C, or for --duration. --check runs each source once and opens no socket.

```text
bacnet serve [--help] [--check] [--watch-config] [--metrics=ADDRESS:PORT] [--metrics-allow-from=ADDRESS] [--duration=DURATION] [GLOBAL OPTIONS] FILE
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/serve-check/1`.

| Parameter | Description |
|---|---|
| `FILE` | The configuration file (YAML). |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--check` |  | Check the file, run each source once and show what it gives, then stop. No socket opens and no on-write program runs. Exit code 6 when a source gives a fault. |
| `--watch-config` |  | Reload the file when it changes. A change of the devices, the network, state-dir or limits needs a restart. SIGHUP also reloads it, where the system has it. |
| `--metrics` | `ADDRESS:PORT` | Serve the counters as Prometheus text at http://ADDRESS:PORT/metrics. It has no authentication: use a loopback or a management address. Default: no metrics. |
| `--metrics-allow-from` | `ADDRESS` | A client address or network, such as 192.0.2.0/24, that may read the metrics; repeat it, at most 32 times. Needed when --metrics is not a loopback address. This computer may always read them. |
| `--duration` | `DURATION` | Stop after this time, 1s to 30d. Default: run until Ctrl+C. |

## `bacnet sim`

Simulate the devices of an EDE set or of a snapshot on the network, for tests: one device, or every device of the set behind a gateway. The values come from the set; --generator changes the analog inputs. Writes are refused unless --allow-write names the requesters. BACnet/IP has no authentication: run it on a test network only. It runs until Ctrl+C, or for --duration.

```text
bacnet sim [--help] [--ede=DIR] [--prefix=PREFIX] [--from=SNAPSHOT] --device=INSTANCE --gateway=INSTANCE --network=N --virtual-network=N [--gateway-name=TEXT] [--name=TEXT] [--charset=NAME] [--strict] [--max-devices=N] [--max-objects=N] [--allow-write=ADDRESS] [--notify=RECIPIENT] [--keep-recipients] [--allow-ack=ADDRESS] [--allow-recipients=ADDRESS] [--accept-events] [--vendor-id=N] [--generator=KIND] [--period=DURATION] [--seed=N] [--state-dir=DIR] [--duration=DURATION] [GLOBAL OPTIONS]
```

Output formats: `table`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--ede` | `DIR` | The directory of the EDE files. Not with --from. |
| `--prefix` | `PREFIX` | With --ede: the prefix of the file names, as in PREFIX_EDE.csv. |
| `--from` | `SNAPSHOT` | A file written by 'bacnet snapshot': its analog, binary and multi-state objects with their alarms, its schedules and calendars, and its event objects, with the properties that the simulation can publish. Not with --ede. |
| `--device` | `INSTANCE` | The device of the set to simulate. |
| `--gateway` | `INSTANCE` | Simulate every device of the set behind a gateway device with this instance. |
| `--network` | `N` | With --gateway: the number of the network of the gateway, 1 to 65534. |
| `--virtual-network` | `N` | With --gateway: the number of the network of the devices, 1 to 65534. |
| `--gateway-name` | `TEXT` | With --gateway: the name of the gateway device. Default: EDE gateway, or Snapshot gateway with --from. |
| `--name` | `TEXT` | With --device: the device name. Default: the name of its Device row. |
| `--charset` | `NAME` | The character set of the files. Default: UTF-8. |
| `--strict` |  | Refuse the set at the first row or column that cannot be kept. |
| `--max-devices` | `N` | The most devices in the set, 1 to 1000. Default: 1000. |
| `--max-objects` | `N` | The most rows of one device, 1 to 10000. Default: 10000. |
| `--allow-write` | `ADDRESS` | Permit writes from this IP address; repeat it, at most 32 times. On a BACnet/SC network, secure-connect permits every node of the hub. Default: every write is refused. |
| `--notify` | `RECIPIENT` | Send the alarms to this recipient: device:INSTANCE, an IPv4 address with an optional port, or net:NETWORK:MAC; repeat it, at most 8 times. Default: the alarms are sent to nobody. |
| `--keep-recipients` |  | With --from: also send the alarms to the recipients of the snapshot. They can be the real supervisors of the site: do it only on a separate network. A broadcast recipient is left out. |
| `--allow-ack` | `ADDRESS` | Permit the acknowledgement of alarms from this IP address, or secure-connect, as for --allow-write; repeat it, at most 32 times. Default: refused. |
| `--allow-recipients` | `ADDRESS` | Permit changes of the recipients of the alarms from this IP address, or secure-connect, as for --allow-write; repeat it, at most 32 times. Default: refused, also with --allow-write. |
| `--accept-events` |  | With --from: let the Event Logs and the Notification Forwarders take the event notifications of other devices. Default: only those of their own device. |
| `--vendor-id` | `N` | The vendor identifier of the devices, 0 to 65535. Default: 999. |
| `--generator` | `KIND`: `ramp`, `walk`, `sine`, `square`, `replay:` | Change the present value of each analog input at each period: ramp, walk, sine, square, or replay:FILE to play the values of a file of 'bacnet trend --output csv' again and again. Default: the values stay. |
| `--period` | `DURATION` | The period of the generator, 1s to 1h. Default: 5s. |
| `--seed` | `N` | The start of the walk sequence. Default: 1. |
| `--state-dir` | `DIR` | Keep the accepted writes in DIR/<instance>.state.json across restarts. |
| `--duration` | `DURATION` | Stop after this time, 1s to 30d. Default: run until Ctrl+C. |

## `bacnet site`

Manage the site profiles: the network settings, the safety settings and the aliases of a site, in a YAML file of the configuration directory.

```text
bacnet site [--help] [COMMAND]
```

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet site add`

Write a site profile from the global options given with it: --bind, --port, --broadcast, --bbmd, --ttl, --sc-profile, --timeout, --retries and --read-only. With --sc-profile, the profile gets the BACnet/SC settings with absolute paths, and a device UUID that it keeps. The file has mode 0600. A read-only profile is never written over.

```text
bacnet site add [--help] [--default-priority=N] [--force] [GLOBAL OPTIONS] NAME
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/site/1`.

| Parameter | Description |
|---|---|
| `NAME` | The name of the site: letters, digits, '.', '-' and '_', at most 64 characters. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--default-priority` | `N` | The write priority of the site when --priority is not given, 1 to 16. |
| `--force` |  | Write over the profile when it exists and is not read-only. |

## `bacnet site list`

List the site profiles, and the default site.

```text
bacnet site list [--help] [GLOBAL OPTIONS]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/site-list/1`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet site remove`

Delete a site profile. A read-only profile is not deleted: only an edit of its file removes the lock.

```text
bacnet site remove [--help] [GLOBAL OPTIONS] NAME
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/site/1`.

| Parameter | Description |
|---|---|
| `NAME` | The name of the site. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet site show`

Show the settings of a site profile: the default site when no name is given.

```text
bacnet site show [--help] [GLOBAL OPTIONS] [NAME]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/site-show/1`.

| Parameter | Description |
|---|---|
| `NAME` (optional) | The name of the site. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet site use`

Make a site the default: the commands use it when --site and BACNET_SITE are not given.

```text
bacnet site use [--help] [GLOBAL OPTIONS] NAME
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/site/1`.

| Parameter | Description |
|---|---|
| `NAME` | The name of the site. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet skills`

List, show, install, update and remove the agent skills of bacnet: instructions that teach an AI agent to use this command safely.

```text
bacnet skills [--help] [COMMAND]
```

Output formats: `table`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet skills install`

Install skills in the skills directory of an agent. A file that you changed, or that bacnet did not install, is kept unless --force is given. --dry-run shows the files and writes nothing.

```text
bacnet skills install [--help] [--agent=AGENT] [--scope=SCOPE] [--dir=DIR] [--force] [GLOBAL OPTIONS] [SKILL...]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/skills/1`.

| Parameter | Description |
|---|---|
| `SKILL` (optional) | The skills to install. Default: all. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--agent` | `AGENT` | The agent: claude (.claude/skills), generic (.agents/skills, read by several other agents) or auto (the agents found in the project or the home directory). Default: auto. |
| `--scope` | `SCOPE` | project (the Git repository of the working directory, else the working directory) or user (the home directory). Default: project. |
| `--dir` | `DIR` | A skills directory, used in place of --agent and --scope. |
| `--force` |  | Also replace or delete the files that you changed, and the files that bacnet did not install. |

## `bacnet skills list`

List the skills of this version of bacnet, the agents and their skills directories, and the skills already installed in the project and the home directory.

```text
bacnet skills list [--help] [GLOBAL OPTIONS]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/skills-list/1`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet skills remove`

Remove the skills that bacnet installed. A file that you changed is kept unless --force is given; other files are never touched. --dry-run shows the files and deletes nothing.

```text
bacnet skills remove [--help] [--agent=AGENT] [--scope=SCOPE] [--dir=DIR] [--force] [GLOBAL OPTIONS] [SKILL...]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/skills/1`.

| Parameter | Description |
|---|---|
| `SKILL` (optional) | The skills to remove. Default: the skills installed. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--agent` | `AGENT` | The agent: claude (.claude/skills), generic (.agents/skills, read by several other agents) or auto (the agents found in the project or the home directory). Default: auto. |
| `--scope` | `SCOPE` | project (the Git repository of the working directory, else the working directory) or user (the home directory). Default: project. |
| `--dir` | `DIR` | A skills directory, used in place of --agent and --scope. |
| `--force` |  | Also replace or delete the files that you changed, and the files that bacnet did not install. |

## `bacnet skills show`

Print a file of a skill: its SKILL.md, or another file of the skill.

```text
bacnet skills show [--help] [GLOBAL OPTIONS] SKILL [FILE]
```

Output formats: `table`.

| Parameter | Description |
|---|---|
| `SKILL` | The skill, such as bacnet-cli. |
| `FILE` (optional) | A file of the skill, such as references/objects.md. Default: SKILL.md. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet skills update`

Update the skills that bacnet installed to this version. A file that you changed is kept unless --force is given. --dry-run shows the files and writes nothing.

```text
bacnet skills update [--help] [--agent=AGENT] [--scope=SCOPE] [--dir=DIR] [--force] [GLOBAL OPTIONS] [SKILL...]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/skills/1`.

| Parameter | Description |
|---|---|
| `SKILL` (optional) | The skills to update. Default: the skills installed. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--agent` | `AGENT` | The agent: claude (.claude/skills), generic (.agents/skills, read by several other agents) or auto (the agents found in the project or the home directory). Default: auto. |
| `--scope` | `SCOPE` | project (the Git repository of the working directory, else the working directory) or user (the home directory). Default: project. |
| `--dir` | `DIR` | A skills directory, used in place of --agent and --scope. |
| `--force` |  | Also replace or delete the files that you changed, and the files that bacnet did not install. |

## `bacnet snapshot`

Read every property of every object of some devices, and write them as one JSON document. 'bacnet diff' compares two of them, and 'bacnet sim --from' simulates the devices.

```text
bacnet snapshot [--help] [--all] [--wait=DURATION] [--file=PATH] [--force] [--max-objects=N] [GLOBAL OPTIONS] [DEVICE...]
```

Output formats: `json`. JSON schema: `bacnet-snapshot/1`.

| Parameter | Description |
|---|---|
| `DEVICE` (optional) | The devices: instances (1001), @Name, aliases of the site, or addresses. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--all` |  | Every device that answers a discovery. |
| `--wait` | `DURATION` | With --all: how long to wait for the answers, 1s to 60s. Default: 3s. |
| `--file` | `PATH` | Write the document to this file instead of the standard output. |
| `--force` |  | With --file: replace the file if it exists. |
| `--max-objects` | `N` | The most objects of one device, 1 to 100000. Default: 10000. |

## `bacnet survey`

Survey a site, read-only: the devices with their vendor, model and firmware, the networks and routers, and the problems that discovery and the routers show. --deep also counts the objects of each type, runs the checks of 'bacnet audit health' and looks for BBMDs. Writes a report in JSON, Markdown or HTML.

```text
bacnet survey [--help] [--deep] [--wait=DURATION] [--report=FILE] [--force] [GLOBAL OPTIONS]
```

Output formats: `table`, `json`, `md`. JSON schema: `bacnet-cli/survey/1`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--deep` |  | Also read the object list of each device, run the health checks, and ask each device address on this network for a broadcast distribution table. |
| `--wait` | `DURATION` | How long to wait for the answers to the discovery, 1s to 60s. Default: 3s. |
| `--report` | `FILE` | Also write the report to this file: .html, .md or .json. |
| `--force` |  | With --report: replace the file if it exists. |

## `bacnet text-message`

Send a text message to a device (ConfirmedTextMessage or UnconfirmedTextMessage). The device shows or handles the text in its own way. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail.

```text
bacnet text-message [--help] [--class=CLASS] [--urgent] [--source-device=N] [--unconfirmed] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE TEXT
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/text-message/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `TEXT` | The message, 1 to 1024 characters. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--class` | `CLASS` | The class of the message: a number, or a text of 1 to 64 characters. Default: none. |
| `--urgent` |  | Send the message with the priority urgent. Default: normal. |
| `--source-device` | `N` | The device instance that the message gives as its source, 0 to 4194303. Default: 4194303, no instance. |
| `--unconfirmed` |  | Send the unconfirmed service: the device does not answer. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet time-sync`

Check how far the time of devices is from the time of this computer (--check: read only), or set it with TimeSynchronization or UTCTimeSynchronization. The service follows what the device executes and whether it gives its UTC offset; a new check after the change is the proof. Asks for confirmation; --dry-run shows the requests and sends nothing.

```text
bacnet time-sync [--help] [--all] [--wait=DURATION] [--check] [--utc] [--local] [--everyone] [GLOBAL OPTIONS] [DEVICE...]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/time-sync/1`.

| Parameter | Description |
|---|---|
| `DEVICE` (optional) | The devices: instances (1001), @Name, aliases of the site, or addresses. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--all` |  | Every device that answers a discovery. |
| `--wait` | `DURATION` | With --all: how long to wait for the answers of the discovery, 1s to 60s. Default: 3s. |
| `--check` |  | Only read the time of each device and report its drift: no change. |
| `--utc` |  | Send UTCTimeSynchronization to each device, whatever it gives. |
| `--local` |  | Send TimeSynchronization, with the local time of the device, to each device. |
| `--everyone` |  | Send one request to every device of the local network, with --utc or --local, in place of one to each device. No device is read before or after it. |

## `bacnet trend`

Read the records of a trend log with ReadRange, in pages: all of them, the records of a time range, or the last ones. A trend log multiple has one value for each member; --member gives the values of one member. The CSV output of one value is the input of 'sim --generator replay:FILE'.

```text
bacnet trend [--help] [--from=TIME] [--to=TIME] [--last=N] [--limit=N] [--member=N] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE TREND-LOG
```

Output formats: `table`, `json`, `csv`. JSON schema: `bacnet-cli/trend/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `TREND-LOG` | The trend log, or the trend log multiple: trend-log,1, tl:1, trend-log-multiple,1, tlm:1 or its name. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--from` | `TIME` | The first time, in the local time of the device: 2026-12-21 or 2026-12-21T08:00. |
| `--to` | `TIME` | With --from: the last time, in the local time of the device. |
| `--last` | `N` | Read only the last N records, 1 to 10000000. |
| `--limit` | `N` | The most records to read, 1 to 10000000. Default: 100000. |
| `--member` | `N` | Of a trend log multiple: only the values of member N, 1 for the first one. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet ui`

Do the work of the other commands in a web browser on this computer: find devices, read, watch, write, commission, compare and simulate. Each change of a device asks for a confirmation in the page. Listens on a loopback address only. Runs until Ctrl+C.

```text
bacnet ui [--help] [--listen=ADDRESS:PORT] [--serve-config=FILE] [--duration=DURATION] [GLOBAL OPTIONS]
```

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--listen` | `ADDRESS:PORT` | The loopback address and the TCP port of the page. Default: 127.0.0.1 and a free port. Other computers cannot connect: use an SSH tunnel. |
| `--serve-config` | `FILE` | A configuration of 'bacnet serve' that the page can check and run. Repeat it for each one. The page runs no other configuration. |
| `--duration` | `DURATION` | Stop after this time, 1s to 30d. Default: run until Ctrl+C. |

## `bacnet undo`

Take back the writes of one session of the audit trail, the last first: relinquish a command at its priority, or write the value before the session. A property that holds another value now, a request that failed, a relinquish and a request that is not a write are left as they are, and listed. Asks for confirmation; --dry-run shows the requests and sends nothing.

```text
bacnet undo [--help] [--session=ID] [GLOBAL OPTIONS]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/undo/1`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--session` | `ID` | The session to take back, as 'bacnet audit log' shows it. Default: the last session that changed something and is not an undo. |

## `bacnet version`

Show the version of the CLI, of the BACnet libraries that it was built with, and of the runtime.

```text
bacnet version [--help] [GLOBAL OPTIONS]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/version/1`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |

## `bacnet watch`

Follow the value of objects: one line for each change, from a COV subscription, or from reads at intervals when the device refuses COV. Stops after --duration, or with Ctrl+C.

```text
bacnet watch [--help] [--property=PROPERTY] [--poll=DURATION] [--duration=DURATION] [--count=N] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE OBJECT...
```

Output formats: `table`, `jsonl`, `csv`. JSON schema: `bacnet-cli/watch/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `OBJECT` | The objects, at most 256: analog-input,1, ai:1, AI1 or a name. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--property` | `PROPERTY` | The property to follow. Default: present-value. |
| `--poll` | `DURATION` | The interval of the reads when the device refuses COV, 1s to 1d. Default: 10s. |
| `--duration` | `DURATION` | Stop after this time, 1s to 30d. Default: until Ctrl+C. |
| `--count` | `N` | Stop after N values, 1 to 1000000. Default: no limit. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet who-am-i`

Ask every device for the identity of a device that has none yet (Who-Am-I), with its vendor, model and serial number. A supervisor can answer with You-Are: see it with 'bacnet listen --messages'. Use it to test a supervisor. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail.

```text
bacnet who-am-i [--help] --vendor=N --model=TEXT --serial=TEXT [GLOBAL OPTIONS]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/who-am-i/1`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--vendor` | `N` | The vendor identifier of the device, 0 to 65535. |
| `--model` | `TEXT` | The model name of the device. |
| `--serial` | `TEXT` | The serial number of the device. |

## `bacnet who-has`

Find the devices that have an object, by its name or its identifier: send a Who-Has and list the answers.

```text
bacnet who-has [--help] [--wait=DURATION] [GLOBAL OPTIONS] NAME|OBJECT
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/who-has/1`.

| Parameter | Description |
|---|---|
| `NAME|OBJECT` | The Object_Name, or the object identifier (analog-input,1, ai:1, AI1). |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--wait` | `DURATION` | How long to collect the answers, 1s to 60s. Default: 3s. |

## `bacnet write`

Write one property (default: present-value). A commandable property needs --priority, or the default priority of the site. Asks for confirmation; --dry-run shows the request and sends nothing. Each request goes to the audit trail.

```text
bacnet write [--help] [--property=PROPERTY] [--priority=N] [--index=N] [--json-value] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] DEVICE OBJECT VALUE
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/write/1`.

| Parameter | Description |
|---|---|
| `DEVICE` | The device: an instance (1001), @Name, an alias of the site, or an address. |
| `OBJECT` | The object: analog-output,1, ao:1, AO1 or its name. |
| `VALUE` | The value, read with the datatype of the property: 21.5, active, inactive, a state number or text, a text, or null to relinquish. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--property` | `PROPERTY` | The property: a name, a short form or a number. Default: present-value. |
| `--priority` | `N` | The write priority, 1 (highest) to 16. Needed for a commandable property, unless the site has a default priority. |
| `--index` | `N` | The array index, 1 to 4294967295. |
| `--json-value` |  | The VALUE is the JSON form of the value. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet write-group`

Write values to the channels of a control group (WriteGroup), in one device or in every device. The Channel objects of the group pass the values on to their members. Devices do not answer this service: read a member to see the result. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail.

```text
bacnet write-group [--help] [--to=DEVICE] [--everyone] [--priority=N] [--inhibit-delay] [--layout=LAYOUT] [--network=N] [--mac=HEX] [GLOBAL OPTIONS] GROUP CHANNEL=VALUE[@PRIORITY]...
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/write-group/1`.

| Parameter | Description |
|---|---|
| `GROUP` | The number of the control group, 1 to 4294967295. |
| `CHANNEL=VALUE[@PRIORITY]` | The value of a channel, at most 128. The value is a number (a REAL), active, inactive, true, false, null, or TYPE:VALUE with the type real, double, unsigned, integer, enumerated or text. A priority after @ takes the place of --priority for this channel. |

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--to` | `DEVICE` | Send the request to one device: an instance (1001), @Name, an alias of the site, or an address. |
| `--everyone` |  | Send the request to every device, on all networks. |
| `--priority` | `N` | The write priority, 1 (highest) to 16. Needed, unless the site has a default priority. |
| `--inhibit-delay` |  | Ask the Channel objects to write without their execution delays. |
| `--layout` | `LAYOUT` | The layout of the request: standard, priority-first-tagged-value or priority-first-untagged-value. Use another layout than standard only for a device that does not read it. Default: standard. |
| `--network` | `N` | With an address: the device is on this remote network, 1 to 65534, behind the router at the address. |
| `--mac` | `HEX` | With --network: the MAC address of the device on the remote network, in hexadecimal. |

## `bacnet you-are`

Give a device instance, a MAC address or both to the device with a vendor, a model and a serial number (You-Are). The request goes to every device; only the one that it names uses it. A new device asks for it with Who-Am-I: see it with 'bacnet listen --messages'. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail.

```text
bacnet you-are [--help] --vendor=N --model=TEXT --serial=TEXT [--instance=N] [--mac=HEX] [GLOBAL OPTIONS]
```

Output formats: `table`, `json`. JSON schema: `bacnet-cli/you-are/1`.

| Option | Value | Description |
|---|---|---|
| `-h`, `--help` |  | Show the help of this command. |
| `--vendor` | `N` | The vendor identifier of the device, 0 to 65535. |
| `--model` | `TEXT` | The model name of the device. |
| `--serial` | `TEXT` | The serial number of the device. |
| `--instance` | `N` | The device instance to give, 0 to 4194302. It must be free on the whole BACnet network. |
| `--mac` | `HEX` | The MAC address to give, 1 to 6 octets in hexadecimal, such as 0a. |

## Exit codes

| Code | Name | Meaning |
|---|---|---|
| 0 | `success` | success |
| 1 | `internal` | internal error |
| 2 | `usage` | usage error: unknown option, bad value, options that do not go together |
| 3 | `no-answer` | no answer: device not found, timeout |
| 4 | `device-error` | the device answered with an Error, Reject or Abort |
| 5 | `refused` | refused by a safety rule: read-only, not confirmed, not allowed by the profile |
| 6 | `partial` | partial result: some points failed, the others are in the output |
| 130 | `interrupted` | stopped by SIGINT (Ctrl+C) |
| 143 | `terminated` | stopped by SIGTERM |

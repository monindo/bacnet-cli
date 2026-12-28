# Configuration

The files that the `bacnet` command reads and writes, their keys and their limits, and the environment variables.
The limits of each value are also in [Limits](limits.md).

## Order of the settings

For each setting, the command uses the first of these that is given:

1. the option on the command line;
2. the environment variable;
3. the site profile;
4. the default.

## Environment variables

| Variable | Effect |
|---|---|
| `BACNET_SITE` | The site profile to use when `--site` is not given. |
| `BACNET_READ_ONLY` | `1` or `true`: refuse every change, with exit code 5, as `--read-only`. |
| `BACNET_DEVICE_PASSWORD` | The password of a device for `dcc`, `reinit`, `backup` and `restore`, when the site profile has no entry for it. |
| `BACNET_CONFIG_DIR` | The configuration directory, in place of the default. |
| `BACNET_STATE_DIR` | The state directory, in place of the default. The cache is then its subdirectory `cache`. |
| `XDG_CONFIG_HOME`, `XDG_STATE_HOME`, `XDG_CACHE_HOME` | Linux: the base directories, as on other Linux programs. |

## Files and directories

| Directory | Linux | macOS | Windows |
|---|---|---|---|
| configuration | `~/.config/bacnet` | `~/Library/Application Support/bacnet` | `%APPDATA%\bacnet` |
| state | `~/.local/state/bacnet` | `~/Library/Application Support/bacnet/state` | `%LOCALAPPDATA%\bacnet\state` |
| cache | `~/.cache/bacnet` | `~/Library/Caches/bacnet` | `%LOCALAPPDATA%\bacnet\cache` |

| File | Directory | Content |
|---|---|---|
| `sites/<name>.yaml` | configuration | a site profile |
| `default-site` | configuration | the name of the default site, written by `bacnet site use` |
| `audit.jsonl`, `audit.1.jsonl` to `audit.5.jsonl` | state | the audit trail: one JSON line for each change sent (see [Output](output.md#audit-trail)) |
| `<site>.json`, `@none.json` | cache | the devices and object names of a site, or of the runs without a site |
| `<instance>.state.json` | the directory of `sim --state-dir`, or `state-dir` of `serve` | what a device keeps after a stop: accepted writes, alarm states, Trend Log and Event Log records; for `serve`, also writable files and created objects |

On Linux and macOS, the command makes the files with mode 0600 and the directories with mode 0700. The skills that
`bacnet skills install` writes are not secret: they get the usual mode of your files.

The cache is data only. The command does not use an entry that is older than 24 hours, ignores a damaged file, and
writes the file again. `--refresh` ignores the cache for one command and replaces it.

## Site profile

A site profile is a YAML file. `bacnet site add` writes it from the options. You can edit it.

```yaml
network:
  bind: "192.0.2.10"
  port: 47808
  broadcast: "192.0.2.255"
foreign-device:
  bbmd: "198.51.100.1:47808"
  ttl: 300
aliases:
  devices:
    boiler: 1001
read-only: false
default-priority: 8
timeouts:
  apdu: 3s
  retries: 2
```

| Key | Value |
|---|---|
| `network.bind` | The local IP address, IPv4 or IPv6. |
| `network.port` | The local UDP port, 0 to 65535. Default: 47808. |
| `network.broadcast` | The broadcast address, `ADDRESS` or `ADDRESS:PORT`. Default: the broadcast address of the interface. |
| `network.multicast` | With an IPv6 `bind` address: the multicast group of BACnet/IPv6. Every node of the network uses the same group. Default: `ff02::bac0`, the group of the local link. Some devices use `ff05::bac0`, the group of the site. |
| `foreign-device.bbmd` | The BBMD to register with, `HOST` or `HOST:PORT`. Needed in this section. |
| `foreign-device.ttl` | The time to live of the registration, 30 to 65535 seconds. Default: 300. |
| `secure-connect` | The BACnet/SC settings: see [BACnet/SC settings](#bacnetsc-settings). With it, the node connects to a hub in place of BACnet/IP. |
| `aliases.devices.<alias>` | A device: an instance, `@Name` or an address. Use the alias in place of the device in a command. |
| `aliases.points.<alias>` | A point: the keys `device` and `object`. The command checks it; no command uses it yet. |
| `read-only` | `true`: refuse every change, with exit code 5. Only an edit of the file removes it. Default: `false`. |
| `default-priority` | The write priority when a command has no `--priority`, 1 to 16. `write` does not send it for a property without a priority array. Default: none, so a write to a commandable object needs `--priority`. |
| `timeouts.apdu` | The APDU timeout, 100ms to 60s. Default: 3s. |
| `timeouts.retries` | The retries of a confirmed request, 0 to 10. Default: 2. |
| `passwords.<name>` | The password of a device for `dcc`, `reinit`, `backup` and `restore`: `{ file: <path> }`, `{ env: <NAME> }` or `{ prompt: true }`. The name is the device as the command gets it (an instance or an alias), or `default`. Without an entry, the command reads `BACNET_DEVICE_PASSWORD`. |
| `mcp.writable` | What an agent may change through `bacnet mcp --allow-write`: a list of at most 1000 `{ device, object, priorities }`. `device` is an instance, or a device alias whose value is an instance. `object` is an identifier, such as `av:10`, not a name. `priorities` lists 1 to 16 write priorities. Leave it out for an object without a priority array: the agent then writes it without a priority. An agent can write or relinquish the present-value of these objects at these priorities, and nothing else. |

Rules of the file:

- YAML 1.2. At most 1 MiB, collections nested at most 32 deep, at most 10 aliases.
- An unknown key, a key given two times, a wrong type or a value out of range is a usage error, with the file, the
  line and the column.
- The file never holds a secret. A secret comes from a file, an environment variable or a question on the terminal.
- The name of a site has letters, digits, `.`, `-` and `_`, at most 64 characters.

### BACnet/SC settings

The `secure-connect` section of a profile, or a file of its own for `--sc-profile`:

```yaml
hubs:
  - "wss://hub.example.com:443"
certificate: "/etc/bacnet/node.pem"
key: { file: "/etc/bacnet/node.key" }
ca:
  - "/etc/bacnet/ca.pem"
device-uuid: "4f9c1c2e-6c1b-4d2f-9a51-0d7e2b1f3a10"
```

| Key | Value |
|---|---|
| `hubs` | The primary hub, and at most one failover hub: `wss://` addresses. |
| `certificate` | The certificate of this node, a PEM file. |
| `key` | The private key of this node: `{ file: <path> }` only. |
| `ca` | The certificates of the authorities that the node trusts, PEM files. |
| `device-uuid` | The device UUID of this node. Keep it: a hub knows a node by its UUID. Needed to connect. |

`site add --sc-profile FILE` copies the section into the profile, makes the paths absolute and adds a device UUID
when the file has none. Give absolute paths when you write the file yourself.

## Points file

`read --points FILE` reads the points of a file. At most 10000 points and 1 MiB.

A CSV file has one point on each line: the object, then the property. Without a property, the command reads
`present-value`. A first line `object,property` is a header. A line that starts with `#` is a comment. Put an object
name that has a comma in double quotes, or use a short form such as `ai:1`.

```
object,property
ai:1,pv
ai:2
"analog-value,10",status-flags
```

A YAML file (`.yaml` or `.yml`) is a list. An item is an object, or a map with the keys `object` and `property`:

```yaml
- ai:1
- { object: ai:2, property: status-flags }
```

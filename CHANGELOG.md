# Changelog

The changes in each released version of the `bacnet` command, the most recent first. Each version also has a release
page on GitHub, with how to get the files and how to verify them.

The CLI has the version number of the BACnet libraries that it is released with. Until version 1.0, the commands,
their options and their outputs can change between versions.

## 0.2.0 - 2026-12-24

- New `listen`: it shows each alarm and event notification that devices send to this computer.
- New `recipients show`, `recipients add` and `recipients remove`: they show and change the destinations of a
  Notification Class. `add` refuses a broadcast address.
- New `enrollments`: it lists the objects of a device that report events. Many devices do not execute this optional
  service.
- New guide `docs/how-to/receive-alarm-notifications.md`. The agent skills also cover alarm notifications: run
  `bacnet skills update` in each project that has them.
- `serve` and `sim` now start over BACnet/SC. In version 0.1.4, both stopped at the start with an internal error.
- Over BACnet/SC, `serve` waits for a hub that does not answer, and tries again after 1 to 60 seconds. A refused
  certificate stops it at once.
- Security: over BACnet/SC, `serve` refuses every write by default. `writes.allow-secure-connect: true` lets every node
  of the hub write the `writable` objects.
- Breaking, security: `serve --metrics` on an address that is not loopback now needs `--metrics-allow-from`. Name each
  client or network that can read the metrics.
- Security: a client of `serve --metrics` that takes more than 5 seconds loses its connection. Before, it could block
  the other clients.
- Security: in CSV output, a text that a spreadsheet could run as a formula gets a `'` in front. Numbers do not change.
- `undo` now writes the value from before the session once. Before, a property written several times could keep a value
  from the middle of the session.
- `serve` continues when a program writes much text to standard error, and when a reload fails unexpectedly.
- `mcp` now answers with an error after an unexpected failure. Before, the agent waited for an answer.
- `serve --check` in JSON has the new field `allowWriteSecureConnect`.
- Container: `container/Dockerfile` pins its base image by digest. `container/smoke.sh` tests an image.
- The guide `docs/how-to/run-serve-as-a-service.md` has hardening options, the limits of a published port, and the
  command to pull an image.
- The README tells how to install and upgrade the command with Homebrew, on a Mac with Apple Silicon.
- The pages of `docs/guides/` are now in `docs/how-to/`, and those of `docs/concepts/` in `docs/explanation/`. Links to
  the old paths no longer work.

## 0.1.4 - 2026-12-21

The first release. It has:

- `bacnet version`: the version of the CLI, of the BACnet libraries that it was built with, and of the runtime.
- `bacnet describe`: every command, its options and its outputs, the exit codes, the limits and the short names, in
  JSON. With `--output md`, the reference pages: commands, limits and short names (`--page`).
- The global option `--output` and the exit codes that every command uses. `--output` also takes `jsonl` and
  `csv` where a command allows them.
- Global options for the network (`--bind`, `--port`, `--broadcast`, `--bbmd`, `--ttl`, `--sc-profile`), the
  timeouts (`--timeout`, `--retries`), the safety rules (`--yes`, `--dry-run`, `--read-only`) and the site
  (`--site`, `--refresh`).
- Site profiles in YAML, and a cache of devices and object names for each site.
- `bacnet doctor`: checks the settings, the certificates, the socket, the discovery, the foreign-device registration
  and the audit trail, and gives the fix of each failed check. For BACnet/IPv6, it gives the multicast group, and
  points at the group of the site profile when no device answers.
- `bacnet discover`, `bacnet who-has` and `bacnet ping`: find the devices and the objects, and measure the answers.
- `bacnet read`, `bacnet props`, `bacnet objects` and `bacnet priority`: read values, all the properties of an
  object, the objects of a device, and the priority array of a commandable object.
- `bacnet write` and `bacnet relinquish`: change a value at a priority, after a plan and a confirmation. Each change
  is written to an audit trail. `--read-only`, a read-only site profile or `BACNET_READ_ONLY` refuse every change.
- `bacnet watch`: follow values through change-of-value notifications, or by polling.
- `bacnet ede export` and `bacnet ede check`: write the EDE files of one or more devices, and check a set of EDE
  files before you use it.
- `bacnet sim`: simulate one device, or a gateway with its devices, from a set of EDE files. Writes are refused
  unless `--allow-write` names the computers that can write. Analog inputs can change with a generator.
- `bacnet site`: add, list, show, choose and remove site profiles.
- `bacnet completion`: the completion script for bash, zsh, fish or PowerShell.
- The diagnostic events of the BACnet libraries: a failure of the local side is a warning on standard error, and
  `--verbose` shows every event.
- `bacnet skills`: list, show, install, update and remove the agent skills `bacnet-cli`, `bacnet-troubleshoot` and
  `bacnet-serve`, for Claude Code (`.claude/skills`) or for the agents that read `.agents/skills`. A file that you changed is kept.
  The skills are under MIT-0.
- The CLI is a Java program: run the self-contained jar with Java 21 or later, or run it with JBang. No native binary
  is built.
- `--ttl` takes 30 to 65535 seconds. A value outside this range is a usage error.
- `bacnet sim` and `bacnet doctor` show the broadcast port when it is not the port of the node. On one computer, give
  each program the port of the other as its broadcast (`--broadcast 127.0.0.1:<port>`): then `bacnet discover`
  finds the simulated device.
- A table shows the Object_Type property by its name (`analog-input`), and event state 5 as `life-safety-alarm`.
- The agent skills give the numbers of the units, reliabilities and event states that JSON outputs contain, and say
  that an empty `discover` result exits with 0.
- `bacnet serve FILE`: be a BACnet device, or a gateway with its devices, whose objects take their values from a
  YAML file: static values, programs (`exec`), files, HTTP services, standard input and generators. A source that
  fails sets the Reliability of its object, and the last good value stays. Writes are refused unless
  `writes.allow-from` names the computer and the object is `writable`. An `on-write` program carries out a write,
  and the client gets an error when it fails. `state-dir` keeps the accepted writes; `log:` objects are trend logs.
- `bacnet serve --check`: checks the file and runs each source once, with no network (`bacnet-cli/serve-check/1`).
- `bacnet serve` reads its file again on SIGHUP, or with `--watch-config` when the file changes. `--metrics` gives
  its counters as Prometheus text on an address that you choose.
- A Dockerfile and a build script in `container/`, to run `serve` in a container. The image is not published.
- Documentation: tutorials (read your first value, publish the value of a script), how-to guides (site profiles,
  devices on another subnet, EDE export, agent skills, run `serve` as a service), the reference pages
  (configuration, `serve` configuration, outputs, skills), the safety model and how `serve` shows failures.
- `bacnet routers` and `bacnet bbmd show`: the routers to other networks, and the tables of a BBMD.
- `bacnet trend`: the records of a trend log, by time or the last N, as a table, JSON or CSV.
- `bacnet alarms` and `bacnet ack`: the active events of a device or of the site, and their acknowledgement.
- `bacnet schedule show` and `bacnet schedule set`: a schedule as text; `set` shows the difference, then writes only
  what changed.
- `bacnet file get` and `bacnet file put`: copy the content of a File object, with stream or record access.
- `bacnet create` and `bacnet delete`: create and delete objects.
- `bacnet time-sync`: check the clocks of the devices (`--check`), or set them.
- `bacnet dcc` and `bacnet reinit`: communication control and restart of a device. The password comes from the site
  profile or from `BACNET_DEVICE_PASSWORD`, never from the command line.
- `bacnet backup` and `bacnet restore`: the configuration files of a device, with the procedure of the standard and
  a SHA-256 of each file. A backup or a restore that fails or that you stop ends on the device.
- `bacnet audit log` and `bacnet undo`: the changes of the audit trail, and how to write back the values before the
  changes of a session.
- `bacnet snapshot` and `bacnet diff`: the objects and values of devices in one file, and the differences between two
  snapshots or with the live site. `bacnet sim --from` simulates the devices of a snapshot; the generator `replay:`
  plays a trend export again.
- `bacnet survey`, `bacnet audit overrides` and `bacnet audit health`: a report of a site, the values left at manual
  priorities, objects out of service, silent and slow devices, clock drift and faults.
- `bacnet ede diff` and `bacnet epics`: compare two EDE sets; draft the EPICS of a device.
- `bacnet checkout`: command and check the points of a plan, then give the control back, with HTML and JUnit
  reports. The commands are relinquished also when a point fails and on Ctrl+C.
- `bacnet probe`: read-only checks of the protocol on one device, in a report for an issue. The report holds no
  names, values or addresses unless you ask.
- `bacnet mcp`: the read-only tools of the CLI for an AI agent, with the Model Context Protocol, on standard input
  and output.
- `bacnet watch --count`: stop after N values.
- The agent skills `bacnet-survey`, `bacnet-commissioning`, `bacnet-ede` and `bacnet-report-anomaly`.
- Corrected: an argument that starts with `@` was read as a file of arguments. `@Name` is now always a device name.
- Corrected: `discover --wait` longer than about 28 s stopped before the end of the wait.
- Corrected: a `State_Text` of one state was not shown by `props`, nor in the plan of `write`.
- `bacnet mcp --allow-write`: the tools `write` and `relinquish`, only for the objects and priorities that the
  `mcp.writable` list of the site profile names. With `--validate-each-write`, you confirm each write in the
  application of the agent. The audit trail says `"via": "mcp"`.
- `bacnet ui`: a web explorer on this computer. It shows the devices, their objects and values, the priority
  arrays, the trend logs and the alarms, and writes with a confirmation in the page. The audit trail says
  `"via": "ui"`.
- `bacnet bbmd run` and `bacnet sc hub`: a BBMD and a BACnet/SC hub for test networks. `bacnet sc cert` makes a test
  CA and test certificates for the hub and its nodes.
- `bacnet props --output json` gives the `text` of each value, as the table shows it; `bacnet objects --values
  --output json` gives `presentValueText` and `reliabilityText`.
- A file that cannot be read or written: the message now gives the reason, for example "the file does not exist".
- Documentation: how-to guides (audit a site before handover, run a checkout plan, clone a site into a simulator,
  back up and restore a device, connect an AI agent with MCP, report a protocol anomaly) and the reference pages
  (snapshot, probe report and backup set, checkout plan, MCP server).

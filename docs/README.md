# bacnet-cli documentation

Start with [Read your first value](tutorials/read-your-first-value.md): in five minutes, on one computer, you start a
simulated device, find it, read it and change a value. Then use the guides for a task on a real site, and the
reference for each command, file and output.

| Page | Content |
|---|---|
| [tutorials/read-your-first-value.md](tutorials/read-your-first-value.md) | first steps: simulate a device from an EDE file, find it, read it, change a value and release it |
| [tutorials/publish-a-script-value.md](tutorials/publish-a-script-value.md) | publish the value of a script as a BACnet object, see its fault, command an output that runs a script |
| [guides/use-a-site-profile.md](guides/use-a-site-profile.md) | keep the settings of a site: interface, default priority, read-only lock, device aliases |
| [guides/reach-devices-on-another-subnet.md](guides/reach-devices-on-another-subnet.md) | find and read devices through a BBMD, a router, or by address |
| [guides/export-a-site-to-ede.md](guides/export-a-site-to-ede.md) | write the EDE files of a site, check a set, simulate it |
| [guides/install-agent-skills.md](guides/install-agent-skills.md) | install, update and remove the skills for AI coding agents |
| [guides/run-serve-as-a-service.md](guides/run-serve-as-a-service.md) | run `serve` with systemd or in a container, reload it, collect its metrics |
| [guides/audit-a-site-before-handover.md](guides/audit-a-site-before-handover.md) | survey a site, find overrides, faults and alarms, keep a snapshot and compare with it |
| [guides/run-a-checkout-plan.md](guides/run-a-checkout-plan.md) | command and check a list of points, get HTML and JUnit reports, give the control back |
| [guides/clone-a-site-into-a-simulator.md](guides/clone-a-site-into-a-simulator.md) | simulate the devices of a snapshot, replay a trend, compare two snapshots |
| [guides/back-up-and-restore-a-device.md](guides/back-up-and-restore-a-device.md) | read the configuration files of a device and write them back |
| [guides/connect-an-ai-agent-with-mcp.md](guides/connect-an-ai-agent-with-mcp.md) | give the tools to Claude Code or another agent with MCP; let it write the objects that you list |
| [guides/explore-devices-in-a-browser.md](guides/explore-devices-in-a-browser.md) | open the web explorer, read objects, priority arrays and trend logs, write with a confirmation, reach it through SSH |
| [guides/set-up-a-test-network.md](guides/set-up-a-test-network.md) | run a BBMD and a BACnet/SC hub on a lab network, with test certificates |
| [guides/report-a-protocol-anomaly.md](guides/report-a-protocol-anomaly.md) | collect an anomaly report and a probe report, and file an issue |
| [reference/commands.md](reference/commands.md) | every command, its options and its output formats, and the exit codes |
| [reference/configuration.md](reference/configuration.md) | directories, environment variables, site profiles, BACnet/SC settings, points files |
| [reference/serve-configuration.md](reference/serve-configuration.md) | the file of `serve`: devices, objects, sources, writes, `on-write`, trend logs, limits, lines, metrics |
| [reference/output.md](reference/output.md) | output formats, JSON schemas and values, the audit trail |
| [reference/files.md](reference/files.md) | the snapshot, the probe report and the backup set |
| [reference/checkout-plan.md](reference/checkout-plan.md) | the file of `checkout`: points, commands, expectations, reports |
| [reference/mcp.md](reference/mcp.md) | the MCP server: protocol, tools, results, errors, security |
| [reference/skills.md](reference/skills.md) | the agent skills, their directories and the manifest |
| [reference/limits.md](reference/limits.md) | the limits and defaults of the commands |
| [reference/names.md](reference/names.md) | the short forms of object types and properties |
| [concepts/safety.md](concepts/safety.md) | why the command asks before a change, priorities, text from devices, agents, the web explorer, the simulator, test networks |
| [concepts/serve.md](concepts/serve.md) | how `serve` shows failures in BACnet, why a write needs two locks and waits for its program |

Maintenance: `reference/commands.md`, `reference/limits.md` and `reference/names.md` are the output of
`bacnet describe --output md --page commands|limits|names`. Do not edit them by hand. A test fails when a page is not
current; the test message gives the command that writes it again. The other pages describe the current code: update
a page when a command, a default or a behaviour that it describes changes. `DocsConsistencyTest` checks that every
page is indexed here and that its links resolve.

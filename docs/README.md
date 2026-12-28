# Documentation of bacnet-cli

Start with [Read your first value](tutorials/read-your-first-value.md). Then use the how-to guides for a task, the
reference for exact names and defaults, and the explanation to understand the design.

## Tutorials

| Page | Content |
|---|---|
| [Read your first value](tutorials/read-your-first-value.md) | First steps: simulate a device from an EDE file, find it, read it, change a value and release it |
| [Publish the value of a script](tutorials/publish-a-script-value.md) | Publish the value of a script as a BACnet object, see its fault, command an output that runs a script |

## How-to guides

| Page | Content |
|---|---|
| [Use a site profile](how-to/use-a-site-profile.md) | Keep the settings of a site: interface, default priority, read-only lock, device aliases |
| [Reach devices on another subnet](how-to/reach-devices-on-another-subnet.md) | Find and read devices through a BBMD, a router, or by address |
| [Export a site to EDE files](how-to/export-a-site-to-ede.md) | Write the EDE files of a site, check a set, simulate it |
| [Install agent skills](how-to/install-agent-skills.md) | Install, update and remove the skills for AI coding agents |
| [Run serve as a service](how-to/run-serve-as-a-service.md) | Run `serve` with systemd or in a container, reload it, collect its metrics |
| [Audit a site before handover](how-to/audit-a-site-before-handover.md) | Survey a site, find overrides, faults and alarms, keep a snapshot and compare with it |
| [Run a checkout plan](how-to/run-a-checkout-plan.md) | Command and check a list of points, get HTML and JUnit reports, give the control back |
| [Clone a site into a simulator](how-to/clone-a-site-into-a-simulator.md) | Simulate the devices of a snapshot with their alarms, replay a trend, compare two snapshots |
| [Back up and restore a device](how-to/back-up-and-restore-a-device.md) | Read the configuration files of a device and write them back |
| [Connect an AI agent with MCP](how-to/connect-an-ai-agent-with-mcp.md) | Give the tools to Claude Code or another agent with MCP; let it write the objects that you list |
| [Work with devices in a browser](how-to/explore-devices-in-a-browser.md) | Open the page, read, write and acknowledge with a confirmation, change a schedule, give and save files, run `serve`, reach the page through SSH |
| [Set up a test network: a BBMD and a BACnet/SC hub](how-to/set-up-a-test-network.md) | Run a BBMD and a BACnet/SC hub on a lab network, with test certificates |
| [Receive alarm notifications](how-to/receive-alarm-notifications.md) | Add your computer to a Notification Class or subscribe to a forwarder, listen for alarms, acknowledge, read an event log |
| [Send alarms with serve](how-to/send-alarms-with-serve.md) | Give a `serve` object limits, send its alarms to a supervisor, let it acknowledge |
| [Run schedules, logs and the time with serve](how-to/run-schedules-logs-and-time-with-serve.md) | Change a setpoint at given times, keep a history, send the time to other devices |
| [Use the less common services](how-to/use-the-less-common-services.md) | Write to a control group, send a text message, call a vendor service, silence a life safety alarm, give a device its identity, query an audit log, get an access token |
| [Let clients manage a serve device](how-to/let-clients-manage-a-serve-device.md) | Publish files, let clients create objects, silence and restart a device |
| [Check the command with your device](how-to/check-the-command-with-your-device.md) | Run `probe` and `probe-write` on a test bench, compare ten values, send the report |
| [Report a protocol anomaly](how-to/report-a-protocol-anomaly.md) | Collect an anomaly report, file an issue, send a probe report |

## Reference

| Page | Content |
|---|---|
| [Command reference](reference/commands.md) | Every command, its options and its output formats, and the exit codes |
| [Configuration](reference/configuration.md) | Directories, environment variables, site profiles, BACnet/SC settings, points files |
| [Configuration of serve](reference/serve-configuration.md) | The file of `serve`: devices, objects, sources, writes, `on-write`, files, alarms, trend logs, schedules, calendars, the time, object management, device control, limits, lines, metrics |
| [Output](reference/output.md) | Output formats, JSON schemas and values, the audit trail |
| [Snapshot, reports of the checks and backup set](reference/files.md) | The snapshot, the reports of `probe` and `probe-write`, and the backup set |
| [Checkout plan](reference/checkout-plan.md) | The file of `checkout`: points, commands, expectations, reports |
| [MCP server](reference/mcp.md) | The MCP server: protocol, tools, results, errors, security |
| [Skills](reference/skills.md) | The agent skills, their directories and the manifest |
| [Limits](reference/limits.md) | The limits and defaults of the commands |
| [Short names](reference/names.md) | The short forms of object types and properties |

## Explanation

| Page | Content |
|---|---|
| [Safety rules](explanation/safety.md) | Why the command asks before a change, priorities, text from devices, agents, the web explorer, the simulator, test networks |
| [How serve shows failures and takes writes](explanation/serve.md) | How `serve` shows failures in BACnet, why a write needs two locks and waits for its program |

## Maintenance

`reference/commands.md`, `reference/limits.md` and `reference/names.md` are the output of `bacnet describe --output md
--page commands|limits|names`. Do not edit them. The other pages describe the current code: update a page when a
command, a default or a behaviour that it describes changes. `DocsConsistencyTest` checks that every page is in this
index and that its links resolve.

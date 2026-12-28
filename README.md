# bacnet-cli

[![Maven](https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fmaven.monindo.com%2Fcom%2Fmonindo%2Fprotocol%2Fbacnet-cli%2Fmaven-metadata.xml&label=maven.monindo.com)](https://maven.monindo.com/com/monindo/protocol/bacnet-cli/maven-metadata.xml)
[![Licence](https://img.shields.io/github/license/monindo/bacnet-cli)](LICENSE)
[![Java 21](https://img.shields.io/badge/Java-21%2B-orange)](https://openjdk.org/projects/jdk/21/)
[![SBOM](https://img.shields.io/badge/SBOM-CycloneDX-blue)](#sbom-and-signatures)

`bacnet` is one command for the people who install, commission, maintain and integrate BACnet systems, and for the AI
agents that help them. It is built on the [bacnet-java-client](https://github.com/monindo/bacnet-java-client) and
[bacnet-java-server](https://github.com/monindo/bacnet-java-server) libraries. It is part of the
[Monindo protocol libraries](#monindo-protocol-libraries).

`com.monindo.protocol:bacnet-cli` · Java 21 or later · AGPL-3.0-only

**Status: in development.** Version 0.x: the commands, their options and their outputs can change before 1.0.

## Help us: check it with your devices

We test `bacnet` against third-party software in a lab. We now need results from real devices. If you have a device on a
test bench, run:

```bash
bacnet --bind 192.0.2.10 --read-only probe 1001     # your interface, and the instance of the device
```

The command changes no value and no configuration. It makes short COV subscriptions, then cancels them; `--no-cov` leaves
them out. It writes a report on your computer and sends it to nobody. The report holds the address, the object names and
the values of the device.

Send the report to **[dev@monindo.com](mailto:dev@monindo.com)**, also when every check passes. If you can, compare ten values
with a tool that you trust, and tell us the result. [Check the command with your device](docs/how-to/check-the-command-with-your-device.md)
gives each step, and the write checks for a bench where outputs can move.

## What it does

- **Find and read devices**: `discover`, `who-has`, `ping`, `read`, `props`, `objects`, `priority`, `watch`,
  `trend`, `alarms`, `event-log`, `audit-query`, `schedule show`, `file get`, `routers`, `bbmd show`.
- **Change values safely**: `write` and `relinquish`, with a dry run, a confirmation, an audit trail and a read-only
  lock. The command never chooses a write priority for you. `undo` writes back the values before a session.
- **Operate devices**: `ack`, `listen`, `recipients`, `enrollments`, `schedule set`, `file put`, `create`, `delete`, `time-sync`, `dcc`, `reinit`, `backup`
  and `restore`, through the same safety steps.
- **Use the less common services**: `write-group`, `private-transfer`, `text-message`, `audit-notify`, `life-safety`, `who-am-i`,
  `you-are`, `auth-token`, and `bbmd add`, `remove`, `set` and `unregister` for the tables of a BBMD.
- **Audit and hand over a site**: `survey` writes a report, `audit overrides` and `audit health` find what
  commissioning left behind, `snapshot` and `diff` show what changed.
- **Check out points**: `checkout` commands each point of a plan, checks the feedback, gives the control back, and
  writes HTML and JUnit reports.
- **Check a device on a test bench**: `probe` checks how the command works with a device and changes nothing.
  `probe-write` checks the writes to the objects that you name, then puts back the state from before. Each one writes a report.
- **Work with EDE files**: `ede export` writes the EDE files of a site; `ede check` checks a set; `ede diff`
  compares two sets.
- **Simulate devices**: `sim` starts one device, or a gateway with its devices, from an EDE set or a snapshot, with
  their alarms. It refuses writes unless you allow them.
- **Publish values as BACnet objects**: `serve` takes values from scripts, files, HTTP services and standard input.
  A source that fails shows as a fault in BACnet. A write needs two locks, and its script runs before the answer.
  It sends alarms to a supervisor when a value leaves its limits, and it can run schedules, keep trend
  logs and send the time to other devices. It can also publish files, and let the clients that you
  name create objects or restart a device.
- **Work in a web browser**: `ui` opens a page on this computer for the work of the other commands: values, charts, alarms,
  schedules, commissioning, reports, simulated devices. Each change of a device asks for your confirmation in the page.
- **Set up a test network**: `bbmd run` starts a BBMD, `sc hub` a BACnet/SC hub, and `sc cert` makes test
  certificates for it.
- **Keep the settings of a site**: `site` profiles, BBMD registration, BACnet/SC, `doctor` to check them.
- **Work with AI agents**: `mcp` gives an agent read-only tools with the Model Context Protocol, and write tools
  only for the objects that the site profile lists; `skills install` gives an agent the instructions to use the
  command and its safety rules; `describe` gives every command and option in JSON.

## Get it

### macOS with Homebrew

For a Mac with Apple Silicon. The package has its own Java runtime, so you do not need to install Java. Homebrew needs
the Apple Command Line Tools (`xcode-select --install`).

Install:

```bash
brew install monindo/tap/bacnet
bacnet version
```

Upgrade from a previous version:

```bash
brew update
brew upgrade bacnet
bacnet version
```

The upgrade does not change your site profiles. If you gave the agent skills to an AI agent, run `bacnet skills update`
after the upgrade, in each project that has them. If `bacnet` was a shell alias for the jar, remove the alias:
otherwise your shell still runs the jar.

### Windows

There is no Windows package yet. Use the jar, with a Java runtime from `winget`. You need Windows 10 or 11.

1. In PowerShell, install Java 21:

```powershell
winget install --id EclipseAdoptium.Temurin.21.JRE --exact
```

2. Close PowerShell and open it again, so that it finds Java.
3. Download the latest version, and make the command `bacnet`:

```powershell
$dir = "$env:LOCALAPPDATA\Programs\bacnet"
$url = "https://maven.monindo.com/com/monindo/protocol/bacnet-cli"
$version = ([xml](curl.exe -fsSL "$url/maven-metadata.xml")).metadata.versioning.release
New-Item -ItemType Directory -Force $dir | Out-Null
curl.exe -fsSLo "$dir\bacnet.jar" "$url/$version/bacnet-cli-$version-all.jar"
Set-Content "$dir\bacnet.cmd" '@java -jar "%~dp0bacnet.jar" %*'
```

4. Add the folder to your `PATH`, one time only:

```powershell
$path = [Environment]::GetEnvironmentVariable('Path', 'User')
[Environment]::SetEnvironmentVariable('Path', "$path;$dir", 'User')
```

5. Open a new terminal. The command works in PowerShell and in the Command Prompt:

```powershell
bacnet version
```

To upgrade, do step 3 again. Your site profiles do not change.

When Windows Firewall asks about Java, allow it on the private network. Otherwise, `bacnet discover` can miss the answers of the
devices.

In PowerShell, put a name that starts with `@` in quotes: `bacnet read '@Boiler room' ai:1`.

### Other systems, or the jar

You need Java 21 or later. Download the self-contained jar from the Maven repository of Monindo,
`https://maven.monindo.com`, or run it with [JBang](https://www.jbang.dev/):

```bash
# the latest released version; or set VERSION to the one that you want
VERSION=$(curl -fsSL https://maven.monindo.com/com/monindo/protocol/bacnet-cli/maven-metadata.xml \
    | sed -n 's:.*<release>\(.*\)</release>.*:\1:p')
curl -fsSLo bacnet.jar \
    https://maven.monindo.com/com/monindo/protocol/bacnet-cli/$VERSION/bacnet-cli-$VERSION-all.jar
java -jar bacnet.jar version

jbang --repos mavencentral,monindo=https://maven.monindo.com com.monindo.protocol:bacnet-cli:$VERSION version
```

To build it from the sources, see [CONTRIBUTING.md](CONTRIBUTING.md). Then run
`java -jar target/bacnet-cli-*-all.jar`.

## Quick start

In these examples, `bacnet` is the command that you installed, or `java -jar bacnet.jar`; for the jar, make it a shell alias. The command has no default network
interface. Run a command without `--bind` to see the interfaces:

```bash
bacnet discover                              # lists the interfaces, then stops
bacnet --bind 192.0.2.10 site add plant      # keep the settings of the site
bacnet site use plant
bacnet discover                              # find the devices
bacnet read 1001 ai:1                        # read a present value
bacnet --dry-run write 1001 ao:1 65 --priority 8
```

Data goes to standard output; diagnostics go to standard error. On a terminal the output is a table; in a pipe it
is JSON. The exit codes are stable: see the [command reference](docs/reference/commands.md#exit-codes).

## Documentation

| You want to | Read |
|---|---|
| Try the command on one computer, in five minutes | [Read your first value](docs/tutorials/read-your-first-value.md) |
| Publish the value of a script as a BACnet object | [Publish the value of a script](docs/tutorials/publish-a-script-value.md) |
| Work on a real site | [Use a site profile](docs/how-to/use-a-site-profile.md) |
| Audit a site before handover | [Audit a site before handover](docs/how-to/audit-a-site-before-handover.md) |
| Give the tools to an AI agent, read-only or with a list of objects to write | [Connect an AI agent with MCP](docs/how-to/connect-an-ai-agent-with-mcp.md) |
| Work in a web browser | [Work with devices in a browser](docs/how-to/explore-devices-in-a-browser.md) |
| Test with a BBMD or a BACnet/SC hub on a lab network | [Set up a test network](docs/how-to/set-up-a-test-network.md) |
| Check a device on a test bench and send us the report | [Check the command with your device](docs/how-to/check-the-command-with-your-device.md) |
| Understand the safety rules | [Safety rules](docs/explanation/safety.md) |
| See every command and option | [Command reference](docs/reference/commands.md) |
| See every page | [Documentation](docs/README.md) |
| See what changed in each version | [Changelog](CHANGELOG.md) |

## Security

BACnet/IP and BACnet/IPv6 have no authentication and no encryption. Use the CLI only on a building-automation network
that you are allowed to use, and test changes on a test network first. The project does not claim IEC 62443
compliance or certification.

To report a vulnerability, read [SECURITY.md](SECURITY.md). To report a bug or ask for a feature, read
[CONTRIBUTING.md](CONTRIBUTING.md).

## SBOM and signatures

Each release in the Maven repository has an SBOM, in the CycloneDX format. It lists the libraries that the CLI runs
with, with their versions and licences.

Monindo signs each file of a release with its release key. The signature of a file is the file with `.asc` added to
its name, in the same folder. The release key:

- User ID: `Monindo <dev@monindo.com>`
- Fingerprint: `9B89 50E0 AE27 1249 B236  D753 7F60 8781 D422 5E28`

To verify the jar that you downloaded in [Get it](#get-it), download its signature and the SBOM, get the key from a
key server, then verify the signature:

```bash
curl -fsSLo bacnet.jar.asc \
    https://maven.monindo.com/com/monindo/protocol/bacnet-cli/$VERSION/bacnet-cli-$VERSION-all.jar.asc
curl -fsSLO https://maven.monindo.com/com/monindo/protocol/bacnet-cli/$VERSION/bacnet-cli-$VERSION-cyclonedx.json
gpg --keyserver hkps://keys.openpgp.org --recv-keys 9B8950E0AE271249B236D7537F608781D4225E28
gpg --verify bacnet.jar.asc bacnet.jar
```

gpg must print `Good signature from "Monindo <dev@monindo.com>"`. If it warns that the key is not certified, make
sure that the fingerprint that it prints is the fingerprint above.

## Monindo protocol libraries

Monindo publishes open-source Java libraries and command-line tools for building and industrial automation protocols.
They share one design: Java 21 or later, no third-party runtime dependency in the core libraries, network writes
refused by a server until the application allows them, and tests against independent third-party implementations.

| Protocol | Shared layer | Client | Server | Command line | Other |
|---|---|---|---|---|---|
| BACnet | [bacnet-java-common](https://github.com/monindo/bacnet-java-common) | [bacnet-java-client](https://github.com/monindo/bacnet-java-client) | [bacnet-java-server](https://github.com/monindo/bacnet-java-server) | [bacnet-cli](https://github.com/monindo/bacnet-cli) (`bacnet`) | |
| EtherNet/IP and CIP | [ethip-java-common](https://github.com/monindo/ethip-java-common) | [ethip-java-client](https://github.com/monindo/ethip-java-client) | [ethip-java-server](https://github.com/monindo/ethip-java-server) | [ethip-cli](https://github.com/monindo/ethip-cli) (`ethip`) | |
| Modbus | [modbus-java-common](https://github.com/monindo/modbus-java-common) | [modbus-java-client](https://github.com/monindo/modbus-java-client) | [modbus-java-server](https://github.com/monindo/modbus-java-server) | [modbus-cli](https://github.com/monindo/modbus-cli) (`modbus`) | [modbus-java-serial](https://github.com/monindo/modbus-java-serial) (serial ports) |
| S7comm | [s7comm-java-common](https://github.com/monindo/s7comm-java-common) | [s7comm-java-client](https://github.com/monindo/s7comm-java-client) | [s7comm-java-server](https://github.com/monindo/s7comm-java-server) | [s7comm-cli](https://github.com/monindo/s7comm-cli) (`s7`) | |

## Licence

The code is under AGPL-3.0-only. The agent skills are under MIT-0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

BACnet is a registered trademark of ASHRAE. This project is not affiliated with or endorsed by ASHRAE.

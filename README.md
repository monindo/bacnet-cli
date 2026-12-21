# bacnet-cli

[![Licence](https://img.shields.io/github/license/monindo/bacnet-cli)](LICENSE)
[![Java 21](https://img.shields.io/badge/Java-21%2B-orange)](https://openjdk.org/projects/jdk/21/)
[![SBOM](https://img.shields.io/badge/SBOM-CycloneDX-blue)](#sbom-and-signatures)

`bacnet` is one command for the people who install, commission, maintain and integrate BACnet systems, and for the AI
agents that help them. It is built on the [bacnet-java-client](https://github.com/monindo/bacnet-java-client) and
[bacnet-java-server](https://github.com/monindo/bacnet-java-server) libraries. It is part of the
[Monindo protocol libraries](#monindo-protocol-libraries).

`com.monindo.protocol:bacnet-cli` · Java 21 or later · AGPL-3.0-only

**Status: in development, no release yet.** Version 0.x: the commands, their options and their outputs can change
before 1.0.

## What it does

- **Find and read devices**: `discover`, `who-has`, `ping`, `read`, `props`, `objects`, `priority`, `watch`,
  `trend`, `alarms`, `schedule show`, `file get`, `routers`, `bbmd show`.
- **Change values safely**: `write` and `relinquish`, with a dry run, a confirmation, an audit trail and a read-only
  lock. The command never chooses a write priority for you. `undo` writes back the values before a session.
- **Operate devices**: `ack`, `schedule set`, `file put`, `create`, `delete`, `time-sync`, `dcc`, `reinit`, `backup`
  and `restore`, through the same safety steps.
- **Audit and hand over a site**: `survey` writes a report, `audit overrides` and `audit health` find what
  commissioning left behind, `snapshot` and `diff` show what changed.
- **Check out points**: `checkout` commands each point of a plan, checks the feedback, gives the control back, and
  writes HTML and JUnit reports.
- **Report protocol problems**: `probe` runs read-only checks on a device and writes a report for an issue.
- **Work with EDE files**: `ede export` writes the EDE files of a site; `ede check` checks a set; `ede diff`
  compares two sets.
- **Simulate devices**: `sim` starts one device, or a gateway with its devices, from an EDE set or a snapshot. It
  refuses writes unless you allow them.
- **Publish values as BACnet objects**: `serve` takes values from scripts, files, HTTP services and standard input.
  A source that fails shows as a fault in BACnet. A write needs two locks, and its script runs before the answer.
- **Explore in a web browser**: `ui` shows the devices, their objects, values, priority arrays, trend logs and
  alarms on a page of this computer. Each change asks for your confirmation in the page.
- **Set up a test network**: `bbmd run` starts a BBMD, `sc hub` a BACnet/SC hub, and `sc cert` makes test
  certificates for it.
- **Keep the settings of a site**: `site` profiles, BBMD registration, BACnet/SC, `doctor` to check them.
- **Work with AI agents**: `mcp` gives an agent read-only tools with the Model Context Protocol, and write tools
  only for the objects that the site profile lists; `skills install` gives an agent the instructions to use the
  command and its safety rules; `describe` gives every command and option in JSON.

## Get it

You need Java 21 or later. After the first release, download the self-contained jar from the Maven repository of
Monindo, `https://maven.monindo.com`, or run it with [JBang](https://www.jbang.dev/):

```bash
VERSION=<latest version>
curl -fsSLo bacnet.jar \
    https://maven.monindo.com/com/monindo/protocol/bacnet-cli/$VERSION/bacnet-cli-$VERSION-all.jar
java -jar bacnet.jar version

jbang --repos mavencentral,monindo=https://maven.monindo.com com.monindo.protocol:bacnet-cli:$VERSION version
```

Until then, build it from the sources (see [CONTRIBUTING.md](CONTRIBUTING.md)) and run
`java -jar target/bacnet-cli-*-all.jar`.

## Quick start

In these examples, `bacnet` is `java -jar bacnet.jar`; make it a shell alias. The command has no default network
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
| Work on a real site | [Use a site profile](docs/guides/use-a-site-profile.md) |
| Audit a site before handover | [Audit a site before handover](docs/guides/audit-a-site-before-handover.md) |
| Give the tools to an AI agent, read-only or with a list of objects to write | [Connect an AI agent with MCP](docs/guides/connect-an-ai-agent-with-mcp.md) |
| Explore the devices in a web browser | [Explore devices in a browser](docs/guides/explore-devices-in-a-browser.md) |
| Test with a BBMD or a BACnet/SC hub on a lab network | [Set up a test network](docs/guides/set-up-a-test-network.md) |
| Understand the safety rules | [Safety rules](docs/concepts/safety.md) |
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

Monindo publishes open-source Java libraries for building and industrial automation protocols. They share one
design: Java 21 or later, no third-party runtime dependency in the core libraries, network writes refused by a server
until the application allows them, and tests against independent third-party implementations.

| Protocol | Shared layer | Client | Server | Other |
|---|---|---|---|---|
| BACnet | [bacnet-java-common](https://github.com/monindo/bacnet-java-common) | [bacnet-java-client](https://github.com/monindo/bacnet-java-client) | [bacnet-java-server](https://github.com/monindo/bacnet-java-server) | [bacnet-cli](https://github.com/monindo/bacnet-cli) (the `bacnet` command) |
| EtherNet/IP and CIP | [ethip-java-common](https://github.com/monindo/ethip-java-common) | [ethip-java-client](https://github.com/monindo/ethip-java-client) | [ethip-java-server](https://github.com/monindo/ethip-java-server) | |
| Modbus | [modbus-java-common](https://github.com/monindo/modbus-java-common) | [modbus-java-client](https://github.com/monindo/modbus-java-client) | [modbus-java-server](https://github.com/monindo/modbus-java-server) | [modbus-java-serial](https://github.com/monindo/modbus-java-serial) (serial ports) |

## Licence

The code is under AGPL-3.0-only. The agent skills are under MIT-0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

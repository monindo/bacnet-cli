# Connect an AI agent with MCP

`bacnet mcp` gives an AI agent the read-only tools of the command: discover, read, list objects, follow values,
trend logs, alarms, audits, survey and snapshot. The agent starts it and talks to it on standard input and output,
with the Model Context Protocol (MCP). No tool changes a device, unless you let the agent write the objects that
you list (see [Let the agent write some objects](#let-the-agent-write-some-objects)).

## Before you start

1. Make a site profile for the network, so that the agent does not need the network settings. See
   [Use a site profile](use-a-site-profile.md).

2. Check the profile:

```
bacnet --site plant --read-only doctor
```

## Connect Claude Code

3. Add the server in one line. `--scope project` writes it to `.mcp.json`, for the people of the project:

```bash
claude mcp add --scope project bacnet -- bacnet --site plant mcp
```

4. Start Claude Code in the project, and ask, for example: "Which devices are on the plant network, and which
   outputs are overridden at priority 8?"

## Connect another agent

3. Add this server to the MCP configuration of the agent. Most agents use this form:

```json
{
  "mcpServers": {
    "bacnet": {
      "type": "stdio",
      "command": "bacnet",
      "args": ["--site", "plant", "mcp"]
    }
  }
}
```

When `bacnet` is not on the path of the agent, give the full path of the command, or `java` with the arguments
`-jar`, the path of the self-contained jar, `--site`, `plant` and `mcp`.

## Check the server

5. Start it by hand. It writes one line to standard error, then waits for messages:

```
bacnet --site plant mcp
```

```
mcp: ready: read-only tools, on standard input and output, site plant; protocol 2026-07-28 and 2025-11-25
```

6. Press Ctrl+D to close standard input. The server stops.

## Let the agent write some objects

Do this only on a site where a wrong value does no harm, or where a person confirms each write.

7. Add the objects and the priorities that the agent may write to the site profile. Give each device by its
   instance, or by a device alias of an instance, and each object by its identifier:

```yaml
aliases:
  devices:
    ahu-1: 1001
mcp:
  writable:
    - { device: ahu-1, object: av:10, priorities: [8] }
    - { device: ahu-1, object: bv:3, priorities: [8, 9] }
    - { device: ahu-1, object: av:20 }
```

   Leave `priorities` out for an object without a priority array, such as `av:20` here. `bacnet priority 1001 av:20`
   shows whether an object has one.

8. Start the server with `--allow-write`. Add `--validate-each-write` so that you confirm each write:

```bash
claude mcp add --scope project bacnet -- bacnet --site plant mcp --allow-write --validate-each-write
```

9. Ask the agent for a change, for example: "Set the supply setpoint of ahu-1 to 19 at priority 8."

10. Read the question that Claude Code shows. It gives the change, the device and the value before. Set
    `Send this change` to true and accept to send it. Decline to send nothing.

11. Read what changed:

```
bacnet --site plant audit log
```

Without `--validate-each-write`, the agent writes the listed objects without a question. The profile is read again
for each call: to stop the writes at once, remove the `mcp` section, or add `read-only: true`.

## What the agent can and cannot do

- Each call of a read tool runs one command with `--read-only` and the options of `mcp`. The agent cannot choose
  another site, or write a file of its choice.
- With `--allow-write`, the agent can write and relinquish only the objects and priorities of the `mcp.writable`
  list. Each write goes to the audit trail with `"via": "mcp"`.
- With `--validate-each-write`, only the person can confirm a change. A client that cannot show the question
  cannot write.
- A large result, such as a snapshot, goes to a file in the state directory. The agent gets its path.
- Names and descriptions of the devices reach the agent as data. A device name can hold any text, also text that
  looks like an instruction. The tools tell the agent so.
- Add `--verbose` before `mcp` to see each tool call on standard error.

## Related

- [MCP server](../reference/mcp.md): the tools, their arguments, the results and the limits.
- [Install agent skills](install-agent-skills.md): the skills teach an agent to use the command itself.

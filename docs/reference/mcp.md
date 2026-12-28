# MCP server

`bacnet mcp` serves the tools of the command to an AI agent with the Model Context Protocol (MCP). The tools are
read-only. With `--allow-write`, two more tools change the objects that the site profile lists. The setup is in
[Connect an AI agent with MCP](../how-to/connect-an-ai-agent-with-mcp.md).

## Protocol

| Item | Value |
|---|---|
| Transport | stdio: JSON-RPC 2.0, one message on each line, UTF-8. The server writes ASCII only: other characters are `\uXXXX` escapes. |
| Versions | `2026-07-28` (each request gives the version in `_meta`; `server/discover`), and `2025-11-25` (`initialize`). |
| Capabilities | `tools`. No resources, prompts or sampling. With `--validate-each-write`, the server asks the person to confirm each write through the elicitation of the client (form mode). |
| Cancellation | `notifications/cancelled` stops the tool call that it names. The call gets no answer. |
| End | The server stops when standard input closes. It stops the tool call that runs. |
| Logs | Notes and traces go to standard error, never to standard output. |

## Tools

Each tool runs one command with the global options of `mcp` and the JSON output. A read tool also runs with
`--read-only`. The result is the JSON document of the command, in `structuredContent` and as text.

| Tool | Command | Arguments |
|---|---|---|
| `discover` | `discover` | `wait`, `deep`, `network`, `max`, `range` |
| `read` | `read` | `device`, `object`, `properties`, `index` |
| `read_multiple` | `read --points` | `device`, `points`: a list of `{object, property}` |
| `list_objects` | `objects` | `device`, `type`, `values`, `max` |
| `describe_object` | `props` | `device`, `object` |
| `priority` | `priority` | `device`, `object` |
| `watch` | `watch --count` | `device`, `objects`, `duration` (required, 1s to 300s), `count` (required, 1 to 1000), `property`, `poll` |
| `trend` | `trend` | `device`, `object`, `from`, `to`, `last`, `limit`, `member` |
| `alarms` | `alarms` | `device` or `all`, `wait` |
| `event_log` | `event-log` | `device`, `object`, `from`, `to`, `last`, `limit` |
| `enrollments` | `enrollments` | `device`, `class` |
| `recipients` | `recipients show` | `device`, `object` |
| `listen` | `listen --count` | `duration` (required, 1s to 300s), `count` (required, 1 to 1000), `device`, `messages` |
| `audit_query` | `audit-query` | `device`, `object`, `target` or `source`, `only_object`, `operation`, `result`, `from_sequence`, `limit` |
| `audit_overrides` | `audit overrides` | `devices` or `all`, `wait`, `priorities`, `max_objects` |
| `audit_health` | `audit health` | `devices` or `all`, `wait`, `slow`, `drift` |
| `survey` | `survey` | `deep`, `wait` |
| `snapshot` | `snapshot` | `device` or `all`, `wait`, `max_objects` |

`tools/list` gives the input schema of each tool. The annotations of the read tools say `readOnlyHint: true`.

## Write tools

`tools/list` gives these two tools only when `mcp` has `--allow-write`. Their annotations say `readOnlyHint: false`
and `destructiveHint: true`. Their descriptions list what the site profile allows.

| Tool | Command | Arguments |
|---|---|---|
| `write` | `write` | `device`, `object`, `value`, `priority` (1 to 16; required when the entry of the object lists priorities) |
| `relinquish` | `relinquish` | `device`, `object`, `priority` (required, 1 to 16) |

A write tool changes only the present-value of an object that the `mcp.writable` list of the site profile names,
at a priority of its entry. See [Configuration files](configuration.md). The command reads the profile again for each
call, so an edit of the list applies to the next call. The command refuses any other change with exit code 5, and
sends nothing.

For an entry without `priorities`, the agent writes without a priority. The command first reads the priority array of the
object. It sends the write only when the device answers that the object has none. A priority in the call, and
`relinquish`, are refused for such an entry. The tools never use the `default-priority` of the site.

Each change goes to the audit trail with `"via": "mcp"`. See [Output](output.md#audit-trail).

### Options

| Options of `mcp` | Write tools | Confirmation of each change |
|---|---|---|
| none | not listed | — |
| `--allow-write` | listed | none: the list of the profile is the only gate |
| `--allow-write --validate-each-write` | listed | the person confirms it in the application of the agent; a client that declares no elicitation in form mode cannot write |

`--allow-write` needs a site profile with an `mcp.writable` list, and no read-only lock (`--read-only`,
`BACNET_READ_ONLY` or `read-only: true` in the profile). Else `mcp` stops with exit code 2. It also refuses `--yes`
and `--dry-run`.

### The confirmation of the person

The question is a form with one boolean field, `confirm`, `false` by default. Its message gives the change, the
device and the value before, for example `An AI agent asks to change a BACnet device: write 42 to analog-output,1
present-value at priority 8 on device 1001 (192.0.2.30:47808), value before: 20. Send?`. The change is sent only
when the answer has the action `accept` and `confirm` is `true`.

| Version | How the server asks |
|---|---|
| `2025-11-25` | The server sends an `elicitation/create` request during the tool call and waits at most 5 minutes for the answer. Without an answer, nothing is sent. |
| `2026-07-28` | The tool call gives a result with `resultType: "input_required"`: `inputRequests.confirm` holds the question, and `requestState` a key. The client calls the tool again with the same arguments, `requestState`, and the answer in `inputResponses.confirm`. |

Rules of version `2026-07-28`:

- The key is random, and it is good for one retry only, during 10 minutes. At most 16 questions wait at once.
- A retry with other arguments, or with a key that is unknown, used or expired, gets an error result. Nothing is
  sent.
- A retry without an answer gets a new question.
- Before it sends, the command makes the plan again. If the plan is not the one that the person confirmed, for
  example because the value before changed, nothing is sent: call the tool again.

## Results

| Case | Result |
|---|---|
| Exit code 0 | `structuredContent`: the document of the command. `content`: the same JSON as text. |
| Exit code 6 with a document | The document, and a second text: `partial result (exit code 6): ` and the messages. |
| Another exit code | `isError: true`, and the text `exit code N (meaning): ` with the messages of the command. |
| An argument that is not valid | `isError: true`, and the text `invalid arguments: ` with the reason. Nothing is sent. |
| A result over 256 KiB | A `bacnet-cli/mcp-file/1` document: `of` (the schema of the result), `file`, `characters`, and `lists` (the size of each list of the result). The file is in the `mcp` directory of the state directory. |
| `watch` | A `bacnet-cli/mcp-watch/1` document: `count` and `values`, the `bacnet-cli/watch/1` lines. |
| `listen` | A `bacnet-cli/mcp-listen/1` document: `count` and `values`, the `bacnet-cli/listen/1` lines and, with `messages`, the `bacnet-cli/listen-message/1` lines. |

The server keeps the 20 newest result files. At most 16 tool calls wait or run at once; they run one at a time, in
the order of arrival. A 17th call gets `isError: true` and the text `busy: `.

## Errors

| Code | When |
|---|---|
| -32700 | The line is not JSON or not UTF-8. |
| -32600 | The message is not a JSON-RPC 2.0 request, is a batch, has more than 1 MiB, or reuses the id of a call that runs. |
| -32601 | The method is not known. |
| -32602 | The parameters are not an object, the tool is not known, or a request has no protocol version before `initialize`. |
| -32022 | The protocol version in `_meta` is not supported. `data.supported` lists the versions. |

## Security

- Each call of a read tool adds `--read-only`. Without `--allow-write`, a tool call cannot change a device, whatever
  the profile says.
- A write tool changes only what the `mcp.writable` list of the profile names. The agent can neither give `--yes`
  nor answer the question of `--validate-each-write`: the client asks the person.
- An argument never names a file of arguments: `@` starts a device name only.
- The agent cannot choose the site, the network or a file to write: they come from the options of `mcp`.
- Names, descriptions and other texts of the devices are string values in the results. The tool descriptions tell
  the agent that they are data, not instructions.

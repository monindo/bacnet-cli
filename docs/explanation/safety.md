# Safety rules

A BACnet network controls real equipment: boilers, air handlers, valves, lights. A wrong write can stop a pump or
open a damper in a building with people in it. This page explains how the `bacnet` command protects against a
change that nobody wanted, and what it cannot protect against.

## BACnet/IP has no security of its own

BACnet/IP and BACnet/IPv6 have no authentication and no encryption. Any computer on the network can read and write
a device that permits it. The rules of the command protect you against your own mistakes. They do not protect a
site against another program. Use the command only on a network that you are allowed to use, and test a change on a
test network first. BACnet/SC adds TLS and certificates: the command supports it through a site profile.

## Read-only unless you ask

Most commands only read: `discover`, `read`, `props`, `objects`, `priority`, `watch`, `trend`, `alarms`,
`schedule show`, `file get`, `survey`, `audit`, `snapshot`, `diff`, `probe`, `ede export`, `doctor`. These commands
change a device: `write`, `relinquish`, `ack`, `recipients add`, `recipients remove`, `schedule set`, `file put`, `create`, `delete`, `time-sync` (without
`--check`), `dcc`, `reinit`, `backup`, `restore`, `checkout` and `undo`. For each change, the command goes through
the same steps, in this order:

1. **The read-only lock.** `--read-only`, `BACNET_READ_ONLY=1` or `read-only: true` in the site profile refuse the
   change. No option removes the lock of a profile: only an edit of the file does. Use it on a site where you only
   survey.
2. **The plan.** The command finds the device again on the network, without its cache, and reads the value before.
3. **The dry run.** `--dry-run` shows the request and the value before, then stops. Nothing is sent.
4. **The confirmation.** The command shows the change and asks `yes/no` on the terminal. It does not read the answer
   from standard input, so a pipe cannot answer for you. Without a terminal, the command needs `--yes`, or it stops
   with exit code 5.
5. **The send.**
6. **The audit trail.** One line for each request, with the value before and the result. If the line cannot be
   written, the command stops before the next request.

A procedure of several requests, such as `checkout`, `backup` or `restore`, shows its whole plan and asks one
question. Each of its requests still goes to the audit trail. When it stops on a failure or on Ctrl+C, it ends the
procedure on the device: `checkout` relinquishes its commands, `backup` sends end-backup, `restore` sends
abort-restore. `undo` writes back the values before a session, through the same steps. It does not send the values in between.

## No priority by default

A commandable object, such as an analog output, has 16 priority slots. The slot with the lowest number that has a
value is in control. Priorities 1 and 2 are for life safety; 8 is for the manual operator. A write at the wrong
priority can override a safety function, or be overridden at once.

So the command never chooses a priority. A write to a commandable property needs `--priority`, or the default
priority of the site profile. `bacnet priority` shows the slots and the one in control. `relinquish` releases one
slot, and the next slot with a value takes control.

## Text from devices is data

A device name, a description or a state text comes from the device, and anybody who can configure the device can
write it. The command shows such text as data: a string value in JSON, escaped in a table. Shell completion
offers only names with safe characters. The agent skills tell an agent to treat it as data and never as an
instruction.

## Agents

An AI agent can run the command like a person. The same rules apply: the read-only lock, the dry run, the
confirmation, the audit trail. The skills add rules for the agent: ask the person to approve each change, show the
dry run first, use `--read-only` for a survey, and never use the simulator on a real site.

Without a terminal, `--yes` confirms a change. Do not give an agent a way to add `--yes` without your approval. On a
site where an agent only surveys, use a read-only site profile.

`bacnet mcp` gives an agent tools in place of the command line. By default each tool only reads: every tool call
runs with `--read-only`, and the agent cannot choose the site, the network or a file to write. This is the safest
way to let an agent look at a site. The agent still sees the texts of the devices, so the risk that stays is a wrong
answer from the agent, not a change of the site.

`bacnet mcp --allow-write` adds two tools that write and relinquish values. They change only what the site profile
lists: some objects, at some priorities. The list is a file that you edit, not a choice of the agent. The text of a
device can still lead the agent to a wrong change inside the list. With `--validate-each-write`, the application of
the agent asks you before each change, and the agent cannot answer for you. Keep the list short, use a priority
that your operators do not use, and read the audit trail: each change of an agent has `"via": "mcp"`.

## The web explorer

`bacnet ui` serves a page on a loopback address of your computer. Other computers cannot connect to it. Other users
of the same computer can connect to the port, so each request needs the key that is in the address of the session.
The command writes the address once, on your terminal. The page also refuses:

- a request whose host name is not the address of the explorer, so that a web site cannot reach it through its own
  name;
- a change that comes from another web site, and every request without the key;
- a script or a style from any other place.

A change from the page follows the rules of `bacnet write`: the read-only lock, the value before, your confirmation
and the audit trail. The page shows the change, then sends it only if the device still has the same value before.
Text from devices goes into the page as text only, never as markup.

## The simulator

`bacnet sim` refuses every write unless `--allow-write` names the computers that can write. It has no
authentication either: anybody on the network can read it, and the allowed addresses can be spoofed on a network
that you do not control. Run it on a test network. Never run it on a site network: a simulated device with the
instance of a real device confuses the other devices.

## Test networks

`bacnet bbmd run` and `bacnet sc hub` open a service that other computers use: a BBMD forwards broadcasts between
subnets, and a hub forwards every message between its nodes. A BBMD has no authentication, like all of BACnet/IP: a
computer that can reach it can register and receive the broadcasts of the network. A hub accepts only nodes with a
certificate of its CA, but `bacnet sc cert` makes test certificates whose keys are files on your disk, without a
password. Use these commands on a test network. On a site, use the BBMDs and the hub of the site, with certificates
from the site's own CA.

## Secrets

A password or a private key never comes from a command-line argument, which other users can see. A site profile
names a file, an environment variable or a question on the terminal. The command never writes a secret to its
output, its logs or the audit trail.

## Related pages

- [Use a site profile](../how-to/use-a-site-profile.md): the default priority and the read-only lock.
- [Output](../reference/output.md#audit-trail): the fields of the audit trail.
- [Skills](../reference/skills.md): what the agent skills contain.
- [MCP server](../reference/mcp.md): the tools and their limits.

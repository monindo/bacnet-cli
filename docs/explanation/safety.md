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
change a device: `write`, `relinquish`, `ack`, `recipients add`, `recipients remove`, `recipients subscribe`, `recipients unsubscribe`, `schedule set`, `file put`, `create`, `delete`, `time-sync` (without
`--check`), `write-group`, `private-transfer`, `text-message`, `audit-notify`, `life-safety`, `who-am-i`, `you-are`, `bbmd add`,
`bbmd remove`, `bbmd set`, `bbmd unregister`, `dcc`, `reinit`, `backup`, `restore`, `checkout`, `probe-write` and `undo`. For each change, the command goes through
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
abort-restore, `probe-write` puts back the state from before. `undo` writes back the values before a session, through the same steps. It does not send the values in between.

`probe` changes no value and no configuration, but it makes short COV subscriptions and cancels them at the end. `--no-cov`
leaves them out.

## Checks that write

`probe-write` checks how a device takes writes. It is for a test bench: the outputs move. It has more rules than the other
changes:

- It writes values only to the objects that you name with `--object`, at most 16. Without an object and without one of the
  options below, it lists the objects and writes nothing.
- The value differs little from the present one: 1 more or 1 less, the other state, or the next state. The plan and
  `--dry-run` show it.
- `--priority` must be on the command line: the default priority of the site does not count. The slot must be empty, and
  priority 6 is refused.
- A check that expects a refusal sends the present value, because some devices accept what they should refuse.
- Before each write, it reads the value or the slot again. If another client changed it since the plan, the command does not
  write there, and says so.
- Before it puts a state back, it reads the object again. If another client changed the value, the command leaves it and says
  so. What is not put back gives exit code 6.
- A channel with an `execution-delay` is refused: a member could change after the end of the checks.
- An AI agent cannot run it through `mcp`.

More checks need an option of their own, because they do more than change a value:

| Option | What it does | Is it taken back? |
|---|---|---|
| `--allow-objects` | Creates objects and deletes them again. Adds a destination to each Notification Class of `--object`, then removes it. Writes the week of each Schedule of `--object` back. | Yes. It deletes only objects that an answer to the run named. A new object that no answer named stays, and the command names it. The destination is an address of the documentation, for no transition: the device sends nothing to it. |
| `--allow-file` | Writes the present content of each File of `--object` back, at most 64 KiB. | Yes, if the content is different directly after the write. |
| `--acknowledge` | Acknowledges one transition of the event of one object. | **No.** |
| `--time-sync` | Sets the clock of the device to the time of this computer, with UTC and with local time. | **No.** |
| `--communication-control` | Disables the initiation of the device, reads it, then enables it. | Yes. The device also enables itself after one minute. |
| `--backup` | Runs the backup procedure and reads the configuration files. | Yes: the command always ends the procedure. |
| `--restore` | With `--backup`: restores the device from this backup. | **No.** After a failure, the command sends abort-restore. The device can then have no valid configuration. The backup stays in a directory for `bacnet restore`. |
| `--restart` | Restarts the device with a warm start, and waits until it answers. It sends no restart when a backup or a restore did not end. | **No.** The outputs can move, and the device can lose the commands of other clients. |

A device can ask for a password for the last four. It comes from the site profile, `BACNET_DEVICE_PASSWORD` or a prompt, never
from the command line. It is in no output, no report and no audit line.

If the process is killed, nothing puts the state back. `undo` can then take back the single writes. The audit trail has the
values from before for the others.

## A request to every device

Some requests have no single target. `write-group --everyone`, `time-sync --everyone`, `who-am-i` and `you-are` go to
every device that hears the broadcast, and no device answers them. The confirmation and the audit trail say `every
device`. There is no value before, and `undo` cannot take such a request back. Prefer one device when the service allows
it.

`life-safety` silences or resets the alarms of equipment that protects people. Use it only when the person who is
responsible for that equipment asked for it.

## No priority by default

A commandable object, such as an analog output, has 16 priority slots. The slot with the lowest number that has a
value is in control. Priorities 1 and 2 are for life safety; 8 is for the manual operator. A write at the wrong
priority can override a safety function, or be overridden at once.

So the command never chooses a priority. A write to a commandable property needs `--priority`, or the default
priority of the site profile. `bacnet priority` shows the slots and the one in control. `relinquish` releases one
slot, and the next slot with a value takes control.

A value that is not commandable has no slots. Write it without a priority: some devices refuse a write that has one.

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

## The web page

`bacnet ui` serves a page on a loopback address of your computer. Other computers cannot connect to it. Other users
of the same computer can connect to the port, so each request needs the key that is in the address of the session.
The command writes the address once, on your terminal. The page also refuses:

- a request whose host name is not the address of the page, so that a web site cannot reach it through its own
  name;
- a change that comes from another web site, and every request without the key;
- a script or a style from any other place.

A change from the page, also the acknowledgement of an alarm, follows the rules of the command: the read-only lock, the
state before, your confirmation and the audit trail. The page shows every request of the change, then sends it only if the device still has the same state before.
For a change that is hard to take back, such as a restart or a request to every device, you also type its target. There is no "do
not ask again".
Text from devices goes into the page as text only, never as markup. A character that changes how a name reads, such as a
text direction mark, shows as a code.

The page never gives the path of a file to a command. It takes uploads, and gives the results as downloads. Both are in a private
directory, which `bacnet ui` deletes when it stops. A `serve` configuration can start programs, so the page never runs an uploaded
one: it runs only the files of `--serve-config`. Private keys and tokens stay in a directory of this computer, and the page never
shows them.

The page asks for a device password only when neither the site profile nor the environment gives it. It is not kept, and it is in no
command line, note or audit line. BACnet/IP sends it to the device as clear text, as always.

The page can run several readings at the same time, but only one change. Two devices can have the same instance by
mistake: while one command uses the first device, the page refuses a command for the second one.

## The simulator

`bacnet sim` refuses every write unless `--allow-write` names the computers that can write. It has no
authentication either: anybody on the network can read it, and the allowed addresses can be spoofed on a network
that you do not control. Run it on a test network. Never run it on a site network: a simulated device with the
instance of a real device confuses the other devices.

A snapshot of a site holds the alarms of its devices, and who receives them: often the real supervisor. The simulator
keeps the alarms and leaves the recipients out, so a test never calls an operator. `--notify` names a recipient for the
test. `--keep-recipients` keeps those of the snapshot, for a network that is separate from the site. Nobody can
acknowledge an alarm or change a recipient unless `--allow-ack` or `--allow-recipients` names them.

Over BACnet/SC, these three options take the word `secure-connect`: every node of the hub can then do it. The hub checks
the certificate of each node, so a node cannot use a forged address. But the option does not choose between the nodes.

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

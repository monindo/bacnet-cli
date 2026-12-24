# How serve shows failures and takes writes

`bacnet serve` turns the output of scripts, files and web services into BACnet objects. This page explains why it
shows a failure the way it does, why a write needs two locks, and why the server waits for the `on-write` program.
The keys and values are in the [configuration reference](../reference/serve-configuration.md).

## A failure is a fault in BACnet

A BACnet client does not read the lines of `serve`. It reads properties. So `serve` puts each failure of a source
where every client looks for it: in the Reliability property, and in the fault flag of Status_Flags. A supervisor
shows the object as faulty, and an alarm or a trend can follow it, with no special setup.

When a source fails, the object keeps its last good value. A value that jumps to 0 at each failure would look real
to a client, and a control loop could act on it. The fault flag says that the value is old; the value stays
plausible.

`serve` uses two Reliability values for the failures that it finds itself:

- `communication-failure`: the source did not answer in time, or the web service answered with an error. The cause
  is outside the computer, often temporary.
- `unreliable-other`: the program failed, the file is missing, or the output does not make sense. The cause is in
  the script, the file or the data, and a person must look at it.

A script knows more than `serve`. With `parse: json`, it can give the Reliability itself, such as `over-range` or
`open-loop`, with the value or without it.

The next good value clears the fault. A source that fails, then works again, needs no action.

## A write needs two locks

BACnet/IP has no authentication. A device that can send a packet to `serve` can send a WriteProperty, and it can
give another address as its source. So a write to `serve` needs two locks, and each lock is in the file:

1. `writes.allow-from` names the workstations that may write. Over BACnet/SC, `writes.allow-secure-connect` allows the
   nodes of the hub.
2. `writable: true` names the objects that a client may write.

A closed first lock, or no writable object, refuses every write. A mistake in one lock does not open
everything: an address in `writes.allow-from` cannot write an input, and a writable object cannot be written from
any other address. `priorities`, `min` and `max` narrow the writes more.

The two locks keep honest mistakes out: a tool on the wrong network, a script with the wrong device number. They do
not stop an attacker on the same network, who can send a packet with an allowed address. Keep `serve` on a network
that you trust.

## The server waits for the on-write program

A write to a writable object usually means that something must happen: a relay closes, a set point goes to another
system. The `on-write` program does it. If the program fails, the client must know, or the operator sees a value
that is not true.

So the server waits for the program before it answers the WriteProperty:

- When the program succeeds, the write is accepted, and the new value is in the object.
- When the program fails, the client gets the error `device`/`operational-problem`, and the object keeps its value.
  The operator sees at once that the command did not work.

`on-failure: keep` applies the write even when the program fails, and sets the fault. Use it when the value itself
is the result, for example a set point that a later run reads again.

The wait has limits. A client sends its request again when no answer comes within its timeout, often 3 seconds. A
program that runs longer makes the client report a timeout, even when the program succeeds later. Keep `on-write`
programs short, and give them a `timeout`. A write that cannot start its program within one second, because too many
programs run, is refused and the program does not run: a command must not act after the client has given up.

## The data of a write never becomes a command

A value from the network is data. `serve` never puts it in a command line, and no shell runs a program. The program
gets the write in its environment (`BACNET_VALUE`, `BACNET_PRIORITY`, …) and as JSON on its standard input. The
program decides what the value means. Its environment holds nothing else from `serve` except `PATH`, `HOME` and
`LANG`, so that a password of the operator does not reach a script.

## Everything has a limit

A script that hangs, a web service that sends a large answer, or a flood of lines on standard input must not stop
`serve`. Each program has a timeout and an output limit, and is stopped with its child processes. A run that is still
busy at its next period is not started twice. Standard input has a line rate. The limits and their defaults are in
[limits.md](../reference/limits.md).

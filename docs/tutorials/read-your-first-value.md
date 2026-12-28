# Read your first value

In this tutorial, you start a simulated boiler controller on your computer. Then you find it, read its values,
change a valve position and release it again. You use one computer and no BACnet equipment. It takes about five
minutes.

## Before you start

You need:

- a computer with Java 21 or later (`java -version` shows the version);
- `curl`, to download the command;
- two terminal windows.

The commands are for a macOS or Linux shell. On Windows, use PowerShell, with these differences:

- Install the command as the [README](../../README.md#windows) shows, in place of step 1. Then make a directory for this
  tutorial, and go into it.
- Write `bacnet` in place of `java -jar bacnet.jar`, and do not make the `alias` of step 4.
- Write a command that ends with `\` on one line, without the `\`.

The simulator and the command talk on the loopback interface, `127.0.0.1`. No packet leaves your computer.

## 1. Get the command

The `bacnet` command is one jar file.

1. Make a directory for this tutorial, and go into it.
2. Set `VERSION` to the latest version of `bacnet-cli`. The `<release>` element of
   https://maven.monindo.com/com/monindo/protocol/bacnet-cli/maven-metadata.xml gives it.
3. Download the self-contained jar as `bacnet.jar`:

```
mkdir bacnet-tutorial && cd bacnet-tutorial
VERSION=<latest version>
curl -fsSLo bacnet.jar \
    https://maven.monindo.com/com/monindo/protocol/bacnet-cli/$VERSION/bacnet-cli-$VERSION-all.jar
java -jar bacnet.jar version
```

The last command shows the version of the command, of the BACnet libraries and of Java.

## 2. Write the EDE files

An EDE file is a table with one row for each object of a device. This one describes device 6001: its Device object,
a supply temperature (analog input 1) and a mixing valve (analog output 1). A second file gives the names of the
units.

1. Make a directory `ede`.
2. Save this text as `ede/Demo_EDE.csv`:

```
# BACnet engineering data exchange (EDE) layout 2.3;;;;;;;;;;;;;;;;
PROJECT_NAME;Demo;;;;;;;;;;;;;;;
VERSION_OF_REFERENCEFILE;1;;;;;;;;;;;;;;;
TIMESTAMP_OF_LAST_CHANGE;2026-12-21;;;;;;;;;;;;;;;
AUTHOR_OF_LAST_CHANGE;Example;;;;;;;;;;;;;;;
VERSION_OF_LAYOUT;2.3;;;;;;;;;;;;;;;
#mandatory;mandatory;mandatory;mandatory;mandatory;optional;optional;optional;optional;optional;optional;optional;optional;optional;optional;optional;optional
#keyname;device obj.-instance;object-name;object-type;object-instance;description;present-value-default;min-present-value;max-present-value;settable;supports COV;hi-limit;low-limit;state-text-reference;unit-code;vendor-specific-address;notification-class
Boiler;6001;Demo boiler;8;6001;Boiler room;;;;N;N;;;;;;
Boiler.Supply;6001;Supply temperature;0;1;;55.5;0;120;N;;;;;62;;
Boiler.Valve;6001;Mixing valve;1;1;;40;0;100;Y;;;;;98;;
```

3. Save this text as `ede/Demo_Units.csv`:

```
# BACnet engineering data exchange (EDE) engineering units;
#code;unit text
62;degrees-celsius
98;percent
```

4. Check the files:

```
java -jar bacnet.jar ede check ede Demo --output table
```

```
DEVICE  NAME         OBJECTS  ISSUES
6001    Demo boiler  2        0
1 devices, 3 points, 0 warnings, 0 issues
```

The prefix of the file names, `Demo`, is the name of the set.

## 3. Start the simulator

In the first terminal, start the simulator:

```
java -jar bacnet.jar --bind 127.0.0.1 --port 47809 --broadcast 127.0.0.1:47810 \
    sim --ede ede --prefix Demo --device 6001 --allow-write 127.0.0.1
```

The simulator prints one line for each fact, then runs until you stop it:

```
start: bind 127.0.0.1, port 47809, broadcast 127.0.0.1, broadcast port 47810
mode: device 6001
device 6001: 2 objects, 0 issues
writes: permitted from 127.0.0.1
event: ... INFO STATE_CHANGED - server NEW -> RUNNING
running: stop with Ctrl+C
```

The options do these things:

- `--bind 127.0.0.1 --port 47809`: the simulator uses UDP port 47809 of the loopback interface.
- `--broadcast 127.0.0.1:47810`: the loopback interface has no broadcast address on every system. The simulator
  sends its broadcasts to port 47810, where the command of step 4 listens.
- `--allow-write 127.0.0.1`: the simulator accepts writes from this computer. Without it, it refuses every write.

Keep this terminal open.

## 4. Make a site profile

A site profile keeps the network settings, so that you do not give them to each command.

1. Go to the second terminal, and go into the tutorial directory.
2. Make `bacnet` a short name for the command:

```
alias bacnet="java -jar $PWD/bacnet.jar"
```

3. Make a profile `desk` for port 47810. Its broadcasts go to the port of the simulator:

```
bacnet --bind 127.0.0.1 --port 47810 --broadcast 127.0.0.1:47809 site add desk
bacnet site use desk
```

```
site 'desk' written to .../sites/desk.yaml. Make it the default: bacnet site use desk
site 'desk' is the default
```

Each command now uses the profile `desk`.

## 5. Find the device

Send a Who-Is and collect the answers:

```
bacnet discover
```

```
Who-Is, waiting 3s for the answers
INSTANCE  ADDRESS          VENDOR-ID  MAX-APDU  SEGMENTATION
6001      127.0.0.1:47809  999        1476      both
```

List the objects of the device, with their values:

```
bacnet objects 6001 --values
```

```
OBJECT           NAME                PRESENT-VALUE         STATUS  RELIABILITY
device,6001      Demo boiler
analog-input,1   Supply temperature  55.5 degrees-celsius  normal  no-fault-detected
analog-output,1  Mixing valve        40 percent            normal  no-fault-detected
```

## 6. Read values

Read the present value of the supply temperature:

```
bacnet read 6001 ai:1
```

```
OBJECT          PROPERTY       VALUE
analog-input,1  present-value  55.5 degrees-celsius
```

You can name the object in other ways: `analog-input,1`, `AI1`, or its name in quotes, `"Supply temperature"`. You
can also name the device by its name: `@"Demo boiler"`.

Read more than one property in one request. `pv` is the present value, `sf` the status flags:

```
bacnet read 6001 ao:1 pv sf name
```

```
OBJECT           PROPERTY       VALUE
analog-output,1  present-value  40 percent
analog-output,1  status-flags   normal
analog-output,1  object-name    Mixing valve
```

A script reads JSON. Ask for it with `--output json`. When the output goes to a pipe or a file, JSON is the default:

```
bacnet read 6001 ai:1 --output json
```

```
{
  "schema": "bacnet-cli/read/1",
  "device": 6001,
  "results": [
    {
      "object": "analog-input,1",
      "property": "present-value",
      "index": null,
      "value": {"type":"real","value":55.5},
      "error": null
    }
  ]
}
```

## 7. Change the valve position

The mixing valve is a commandable object: a write goes into one of 16 priority slots. The slot with the lowest
number that has a value is in control.

1. Look at the slots. All are empty, so the relinquish default is in control:

```
bacnet priority 6001 ao:1
```

```
PRIORITY  VALUE
1
...
16
default   40 percent  <- in control
```

2. See the change before you send it. `--dry-run` reads the value before and sends nothing:

```
bacnet --dry-run write 6001 ao:1 65 --priority 8
```

```
dry run, not sent: write 65 to analog-output,1 present-value at priority 8 on device 6001 (127.0.0.1:47809), value before: 40
```

3. Send it. The command asks for a confirmation. Type `yes`:

```
bacnet write 6001 ao:1 65 --priority 8
```

```
write 65 to analog-output,1 present-value at priority 8 on device 6001 (127.0.0.1:47809), value before: 40. Send? [yes/no] yes
sent: write 65 to analog-output,1 present-value at priority 8 on device 6001 (127.0.0.1:47809), value before: 40
```

4. Look at the slots again. Priority 8 is in control now:

```
bacnet priority 6001 ao:1
```

```
PRIORITY  VALUE
...
8         65 percent  <- in control
...
default   40 percent
```

In the first terminal, the simulator shows the write that it accepted:

```
event: ... INFO WRITE_ACCEPTED 127.0.0.1:47810 analog-output,1 present-value @8
```

A write without `--priority` is refused: the command does not choose a priority for you.

## 8. Release the valve

Release priority 8. Type `yes` at the confirmation:

```
bacnet relinquish 6001 ao:1 --priority 8
bacnet read 6001 ao:1
```

```
OBJECT           PROPERTY       VALUE
analog-output,1  present-value  40 percent
```

The relinquish default is in control again.

## 9. Look at the audit trail

Each change that the command sends goes to an audit trail, one JSON line for each request, with the value before.
Its directory is in [Configuration](../reference/configuration.md#files-and-directories). On macOS:

```
tail -2 ~/Library/Application\ Support/bacnet/state/audit.jsonl
```

## 10. Clean up

1. In the first terminal, stop the simulator with Ctrl+C. It prints `stopped`.
2. In the second terminal, remove the profile:

```
bacnet site remove desk
```

```
site 'desk' deleted; there is no default site now
```

## Next steps

- Use the command on a real network: [Use a site profile](../how-to/use-a-site-profile.md).
- Learn why the command asks before a change: [Safety rules](../explanation/safety.md).
- See every command and option: [Command reference](../reference/commands.md).

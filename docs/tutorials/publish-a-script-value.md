# Publish the value of a script

In this tutorial, you publish a temperature from a shell script as a BACnet analog input. You see the fault that a
BACnet client gets when the script fails. Then you command a fan output, and a second script carries out the
command. You use one computer and no BACnet equipment. It takes about ten minutes.

## Before you start

You need:

- a computer with macOS or Linux, and Java 21 or later (`java -version` shows the version);
- the command as `bacnet.jar` in a new directory: step 1 of [Read your first value](read-your-first-value.md)
  shows how to get it;
- two terminal windows.

`serve` and the command talk on the loopback interface, `127.0.0.1`. No packet leaves your computer.

## 1. Write the sensor script

The script prints one number: the temperature. Here it reads the number from a file, so that you can make it fail.

1. Go into the directory of `bacnet.jar`.
2. Save this text as `sensor.sh`:

```sh
#!/bin/sh
# Prints the temperature that the file sensor.txt holds.
cat "$(dirname "$0")/sensor.txt"
```

3. Make the script executable, and give the sensor a value:

```
chmod +x sensor.sh
echo 21.5 > sensor.txt
```

## 2. Write the fan script

`serve` runs this script for each write to the fan. Here it writes a line in `fan.log`. It refuses every write while
a file `jammed` exists.

1. Save this text as `fan.sh`:

```sh
#!/bin/sh
# Refuses every write while the file jammed exists.
if [ -f "$(dirname "$0")/jammed" ]; then
    echo "the fan is jammed" >&2
    exit 1
fi
echo "fan $BACNET_VALUE at priority $BACNET_PRIORITY from $BACNET_SOURCE" >> "$(dirname "$0")/fan.log"
```

2. Make it executable:

```
chmod +x fan.sh
```

The script gets the write in its environment: `BACNET_VALUE`, `BACNET_PRIORITY`, `BACNET_SOURCE`. No value from the
network goes into its arguments.

## 3. Write the configuration

Save this text as `serve.yaml`:

```yaml
device: { instance: 4100, name: Server room }
writes:
  allow-from: [127.0.0.1]
objects:
  - id: analog-input,1
    name: Rack inlet temperature
    units: degrees-celsius
    source:
      exec: [./sensor.sh]
      every: 5s
  - id: binary-output,1
    name: Fan boost
    writable: true
    on-write:
      exec: [./fan.sh]
```

The file gives one device, 4100, with two objects:

- analog input 1 runs `sensor.sh` every 5 seconds;
- binary output 1 accepts writes, and runs `fan.sh` for each write.

A write needs two locks: the client address is in `writes.allow-from`, and the object is `writable`.

## 4. Check the configuration

`--check` reads the file, runs each source once and opens no socket:

```
java -jar bacnet.jar serve serve.yaml --check --output table
```

```
DEVICE  OBJECT          SOURCE  VALUE  RELIABILITY        CAUSE
4100    analog-input,1  exec    21.5   no-fault-detected
1 devices, 2 objects, 1 sources, 0 faults; writes permitted from 1 addresses
```

## 5. Start serve

In the first terminal, start `serve`:

```
java -jar bacnet.jar --bind 127.0.0.1 --port 47809 --broadcast 127.0.0.1:47810 serve serve.yaml
```

```
start: bind 127.0.0.1, port 47809, broadcast 127.0.0.1, broadcast port 47810
mode: device 4100
device 4100: 2 objects, 1 sources, 1 writable, 1 on-write programs, 0 trend logs
writes: permitted from 127.0.0.1, to the writable objects only
event: ... INFO STATE_CHANGED - server NEW -> RUNNING
reload: on SIGHUP
running: stop with Ctrl+C
```

Keep this terminal open. The loopback interface has no broadcast address on every system: `serve` sends its
broadcasts to port 47810, where the client of the next step listens.

## 6. Read the temperature

1. Go to the second terminal, and go into the same directory.
2. Make `bacnet` a short name for the command, with the settings of the client:

```
alias bacnet="java -jar $PWD/bacnet.jar --bind 127.0.0.1 --port 47810 --broadcast 127.0.0.1:47809"
```

3. Find the device, then read the temperature, its Reliability and its status flags:

```
bacnet discover
bacnet read 4100 ai:1 pv reliability sf
```

```
Who-Is, waiting 3s for the answers
INSTANCE  ADDRESS          VENDOR-ID  MAX-APDU  SEGMENTATION
4100      127.0.0.1:47809  999        1476      both
OBJECT          PROPERTY       VALUE
analog-input,1  present-value  21.5 degrees-celsius
analog-input,1  reliability    no-fault-detected
analog-input,1  status-flags   normal
```

## 7. Make the sensor fail

1. Move the sensor file away. The script now ends with an error:

```
mv sensor.txt sensor.off
```

2. Wait 5 seconds. In the first terminal, `serve` shows the fault and its cause:

```
source: device 4100, analog-input,1: unreliable-other: the program ended with status 1: cat: .../sensor.txt: No such file or directory
```

3. Read the temperature again:

```
bacnet read 4100 ai:1 pv reliability sf
```

```
OBJECT          PROPERTY       VALUE
analog-input,1  present-value  21.5 degrees-celsius
analog-input,1  reliability    unreliable-other
analog-input,1  status-flags   fault
```

The last good value stays, and each BACnet client sees the fault: Reliability is `unreliable-other`, and the fault
flag of the status flags is set. A script that runs too long gives `communication-failure`.

4. Put the file back. After 5 seconds, `serve` shows `analog-input,1: no-fault-detected`, and the fault is gone:

```
mv sensor.off sensor.txt
```

## 8. Command the fan

1. Write `active` at priority 8. The command asks for a confirmation, and shows the value as a number:
   1 is active. Type `yes`:

```
bacnet write 4100 bo:1 active --priority 8
```

```
write 1 to binary-output,1 present-value at priority 8 on device 4100 (127.0.0.1:47809), value before: 0. Send? [yes/no] yes
sent: write 1 to binary-output,1 present-value at priority 8 on device 4100 (127.0.0.1:47809), value before: 0
```

2. Look at the line that `fan.sh` wrote:

```
cat fan.log
```

```
fan active at priority 8 from 127.0.0.1
```

`serve` waited for `fan.sh` before it answered the write.

## 9. Make the fan refuse a write

1. Jam the fan, then write `inactive`. Type `yes` at the confirmation:

```
touch jammed
bacnet write 4100 bo:1 inactive --priority 8
```

```
bacnet: BACnet error device/operational-problem (service 15)
```

2. Read the fan:

```
bacnet read 4100 bo:1 pv reliability
```

```
OBJECT           PROPERTY       VALUE
binary-output,1  present-value  active
binary-output,1  reliability    unreliable-other
```

The script failed, so the write failed: the client got an error, and the fan stays `active`. In the first terminal:

```
on-write: device 4100, binary-output,1: the program ended with status 1: the fan is jammed; the write is refused
```

3. Remove the file and write again. The write is accepted, and Reliability is `no-fault-detected` again:

```
rm jammed
bacnet write 4100 bo:1 inactive --priority 8
```

## 10. Stop serve

In the first terminal, press Ctrl+C. `serve` writes `stopped` and ends.

## Next steps

- [serve configuration](../reference/serve-configuration.md): every source, the values, the limits, the metrics.
- [Run serve as a service](../how-to/run-serve-as-a-service.md): systemd and a container.
- [How serve shows failures and takes writes](../explanation/serve.md): why the fault and the two locks work this way.

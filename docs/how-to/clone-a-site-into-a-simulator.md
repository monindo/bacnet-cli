# Clone a site into a simulator

A snapshot holds the objects and the values of the devices of a site. `sim --from` simulates those devices on a
test network or on one computer. Use it to test a supervisor, a graphic or a script without the real site.

Do not start the simulator on the network of the real site: its devices answer like the real devices.

## Take the snapshot

1. On the site, take a snapshot of the devices. It only reads them:

```
bacnet --site plant --read-only snapshot --all --file plant.json
```

## Simulate the site

2. On the test network, start the simulator. One gateway device on the IP network routes to the simulated devices
   on a virtual network:

```
bacnet --bind 192.0.2.10 sim --from plant.json --gateway 7000 --network 5 --virtual-network 6 --duration 8h
```

The `start:` line gives each device. A note names each object type or property that the simulator cannot
simulate. The simulated devices keep their instances, names and points, but give the vendor, model and firmware of
the simulator. The simulator refuses every write unless `--allow-write` names the computers that may write.

3. Values that move make a test more real. Give a generator: it changes the present value of each analog input at
   each period. `replay:` plays the values of a trend export again and again:

```
bacnet --read-only --output csv trend 1001 tl:1 --last 1000 > supply.csv
bacnet --bind 192.0.2.10 sim --from plant.json --gateway 7000 --network 5 --virtual-network 6 --generator replay:supply.csv
```

The schedules and the calendars of the snapshot work in the simulator: each schedule follows the clock of this computer and
writes the simulated objects of its own device. A target on another device is left out, with a note. To test another day,
change the schedule with `bacnet schedule set`, or its calendar with `bacnet write`.

The Trend Logs and the Trend Logs Multiple of the snapshot start empty, and record the simulated objects of their own device.
A logged property of another device is left out, with a note. Read the records with `bacnet trend`.

For a trend log multiple, export one member for `replay:`, for example with `--member 2`.

The simulator never sends the time, also when a device of the site is a time master: its recipients can be the real devices.

## Test the alarms

The simulated devices have the alarms of the snapshot: the limits, the Notification Classes, the Event Enrollments, the
Event Logs and the forwarders. By default, they send no notification: the recipients of the snapshot can be the real
supervisors.

4. Send the alarms to the supervisor of the test network, and let it acknowledge them:

```
bacnet --bind 192.0.2.10 sim --from plant.json --gateway 7000 --network 5 --virtual-network 6 \
    --notify 192.0.2.20 --allow-ack 192.0.2.20 --allow-write 192.0.2.20
```

On a BACnet/SC network, a computer has no IP address. Write `secure-connect` in place of the address in `--allow-write`,
`--allow-ack` and `--allow-recipients`. It permits every node that the hub accepts.

The `alarms:` line gives the number of objects that report events, and who receives them.

5. Make an alarm: write a value above a limit, or give a `--generator`. Read it with `bacnet alarms`.

A simulated output follows its command at once, so it never gives a `command-failure` alarm by itself. To simulate the
exact recipients of the site on a separate network, use `--keep-recipients`.

## Compare after a test

6. Take a snapshot of the simulated site after the test, from another computer:

```
bacnet --bind 192.0.2.20 --read-only snapshot --all --file after.json
```

7. Compare the two snapshots:

```
bacnet diff plant.json after.json --ignore present-value
```

The result lists each object and property that was added, removed or changed. In JSON, `equal` is `true` when the
two snapshots have no difference.

## Related

- [Snapshot, reports of the checks and backup set](../reference/files.md): the snapshot file and what `sim --from` simulates.
- [Command reference](../reference/commands.md): every option of `sim`.

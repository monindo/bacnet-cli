# Reach devices on another subnet

A Who-Is is a broadcast. A broadcast stays in its IP subnet. To find the devices of another subnet, use one of these:

- **A BBMD.** Register the command as a foreign device with a BBMD. The BBMD sends your broadcasts to its subnet and
  to its peers, and sends their broadcasts to you.
- **A BACnet router.** When the devices are on another BACnet network behind a router, ask that network by its
  number.
- **The address of the device.** When you know the IP address, read the device directly. No broadcast is needed.

## Use a BBMD

1. Get the address of a BBMD of the site, and its UDP port (47808 by default).
2. Give it with `--bbmd`. The registration lasts `--ttl` seconds (default 300), and the command renews it:

```
bacnet --bind 192.0.2.10 --bbmd 198.51.100.1:47808 discover
```

3. Check the registration:

```
bacnet --bind 192.0.2.10 --bbmd 198.51.100.1 doctor
```

The `foreign device` line shows whether the BBMD accepted the registration. A BBMD can refuse foreign devices: then
ask the site for a BBMD that accepts them.

4. Keep the BBMD in a site profile:

```
bacnet --bind 192.0.2.10 --bbmd 198.51.100.1:47808 --ttl 600 site add north-building
```

## Ask a remote network

A router connects BACnet networks. Each network has a number from 1 to 65534.

1. Find the devices of network 5:

```
bacnet discover --network 5
```

2. Read a device of that network by its instance. The command knows its route from the answer to the Who-Is:

```
bacnet read 2001 ai:1
```

## Read a device by its address

Give the IP address, and the port when it is not 47808:

```
bacnet read 198.51.100.30:47809 ai:1
```

For a device behind a router at that address, also give the network number and the MAC address of the device on
that network, in hexadecimal:

```
bacnet read 198.51.100.30 ai:1 --network 5 --mac 0A
```

## When nothing answers

- A firewall or a NAT router can stop UDP. BACnet/IP needs UDP to and from the port of each device.
- Two networks with the same number confuse the routers.
- A long route needs a longer timeout: `--timeout 6s`.

The `bacnet-troubleshoot` agent skill follows these checks in order: see
[Install agent skills](install-agent-skills.md).

## Related pages

- [Use a site profile](use-a-site-profile.md)
- [Command reference](../reference/commands.md): `discover`, `doctor` and the global options.

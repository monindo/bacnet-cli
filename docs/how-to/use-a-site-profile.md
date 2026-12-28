# Use a site profile

A site profile keeps the network settings of one site: the interface, the port, the broadcast address, the BBMD,
the timeouts, and the safety settings. Make one profile for each site that you work on.

## Find the interface

The command has no default interface. Run a network command without `--bind`: it lists the interfaces of the
computer and their broadcast addresses, then stops with exit code 2.

```
bacnet discover
```

```
bacnet: no network interface chosen: give --bind <address> or --site <profile>. The interfaces of this computer:
  en0  --bind 192.0.2.10  --broadcast 192.0.2.255
```

Use the interface that is on the BACnet network.

## Make the profile

1. Give the network options with `site add`. The command writes them to the profile:

```
bacnet --bind 192.0.2.10 --broadcast 192.0.2.255 site add plant
```

2. Make it the default site:

```
bacnet site use plant
```

3. Check the settings:

```
bacnet doctor
```

`doctor` shows one line for each check, with the fix of a check that fails.

`site add` also takes `--port`, `--bbmd`, `--ttl`, `--sc-profile`, `--timeout`, `--retries` and `--read-only`. To
write over a profile, give `--force`.

## Choose the profile of a command

The command uses the first of these:

1. the option `--site plant`;
2. the environment variable `BACNET_SITE`;
3. the default site of `bacnet site use`.

An option on the command line replaces the value of the profile for that command only.

```
bacnet --site plant read 1001 ai:1
BACNET_SITE=plant bacnet read 1001 ai:1
```

## Give a default write priority

A write to a commandable object needs a priority. Give the priority that you use on this site, so that you do not
give `--priority` each time:

```
bacnet --bind 192.0.2.10 site add plant --default-priority 8 --force
```

`write` does not send this priority for a property without a priority array.

## Make a site read-only

On a site where you only survey, lock the profile:

```
bacnet --bind 192.0.2.10 --read-only site add survey
```

Every command that changes a device then stops with exit code 5. No option removes the lock: edit the profile file
and remove the line `read-only: true`. `site add --force` and `site remove` also refuse a read-only profile.

## Give names to devices

Edit the profile file to add aliases. `site show` gives its path.

```yaml
aliases:
  devices:
    boiler: 1001
    ahu-1: 1002
```

Then use the alias in place of the device:

```
bacnet read boiler ai:1
```

## Manage the profiles

```
bacnet site list
bacnet site show plant
bacnet site remove plant
```

## Related pages

- Every key of the profile file: [Configuration](../reference/configuration.md#site-profile).
- Devices on another subnet: [Reach devices on another subnet](reach-devices-on-another-subnet.md).
- The read-only lock and the other rules: [Safety rules](../explanation/safety.md).

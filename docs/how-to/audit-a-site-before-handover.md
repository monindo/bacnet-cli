# Audit a site before handover

Before you hand a site over, find what commissioning left behind: overrides at a manual priority, objects out of
service, faults, alarms, clocks that drift. These commands only read the devices. `--read-only` makes sure of it.

## Survey the site

1. Check the settings of the computer:

```
bacnet --site plant --read-only doctor
```

2. Survey the site. `--deep` also reads the object list of each device and runs the health checks. `--report`
   writes a report for the customer, in HTML or Markdown:

```
bacnet --site plant --read-only survey --deep --report survey.html
```

The table lists the devices, the networks, the routers and the findings. The exit code is 6 when a device did not
answer; the report names it.

## Find the overrides

3. List the commandable objects that have a value at priority 8, manual operator:

```
bacnet --site plant --read-only audit overrides --all
```

4. Give other priorities when the site uses them, for example 1 (manual life safety) and 5 (critical equipment
   control):

```
bacnet --site plant --read-only audit overrides --all --priorities 1,5,8
```

The same command lists the objects out of service. Ask the owner of each override if it must stay. Release one with
`relinquish` only after that approval.

## Check the health of the devices

5. Find the devices that do not answer, slow answers, clocks that drift, and objects in fault:

```
bacnet --site plant --read-only audit health --all --slow 2s --drift 30s
```

6. Read the active alarms of every device:

```
bacnet --site plant --read-only alarms --all
```

## Keep a snapshot

7. Take a snapshot of the site at handover. Keep it with the report:

```
bacnet --site plant --read-only snapshot --all --file handover.json
```

8. Later, compare the site with it. The result lists each object and property that was added, removed or changed:

```
bacnet --site plant --read-only diff handover.json --live
```

`diff` ignores `local-date` and `local-time`. Add `--ignore present-value` to see only the configuration. In
JSON, `equal` is `true` when nothing changed.

## Related

- [Output](../reference/output.md): the JSON of each command.
- [Snapshot, reports of the checks and backup set](../reference/files.md): the snapshot file.

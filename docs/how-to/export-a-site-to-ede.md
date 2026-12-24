# Export a site to EDE files

An EDE set lists the objects of devices in CSV files. Use it to give the points of a site to an integrator, to
compare two surveys, or to start a simulator. The export only reads the devices.

## Export the devices

1. Choose the devices. To export every device that answers a Who-Is, give `--all`:

```
bacnet ede export --all --dir site-ede --prefix Plant
```

```
Who-Is, waiting 3s for the answers
device 1001: reading its objects
DEVICE  POINTS  RESULT
1001    42      ok
wrote 42 points to site-ede/Plant_EDE.csv and the three other files of the set
```

2. Or give the devices, by instance, name, alias or address:

```
bacnet ede export 1001 1002 @"Boiler room" --dir site-ede --prefix Plant
```

The command writes four files with the prefix: `Plant_EDE.csv` (the objects), `Plant_StateTexts.csv`,
`Plant_Units.csv` and `Plant_ObjTypes.csv`.

When a device does not answer, or has more than `--max-points` objects (default 10000), the command writes the other
devices and exits with code 6. The table gives the error of each device that failed.

## Write over an export

The command does not write over a set that exists. Give `--force`, or choose another directory or prefix:

```
bacnet ede export --all --dir site-ede --prefix Plant --force
```

## Check a set

Check an EDE set before you use it, also a set that you get from another tool:

```
bacnet ede check site-ede Plant
```

```
DEVICE  NAME         OBJECTS  ISSUES
1001    Boiler room  42       0
1 devices, 43 points, 0 warnings, 0 issues
```

The exit code says the result:

- 0: the set is clean.
- 6: the set has warnings or issues. Each line gives the file, the row and the column, or the device and the
  object.
- 2: the set cannot be read.

Give `--charset` for a set that is not in UTF-8, such as `--charset windows-1252`.

## Simulate the exported site

Start a simulator from the set, on a test network:

```
bacnet --bind 192.0.2.30 sim --ede site-ede --prefix Plant --device 1001
```

To simulate every device of the set behind one gateway, give `--gateway`, `--network` and `--virtual-network` in
place of `--device`. See `sim` in the [Command reference](../reference/commands.md#bacnet-sim).

## Related pages

- A first simulation, step by step: [Read your first value](../tutorials/read-your-first-value.md).
- [Command reference](../reference/commands.md): `ede export`, `ede check` and `sim`.

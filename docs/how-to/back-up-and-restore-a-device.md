# Back up and restore a device

`backup` reads the configuration files of a device into a directory, with the procedure of the BACnet standard.
`restore` writes them back. Both send requests that change the state of the device, so they ask before they start.
Use them before a firmware update, or to copy a configuration to a spare device of the same model.

The device must support backup and restore. Many devices need a password for it.

## Give the password

1. Put the password in a file that only you can read. The command never takes a password as an argument:

```bash
umask 077
printf '%s' 'the-password' > ~/.config/bacnet/plant-1001.pass
```

2. Name the file in the site profile, with its full path:

```yaml
passwords:
  "1001": { file: "/home/me/.config/bacnet/plant-1001.pass" }
```

The key is the device as you give it to the command (an instance or an alias), or `default` for every device. A
password can also come from an environment variable, `{ env: BACNET_PASSWORD_1001 }`, or from a question on the
terminal, `{ prompt: true }`. Without an entry in the profile, the command reads the environment variable
`BACNET_DEVICE_PASSWORD`.

## Back up

3. Make the plan, and send nothing:

```
bacnet --site plant --dry-run backup 1001 --dir backup-1001
```

4. Run it. The command asks one question:

```
bacnet --site plant backup 1001 --dir backup-1001
```

The command sends start-backup, reads each file of Configuration_Files, then sends end-backup. When a read fails,
or when you press Ctrl+C, it still sends end-backup. The directory gets `backup.json` and one file for each File
object. See [Snapshot, reports of the checks and backup set](../reference/files.md#backup-set).

## Restore

5. Make the plan:

```
bacnet --site plant --dry-run restore 1001 --dir backup-1001
```

6. Run it:

```
bacnet --site plant restore 1001 --dir backup-1001
```

The command checks the SHA-256 of each file first, and refuses a set of another device. It sends start-restore,
writes each file, then sends end-restore. When a write fails, or when you press Ctrl+C, it sends abort-restore.
After the restore, it waits until the device is idle and reads Last_Restore_Time.

## Read the result

- Exit code 0: the procedure ended and the device is idle.
- Exit code 4: the device refused a request, such as a wrong password. The message gives its error.
- Exit code 6: the procedure ended, but the device did not come back to idle. Check the device.
- Each request is in the audit trail, with the source of the password, never the password.

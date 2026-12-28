# Use the less common services

Do this to use a BACnet service that few devices have: group writes, text messages, vendor services, life safety
operations, device identities, audit logs and access tokens.

A device that does not have a service answers with an error or a reject, with exit code 4. Each command that changes a
device shows its request and asks for a confirmation. Use `--dry-run` first: it sends nothing.

## Write to a control group

Channel objects of several devices listen to a group number, and pass a value on to their members. One request can set
a lighting scene.

1. Read the group numbers and the channel of a Channel object:

   ```
   bacnet --site plant read 1001 channel,1 control-groups channel-number
   ```

2. Send the values to the group in one device. Channel 3 gets 75, and channel 4 gets a relinquish:

   ```
   bacnet --site plant write-group 7 3=75 4=null --to 1001 --priority 10
   ```

3. Or send them to every device:

   ```
   bacnet --site plant write-group 7 3=75 --everyone --priority 10
   ```

4. Read a member of the channel. No device answers a group write, so only a read shows the result.

A plain number is a REAL. For another datatype, write it first: `3=unsigned:2`, `3=enumerated:1`, `3=text:Night`. To use
another priority for one channel, add it: `3=75@8`.

## Send a text message

```
bacnet --site plant text-message 1001 "Filter change at 14:00" --urgent
```

The device shows or handles the text in its own way. `--class` gives the class of the message, a number or a text.

## Call a service of a vendor

Only the documentation of the vendor says what a service does and which parameters it needs. Give the vendor identifier,
the number of the service and the parameters in the [JSON form of a value](../reference/output.md#values):

```
bacnet --site plant private-transfer 1001 999 5 --params '{"type":"real","value":21.5}'
```

The `result:` line gives the result block of the device.

## Silence or reset a life safety alarm

Such a device protects people. Do this only when the person who is responsible for it asked for it.

```
bacnet --site plant life-safety 1001 silence life-safety-zone,1 --source "J. Doe"
bacnet --site plant life-safety 1001 reset-alarm life-safety-zone,1 --source "J. Doe"
```

Without the object, the operation applies to every life safety object of the device.

## Give a new device its identity

A new device without an instance sends its vendor, its model and its serial number.

1. Wait for its request:

   ```
   bacnet --site plant --output jsonl listen --messages --duration 5m
   ```

2. Find a free instance: `bacnet --site plant discover`.
3. Give the instance to the device that you saw. Every device gets the request; only that one uses it:

   ```
   bacnet --site plant you-are --vendor 999 --model "VAV-2" --serial A1234 --instance 1200
   ```

4. Check the result: `bacnet --site plant discover 1200-1200`.

`who-am-i` sends the request of such a device, to test a supervisor.

## Set the clock of every device

```
bacnet --site plant time-sync --everyone --utc
bacnet --site plant time-sync --all --check
```

The first command sends one broadcast on the local network. The second one shows the drift of each clock after it.

## Ask an audit log who did what

An Audit Log object records the operations on devices. Ask for those on one target, or those of one source:

```
bacnet --site plant audit-query 1001 audit-log,1 --target 1002 --operation write --result failed
bacnet --site plant audit-query 1001 audit-log,1 --source 12 --limit 50
```

For the changes that you made with this command, use `bacnet audit log`.

## Report an operation to an audit log

A device with an audit log also takes reports. Report a change that another tool made on device 1002:

```
bacnet --site plant audit-notify 1001 --operation write --source 12 --target 1002 --object av:10 --property pv --value 21.5 --dry-run
bacnet --site plant audit-notify 1001 --operation write --source 12 --target 1002 --object av:10 --property pv --value 21.5
```

`--source` is the device that made the change. For an operation that failed, add `--error property:write-access-denied`. The
device cannot check a report: report only what happened.

## Get an access token

An authorization server gives a token that lets a client use a device for a time:

```
bacnet --site plant auth-token 1001 --client 12 --audience 1002 --scope-bit 0 --out token.json
```

The token file is a secret: only you can read it. The command never shows the signature.

Check the signature with the public key of the authorization server, in PEM or DER:

```
bacnet --site plant auth-token 1001 --client 12 --audience 1002 --scope-bit 0 --verify-with server.pem --out token.json
```

When the signature is not valid, the command keeps no token and stops with exit code 4. Without the key file, use
`--verify-from 1002`: it reads the key that device 1002 trusts. This shows that device 1002 can accept the token. It does not
show who made the token, because the key comes from the network.

An audience can be a group of devices, a negative number. For every device, write `--audience=-1`.

## Related

- [Command reference](../reference/commands.md): every option of these commands.
- [Safety rules](../explanation/safety.md#a-request-to-every-device): what a request to every device means.
- [Receive alarm notifications](receive-alarm-notifications.md): `listen` and its port.

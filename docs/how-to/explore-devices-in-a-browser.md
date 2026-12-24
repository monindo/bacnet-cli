# Explore devices in a browser

Use `bacnet ui` to see the devices of a site in a web browser: their objects, values, priority arrays, trend logs and
alarms. You can also write a value or relinquish a command. The page asks for your confirmation before each change.

The page runs on your computer only. It uses the same network settings, site profile and safety rules as the other
commands.

## Open the explorer

1. Start the explorer with the settings of your site:

```
bacnet --site plant ui
```

2. Read the address that the command writes. It holds the key of this session:

```
http://127.0.0.1:52817/?token=3f9c…
ui: open the address above in a browser of this computer. It holds the key of this session: do not share it.
```

3. Open the address in a browser of the same computer.

4. Press Ctrl+C in the terminal to stop the explorer. The address stops working.

To use a fixed port, give `--listen 127.0.0.1:8080`. The explorer refuses an address that is not a loopback address.

## Read a device

1. Click **Discover** to find the devices. To add a device that does not answer a discovery, type its instance or
   its address, then click **Add**.
2. Click a device to list its objects, with their present values and status.
3. Type in **Filter** to show only the objects whose identifier or name contains the text.
4. Select **Live (10 s)** to read the values again every 10 seconds.
5. Click an object to read all its properties. A commandable object also shows its priority array.
6. For a Trend Log object, choose the number of records, then click **Read**. The page draws the numeric values.
7. Click **Alarms** to read the active alarms and events of the device.

## Write a value

1. Click a commandable object.
2. Type the value under the priority array, such as `21.5`, `active` or `null`.
3. Choose a write priority. The page never chooses one for you.
4. Click **Write…**. The page reads the value before, and shows the change.
5. Read the change, then click **Send**, or **Cancel** to send nothing.

To remove a command, click **Relinquish** next to its priority, then confirm.

The change goes to the device only if the value before did not change since the page showed it. Each change goes to
the audit trail with `via` set to `ui`. With a read-only site profile, the page refuses every change.

## Use the explorer from another computer

The explorer accepts connections from the same computer only. To use it from another computer, open an SSH tunnel to
the computer that runs it:

1. On the computer that runs `bacnet ui`, start the explorer on a fixed port:

```
bacnet --site plant ui --listen 127.0.0.1:8080
```

2. On your computer, open the tunnel:

```
ssh -L 8080:127.0.0.1:8080 user@192.0.2.20
```

3. On your computer, open the address that `bacnet ui` wrote. Its port is 8080.

## Related

- [Safety rules](../explanation/safety.md#the-web-explorer): how the page protects the session and the changes.
- [Use a site profile](use-a-site-profile.md): the network settings, the aliases and the read-only lock.
- [Commands](../reference/commands.md): the options of `ui`.

# Receive alarm notifications

Do this to see on your computer the alarm and event notifications of a device. You add your computer to a
Notification Class, listen, and remove your computer again.

The examples use device 1001, Notification Class 10, and a computer with the address 192.0.2.10.

## Find the class and its destinations

1. Read the Notification Class of the object:

   ```
   bacnet --site plant read 1001 ai:1 notification-class
   ```

2. Show the destinations of that class:

   ```
   bacnet --site plant recipients show 1001 10
   ```

## Add your computer

3. Show the change. It sends nothing:

   ```
   bacnet --site plant --dry-run recipients add 1001 10 192.0.2.10 --process-id 7
   ```

4. Send it. The command asks for a confirmation:

   ```
   bacnet --site plant recipients add 1001 10 192.0.2.10 --process-id 7
   ```

   For an address with another UDP port, give `192.0.2.10:47809`. Add `--transitions to-offnormal` to receive
   only one kind of change. Add `--confirmed` to ask for confirmed notifications. Some devices send no confirmed
   notification to an address that they did not learn before.

## Listen

5. Listen on the UDP port of the destination:

   ```
   bacnet --site plant listen --duration 10m
   ```

   The command stops after `--duration` (60 s by default), after `--count` notifications, or with Ctrl+C.

6. To acknowledge an alarm while `listen` runs, use a second terminal, another port and the address of the device:

   ```
   bacnet --site plant --port 47809 alarms 192.0.2.30
   bacnet --site plant --port 47809 ack 192.0.2.30 ai:1 to-offnormal
   ```

## Remove your computer

7. Remove the destination. The device keeps it until you do:

   ```
   bacnet --site plant recipients remove 1001 10 192.0.2.10
   ```

## When nothing arrives

- Check the event: `bacnet alarms 1001`. Without a change of the event state, the device sends nothing.
- Check the address, the port, the transitions, the days and the time window of the destination.
- Check the firewall of your computer.

See [Commands](../reference/commands.md) for every option.

# Let clients manage a serve device

Do this to publish files with `bacnet serve`, and to let a BACnet client write them, create objects, or restart a device.
Nobody may do any of it by default. BACnet/IP has no authentication: use this on a network that you trust.

The examples use a device 4100 on 192.0.2.10, and a client on 192.0.2.20.

## Publish a file

1. Add a File object to `serve.yaml`:

   ```yaml
   device: { instance: 4100, name: Server room }
   objects:
     - { id: "file,1", name: Operating manual, file: { path: manual.pdf, type: application/pdf } }
   ```

2. Check the file, then start `serve`:

   ```
   bacnet serve serve.yaml --check
   bacnet --bind 192.0.2.10 serve serve.yaml
   ```

3. Read it from the client:

   ```
   bacnet --bind 192.0.2.20 file get 4100 file,1 manual.pdf
   ```

After a change of `manual.pdf`, reload `serve`: it reads the file again.

## Let a client write a file

4. Name the client, make the object `writable`, and give a directory for the content:

   ```yaml
   device: { instance: 4100, name: Server room }
   writes: { allow-from: [192.0.2.20] }
   state-dir: /var/lib/bacnet
   objects:
     - { id: "file,2", name: Shift notes, writable: true, file: { max-size: 65536 } }
   ```

5. Write it from the client:

   ```
   bacnet --bind 192.0.2.20 file put 4100 file,2 notes.txt
   ```

`serve` never writes to a path of the computer. Read the content back with `file get`. The new content
replaces all of the old content, also when it is shorter.

## Let a client create objects

6. Name the client in `object-management`, and in `writes` to let it write the values:

   ```yaml
   device: { instance: 4100, name: Server room }
   writes: { allow-from: [192.0.2.20] }
   object-management: { allow-from: [192.0.2.20], max-objects: 20 }
   state-dir: /var/lib/bacnet
   objects:
     - { id: "ai:1", name: Room temperature, value: 20 }
   ```

7. Create an object, write it, then delete it:

   ```
   bacnet --bind 192.0.2.20 create 4100 analog-value --instance 50
   bacnet --bind 192.0.2.20 write 4100 av:50 21.5
   bacnet --bind 192.0.2.20 delete 4100 av:50
   ```

A client cannot delete an object of your file.

## Let a client restart the device

8. Put a password of at most 20 characters in a file that only the user of `serve` can read. Then name the client:

   ```yaml
   device-control: { allow-from: [192.0.2.20], password: { file: control-password } }
   ```

9. Restart the device from the client. The command asks for the password on the terminal, or takes it from the
   environment variable `BACNET_DEVICE_PASSWORD` or the site profile:

   ```
   bacnet --bind 192.0.2.20 reinit 4100 warmstart
   ```

   `serve` writes `restart: device 4100: done`. The other devices of `serve` do not stop.

10. To silence the device for 5 minutes, then enable it before the end, give its address and its instance:

    ```
    bacnet --bind 192.0.2.20 dcc 4100 disable --duration 5
    bacnet --bind 192.0.2.20 dcc 192.0.2.10 enable --instance 4100
    ```

    A silenced device does not answer a discovery, so the second command needs both.

## When a request is refused

- Read the `writes:`, `objects:` and `device control:` lines of `serve`: the address of the client must be there.
- Read the `event:` lines: each refused request has one.
- When only some of the objects were created, `max-objects` is reached.
- For `device-control`, check that both sides use the same password.

## Related

- [Configuration of serve](../reference/serve-configuration.md#object-management): every key.
- [How serve shows failures and takes writes](../explanation/serve.md): why each function has its own lock.
- [Run serve as a service](run-serve-as-a-service.md): `state-dir` and the reload.

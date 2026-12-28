# Set up a test network: a BBMD and a BACnet/SC hub

Use `bacnet bbmd run` and `bacnet sc hub` to test devices and tools on a lab network: foreign-device registration
through a BBMD, and BACnet/SC through a hub with test certificates. Both run until Ctrl+C. Use them on a test network
only, never on a site network.

## Run a BBMD

1. Choose the interface of the BBMD. The other computers must reach its UDP port, 47808 by default.

2. Start the BBMD. It accepts at most 16 foreign devices by default:

```
bacnet --bind 192.0.2.10 bbmd run
```

```
2026-12-21T10:00:00Z  started  192.0.2.10:47808
```

3. Register a device or a tool as a foreign device of `192.0.2.10`. For example, read through the BBMD from another
   computer:

```
bacnet --bind 192.0.2.50 --bbmd 192.0.2.10 discover
```

4. Read the line that the BBMD writes for each foreign device:

```
2026-12-21T10:00:05Z  registered  192.0.2.50:47808  ttl 300s
```

5. Read the tables of the BBMD from another terminal:

```
bacnet --bind 192.0.2.50 bbmd show 192.0.2.10
```

6. Press Ctrl+C to stop the BBMD.

To join BBMDs of other subnets, give each one with `--peer`, and give each of them the same table:

```
bacnet --bind 192.0.2.10 bbmd run --peer 198.51.100.10 --peer 203.0.113.10
```

To join it to a BBMD of a device that lets the network change its table, write the entries from your computer. The
command reads the table, shows it before and after, and asks for a confirmation:

```
bacnet --bind 192.0.2.50 bbmd add 198.51.100.10 192.0.2.10
bacnet --bind 192.0.2.50 bbmd remove 198.51.100.10 192.0.2.10
```

`bbmd set` replaces the whole table, and `bbmd unregister` deletes a foreign device. Many devices refuse these requests:
use the tool of the vendor for them.

To register only the devices of one network, add `--allow-foreign 192.0.2.0/24`. Nobody can change the tables of
this BBMD from the network.

## Make test certificates

7. Make a CA, a certificate for the hub, and one for each node. Give the IP address of the hub after its name:

```
bacnet sc cert ./certs hub=192.0.2.10 node-1 node-2
```

The command writes `ca.pem`, `ca-key.pem`, and `NAME.pem` and `NAME-key.pem` for each name. The key files are
readable by you only. The certificates are valid 30 days; `--days` changes it.

8. To add a node later, run the command again with the same directory and a new name. It uses the CA of the
   directory, and never overwrites a file:

```
bacnet sc cert ./certs node-3
```

## Run a BACnet/SC hub

9. Start the hub on its address and port. Give the CA of the nodes, then the certificate and the key file of the
   hub:

```
bacnet sc hub --listen 192.0.2.10:4443 --ca certs/ca.pem certs/hub.pem certs/hub-key.pem
```

10. Write a BACnet/SC file for a node, `node-1.yaml`:

```yaml
hubs: [wss://192.0.2.10:4443]
certificate: certs/node-1.pem
key: { file: certs/node-1-key.pem }
ca: [certs/ca.pem]
device-uuid: 0b8f4c7e-3a52-4e0d-9c0b-5d1e2f3a4b5c
```

11. Read the device of the hub through BACnet/SC. Its instance is 4194302 by default:

```
bacnet --sc-profile node-1.yaml read 4194302 device,4194302 object-name
```

12. Read the nodes that are connected to the hub:

```
bacnet --sc-profile node-1.yaml read 4194302 network-port,1 sc-hub-function-connection-status
```

13. Press Ctrl+C to stop the hub.

## Related

- [Reach devices on another subnet](reach-devices-on-another-subnet.md): use a BBMD of a site.
- [Configuration files](../reference/configuration.md#bacnetsc-settings): the BACnet/SC settings of a node.
- [Commands](../reference/commands.md): every option of `bbmd run`, `sc hub` and `sc cert`.
- [Safety](../explanation/safety.md#test-networks): why these commands are for test networks.

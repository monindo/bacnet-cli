# Run serve as a service

This guide shows how to run `bacnet serve` all the time: as a systemd service on Linux, or in a container. In both,
`serve` runs as a user without privileges, reloads its file on SIGHUP and keeps the accepted writes in a state
directory.

You need a `serve` configuration file that passes `bacnet serve FILE --check`. The
[tutorial](../tutorials/publish-a-script-value.md) writes one, and the
[configuration reference](../reference/serve-configuration.md) gives every key.

## Before you start

- BACnet/IP has no authentication. Run `serve` on a network that you trust.
- `writes.allow-from` and `writable: true` are the two locks of a write. Give only the addresses of the workstations
  that must write.
- `--metrics` has no authentication. Give a loopback address or an address of a management network, and name the
  clients with `--metrics-allow-from`.
- Bind `serve` to the address of one interface, with `--bind`. The examples use `192.0.2.30`.

## Run it with systemd

1. Make a system user and the directories:

```
sudo useradd --system --home-dir /var/lib/bacnet --shell /usr/sbin/nologin bacnet
sudo mkdir -p /opt/bacnet /etc/bacnet
```

2. Put the self-contained jar of the command in `/opt/bacnet/bacnet.jar`.
3. Put the configuration in `/etc/bacnet/serve.yaml`, and its scripts next to it. Set `state-dir: /var/lib/bacnet` in
   the file to keep the accepted writes.
4. Check the file as the service user:

```
sudo -u bacnet java -jar /opt/bacnet/bacnet.jar serve /etc/bacnet/serve.yaml --check --output table
```

5. Save this unit as `/etc/systemd/system/bacnet-serve.service`. Change the address of `--bind`:

```ini
[Unit]
Description=bacnet serve: BACnet objects from scripts, files and HTTP
Wants=network-online.target
After=network-online.target

[Service]
Type=simple
User=bacnet
Group=bacnet
Environment=BACNET_CONFIG_DIR=/etc/bacnet BACNET_STATE_DIR=/var/lib/bacnet
ExecStart=/usr/bin/java -jar /opt/bacnet/bacnet.jar --bind 192.0.2.30 serve /etc/bacnet/serve.yaml
ExecReload=/bin/kill -HUP $MAINPID
SuccessExitStatus=143
Restart=on-failure
RestartSec=5s
StateDirectory=bacnet
NoNewPrivileges=yes
ProtectSystem=strict
ProtectHome=yes
PrivateTmp=yes
ReadWritePaths=/var/lib/bacnet
RestrictAddressFamilies=AF_INET AF_INET6 AF_UNIX AF_NETLINK

[Install]
WantedBy=multi-user.target
```

6. Start the service, and make it start at boot:

```
sudo systemctl daemon-reload
sudo systemctl enable --now bacnet-serve
```

7. Look at its lines:

```
journalctl -u bacnet-serve -f
```

The service is ready when the line `running: stop with Ctrl+C` comes.

The unit does these things:

- `ExecReload` sends SIGHUP: `systemctl reload bacnet-serve` reads the file again.
- `SuccessExitStatus=143`: `serve` ends with exit code 143 when systemd stops it with SIGTERM.
- `ProtectSystem=strict` makes the system read-only for `serve` and its scripts, except `/var/lib/bacnet`. If a
  script must write somewhere else, add the directory to `ReadWritePaths`.

## Run it in a container

The image has the `bacnet` command and a Java runtime. It runs `serve /etc/bacnet/serve.yaml` as user 10001. It
refuses writes and has no metrics, until you allow them.

### Get the image

Pull it. Replace `X.Y.Z` with a version. A tag exists only for the versions that were released with an image:

```
docker pull rg.fr-par.scw.cloud/monindo-public/bacnet-cli:X.Y.Z
docker tag rg.fr-par.scw.cloud/monindo-public/bacnet-cli:X.Y.Z bacnet-serve
```

The second command gives it the short name that this guide uses.

As an alternative, build it from the self-contained jar of a release:

1. Make a directory, and put the self-contained jar in it as `bacnet.jar`.
2. Save this text as `Dockerfile` in the same directory:

```dockerfile
# The bacnet command in a container, to run `bacnet serve` as a service. Put bacnet.jar (the self-contained jar
# of a release) next to this file, then: docker build -t bacnet-serve .
# The digest is the one of the multi-platform index.
FROM eclipse-temurin:21-jre-jammy@sha256:c49679030e6d840bd2ec87f6f0fe4bef44f788db4b80128c2b09f71563aa1a7f
RUN printf '#!/bin/sh\nexec java -jar /opt/bacnet/bacnet.jar "$@"\n' > /usr/local/bin/bacnet \
    && chmod 0755 /usr/local/bin/bacnet \
    && useradd --system --uid 10001 --user-group --create-home --home-dir /home/bacnet --shell /usr/sbin/nologin bacnet \
    && mkdir -p /etc/bacnet /opt/bacnet /var/lib/bacnet \
    && chown 10001:10001 /var/lib/bacnet \
    && chmod 0700 /var/lib/bacnet
# After mkdir: --chmod also sets the mode of a directory that COPY makes.
COPY --chmod=0644 bacnet.jar /opt/bacnet/bacnet.jar
ENV BACNET_CONFIG_DIR=/etc/bacnet BACNET_STATE_DIR=/var/lib/bacnet
USER 10001:10001
WORKDIR /home/bacnet
EXPOSE 47808/udp
ENTRYPOINT ["bacnet"]
CMD ["serve", "/etc/bacnet/serve.yaml"]
# Last, so that another version uses the layers above again.
ARG VERSION=dev
ARG REVISION=unknown
ARG CREATED=1970-01-01T00:00:00Z
LABEL org.opencontainers.image.title="bacnet-cli" \
      org.opencontainers.image.description="Find, read, write and simulate BACnet devices" \
      org.opencontainers.image.vendor="Monindo" \
      org.opencontainers.image.licenses="AGPL-3.0-only" \
      org.opencontainers.image.source="https://github.com/monindo/bacnet-cli" \
      org.opencontainers.image.version="$VERSION" \
      org.opencontainers.image.revision="$REVISION" \
      org.opencontainers.image.created="$CREATED" \
      org.opencontainers.image.base.name="docker.io/library/eclipse-temurin:21-jre-jammy"
```

3. Build the image:

```
docker build -t bacnet-serve .
```

From a checkout of the source, `mvn -B verify` and then `container/build.sh` do the same.

### Start it on a Linux host

1. Put `serve.yaml` and its scripts in a directory, for example `./etc`. Set `state-dir: /var/lib/bacnet` in the file.
2. Let user 10001 of the container read them. Scripts also need the right to run:

```
chmod 755 etc
chmod 644 etc/serve.yaml
```

3. Check the file in the container:

```
docker run --rm -v "$PWD/etc:/etc/bacnet:ro" bacnet-serve serve /etc/bacnet/serve.yaml --check --output table
```

4. Start the container. A BACnet client finds a device with a broadcast, and a published port does not carry
   broadcasts. So the container uses the network of the host:

```
docker run -d --name bacnet-serve --init --restart unless-stopped --network host \
    --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges \
    -v "$PWD/etc:/etc/bacnet:ro" -v bacnet-state:/var/lib/bacnet \
    bacnet-serve --bind 192.0.2.30 serve /etc/bacnet/serve.yaml
```

5. Look at its lines, read the file again, and stop it. The exit code after `docker stop` is 143:

```
docker logs -f bacnet-serve
docker kill --signal HUP bacnet-serve
docker stop bacnet-serve
```

- Keep `--init` if the file names programs. Without it, the child processes of a program that is stopped at its time
  limit stay in the process table until the container stops, and their number grows.
- Keep the volume `bacnet-state`. It holds the accepted writes. With `--read-only` and no volume, `serve` runs but
  cannot keep them.
- The options after the image name replace the default command. Give `serve` and the file again.

### Run it without the host network

On a Docker network, the container does not know its address before it starts. Set the wildcard address in the file.
It needs a broadcast address:

```yaml
device: { instance: 4100, name: Server room }
network: { bind: 0.0.0.0, broadcast: 255.255.255.255 }
state-dir: /var/lib/bacnet
objects:
  - { id: "analog-value,1", name: Setpoint, value: 21.5, writable: true }
```

Publish the port on one address of a network that you trust. Without an address, Docker publishes it on every network
of the computer:

```
docker run -d --name bacnet-serve --init \
    --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges \
    -p 192.0.2.30:47808:47808/udp \
    -v "$PWD/etc:/etc/bacnet:ro" -v bacnet-state:/var/lib/bacnet \
    bacnet-serve
```

- A client that knows the address can read: `bacnet --bind 192.0.2.50 read 192.0.2.30 av:1`.
- `discover` does not find the device.
- With a `foreign-device` section, `serve` registers with a BBMD, and `discover` through that BBMD finds the device.
  The address that it finds is the one that the BBMD sees. If Docker translates this address, a client may not
  reach it: in a test with Docker Desktop, `discover` found the device but a read of that address got no answer.

### Use BACnet/SC in a container

With a `secure-connect` section, `serve` opens a connection to the hub. It needs no published port and no host network.
Give the paths of the certificates as the container sees them, for example `/etc/bacnet/node.pem`.

User 10001 must be able to read the private key. A key usually has mode 0600: on a Linux host, give it to that user
with `sudo chown 10001:10001 etc/node-key.pem`. If `serve` cannot read the key, it stops and names the file.

If the hub does not answer at the start, `serve` tries again until it does. The `hub:` lines of `docker logs` tell why.

Writes stay refused. To let every node of the hub write the `writable` objects, set `writes.allow-secure-connect: true`.

### Allow writes in a container

**Warning:** with a published port, `serve` can see the address of the Docker gateway, for example `172.17.0.1`, in
place of the address of the client. If `writes.allow-from` has that address, every client that Docker shows with it
can write.

1. Before you allow an address, send a write from the client. `serve` refuses it.
2. Read the address in the `WRITE_DENIED` line of `docker logs bacnet-serve`.
3. If it is the address of the client, add it to `writes.allow-from`.
4. If it is the address of the gateway, do not add it. Use `--network host` on a Linux host, or run `serve` without a
   container.

### Docker Desktop

With Docker Desktop, on macOS or Windows, containers run in a virtual machine. `--network host` gives the network of
that machine, not the network of your computer. In a test on macOS with the default settings, a client on the same
computer got no answer from `serve` with `--network host`. Use a published port for tests, and a Linux host or no
container for a service. Windows is not tested.

### Add programs

The programs of the sources and of `on-write` run in the container. The image has `/bin/sh` and the usual commands of
Ubuntu. For other tools, build an image from this one:

```dockerfile
FROM bacnet-serve
USER root
RUN apt-get update && apt-get install -y --no-install-recommends jq && rm -rf /var/lib/apt/lists/*
USER 10001:10001
```

## Reload or restart

- Reload (SIGHUP, `systemctl reload`, or `--watch-config`): a change of the objects, of a source, of `on-write` or
  of the `writes` rules. The objects that did not change keep their values.
- Restart: a change of a `device` section, of the gateway, of the network sections, of `state-dir`, of `limits` or of the
  password of `device-control`.
  `serve` refuses the reload with a `reload: refused:` line and keeps the running configuration.
- A file with an error is refused: `serve` writes `reload: refused:` with the line and the column, and keeps the
  running configuration.

## Collect the metrics

1. Add `--metrics 127.0.0.1:9180` after `serve` in `ExecStart`, or in `docker run`.
2. Read them:

```
curl -s http://127.0.0.1:9180/metrics
```

To read them from another computer, give an address of a management network and name the client:
`--metrics 192.0.2.30:9180 --metrics-allow-from 192.0.2.50`. An address can be forged: this list does not replace a
network that you trust.

The metrics are in the [configuration reference](../reference/serve-configuration.md#metrics).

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
- `--metrics` has no authentication. Give a loopback address or an address of a management network.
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

The image is not published. Build it from the self-contained jar of a release.

1. Make a directory, and put the self-contained jar in it as `bacnet.jar`.
2. Save this text as `Dockerfile` in the same directory:

```dockerfile
# The bacnet command in a container, to run `bacnet serve` as a service. Put bacnet.jar (the self-contained jar
# of a release) next to this file, then: docker build -t bacnet-serve .
FROM eclipse-temurin:21-jre-noble
COPY bacnet.jar /opt/bacnet/bacnet.jar
RUN printf '#!/bin/sh\nexec java -jar /opt/bacnet/bacnet.jar "$@"\n' > /usr/local/bin/bacnet \
    && chmod 0755 /usr/local/bin/bacnet \
    && useradd --system --uid 10001 --create-home --home-dir /home/bacnet --shell /usr/sbin/nologin bacnet \
    && mkdir -p /etc/bacnet /var/lib/bacnet \
    && chown 10001:10001 /var/lib/bacnet
ENV BACNET_CONFIG_DIR=/etc/bacnet BACNET_STATE_DIR=/var/lib/bacnet
USER 10001:10001
WORKDIR /home/bacnet
EXPOSE 47808/udp
ENTRYPOINT ["bacnet"]
CMD ["serve", "/etc/bacnet/serve.yaml"]
```

3. Build the image:

```
docker build -t bacnet-serve .
```

4. Put `serve.yaml` and its scripts in a directory, for example `./etc`. Set `state-dir: /var/lib/bacnet` in the file.
5. Check the file in the container:

```
docker run --rm -v "$PWD/etc:/etc/bacnet:ro" bacnet-serve serve /etc/bacnet/serve.yaml --check --output table
```

6. Start the container. A BACnet client finds a device with a broadcast, so the container uses the network of the
   host:

```
docker run -d --name bacnet-serve --restart unless-stopped --network host \
    -v "$PWD/etc:/etc/bacnet:ro" -v bacnet-state:/var/lib/bacnet \
    bacnet-serve --bind 192.0.2.30 serve /etc/bacnet/serve.yaml
```

7. Look at its lines, read the file again, and stop it:

```
docker logs -f bacnet-serve
docker kill --signal HUP bacnet-serve
docker stop bacnet-serve
```

The image runs as user 10001, with no shell for the user. The base image has `/bin/sh` and the usual commands, for
the scripts of the sources. A script that needs other programs needs an image of your own, built from this one.

## Reload or restart

- Reload (SIGHUP, `systemctl reload`, or `--watch-config`): a change of the objects, of a source, of `on-write` or
  of `writes.allow-from`. The objects that did not change keep their values.
- Restart: a change of a `device` section, of the gateway, of the network sections, of `state-dir` or of `limits`.
  `serve` refuses the reload with a `reload: refused:` line and keeps the running configuration.
- A file with an error is refused: `serve` writes `reload: refused:` with the line and the column, and keeps the
  running configuration.

## Collect the metrics

1. Add `--metrics 127.0.0.1:9180` after `serve` in `ExecStart`, or in `docker run`.
2. Read them:

```
curl -s http://127.0.0.1:9180/metrics
```

The metrics are in the [configuration reference](../reference/serve-configuration.md#metrics).

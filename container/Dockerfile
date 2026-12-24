# The bacnet command in a container, to run `bacnet serve` as a service. Put bacnet.jar (the self-contained jar
# of a release) next to this file, then: docker build -t bacnet-serve .
# The digest is the one of the multi-platform index.
FROM eclipse-temurin:21-jre-noble@sha256:24993b031606539deb2743c4623a63285995177fcabbf8f99378a241dddab5f7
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
      org.opencontainers.image.base.name="docker.io/library/eclipse-temurin:21-jre-noble"

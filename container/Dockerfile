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

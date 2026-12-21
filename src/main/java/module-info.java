/**
 * The {@code bacnet} command. The module exports no package: its reference is the command reference, which
 * {@code bacnet describe} gives in JSON. The command classes are open to picocli only, which sets their options.
 */
module com.monindo.protocol.bacnet.cli {
    requires com.monindo.protocol.bacnet.client;
    requires com.monindo.protocol.bacnet.server;
    requires java.logging;
    requires java.net.http;
    requires jdk.httpserver;
    requires jdk.unsupported;
    requires info.picocli;
    requires org.snakeyaml.engine;

    opens com.monindo.protocol.bacnet.cli to info.picocli;
    opens com.monindo.protocol.bacnet.cli.command to info.picocli;
}

package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Dirs;
import com.monindo.protocol.bacnet.cli.config.Profiles;
import com.monindo.protocol.bacnet.cli.config.SiteCache;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Values;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

/**
 * {@code bacnet __complete}: the words that the completion scripts offer. It reads the cache and the site profiles
 * only, never the network, and prints only tokens of {@link Completion#TOKEN}, one on each line. It prints nothing
 * when it cannot answer.
 */
@Command(name = "__complete", hidden = true, description = "The words of the completion scripts.")
public final class CompleteCommand extends BaseCommand {

    @Parameters(index = "0", paramLabel = "KIND", description = "sites, devices or objects.")
    private String kind;

    @Parameters(index = "1", arity = "0..1", paramLabel = "DEVICE", description = "With objects: the device.")
    private String device;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public CompleteCommand(Context context) {
        super(context);
    }

    @Override
    public List<OutputFormat> outputs() {
        return List.of(OutputFormat.TABLE);
    }

    @Override
    public String schema() {
        return null;
    }

    @Override
    public Integer call() {
        List<String> words = new ArrayList<>();
        try {
            switch (kind) {
                case "sites" -> words.addAll(new Profiles(Dirs.of(context.host())).names());
                case "devices" -> {
                    for (SiteCache.Device d : context.session().cachedDevices()) {
                        words.add(String.valueOf(d.instance()));
                        d.name().ifPresent(n -> words.add("@" + n));
                    }
                }
                case "objects" -> instance(context.session()).ifPresent(i -> context.session().cachedObjects(i)
                        .ifPresent(list -> list.entries().forEach(e -> words.add(Values.object(e.object())))));
                default -> {
                    // nothing to offer
                }
            }
        } catch (CliException | IOException e) {
            return ExitCode.SUCCESS.code();
        }
        for (String w : words) {
            if (Completion.TOKEN.matcher(w).matches()) {
                context.println(w);
            }
        }
        return ExitCode.SUCCESS.code();
    }

    private OptionalInt instance(Session session) {
        if (device == null) {
            return OptionalInt.empty();
        }
        if (device.matches("[0-9]{1,7}")) {
            return OptionalInt.of(Integer.parseInt(device));
        }
        if (device.startsWith("@")) {
            String name = device.substring(1);
            Optional<SiteCache.Device> d = session.cachedDevices().stream()
                    .filter(c -> c.name().filter(name::equals).isPresent()).findFirst();
            return d.isPresent() ? OptionalInt.of(d.get().instance()) : OptionalInt.empty();
        }
        return OptionalInt.empty();
    }
}

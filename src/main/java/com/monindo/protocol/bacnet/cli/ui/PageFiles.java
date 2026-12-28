package com.monindo.protocol.bacnet.cli.ui;

import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The files of the page. The browser never names a path: it sends the content of a file and gets an identifier. Each
 * job has a private directory; what it writes there is a download. The directory of the session goes away at the end
 * of {@code ui}. Certificates, tokens and the states of simulated devices stay, in the directory {@code kept}.
 * Thread-safe.
 */
final class PageFiles implements Operations.Paths, AutoCloseable {

    /** The most octets of one upload. */
    static final long MAX_UPLOAD = 64L << 20;
    /** The most octets of all uploads. */
    static final long MAX_UPLOADS = 256L << 20;
    /** The most uploads. */
    static final int MAX_COUNT = 2000;
    /** The most files that one job offers. */
    static final int MAX_RESULTS = 2000;

    private static final String LOCK = "lock";
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}_][\\p{L}\\p{N} ._()+-]{0,127}");

    /**
     * A file that a job wrote.
     *
     * @param name its name, with its directory when it has one
     * @param path where it is
     * @param size its octets
     */
    record Result(String name, Path path, long size) {
    }

    private record Upload(String name, Path path) {
    }

    private final Path root;
    private final Path session;
    private final Path kept;
    private final List<Path> configurations;
    private final Map<String, Upload> uploads = new LinkedHashMap<>();
    private final Map<String, Path> jobs = new LinkedHashMap<>();
    private long total;
    private long last;
    private FileChannel lock;

    /**
     * The files of one run.
     *
     * @param root the directory of {@code ui} in the state directory
     * @param name the name of this run
     * @param configurations the {@code serve} configurations that the person named, absolute
     */
    PageFiles(Path root, String name, List<Path> configurations) {
        this.root = root;
        this.session = root.resolve("session-" + name);
        this.kept = root.resolve("kept");
        this.configurations = List.copyOf(configurations);
    }

    /**
     * Makes the directory of the session, and removes the ones of runs that ended without {@link #close()}: the lock
     * of a run goes away with its process.
     *
     * @throws IOException if the directory cannot be made
     */
    void open() throws IOException {
        SecureFiles.directories(session);
        for (Path old : list(root)) {
            if (name(old).startsWith("session-") && !old.equals(session) && free(old)) {
                delete(old);
            }
        }
        lock = FileChannel.open(session.resolve(LOCK), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        if (lock.tryLock() == null) {
            throw new IOException("the directory of the session is in use");
        }
    }

    private static boolean free(Path old) {
        if (!Files.isRegularFile(old.resolve(LOCK), LinkOption.NOFOLLOW_LINKS)) {
            return false; // a run that starts now has no lock yet
        }
        try (FileChannel c = FileChannel.open(old.resolve(LOCK), StandardOpenOption.WRITE); FileLock l = c.tryLock()) {
            return l != null;
        } catch (IOException | OverlappingFileLockException e) {
            return false;
        }
    }

    /** The directory of the files that stay, to show. */
    Path keptRoot() {
        return kept;
    }

    /**
     * Keeps the content of a file that the page sends.
     *
     * @param name the name that the person sees
     * @param in the content
     * @return the reference to give in the arguments of an operation
     * @throws IOException if it cannot be written
     * @throws IllegalArgumentException if the name or the size is not allowed
     */
    String upload(String name, InputStream in) throws IOException {
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("the name of the file is not allowed: use letters, digits, spaces and "
                    + ". _ ( ) + -, at most 128");
        }
        String id;
        long room;
        synchronized (this) {
            if (uploads.size() >= MAX_COUNT || total >= MAX_UPLOADS) {
                throw new IllegalArgumentException("the uploads are at their limit: start bacnet ui again");
            }
            id = Long.toString(++last);
            room = Math.min(MAX_UPLOAD, MAX_UPLOADS - total);
        }
        Path dir = session.resolve("uploads");
        SecureFiles.directories(dir);
        Path to = dir.resolve(id);
        long size = 0;
        try (OutputStream out = Files.newOutputStream(to, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            byte[] b = new byte[64 * 1024];
            for (int n = in.read(b); n >= 0; n = in.read(b)) {
                size += n;
                if (size > room) {
                    break;
                }
                out.write(b, 0, n);
            }
        }
        if (!keep(size, room)) {
            Files.deleteIfExists(to);
            throw new IllegalArgumentException("the file is too large: at most " + (MAX_UPLOAD >> 20) + " MiB, and "
                    + (MAX_UPLOADS >> 20) + " MiB for all files");
        }
        synchronized (this) {
            uploads.put("u:" + id, new Upload(name, to));
        }
        return "u:" + id;
    }

    /** Counts an upload; false when it, or another one that came at the same time, reached the limit. */
    private synchronized boolean keep(long size, long room) {
        if (size > room || total + size > MAX_UPLOADS) {
            return false;
        }
        total += size;
        return true;
    }

    /** Makes the private directory of a job. */
    Path workspace(String job) {
        Path dir = session.resolve("job-" + job);
        directories(dir);
        synchronized (this) {
            jobs.put(job, dir);
        }
        return dir;
    }

    /** The files that a job wrote: what it got is not one of them. */
    List<Result> results(String job) {
        Path dir;
        synchronized (this) {
            dir = jobs.get(job);
        }
        if (dir == null || !Files.isDirectory(dir)) {
            return List.of();
        }
        List<Result> out = new ArrayList<>();
        try (Stream<Path> s = Files.walk(dir, 4)) {
            for (Path p : (Iterable<Path>) s.sorted()::iterator) {
                Path in = dir.relativize(p);
                if (out.size() < MAX_RESULTS && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)
                        && !in.startsWith("input")) {
                    out.add(new Result(in.toString().replace('\\', '/'), p, Files.size(p)));
                }
            }
        } catch (IOException | UncheckedIOException e) {
            return List.copyOf(out);
        }
        return out;
    }

    /** Removes the directory of a job. */
    void forget(String job) {
        Path dir;
        synchronized (this) {
            dir = jobs.remove(job);
        }
        if (dir != null) {
            delete(dir);
        }
    }

    /** What is kept: area, name and files. */
    List<Map<String, Object>> keptList() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Path area : list(kept)) {
            for (Path set : list(area)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("area", name(area));
                m.put("name", name(set));
                m.put("files", Files.isDirectory(set, LinkOption.NOFOLLOW_LINKS)
                        ? list(set).stream().map(PageFiles::name).toList() : List.of());
                out.add(m);
            }
        }
        return out;
    }

    private static List<Path> list(Path dir) {
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.sorted().limit(MAX_RESULTS).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private static String name(Path p) {
        return String.valueOf(p.getFileName());
    }

    /** The file of a reference: {@code u:} an upload, {@code j:<job>/<file>} a result, {@code k:} a kept file. */
    private Upload source(String reference) {
        if (reference.startsWith("u:")) {
            synchronized (this) {
                Upload u = uploads.get(reference);
                if (u != null) {
                    return u;
                }
            }
        } else if (reference.startsWith("j:")) {
            int slash = reference.indexOf('/');
            if (slash > 0) {
                String file = reference.substring(slash + 1);
                for (Result r : results(reference.substring(2, slash))) {
                    if (r.name().equals(file)) {
                        return new Upload(name(r.path()), r.path());
                    }
                }
            }
        } else if (reference.startsWith("k:")) {
            for (Map<String, Object> set : keptList()) {
                for (Object f : (List<?>) set.get("files")) {
                    if (reference.equals("k:" + set.get("area") + "/" + set.get("name") + "/" + f)) {
                        return new Upload((String) f, kept.resolve((String) set.get("area")).resolve(
                                (String) set.get("name")).resolve((String) f));
                    }
                }
            }
        }
        throw new IllegalArgumentException("a file is not there any more: choose it again");
    }

    @Override
    public String file(String reference) {
        return source(reference).path().toString();
    }

    @Override
    public String set(List<String> references) {
        throw new IllegalStateException("a set needs the directory of a job");
    }

    @Override
    public String ede(List<String> references) {
        throw new IllegalStateException("a set needs the directory of a job");
    }

    @Override
    public String keptDirectory(String area, String name) {
        Path dir = kept.resolve(area).resolve(name);
        directories(dir);
        return dir.toString();
    }

    @Override
    public String keptFile(String area, String name) {
        Path dir = kept.resolve(area);
        directories(dir);
        return dir.resolve(name).toString();
    }

    @Override
    public String configuration(String number) {
        int n = Integer.parseInt(number);
        if (n >= configurations.size()) {
            throw new IllegalArgumentException("no such configuration");
        }
        return configurations.get(n).toString();
    }

    /** The configurations, to show. */
    List<String> configurations() {
        return configurations.stream().map(Path::toString).toList();
    }

    /** The paths of one job: a set is copied into its directory, with the names of the person. */
    Operations.Paths in(Path workspace) {
        return new Sets(workspace);
    }

    private final class Sets implements Operations.Paths {
        private final Path workspace;
        private int sets;

        Sets(Path workspace) {
            this.workspace = workspace;
        }

        private Path copy(List<String> references) {
            Path dir = workspace.resolve("input").resolve(Integer.toString(++sets));
            directories(dir);
            Set<String> names = new LinkedHashSet<>();
            for (String r : references) {
                Upload u = source(r);
                if (!names.add(u.name())) {
                    throw new IllegalArgumentException("two files of the set have the same name");
                }
                try {
                    Files.copy(u.path(), dir.resolve(u.name()), StandardCopyOption.COPY_ATTRIBUTES);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            return dir;
        }

        @Override
        public String file(String reference) {
            Upload u = source(reference);
            return copy(List.of(reference)).resolve(u.name()).toString();
        }

        @Override
        public String set(List<String> references) {
            return copy(references).toString();
        }

        @Override
        public String ede(List<String> references) {
            Path dir = copy(references);
            List<Path> main = list(dir).stream().filter(p -> name(p).endsWith("_EDE.csv")).toList();
            if (main.size() != 1) {
                throw new IllegalArgumentException("an EDE set has exactly one file whose name ends with _EDE.csv");
            }
            return main.get(0).toString();
        }

        @Override
        public String keptDirectory(String area, String name) {
            return PageFiles.this.keptDirectory(area, name);
        }

        @Override
        public String keptFile(String area, String name) {
            return PageFiles.this.keptFile(area, name);
        }

        @Override
        public String configuration(String number) {
            return PageFiles.this.configuration(number);
        }
    }

    /** The names to show in a command line, in the place of the paths. */
    Operations.Paths names() {
        return new Operations.Paths() {
            @Override
            public String file(String reference) {
                return source(reference).name();
            }

            @Override
            public String set(List<String> references) {
                references.forEach(PageFiles.this::source);
                return "FILES";
            }

            @Override
            public String ede(List<String> references) {
                return references.stream().map(r -> source(r).name()).filter(n -> n.endsWith("_EDE.csv")).findFirst()
                        .orElse("FILES");
            }

            @Override
            public String keptDirectory(String area, String name) {
                return name;
            }

            @Override
            public String keptFile(String area, String name) {
                return name;
            }

            @Override
            public String configuration(String number) {
                return PageFiles.this.configuration(number);
            }
        };
    }

    /** The result of a job, by its place in {@link #results}. */
    Optional<Result> result(String job, String place) {
        if (!place.matches("[0-9]{1,4}")) {
            return Optional.empty();
        }
        List<Result> all = results(job);
        int n = Integer.parseInt(place);
        return n < all.size() ? Optional.of(all.get(n)) : Optional.empty();
    }

    private static void directories(Path dir) {
        try {
            SecureFiles.directories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void delete(Path dir) {
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
                    Files.delete(d);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // The files stay in the state directory, which only the user can read.
        }
    }

    /** Removes the uploads and the results of this run. */
    @Override
    public void close() {
        if (lock != null) {
            try {
                lock.close();
            } catch (IOException e) {
                // The lock goes away with the process.
            }
        }
        delete(session);
    }
}

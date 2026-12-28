package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.FileRecordResult;
import com.monindo.protocol.bacnet.FileStreamResult;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The copy of the content of a File object, with AtomicReadFile and AtomicWriteFile, by stream or by record, in
 * requests that fit in one APDU of the device. A file with record access is kept on the disk as a JSON document
 * (schema {@value #RECORDS_SCHEMA}) with the records in Base64; a file with stream access is kept as its octets.
 */
final class FileTransfer {

    /** The schema of a local copy of a file with record access. */
    static final String RECORDS_SCHEMA = "bacnet-cli/file-records/1";
    /** The records asked for in one request. */
    static final int RECORDS_PER_REQUEST = 8;
    /** The octets of the headers in an AtomicReadFile or AtomicWriteFile request or answer. */
    static final int HEADERS = 24;

    private FileTransfer() {
    }

    /**
     * The content of a file: octets for stream access, records for record access.
     *
     * @param record whether the file has record access
     * @param octets the content of a file with stream access, else empty
     * @param records the records of a file with record access, else empty
     */
    record Content(boolean record, byte[] octets, List<byte[]> records) {

        /** The number of octets, or of records. */
        long size() {
            return record ? records.size() : octets.length;
        }

        /** What the size counts: {@code octets} or {@code records}. */
        String unit() {
            return record ? "records" : "octets";
        }

        /** The SHA-256 of the content: of the octets, or of the local JSON form of the records. */
        String sha256() {
            return FileTransfer.sha256(record ? localRecords(records) : octets);
        }

        /** The content as the local file holds it. */
        byte[] local() {
            return record ? localRecords(records) : octets;
        }
    }

    /**
     * Whether a File object has record access, from File_Access_Method.
     *
     * @param context the run
     * @param device the device
     * @param file the File object
     * @return {@code true} for record access, {@code false} for stream access
     * @throws CliException with {@link ExitCode#USAGE} when the object is not a File object
     */
    static boolean recordAccess(Context context, DeviceIdentifier device, ObjectIdentifier file)
            throws BACnetException, InterruptedException {
        if (!file.type().equals(ObjectType.FILE)) {
            throw new CliException(ExitCode.USAGE, Values.object(file) + " is not a File object");
        }
        List<PropertyResult> r = Reads.batch(context, device, List.of(Reads.ref(file,
                PropertyIdentifier.FILE_ACCESS_METHOD)));
        if (r.get(0).value().isEmpty() || !(r.get(0).value().get() instanceof BACnetValue.Enumerated e)) {
            throw new CliException(ExitCode.DEVICE_ERROR, "device " + device.instance() + " gives no "
                    + "File_Access_Method for " + Values.object(file)
                    + r.get(0).error().map(x -> " (" + Reads.errorText(x) + ")").orElse(""));
        }
        return e.value() == 0;
    }

    /** The octets of stream data in one request to a device: its largest APDU less the headers. */
    static int chunk(Context context, DeviceIdentifier device) {
        int apdu = context.session().client().knownDevice(device).map(DiscoveredDevice::maxApduLength)
                .orElse(480);
        return Math.max(32, apdu - HEADERS);
    }

    /**
     * Reads a whole file.
     *
     * @param context the run
     * @param device the device
     * @param file the File object
     * @param record whether it has record access
     * @param maxBytes the most octets
     * @return the content
     * @throws CliException with {@link ExitCode#PARTIAL} when the file is larger than {@code maxBytes}
     */
    static Content read(Context context, DeviceIdentifier device, ObjectIdentifier file, boolean record,
            long maxBytes) throws BACnetException, InterruptedException {
        return read(context, device, file, record, maxBytes, () -> { });
    }

    /** The same; {@code before} runs before each request, and can throw to stop the copy. */
    static Content read(Context context, DeviceIdentifier device, ObjectIdentifier file, boolean record,
            long maxBytes, Runnable before) throws BACnetException, InterruptedException {
        Session session = context.session();
        if (record) {
            List<byte[]> records = new ArrayList<>();
            long bytes = 0;
            long start = 0;
            while (true) {
                FileRecordResult r;
                before.run();
                try {
                    r = session.await(session.client().atomicReadFileRecords(device, file, start,
                            RECORDS_PER_REQUEST));
                } catch (BACnetErrorException e) {
                    if (start == 0 && e.error().errorCode().equals(ErrorCode.INVALID_FILE_START_POSITION)) {
                        break;
                    }
                    throw e;
                }
                for (BACnetValue.OctetString o : r.records()) {
                    bytes += o.octets().length;
                    if (records.size() >= Limits.FILE_RECORDS || bytes > maxBytes) {
                        throw tooLarge(device, file, maxBytes);
                    }
                    records.add(o.octets());
                }
                if (r.endOfFile() || r.records().isEmpty()) {
                    break;
                }
                start += r.records().size();
            }
            return new Content(true, new byte[0], records);
        }
        int chunk = chunk(context, device);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        long position = 0;
        while (true) {
            FileStreamResult r;
            before.run();
            try {
                r = session.await(session.client().atomicReadFile(device, file, position, chunk));
            } catch (BACnetErrorException e) {
                if (position == 0 && e.error().errorCode().equals(ErrorCode.INVALID_FILE_START_POSITION)) {
                    break;
                }
                throw e;
            }
            byte[] data = r.data().octets();
            if (out.size() + (long) data.length > maxBytes) {
                throw tooLarge(device, file, maxBytes);
            }
            out.write(data, 0, data.length);
            position += data.length;
            if (r.endOfFile() || data.length == 0) {
                break;
            }
        }
        return new Content(false, out.toByteArray(), List.of());
    }

    private static CliException tooLarge(DeviceIdentifier device, ObjectIdentifier file, long maxBytes) {
        return new CliException(ExitCode.PARTIAL, Values.object(file) + " of device " + device.instance()
                + " is larger than " + maxBytes + " octets (--max-size); nothing was written");
    }

    /**
     * Writes a whole file: empties it first (File_Size or Record_Count 0), then writes from the start.
     *
     * @param context the run
     * @param device the device
     * @param file the File object
     * @param content the content
     * @return a note when the device did not let the file be emptied, else {@code null}
     */
    static String write(Context context, DeviceIdentifier device, ObjectIdentifier file, Content content)
            throws BACnetException, InterruptedException {
        return write(context, device, file, content, () -> { });
    }

    /** The same; {@code before} runs before each request, and can throw to stop the copy. */
    static String write(Context context, DeviceIdentifier device, ObjectIdentifier file, Content content,
            Runnable before) throws BACnetException, InterruptedException {
        Session session = context.session();
        String note = null;
        PropertyIdentifier size = content.record() ? PropertyIdentifier.RECORD_COUNT : PropertyIdentifier.FILE_SIZE;
        before.run();
        try {
            session.await(session.client().writeProperty(device, file, PropertyReference.of(size),
                    new BACnetValue.Unsigned(0)));
        } catch (BACnetErrorException e) {
            long now = Reads.batch(context, device, List.of(Reads.ref(file, size))).get(0).value()
                    .filter(v -> v instanceof BACnetValue.Unsigned).map(v -> ((BACnetValue.Unsigned) v).value())
                    .orElse(Long.MAX_VALUE);
            long length = content.record() ? content.records().size() : content.octets().length;
            if (now > length) {
                context.note("error: the device does not empty the file (" + Reads.errorText(e.error()) + "), and the "
                        + "file is longer than the new content. Nothing was written.");
                throw e;
            }
            note = "the device does not empty the file (" + Reads.errorText(e.error()) + "); the new content is as "
                    + "long as the file or longer and replaces all of it";
        }
        put(context, device, file, content, before);
        return note;
    }

    /** Writes the content from the start of the file, and does not empty the file before. */
    static void put(Context context, DeviceIdentifier device, ObjectIdentifier file, Content content, Runnable before)
            throws BACnetException, InterruptedException {
        Session session = context.session();
        if (content.record()) {
            long start = 0;
            List<byte[]> records = content.records();
            for (int i = 0; i < records.size(); i += RECORDS_PER_REQUEST) {
                before.run();
                List<byte[]> part = records.subList(i, Math.min(records.size(), i + RECORDS_PER_REQUEST));
                session.await(session.client().atomicWriteFileRecords(device, file, start, part));
                start += part.size();
            }
            return;
        }
        int chunk = chunk(context, device);
        byte[] octets = content.octets();
        for (int pos = 0; pos < octets.length; pos += chunk) {
            before.run();
            byte[] part = java.util.Arrays.copyOfRange(octets, pos, Math.min(octets.length, pos + chunk));
            session.await(session.client().atomicWriteFile(device, file, pos, part));
        }
    }

    /** The local JSON form of records. */
    static byte[] localRecords(List<byte[]> records) {
        List<Object> list = new ArrayList<>();
        Base64.Encoder b64 = Base64.getEncoder();
        for (byte[] r : records) {
            list.add(b64.encodeToString(r));
        }
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("schema", RECORDS_SCHEMA);
        doc.put("records", list);
        return (Json.write(doc, true) + "\n").getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Reads a local copy of a file.
     *
     * @param path the file
     * @param record whether the File object has record access: the file is then the JSON form of records
     * @param maxBytes the most octets of the content
     * @return the content
     * @throws CliException with {@link ExitCode#USAGE} when the file cannot be read, is too large or is not valid
     */
    static Content readLocal(Path path, boolean record, long maxBytes) {
        long limit = record ? maxBytes * 4 / 3 + 4096 : maxBytes;
        byte[] bytes;
        if (!Files.isRegularFile(path)) {
            throw new CliException(ExitCode.USAGE, path + " is not a regular file");
        }
        try (InputStream in = Files.newInputStream(path)) {
            bytes = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, limit + 1));
        } catch (IOException e) {
            throw new CliException(ExitCode.USAGE, path + " cannot be read: " + SecureFiles.reason(e));
        }
        if (bytes.length > limit) {
            throw new CliException(ExitCode.USAGE, path + " is larger than " + maxBytes + " octets (--max-size)");
        }
        if (!record) {
            return new Content(false, bytes, List.of());
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        Map<String, Object> doc;
        try {
            doc = JsonReader.readObject(text, new JsonReader.Limits((int) Math.min(Integer.MAX_VALUE - 8, limit), 4,
                    Limits.FILE_RECORDS + 16, (int) Math.min(Integer.MAX_VALUE - 8, limit)));
        } catch (JsonException e) {
            throw new CliException(ExitCode.USAGE, path + " is not a JSON document of records: " + e.getMessage());
        }
        if (!RECORDS_SCHEMA.equals(doc.get("schema")) || !(doc.get("records") instanceof List<?> list)) {
            throw new CliException(ExitCode.USAGE, path + ": the File object has record access, so the file must "
                    + "be a document of schema " + RECORDS_SCHEMA + ", as 'bacnet file get' writes it");
        }
        List<byte[]> records = new ArrayList<>();
        long total = 0;
        for (Object o : list) {
            if (!(o instanceof String s)) {
                throw new CliException(ExitCode.USAGE, path + ": each record is a Base64 text");
            }
            byte[] r;
            try {
                r = Base64.getDecoder().decode(s);
            } catch (IllegalArgumentException e) {
                throw new CliException(ExitCode.USAGE, path + ": a record is not valid Base64");
            }
            total += r.length;
            if (total > maxBytes || records.size() >= Limits.FILE_RECORDS) {
                throw new CliException(ExitCode.USAGE, path + " is larger than " + maxBytes + " octets (--max-size)");
            }
            records.add(r);
        }
        return new Content(true, new byte[0], records);
    }

    /**
     * Writes a local file through a temporary file and a move.
     *
     * @param path the file
     * @param bytes the content
     * @param force whether an existing file is replaced
     * @throws CliException with {@link ExitCode#USAGE} when the file exists and {@code force} is not given, and with
     *         {@link ExitCode#INTERNAL} when it cannot be written
     */
    static void writeLocal(Path path, byte[] bytes, boolean force) {
        if (!force && Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new CliException(ExitCode.USAGE, path + " exists: give --force to replace it");
        }
        Path dir = path.toAbsolutePath().getParent();
        if (dir == null) {
            throw new CliException(ExitCode.USAGE, path + " is not a file");
        }
        Path tmp = dir.resolve(".bacnet-" + UUID.randomUUID() + ".tmp");
        try {
            Files.createDirectories(dir);
            try (OutputStream out = Files.newOutputStream(tmp, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE)) {
                out.write(bytes);
            }
            if (force) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } else {
                Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE);
            }
        } catch (FileAlreadyExistsException e) {
            throw new CliException(ExitCode.USAGE, path + " exists: give --force to replace it");
        } catch (IOException e) {
            throw new CliException(ExitCode.INTERNAL, path + " cannot be written: " + SecureFiles.reason(e));
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException e) {
                // the temporary file stays: nothing else to do
            }
        }
    }

    /** The SHA-256 of octets, in hexadecimal. */
    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
        }
    }
}

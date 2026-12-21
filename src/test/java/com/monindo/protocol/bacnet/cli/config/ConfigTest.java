package com.monindo.protocol.bacnet.cli.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Host;
import com.monindo.protocol.bacnet.cli.Network;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Durations, addresses, directories, files and profiles. */
class ConfigTest {

    @TempDir
    Path dir;

    private Host host(Map<String, String> env, String os) {
        return Host.of(env, dir.resolve("home"), os, q -> Optional.empty(), Network.udp(), Clock.systemUTC());
    }

    @Test
    void durations() {
        assertThat(Durations.parse("500ms")).contains(Duration.ofMillis(500));
        assertThat(Durations.parse("3")).contains(Duration.ofSeconds(3));
        assertThat(Durations.parse("2m")).contains(Duration.ofMinutes(2));
        assertThat(Durations.parse("1h")).contains(Duration.ofHours(1));
        assertThat(Durations.parse("30d")).contains(Duration.ofDays(30));
        assertThat(Durations.parse("1.5s")).isEmpty();
        assertThat(Durations.parse("-1s")).isEmpty();
        assertThat(Durations.parse("1234567890s")).isEmpty();
        assertThat(Durations.parse("")).isEmpty();
        assertThat(Durations.format(Duration.ofMillis(1500))).isEqualTo("1500ms");
        assertThat(Durations.format(Duration.ofSeconds(90))).isEqualTo("90s");
        assertThat(Durations.format(Duration.ofMinutes(2))).isEqualTo("2m");
        assertThat(Durations.format(Duration.ofHours(3))).isEqualTo("3h");
        assertThat(Durations.format(Duration.ofDays(2))).isEqualTo("2d");
        assertThat(Durations.within(Duration.ofSeconds(1), Duration.ZERO, Duration.ofSeconds(1))).isTrue();
        assertThat(Durations.within(Duration.ofSeconds(2), Duration.ZERO, Duration.ofSeconds(1))).isFalse();
    }

    @Test
    void addresses() throws Exception {
        assertThat(Addresses.literal("192.0.2.1", "x")).isEqualTo(InetAddress.getByName("192.0.2.1"));
        assertThat(Addresses.literal("2001:db8::1", "x").getAddress()).hasSize(16);
        assertThatThrownBy(() -> Addresses.literal("example.com", "--bind")).isInstanceOf(CliException.class)
                .hasMessageContaining("--bind");
        assertThatThrownBy(() -> Addresses.literal("999.0.0.1", "x")).isInstanceOf(CliException.class);
        assertThat(Addresses.literalWithPort("192.0.2.1:47809", "x").port()).hasValue(47809);
        assertThat(Addresses.literalWithPort("192.0.2.1", "x").port()).isEmpty();
        assertThat(Addresses.literalWithPort("[2001:db8::1]:47809", "x").port()).hasValue(47809);
        assertThat(Addresses.literalWithPort("[2001:db8::1]", "x").port()).isEmpty();
        assertThat(Addresses.literalWithPort("2001:db8::1", "x").port()).isEmpty();
        assertThatThrownBy(() -> Addresses.literalWithPort("192.0.2.1:70000", "x")).isInstanceOf(CliException.class);
        assertThatThrownBy(() -> Addresses.literalWithPort("[2001:db8::1", "x")).isInstanceOf(CliException.class);
        assertThatThrownBy(() -> Addresses.literalWithPort("192.0.2.1:x", "x")).isInstanceOf(CliException.class);
        assertThat(Addresses.socket("192.0.2.1", 47808, "x").getPort()).isEqualTo(47808);
        assertThat(Addresses.socket("192.0.2.1:47810", 47808, "x").getPort()).isEqualTo(47810);
        assertThat(Addresses.socket("[2001:db8::1]:47810", 47808, "x").getPort()).isEqualTo(47810);
        assertThat(Addresses.socket("localhost:47810", 47808, "x").getPort()).isEqualTo(47810);
        assertThatThrownBy(() -> Addresses.socket("no-such-host.invalid", 47808, "--bbmd"))
                .isInstanceOf(CliException.class).hasMessageContaining("--bbmd");
        assertThatThrownBy(() -> Addresses.socket("a:b:c", 47808, "x")).isInstanceOf(CliException.class);
        assertThatThrownBy(() -> Addresses.socket("", 47808, "x")).isInstanceOf(CliException.class);
    }

    @Test
    void directoriesFollowTheOperatingSystem() {
        Path home = dir.resolve("home");
        Dirs linux = Dirs.of(host(Map.of(), "Linux"));
        assertThat(linux.config()).isEqualTo(home.resolve(".config/bacnet"));
        assertThat(linux.state()).isEqualTo(home.resolve(".local/state/bacnet"));
        assertThat(linux.cache()).isEqualTo(home.resolve(".cache/bacnet"));
        Dirs xdg = Dirs.of(host(Map.of("XDG_CONFIG_HOME", "/x/config", "XDG_STATE_HOME", "relative",
                "XDG_CACHE_HOME", "/x/cache"), "Linux"));
        assertThat(xdg.config()).isEqualTo(Path.of("/x/config/bacnet"));
        assertThat(xdg.state()).isEqualTo(home.resolve(".local/state/bacnet"));
        Dirs mac = Dirs.of(host(Map.of(), "Mac OS X"));
        assertThat(mac.config()).isEqualTo(home.resolve("Library/Application Support/bacnet"));
        assertThat(mac.cache()).isEqualTo(home.resolve("Library/Caches/bacnet"));
        Dirs windows = Dirs.of(host(Map.of(), "Windows 11"));
        assertThat(windows.config()).isEqualTo(home.resolve("AppData/Roaming/bacnet"));
        assertThat(windows.state()).isEqualTo(home.resolve("AppData/Local/bacnet/state"));
        Dirs overridden = Dirs.of(host(Map.of(Dirs.CONFIG_ENV, "/c", Dirs.STATE_ENV, "/s"), "Linux"));
        assertThat(overridden.sites()).isEqualTo(Path.of("/c/sites"));
        assertThat(overridden.cache()).isEqualTo(Path.of("/s/cache"));
    }

    @Test
    void secureFilesAreOnlyForTheUser() throws IOException {
        Path f = dir.resolve("a/b/file.txt");
        SecureFiles.write(f, "hello");
        assertThat(SecureFiles.read(f, 100)).isEqualTo("hello");
        SecureFiles.write(f, "again");
        assertThat(SecureFiles.read(f, 100)).isEqualTo("again");
        assertThatThrownBy(() -> SecureFiles.read(f, 2)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> SecureFiles.read(dir.resolve("none"), 2)).isInstanceOf(NoSuchFileException.class);
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            assertThat(SecureFiles.posix(f)).isTrue();
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(f))).isEqualTo("rw-------");
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("a/b"))))
                    .isEqualTo("rwx------");
        }
    }

    @Test
    void profilesAreFilesOfTheSitesDirectory() throws IOException {
        Dirs dirs = new Dirs(dir.resolve("config"), dir.resolve("state"), dir.resolve("cache"));
        Profiles profiles = new Profiles(dirs);
        assertThat(profiles.names()).isEmpty();
        assertThat(profiles.defaultSite()).isEmpty();
        assertThatThrownBy(() -> profiles.load("plant")).isInstanceOf(CliException.class)
                .hasMessageContaining("bacnet site add");
        assertThatThrownBy(() -> profiles.file("../x")).isInstanceOf(CliException.class);
        SecureFiles.write(profiles.file("plant"), "read-only: true\n");
        SecureFiles.write(profiles.file("lab"), "default-priority: 9\n");
        SecureFiles.write(dirs.sites().resolve("notes.txt"), "x");
        assertThat(profiles.names()).containsExactly("lab", "plant");
        assertThat(profiles.load("plant").readOnly()).isTrue();
        profiles.setDefault(Optional.of("lab"));
        assertThat(profiles.defaultSite()).contains("lab");
        profiles.setDefault(Optional.empty());
        assertThat(profiles.defaultSite()).isEmpty();
        SecureFiles.write(dirs.config().resolve(Profiles.DEFAULT_FILE), "../bad\n");
        assertThatThrownBy(profiles::defaultSite).isInstanceOf(CliException.class);
    }

    @Test
    void addressesAreLiteralsWithAnOptionalPort() throws Exception {
        Addresses.HostPort hp = Addresses.literalWithPort("[fe80::1%1]:47809", "x");
        assertThat(hp.port()).hasValue(47809);
        assertThat(((java.net.Inet6Address) hp.address()).getScopeId()).isEqualTo(1);
        assertThat(hp.address()).isNotSameAs(hp.address()).isEqualTo(hp.address());
        assertThat(Addresses.literalWithPort("192.0.2.1", "x").port()).isEmpty();
        assertThat(Addresses.literalWithPort("2001:db8::1", "x").address().getHostAddress())
                .isEqualTo("2001:db8:0:0:0:0:0:1");
        assertThat(Addresses.socket("192.0.2.1", 47808, "x").getPort()).isEqualTo(47808);
        for (String bad : new String[] {"192.0.2.1:70000", "999.0.0.1", "[::1", "host name", ""}) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> Addresses.literalWithPort(bad, "x"))
                    .as(bad).isInstanceOf(com.monindo.protocol.bacnet.cli.CliException.class);
        }
    }
}

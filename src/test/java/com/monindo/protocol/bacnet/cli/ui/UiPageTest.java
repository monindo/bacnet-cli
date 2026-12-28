package com.monindo.protocol.bacnet.cli.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.json.JsonReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The files of the page: where the other software comes from, and what our own files never contain. */
class UiPageTest {

    private static final Path UI = Path.of("src/main/resources/com/monindo/protocol/bacnet/cli/ui");

    private static List<Path> own() throws IOException {
        try (Stream<Path> s = Files.list(UI)) {
            return s.filter(Files::isRegularFile).sorted().toList();
        }
    }

    private static Map<?, ?> bom() throws Exception {
        return JsonReader.readObject(Files.readString(UI.resolve("third-party/bom.json")));
    }

    @Test
    void theManifestHasTheHashOfEachVendoredFile() throws Exception {
        Set<String> listed = new TreeSet<>();
        for (Object c : (List<?>) bom().get("components")) {
            Map<?, ?> component = (Map<?, ?>) c;
            assertThat(component.get("purl")).asString().startsWith("pkg:npm/").endsWith("@" + component.get("version"));
            assertThat((List<?>) component.get("licenses")).isNotEmpty();
            for (Object f : (List<?>) component.get("components")) {
                Map<?, ?> file = (Map<?, ?>) f;
                String name = (String) file.get("name");
                byte[] hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(UI.resolve(name)));
                assertThat(((Map<?, ?>) ((List<?>) file.get("hashes")).get(0)).get("content")).as(name)
                        .isEqualTo(HexFormat.of().formatHex(hash));
                listed.add(name);
            }
        }
        try (Stream<Path> s = Files.list(UI.resolve("third-party"))) {
            assertThat(s.map(p -> "third-party/" + p.getFileName()).filter(n -> !n.equals("third-party/bom.json")))
                    .as("each vendored file is in the manifest").isSubsetOf(listed);
        }
    }

    @Test
    void theNoticeAndTheAboutViewGiveTheVersionsOfTheManifest() throws Exception {
        String notice = Files.readString(Path.of("NOTICE"));
        String about = Files.readString(UI.resolve("view-about.js"));
        for (Object c : (List<?>) bom().get("components")) {
            String version = (String) ((Map<?, ?>) c).get("version");
            assertThat(notice).contains(version);
            assertThat(about).contains(version);
        }
        assertThat(Path.of("licenses/MIT-vue.txt")).exists();
        assertThat(Path.of("licenses/MIT-vuetify.txt")).exists();
    }

    @Test
    void ourFilesNeverMakeMarkupOrCodeFromText() throws Exception {
        Pattern forbidden = Pattern.compile("innerHTML|outerHTML|insertAdjacentHTML|v-html|javascript:|\\beval\\b|"
                + "new Function|document\\.write|srcdoc|DOMParser|createContextualFragment|cssText");
        Pattern inline = Pattern.compile("\\bstyle:");
        for (Path p : own()) {
            assertThat(forbidden.matcher(Files.readString(p)).results().map(m -> p + ": " + m.group())).isEmpty();
            if (p.toString().endsWith(".js")) {
                assertThat(inline.matcher(Files.readString(p)).results().map(m -> p + ": inline style")).isEmpty();
            }
        }
    }

    @Test
    void coloursAndNamesAreInTheBrandFileOnly() throws Exception {
        Pattern colour = Pattern.compile("#[0-9a-fA-F]{6}\\b|#[0-9a-fA-F]{3}\\b|\\brgb\\([0-9]|\\bhsl\\(");
        for (Path p : own()) {
            String name = String.valueOf(p.getFileName());
            String text = Files.readString(p);
            if (!name.equals("brand.js") && !name.equals("icon.svg")) {
                assertThat(colour.matcher(text).results().map(m -> name + ": " + m.group())).isEmpty();
            }
            if (name.endsWith(".js") && !name.equals("brand.js")) {
                assertThat(text).as(name).doesNotContain("Monindo");
            }
        }
    }

    @Test
    void thePageLoadsItsOwnFilesOnly() throws Exception {
        for (Path p : own()) {
            String name = String.valueOf(p.getFileName());
            if (!name.equals("brand.js") && !name.equals("icon.svg")) {
                assertThat(Files.readString(p)).as(name).doesNotContain("http://", "https://", "@import", "url(");
            }
            Matcher m = Pattern.compile("from '\\./([a-z-]+\\.js)'").matcher(Files.readString(p));
            while (m.find()) {
                assertThat(UI.resolve(m.group(1))).exists();
            }
        }
    }

    /** A name that a module imports and that no module exports stops the whole page. */
    @Test
    void eachImportHasItsExport() throws Exception {
        Pattern imports = Pattern.compile("import \\{([^}]*)\\} from '\\./([a-z-]+\\.js)'");
        for (Path p : own()) {
            Matcher m = imports.matcher(Files.readString(p));
            while (m.find()) {
                String from = Files.readString(UI.resolve(m.group(2)));
                for (String n : m.group(1).split(",")) {
                    assertThat(from).as(p + " imports " + n.strip()).containsPattern("export (async )?(const|function) "
                            + n.strip() + "\\b");
                }
            }
        }
    }

    @Test
    void theFilesAreInTheJar() throws Exception {
        for (Path p : own()) {
            try (InputStream in = UiServer.class.getResourceAsStream(String.valueOf(p.getFileName()))) {
                assertThat(in).as(p.toString()).isNotNull();
                assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo(Files.readString(p));
            }
        }
    }
}

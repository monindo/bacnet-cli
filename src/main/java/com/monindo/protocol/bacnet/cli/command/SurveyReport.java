package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.BuildInfo;
import java.util.List;
import java.util.Map;

/** The Markdown and HTML forms of a survey. Every text of a device is escaped for the form. */
final class SurveyReport {

    private SurveyReport() {
    }

    /** The Markdown form. */
    static String markdown(Map<String, Object> doc) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Site survey\n\n");
        sb.append("- Taken: ").append(md(doc.get("taken"))).append('\n');
        sb.append("- Site: ").append(md(doc.get("site"))).append('\n');
        sb.append("- Local network: ").append(md(doc.get("localNetwork"))).append('\n');
        sb.append("- Networks: ").append(md(doc.get("networks"))).append('\n');
        sb.append("- Devices: ").append(((List<?>) doc.get("devices")).size()).append("\n\n");
        sb.append("## Devices\n\n| Device | Name | Vendor | Model | Firmware | Address | Objects |\n");
        sb.append("|---|---|---|---|---|---|---|\n");
        for (Object o : (List<?>) doc.get("devices")) {
            Map<?, ?> d = (Map<?, ?>) o;
            sb.append("| ").append(d.get("device")).append(" | ").append(md(d.get("name"))).append(" | ")
                    .append(md(d.get("vendor"))).append(" | ").append(md(d.get("model"))).append(" | ")
                    .append(md(d.get("firmware"))).append(" | ").append(md(d.get("address"))).append(" | ")
                    .append(md(d.get("objects"))).append(" |\n");
        }
        sb.append("\n## Vendors\n\n| Vendor | Devices |\n|---|---|\n");
        ((Map<?, ?>) doc.get("vendors")).forEach((k, v) -> sb.append("| ").append(md(k)).append(" | ").append(v)
                .append(" |\n"));
        sb.append("\n## Routers\n\n");
        List<?> routers = (List<?>) doc.get("routers");
        if (routers.isEmpty()) {
            sb.append("No router answered.\n");
        }
        for (Object o : routers) {
            Map<?, ?> r = (Map<?, ?>) o;
            sb.append("- ").append(md(r.get("address"))).append(": networks ").append(md(r.get("networks")))
                    .append('\n');
        }
        if (doc.get("bbmds") instanceof List<?> bbmds) {
            sb.append("\n## BBMDs\n\n");
            if (bbmds.isEmpty()) {
                sb.append("No device address gave a broadcast distribution table.\n");
            }
            for (Object o : bbmds) {
                Map<?, ?> b = (Map<?, ?>) o;
                sb.append("- ").append(md(b.get("address"))).append(": ").append(md(b.get("bdt"))).append('\n');
            }
        }
        sb.append("\n## Findings\n\n");
        List<?> findings = (List<?>) doc.get("findings");
        if (findings.isEmpty()) {
            sb.append("No finding.\n");
        }
        for (Object o : findings) {
            Map<?, ?> f = (Map<?, ?>) o;
            sb.append("- ").append(f.get("device") == null ? "Network" : "Device " + f.get("device")).append(", ")
                    .append(md(f.get("check"))).append(": ").append(md(f.get("detail"))).append('\n');
        }
        return sb.toString();
    }

    /** The HTML form: one page, no script, no external resource. */
    static String html(Map<String, Object> doc) {
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\">")
                .append("<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src "
                        + "'unsafe-inline'\">")
                .append("<title>Site survey</title><style>body{font-family:sans-serif;margin:2em}table{border-"
                        + "collapse:collapse}td,th{border:1px solid #999;padding:4px 8px;text-align:left}</style>"
                        + "</head><body>\n" + HEADER);
        sb.append("<h1>Site survey</h1>\n<ul>");
        sb.append("<li>Taken: ").append(h(doc.get("taken"))).append("</li>");
        sb.append("<li>Site: ").append(h(doc.get("site"))).append("</li>");
        sb.append("<li>Local network: ").append(h(doc.get("localNetwork"))).append("</li>");
        sb.append("<li>Networks: ").append(h(doc.get("networks"))).append("</li>");
        sb.append("<li>Devices: ").append(((List<?>) doc.get("devices")).size()).append("</li></ul>\n");
        sb.append("<h2>Devices</h2>\n<table><tr><th scope=\"col\">Device</th><th scope=\"col\">Name</th>"
                + "<th scope=\"col\">Vendor</th><th scope=\"col\">Model</th><th scope=\"col\">Firmware</th>"
                + "<th scope=\"col\">Address</th><th scope=\"col\">Objects</th></tr>\n");
        for (Object o : (List<?>) doc.get("devices")) {
            Map<?, ?> d = (Map<?, ?>) o;
            sb.append("<tr><td>").append(h(d.get("device"))).append("</td><td>").append(h(d.get("name")))
                    .append("</td><td>").append(h(d.get("vendor"))).append("</td><td>").append(h(d.get("model")))
                    .append("</td><td>").append(h(d.get("firmware"))).append("</td><td>")
                    .append(h(d.get("address"))).append("</td><td>").append(h(d.get("objects")))
                    .append("</td></tr>\n");
        }
        sb.append("</table>\n<h2>Routers</h2>\n<ul>");
        for (Object o : (List<?>) doc.get("routers")) {
            Map<?, ?> r = (Map<?, ?>) o;
            sb.append("<li>").append(h(r.get("address"))).append(": networks ").append(h(r.get("networks")))
                    .append("</li>");
        }
        sb.append("</ul>\n");
        if (doc.get("bbmds") instanceof List<?> bbmds) {
            sb.append("<h2>BBMDs</h2>\n<ul>");
            for (Object o : bbmds) {
                Map<?, ?> b = (Map<?, ?>) o;
                sb.append("<li>").append(h(b.get("address"))).append(": ").append(h(b.get("bdt"))).append("</li>");
            }
            sb.append("</ul>\n");
        }
        sb.append("<h2>Findings</h2>\n<ul>");
        List<?> findings = (List<?>) doc.get("findings");
        if (findings.isEmpty()) {
            sb.append("<li>No finding.</li>");
        }
        for (Object o : findings) {
            Map<?, ?> f = (Map<?, ?>) o;
            sb.append("<li>");
            if (f.get("device") == null) {
                sb.append("Network");
            } else {
                sb.append("Device ").append(h(f.get("device")));
            }
            sb.append(", ").append(h(f.get("check"))).append(": ").append(h(f.get("detail"))).append("</li>");
        }
        sb.append("</ul>\n");
        footer(sb, doc.get("taken"));
        sb.append("</body></html>\n");
        return sb.toString();
    }

    /** The first line of an HTML report: who makes the tool, and its name. */
    static final String HEADER = "<header><strong>Monindo</strong> bacnet</header>\n";

    /** The last line of an HTML report: the tool, its version and the date of the report. */
    static void footer(StringBuilder sb, Object date) {
        sb.append("<footer>Monindo bacnet ").append(h(BuildInfo.load().cli())).append(", ").append(h(date))
                .append("</footer>\n");
    }

    /** Text for a Markdown table cell: escaped, on one line. */
    static String md(Object o) {
        if (o == null) {
            return "-";
        }
        StringBuilder sb = new StringBuilder();
        for (char c : String.valueOf(o).toCharArray()) {
            if ("\\`*_{}[]()#+-.!|<>&".indexOf(c) >= 0) {
                sb.append('\\');
            }
            sb.append(c == '\n' || c == '\r' ? ' ' : c);
        }
        return sb.toString();
    }

    /** Text for HTML: escaped. */
    static String h(Object o) {
        if (o == null) {
            return "-";
        }
        StringBuilder sb = new StringBuilder();
        for (char c : String.valueOf(o).toCharArray()) {
            switch (c) {
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '&' -> sb.append("&amp;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }
}

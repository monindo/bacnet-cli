package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.output.Values;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * The reports of a checkout: HTML for a person, JUnit XML for a build server. Every text of a device or of the plan
 * is escaped.
 *
 * @param plan the file name of the plan
 * @param site the site
 * @param started when the checkout started
 * @param outcomes the outcome of each point
 * @param relinquished the relinquishes at the end
 */
record CheckoutReport(String plan, String site, Instant started, List<CheckoutCommand.Outcome> outcomes,
        List<CheckoutCommand.Relinquish> relinquished) {

    /** The number of points with this status. */
    long count(String status) {
        return outcomes.stream().filter(o -> o.status().equals(status)).count();
    }

    /** The HTML report: one page, no script, no external resource. */
    String html() {
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\">")
                .append("<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src "
                        + "'unsafe-inline'\">")
                .append("<title>Checkout report</title><style>body{font-family:sans-serif;margin:2em}table{border-"
                        + "collapse:collapse}td,th{border:1px solid #999;padding:4px 8px;text-align:left}"
                        + ".pass{color:#060}.fail,.error{color:#a00}</style></head><body>\n" + SurveyReport.HEADER);
        sb.append("<h1>Checkout report</h1>\n<ul><li>Plan: ").append(SurveyReport.h(plan)).append("</li><li>Site: ")
                .append(SurveyReport.h(site)).append("</li><li>Started: ").append(started).append("</li><li>")
                .append(count("pass")).append(" passed, ").append(count("fail")).append(" failed, ")
                .append(count("error")).append(" errors, ").append(count("not-run")).append(" not run</li></ul>\n");
        sb.append("<table><caption>Points</caption><tr><th scope=\"col\">Point</th><th scope=\"col\">Status</th>"
                + "<th scope=\"col\">Seconds</th><th scope=\"col\">What</th><th scope=\"col\">Detail</th></tr>\n");
        for (CheckoutCommand.Outcome o : outcomes) {
            sb.append("<tr><td>").append(o.point().index()).append("</td><td class=\"").append(SurveyReport.h(o.status()))
                    .append("\">").append(SurveyReport.h(o.status())).append("</td><td>").append(o.seconds()).append("</td><td>")
                    .append(SurveyReport.h(o.title())).append("</td><td>").append(SurveyReport.h(o.detail()))
                    .append("</td></tr>\n");
        }
        sb.append("</table>\n<h2>Relinquished at the end</h2>\n<ul>");
        if (relinquished.isEmpty()) {
            sb.append("<li>Nothing was commanded.</li>");
        }
        for (CheckoutCommand.Relinquish r : relinquished) {
            sb.append("<li>").append(SurveyReport.h(Values.object(r.change().object()))).append(" of device ")
                    .append(r.change().device().instance()).append(" at priority ")
                    .append(r.change().priority().map(p -> p.level()).orElse(0)).append(": ")
                    .append(r.error().map(e -> "failed: " + SurveyReport.h(e)).orElse("done")).append("</li>");
        }
        sb.append("</ul>\n");
        SurveyReport.footer(sb, started);
        sb.append("</body></html>\n");
        return sb.toString();
    }

    /** The JUnit XML report: one test suite, one test case for each point and one for the relinquishes. */
    String junit() {
        long failures = count("fail");
        long errors = count("error") + count("not-run") + (relinquished.stream().anyMatch(r -> r.error().isPresent())
                ? 1 : 0);
        double time = outcomes.stream().mapToDouble(CheckoutCommand.Outcome::seconds).sum();
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<testsuite name=\"").append(x("checkout " + plan)).append("\" tests=\"")
                .append(outcomes.size() + 1).append("\" failures=\"").append(failures).append("\" errors=\"")
                .append(errors).append("\" skipped=\"0\" time=\"").append(String.format(Locale.ROOT, "%.3f", time))
                .append("\" timestamp=\"").append(started).append("\">\n");
        for (CheckoutCommand.Outcome o : outcomes) {
            sb.append("  <testcase classname=\"").append(x("checkout." + plan)).append("\" name=\"")
                    .append(x("point " + o.point().index() + ": " + o.title())).append("\" time=\"")
                    .append(String.format(Locale.ROOT, "%.3f", o.seconds())).append("\">");
            switch (o.status()) {
                case "fail" -> sb.append("<failure message=\"").append(x(o.detail())).append("\"/>");
                case "error", "not-run" -> sb.append("<error message=\"").append(x(o.detail())).append("\"/>");
                default -> {
                }
            }
            sb.append("</testcase>\n");
        }
        sb.append("  <testcase classname=\"").append(x("checkout." + plan))
                .append("\" name=\"every command relinquished\" time=\"0.000\">");
        relinquished.stream().filter(r -> r.error().isPresent()).findFirst().ifPresent(r -> sb.append(
                "<error message=\"").append(x("relinquish of " + Values.object(r.change().object()) + " of device "
                + r.change().device().instance() + " failed: " + r.error().get())).append("\"/>"));
        sb.append("</testcase>\n</testsuite>\n");
        return sb.toString();
    }

    /** Text for an XML attribute: escaped, without the characters that XML 1.0 refuses. */
    static String x(String s) {
        StringBuilder sb = new StringBuilder();
        s.codePoints().forEach(c -> {
            switch (c) {
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '&' -> sb.append("&amp;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&apos;");
                default -> {
                    if (c == 0x9 || c == 0xA || c == 0xD || (c >= 0x20 && c <= 0xD7FF) || (c >= 0xE000 && c <= 0xFFFD)
                            || (c >= 0x10000 && c <= 0x10FFFF)) {
                        sb.appendCodePoint(c);
                    } else {
                        sb.append('?');
                    }
                }
            }
        });
        return sb.toString();
    }
}

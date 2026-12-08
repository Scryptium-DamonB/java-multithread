import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class LogSearchTest {
    public static void main(String[] args) throws Exception {
        Path log = Files.createTempFile("log-search-test-", ".log");
        try {
            check(log, "", List.of());
            check(log, entry(1, "203.0.113.42", "/index.html"), List.of(1L));
            check(log, entry(1, "203.0.113.42", "/index.html") + "\n", List.of(1L));
            check(log, entry(1, "203.0.113.420", "/203.0.113.42") + "\n"
                + entry(2, "198.51.100.1", "/203.0.113.42") + "\n", List.of());
            check(log, entry(1, "203.0.113.42", "/index.html") + "\n"
                + entry(2, "203.0.113.42", "/index.html") + "\n", List.of(1L, 2L));
            check(log, entry(1, "203.0.113.42", "/index.html") + "\r\n"
                + entry(2, "203.0.113.42", "/index.html") + "\r\n", List.of(1L, 2L));
            check(log, entry(1, "203.0.113.42", "/" + "x".repeat(20_000)) + "\n"
                + entry(2, "198.51.100.1", "/index.html") + "\n"
                + entry(3, "203.0.113.42", "/caf\u00e9"), List.of(1L, 3L));

            StringBuilder contents = new StringBuilder();
            List<Long> expected = new ArrayList<>();
            for (int line = 1; line <= 101; line++) {
                contents.append(entry(line, "203.0.113.42", "/file-" + line)).append('\n');
                expected.add((long) line);
                check(log, contents.toString(), expected);
                check(log, contents.substring(0, contents.length() - 1), expected);
            }
            System.out.println("All log search tests passed.");
        } finally {
            Files.deleteIfExists(log);
        }
    }

    private static String entry(int line, String ip, String file) {
        return line + " 2026-01-01T00:00:00 " + ip + " " + file;
    }

    private static void check(Path log, String contents, List<Long> expected) throws Exception {
        Files.writeString(log, contents, StandardCharsets.UTF_8);
        List<Long> single = LogSearch.searchSingle(log, "203.0.113.42");
        List<Long> parallel = LogSearch.searchParallel(log, "203.0.113.42");
        if (!single.equals(parallel) || !single.equals(expected)) {
            throw new AssertionError("Expected " + expected + ", single=" + single
                + ", parallel=" + parallel);
        }
    }
}

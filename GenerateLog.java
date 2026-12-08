import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

public class GenerateLog {
    private static final String[] FILES = {
        "/index.html", "/api/products", "/images/logo.png",
        "/styles/main.css", "/downloads/manual.pdf"
    };

    public static void main(String[] args) throws IOException {
        if (args.length > 2) {
            throw new IllegalArgumentException("Usage: java GenerateLog [output-file] [line-count]");
        }
        Path output = Path.of(args.length > 0 ? args[0] : "log/server.log");
        long count = args.length > 1 ? Long.parseLong(args[1]) : 1_000_000;
        if (count < 1) {
            throw new IllegalArgumentException("Line count must be positive.");
        }
        Path parent = output.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        LocalDateTime start = LocalDateTime.of(2026, 1, 1, 0, 0);
        DateTimeFormatter timestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

        try (BufferedWriter writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            for (long line = 1; line <= count; line++) {
                boolean target = line == 1 || line == count || line == count / 2
                    || line == count / 2 + 1 || line % 100_000 == 0;
                String ip = target ? "203.0.113.42" : "198.51.100." + (line % 254 + 1);
                writer.write(line + " " + start.plusSeconds(line - 1).format(timestamp)
                    + " " + ip + " " + FILES[(int) ((line - 1) % FILES.length)] + "\n");
            }
        }
        System.out.printf("Generated %,d lines (%,d bytes) in %s%n",
            count, Files.size(output), output);
    }
}

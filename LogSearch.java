import java.io.BufferedReader;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class LogSearch {
    public static void main(String[] args)
            throws IOException, InterruptedException, ExecutionException {
        if (args.length != 3
                || !(args[0].equals("single") || args[0].equals("parallel") || args[0].equals("both"))) {
            throw new IllegalArgumentException(
                "Usage: java LogSearch <single|parallel|both> <log-file> <ip-address>");
        }
        Path log = Path.of(args[1]);
        if (!args[0].equals("parallel")) {
            run("Single thread", log, args[2], false);
        }
        if (!args[0].equals("single")) {
            run("Two threads", log, args[2], true);
        }
    }

    private static void run(String label, Path log, String ip, boolean parallel)
            throws IOException, InterruptedException, ExecutionException {
        long start = System.nanoTime();
        List<Long> matches = parallel ? searchParallel(log, ip) : searchSingle(log, ip);
        double milliseconds = (System.nanoTime() - start) / 1_000_000.0;

        System.out.println(label + ":");
        for (long line : matches) {
            System.out.printf("Found %s at line %d%n", ip, line);
        }
        System.out.printf("Matches: %d%n", matches.size());
        System.out.printf(Locale.ROOT, "Search time: %.3f ms%n", milliseconds);
    }

    static List<Long> searchSingle(Path log, String ip) throws IOException {
        return searchRange(log, ip, 0, Files.size(log));
    }

    static List<Long> searchParallel(Path log, String ip)
            throws IOException, InterruptedException, ExecutionException {
        long size = Files.size(log);
        long midpoint;
        try (RandomAccessFile file = new RandomAccessFile(log.toFile(), "r")) {
            // Move the byte midpoint to a line boundary, so no line is split or searched twice.
            if (size == 0) {
                midpoint = 0;
            } else {
                file.seek(size / 2 == 0 ? 0 : size / 2 - 1);
                if (size / 2 != 0 && file.read() != '\n') {
                    file.readLine();
                }
                midpoint = file.getFilePointer();
            }
        }

        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<List<Long>> first = workers.submit(() -> searchRange(log, ip, 0, midpoint));
            Future<List<Long>> second = workers.submit(() -> searchRange(log, ip, midpoint, size));
            List<Long> matches = new ArrayList<>(first.get());
            matches.addAll(second.get());
            return matches;
        } finally {
            workers.shutdownNow();
        }
    }

    private static List<Long> searchRange(Path log, String ip, long start, long end)
            throws IOException {
        List<Long> matches = new ArrayList<>();
        try (FileChannel channel = FileChannel.open(log, StandardOpenOption.READ)) {
            channel.position(start);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new RangeInputStream(Channels.newInputStream(channel), end - start),
                    StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedIOException("Log search interrupted.");
                    }
                    int numberEnd = line.indexOf(' ');
                    int timestampEnd = line.indexOf(' ', numberEnd + 1);
                    int ipEnd = line.indexOf(' ', timestampEnd + 1);
                    int ipStart = timestampEnd + 1;
                    if (numberEnd > 0 && timestampEnd > numberEnd && ipEnd > timestampEnd
                            && ipEnd - ipStart == ip.length()
                            && line.regionMatches(ipStart, ip, 0, ip.length())) {
                        matches.add(Long.parseLong(line.substring(0, numberEnd)));
                    }
                }
            }
        }
        return matches;
    }

    // Bound the underlying stream before buffering, so each worker reads only its own half.
    private static class RangeInputStream extends FilterInputStream {
        private long remaining;

        RangeInputStream(InputStream input, long length) {
            super(input);
            remaining = length;
        }

        @Override
        public int read() throws IOException {
            if (remaining == 0) {
                return -1;
            }
            int value = in.read();
            if (value != -1) {
                remaining--;
            }
            return value;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            if (remaining == 0) {
                return -1;
            }
            int read = in.read(bytes, offset, (int) Math.min(length, remaining));
            if (read != -1) {
                remaining -= read;
            }
            return read;
        }
    }
}

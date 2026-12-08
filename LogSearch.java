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
import java.util.Scanner;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class LogSearch {
    private static final int MAX_THREADS = 4;

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: java LogSearch <log-file> <ip-address>");
        }

        int runs = promptForRuns();
        Path log = Path.of(args[0]);
        String ip = args[1];
        double[][] times = new double[runs][MAX_THREADS];
        List<Long> expectedMatches = null;

        for (int run = 0; run < runs; run++) {
            for (int threadCount = 1; threadCount <= MAX_THREADS; threadCount++) {
                long start = System.nanoTime();
                List<Long> matches = search(log, ip, threadCount);
                times[run][threadCount - 1] = (System.nanoTime() - start) / 1_000_000.0;
                if (expectedMatches == null) {
                    expectedMatches = matches;
                } else if (!expectedMatches.equals(matches)) {
                    throw new IllegalStateException(
                        threadCount + "-thread search returned different matches.");
                }
            }
        }

        printResults(times);
        System.out.printf("%nMatches for %s: %d%n", ip, expectedMatches.size());
        for (long line : expectedMatches) {
            System.out.printf("Found %s at line %d%n", ip, line);
        }
    }

    private static int promptForRuns() {
        try (Scanner input = new Scanner(System.in)) {
            while (true) {
                System.out.print("How many runs should be performed for each thread count? ");
                if (!input.hasNextLine()) {
                    throw new IllegalArgumentException("A positive run count is required.");
                }
                String value = input.nextLine().trim();
                try {
                    int runs = Integer.parseInt(value);
                    if (runs > 0) {
                        return runs;
                    }
                } catch (NumberFormatException ignored) {
                    // Re-prompt for non-numeric input.
                }
                System.out.println("Enter a positive whole number.");
            }
        }
    }

    private static void printResults(double[][] times) {
        System.out.printf("%n%-6s |", "Run");
        for (int threadCount = 1; threadCount <= MAX_THREADS; threadCount++) {
            System.out.printf(" %12s |", threadCount + " thread" + (threadCount == 1 ? "" : "s"));
        }
        System.out.println();
        System.out.println("-".repeat(69));

        double[] totals = new double[MAX_THREADS];
        for (int run = 0; run < times.length; run++) {
            System.out.printf("%-6d |", run + 1);
            for (int thread = 0; thread < MAX_THREADS; thread++) {
                System.out.printf(Locale.ROOT, " %9.3f ms |", times[run][thread]);
                totals[thread] += times[run][thread];
            }
            System.out.println();
        }

        System.out.println("-".repeat(69));
        System.out.printf("%-6s |", "Avg");
        for (double total : totals) {
            System.out.printf(Locale.ROOT, " %9.3f ms |", total / times.length);
        }
        System.out.println();
    }

    static List<Long> search(Path log, String ip, int threadCount)
            throws IOException, InterruptedException, ExecutionException {
        if (threadCount < 1 || threadCount > MAX_THREADS) {
            throw new IllegalArgumentException("Thread count must be between 1 and 4.");
        }

        long size = Files.size(log);
        long[] boundaries = findBoundaries(log, size, threadCount);
        ExecutorService workers = Executors.newFixedThreadPool(threadCount);
        try {
            List<Future<List<Long>>> results = new ArrayList<>();
            for (int i = 0; i < threadCount; i++) {
                long start = boundaries[i];
                long end = boundaries[i + 1];
                results.add(workers.submit(() -> searchRange(log, ip, start, end)));
            }

            List<Long> matches = new ArrayList<>();
            for (Future<List<Long>> result : results) {
                matches.addAll(result.get());
            }
            return matches;
        } finally {
            workers.shutdownNow();
        }
    }

    private static long[] findBoundaries(Path log, long size, int threadCount)
            throws IOException {
        long[] boundaries = new long[threadCount + 1];
        boundaries[threadCount] = size;
        try (RandomAccessFile file = new RandomAccessFile(log.toFile(), "r")) {
            for (int i = 1; i < threadCount; i++) {
                long target = (size / threadCount) * i + (size % threadCount) * i / threadCount;
                if (target == 0) {
                    boundaries[i] = 0;
                    continue;
                }
                file.seek(target - 1);
                if (file.read() != '\n') {
                    file.readLine();
                }
                boundaries[i] = file.getFilePointer();
            }
        }
        return boundaries;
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

    // Bound the underlying stream before buffering, so each worker reads only its own range.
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

# java-multithread

Compare searching the same server access log with one, two, three, or four threads.
Requires JDK 17 or newer; no dependencies or build tool are needed.

## Run

From the repository root:

```sh
mkdir -p build
javac -d build GenerateLog.java LogSearch.java LogSearchTest.java
java -cp build LogSearch log/server.log 203.0.113.42
```

The program prompts for how many runs to perform for each thread count, then
prints a table with one runtime column per thread count and the average at the
bottom of each column. It also prints the matching line numbers and match count.
Supply a different IP address as the final argument to search for it. The IP
field must match exactly, not as a substring.

## Log data

`log/server.log` contains 1,000,000 simulated requests, with this format:

```text
1 2026-01-01T00:00:00 203.0.113.42 /index.html
```

Fields are the one-based line number, access date/time, IP address, and accessed
file. Addresses are reserved documentation addresses, not real client data.
The target `203.0.113.42` appears at the first and last lines, around the
line-count midpoint, and every 100,000 lines. Other requests cycle through
`198.51.100.1` to `198.51.100.254`.

Regenerate the identical default file, or create a larger one:

```sh
java -cp build GenerateLog
java -cp build GenerateLog log/larger.log 5000000
```

Generation overwrites the specified output file. Keep individual files below
GitHub's 100 MiB file limit if you intend to commit them.

## How the comparison works

All four configurations stream UTF-8 lines from disk and use the same search
routine. The file is divided into approximately equal **byte-size** ranges,
with each split advanced to a complete line boundary. Each worker opens its
own bounded stream; no line is missed or processed twice. Results are combined
in file order using the line numbers stored in the log. Do not modify the log
during a search.

Timing uses `System.nanoTime()` and includes opening, reading, matching, and
collecting results. It also includes locating the boundaries, creating the
workers, waiting for them, combining results, and requesting worker shutdown.
Printing matches and generating the log are excluded.

**More threads are not guaranteed to be faster.** Disk bandwidth, filesystem
cache, CPU availability, garbage collection, and thread startup affect results.
Each run tests the configurations in order from one to four threads, so later
searches may benefit from cached data and JVM warmup. The supplied log is large
enough to exercise file reading without printing millions of hits; increase its
size if searches are too short on your machine.

## Checks

```sh
java -cp build LogSearchTest
```

Checks include exact IP matching, empty files, boundary matches, long lines,
CRLF line endings, UTF-8 paths, and a final line without a newline.
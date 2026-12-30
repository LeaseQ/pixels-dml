import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.SplittableRandom;

final class CsvShardWriter {
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final LocalDateTime START = LocalDateTime.of(2026, 1, 1, 0, 0);

    static long write(GeneratorConfig cfg, int part) throws IOException {
        long first = cfg.rows * part / cfg.parts;
        long last = cfg.rows * (part + 1L) / cfg.parts;
        Path target = cfg.output.resolve(String.format("part-%05d.csv", part));
        Path temp = cfg.output.resolve(String.format("part-%05d.csv.tmp", part));
        if (Files.exists(target)) throw new IOException("file exists: " + target);
        long count = 0;
        try (BufferedWriter out = Files.newBufferedWriter(temp, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            SplittableRandom random = new SplittableRandom(cfg.seed + part * 1000003L);
            StringBuilder row = new StringBuilder(220);
            long lastBucket = -1;
            String timestamp = null;
            for (long n = first; n < last; n++) {
                long id = n + 1;
                long bucket = (id - 1) / 1000;
                if (bucket != lastBucket) {
                    timestamp = TIME.format(START.plusSeconds(bucket));
                    lastBucket = bucket;
                }
                row.setLength(0);
                row.append(id).append(',');
                row.append(timestamp).append(',');
                row.append(random.nextInt(1, 1000)).append(',');
                row.append(random.nextInt(1, 1000)).append(',');
                row.append(random.nextInt(1, 1000)).append(',');
                appendDecimal(row, random.nextInt(1, 1_000_000));
                row.append(',');
                appendDecimal(row, random.nextInt(1, 1_000_000));
                row.append(',');
                appendDecimal(row, random.nextInt(1, 1_000_000));
                for (int c = 0; c < 60; c++) row.append(',');
                out.write(row.toString());
                out.newLine();
                count++;
            }
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(temp);
            throw e;
        }
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(temp, target);
        }
        return count;
    }

    private static void appendDecimal(StringBuilder row, int cents) {
        row.append(cents / 100).append('.');
        if (cents % 100 < 10) row.append('0');
        row.append(cents % 100).append(',');
        row.setLength(row.length() - 1);
    }
}

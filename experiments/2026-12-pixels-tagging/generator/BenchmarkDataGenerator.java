import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class BenchmarkDataGenerator {
    public static void main(String[] args) throws Exception {
        GeneratorConfig cfg = GeneratorConfig.parse(args);
        Files.createDirectories(cfg.output);
        System.out.printf("rows=%d parts=%d threads=%d output=%s%n",
                cfg.rows, cfg.parts, cfg.threads, cfg.output.toAbsolutePath());
        ExecutorService pool = Executors.newFixedThreadPool(cfg.threads);
        List<Future<Long>> jobs = new ArrayList<>();
        try {
            for (int part = 0; part < cfg.parts; part++) {
                final int shard = part;
                jobs.add(pool.submit(() -> CsvShardWriter.write(cfg, shard)));
            }
            long total = 0;
            for (Future<Long> job : jobs) total += job.get();
            if (total != cfg.rows) throw new IllegalStateException("row count mismatch");
            System.out.printf("DONE rows=%d%n", total);
        } finally {
            pool.shutdownNow();
        }
    }
}

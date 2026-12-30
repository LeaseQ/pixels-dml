import java.nio.file.Path;
import java.nio.file.Paths;

final class GeneratorConfig {
    final long rows;
    final int parts;
    final int threads;
    final long seed;
    final Path output;

    private GeneratorConfig(long rows, int parts, int threads, long seed, Path output) {
        this.rows = rows;
        this.parts = parts;
        this.threads = threads;
        this.seed = seed;
        this.output = output;
    }

    static GeneratorConfig parse(String[] args) {
        long rows = 1_000_000_000L;
        int parts = 128;
        int threads = 16;
        long seed = 20261021L;
        Path output = Paths.get("pixels-68col-data");
        for (int i = 0; i < args.length; i++) {
            String key = args[i];
            String value = i + 1 < args.length ? args[++i] : "";
            switch (key) {
                case "--rows": rows = Long.parseLong(value); break;
                case "--parts": parts = Integer.parseInt(value); break;
                case "--threads": threads = Integer.parseInt(value); break;
                case "--seed": seed = Long.parseLong(value); break;
                case "--output": output = Paths.get(value); break;
                default: throw new IllegalArgumentException("unknown option: " + key);
            }
        }
        if (rows <= 0 || parts <= 0 || threads <= 0) {
            throw new IllegalArgumentException("rows, parts and threads must be positive");
        }
        return new GeneratorConfig(rows, parts, Math.min(threads, parts), seed, output);
    }
}

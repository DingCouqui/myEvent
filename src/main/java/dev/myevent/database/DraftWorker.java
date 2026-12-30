package dev.myevent.database;

import dev.myevent.config.Settings;
import dev.myevent.domain.EventCode;
import dev.myevent.repository.DraftRepository;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Submissions and shutdown are serialized by the server thread. JDBC stays on one worker. */
public final class DraftWorker implements AutoCloseable {
    private final ArrayBlockingQueue<Job<?>> jobs = new ArrayBlockingQueue<>(128);
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final Thread thread;
    private volatile boolean closing;

    public DraftWorker(Path file, Settings settings) {
        thread = Thread.ofPlatform().name("myEvent-database").daemon().start(() -> {
            try (var db = Database.open(file, settings.busyTimeoutMs())) {
                var repository = new DraftRepository(db, settings.maxDrafts(), EventCode::random);
                ready.complete(null);
                while (!closing || !jobs.isEmpty()) {
                    Job<?> job = jobs.poll(100, TimeUnit.MILLISECONDS);
                    if (job != null) job.execute(repository);
                }
            } catch (Exception error) {
                closing = true;
                if (!ready.completeExceptionally(error)) {
                    System.getLogger("myEvent").log(System.Logger.Level.ERROR, "Database worker stopped", error);
                }
                Job<?> job;
                while ((job = jobs.poll()) != null) job.result.completeExceptionally(error);
            }
        });
    }

    public CompletableFuture<Void> ready() {
        return ready.copy();
    }

    public <T> CompletableFuture<T> submit(Query<T> query) {
        var result = new CompletableFuture<T>();
        if (closing || !ready.isDone() || !jobs.offer(new Job<>(query, result))) {
            result.completeExceptionally(new Busy());
        }
        return result;
    }

    @Override
    public void close() {
        closing = true;
        try {
            if (!thread.join(java.time.Duration.ofSeconds(10))) {
                throw new IllegalStateException("Timed out draining database operations");
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted during database shutdown", error);
        }
    }

    public static final class Busy extends RuntimeException {}

    @FunctionalInterface
    public interface Query<T> {
        T run(DraftRepository repository) throws SQLException;
    }

    private record Job<T>(Query<T> query, CompletableFuture<T> result) {
        void execute(DraftRepository repository) {
            try {
                result.complete(query.run(repository));
            } catch (Exception error) {
                result.completeExceptionally(error);
            }
        }
    }
}

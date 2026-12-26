package com.seatrush.common;

import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs a short transaction and retries it, whole, when PostgreSQL reports a deadlock,
 * serialization failure or lock timeout. Callers keep network calls outside the lambda.
 */
@Slf4j
@Component
public class TxRunner {
    private static final int MAX_ATTEMPTS = 4;
    private static final Set<String> RETRYABLE = Set.of("40001", "40P01", "55P03");
    private final TransactionTemplate tx;

    public TxRunner(PlatformTransactionManager manager) {
        this.tx = new TransactionTemplate(manager);
    }

    public void run(Runnable work) {
        call(() -> {
            work.run();
            return null;
        });
    }

    public <T> T call(Supplier<T> work) {
        // Joining an outer transaction: only the outermost caller may retry, since the whole unit was rolled back.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return tx.execute(status -> work.get());
        }
        for (int attempt = 1; ; attempt++) {
            try {
                return tx.execute(status -> work.get());
            } catch (RuntimeException ex) {
                if (attempt >= MAX_ATTEMPTS || !isRetryable(ex)) {
                    throw ex;
                }
                log.info("Retrying transaction after lock conflict, attempt {}", attempt);
                pause(attempt);
            }
        }
    }

    static boolean isRetryable(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getSQLState() != null && RETRYABLE.contains(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    private static void pause(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(10, 40L << attempt));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while retrying", e);
        }
    }
}

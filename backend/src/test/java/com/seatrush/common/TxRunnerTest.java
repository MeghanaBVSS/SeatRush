package com.seatrush.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class TxRunnerTest {
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final TxRunner tx = new TxRunner(manager);
    private final AtomicInteger attempts = new AtomicInteger();

    @BeforeEach
    void begin() {
        when(manager.getTransaction(any())).thenAnswer(i -> new SimpleTransactionStatus());
    }

    @Test
    void retriesADeadlockInANewTransaction() {
        String result = tx.call(() -> {
            if (attempts.incrementAndGet() < 3) {
                throw deadlock();
            }
            return "done";
        });
        assertThat(result).isEqualTo("done");
        verify(manager, times(2)).rollback(any());
        verify(manager, times(1)).commit(any());
    }

    @Test
    void givesUpAfterFourAttempts() {
        assertThatThrownBy(() -> tx.run(() -> {
            attempts.incrementAndGet();
            throw deadlock();
        })).isInstanceOf(CannotAcquireLockException.class);
        assertThat(attempts).hasValue(4);
    }

    @Test
    void doesNotRetryBusinessErrors() {
        assertThatThrownBy(() -> tx.run(() -> {
            attempts.incrementAndGet();
            throw ApiException.conflict("X", "no");
        })).isInstanceOf(ApiException.class);
        assertThat(attempts).hasValue(1);
    }

    private static CannotAcquireLockException deadlock() {
        return new CannotAcquireLockException("deadlock", new SQLException("deadlock detected", "40P01"));
    }
}

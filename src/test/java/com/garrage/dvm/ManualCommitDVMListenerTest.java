package com.garrage.dvm;

import com.garrage.dvm.annotation.DVMListener;
import com.garrage.dvm.annotation.EnableDVMListeners;
import com.garrage.dvm.annotation.OffsetStoreType;
import com.garrage.dvm.annotation.RecordOffset;
import com.garrage.dvm.container.DVMAcknowledger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;

@SpringBootTest(classes = ManualCommitDVMListenerTest.TestConfig.class,
                properties = {
                    "spring.datasource.url=jdbc:h2:mem:manualdb;DB_CLOSE_DELAY=-1",
                    "spring.datasource.driver-class-name=org.h2.Driver"
                })
@DirtiesContext
class ManualCommitDVMListenerTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired ManualOrderListener listener;

    @Test
    void listenerReceivesBatchAndAckIsIdempotent() throws InterruptedException {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS DVM_MANUAL_ORDERS (
                    ID INT, NAME VARCHAR(100), RECORD_TIMESTAMP TIMESTAMP
                )""");
        jdbc.update("INSERT INTO DVM_MANUAL_ORDERS VALUES (1, 'First',  '2024-01-01 10:00:00')");
        jdbc.update("INSERT INTO DVM_MANUAL_ORDERS VALUES (2, 'Second', '2024-01-01 10:00:01')");

        // Wait for the listener to be invoked with the batch
        assertThat(listener.invokedLatch.await(15, TimeUnit.SECONDS)).isTrue();

        // Both records delivered, in order
        assertThat(listener.received).hasSize(2);
        assertThat(listener.received.get(0).name).isEqualTo("First");
        assertThat(listener.received.get(1).name).isEqualTo("Second");

        // Acknowledger was captured and has not been called yet
        DVMAcknowledger ack = listener.capturedAck.get();
        assertThat(ack).isNotNull();
        assertThat(listener.ackCallCount.get()).isZero();

        // First acknowledge — must not throw
        assertThatNoException().isThrownBy(ack::acknowledge);

        // Second call — idempotent, must not throw or double-commit
        assertThatNoException().isThrownBy(ack::acknowledge);
    }

    // -------------------------------------------------------------------------

    @Configuration
    @EnableAutoConfiguration
    @EnableDVMListeners
    static class TestConfig {
        @Bean ManualOrderListener manualOrderListener() { return new ManualOrderListener(); }
    }

    static class ManualOrderListener {
        final List<ManualOrder> received = new ArrayList<>();
        final CountDownLatch invokedLatch = new CountDownLatch(1);
        final AtomicReference<DVMAcknowledger> capturedAck = new AtomicReference<>();
        final AtomicInteger ackCallCount = new AtomicInteger(0);

        @DVMListener(id = "manual-orders", table = "DVM_MANUAL_ORDERS",
                     pollIntervalMs = 500, batchSize = 10,
                     offsetStore = OffsetStoreType.NONE)
        public void onOrders(List<ManualOrder> orders, DVMAcknowledger ack) {
            received.addAll(orders);
            // Wrap the ack to count calls
            capturedAck.set(() -> {
                ackCallCount.incrementAndGet();
                ack.acknowledge();
            });
            invokedLatch.countDown();
            // deliberately NOT calling ack — user will call it later
        }
    }

    public static class ManualOrder {
        public Integer id;
        public String name;

        @RecordOffset
        public Timestamp recordTimestamp;
    }
}

package com.garrage.dvm;

import com.garrage.dvm.annotation.DVMListener;
import com.garrage.dvm.annotation.EnableDVMListeners;
import com.garrage.dvm.annotation.OffsetStoreType;
import com.garrage.dvm.model.DVMRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = DVMListenerIntegrationTest.TestConfig.class,
                properties = {
                    "spring.datasource.url=jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1",
                    "spring.datasource.driver-class-name=org.h2.Driver"
                })
@DirtiesContext
class DVMListenerIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestListener listener;

    @Test
    void recordsAreDeliveredInOrder() throws InterruptedException {
        jdbc.execute("CREATE TABLE IF NOT EXISTS DVM_EVENTS ("
                + "ID INT, LS_TIMESTAMP TIMESTAMP, PAYLOAD VARCHAR(100))");
        jdbc.update("INSERT INTO DVM_EVENTS VALUES (1, '2024-01-01 10:00:00', 'first')");
        jdbc.update("INSERT INTO DVM_EVENTS VALUES (2, '2024-01-01 10:00:01', 'second')");
        jdbc.update("INSERT INTO DVM_EVENTS VALUES (3, '2024-01-01 10:00:02', 'third')");

        boolean received = listener.latch.await(15, TimeUnit.SECONDS);
        assertThat(received).isTrue();

        List<DVMRecord> records = listener.received;
        assertThat(records).hasSize(3);
        assertThat(records.get(0).get("PAYLOAD")).isEqualTo("first");
        assertThat(records.get(1).get("PAYLOAD")).isEqualTo("second");
        assertThat(records.get(2).get("PAYLOAD")).isEqualTo("third");
    }

    // -------------------------------------------------------------------------

    @Configuration
    @EnableAutoConfiguration
    @EnableDVMListeners
    static class TestConfig {

        @Bean
        TestListener testListener() {
            return new TestListener();
        }
    }

    static class TestListener {
        final List<DVMRecord> received = new ArrayList<>();
        final CountDownLatch latch = new CountDownLatch(3);

        @DVMListener(id = "test-events", table = "DVM_EVENTS",
                     pollIntervalMs = 500, batchSize = 10,
                     offsetStore = OffsetStoreType.NONE)
        public void onEvent(DVMRecord record) {
            received.add(record);
            latch.countDown();
        }
    }
}

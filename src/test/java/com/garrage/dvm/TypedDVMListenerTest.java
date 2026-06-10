package com.garrage.dvm;

import com.garrage.dvm.annotation.DVMListener;
import com.garrage.dvm.annotation.EnableDVMListeners;
import com.garrage.dvm.annotation.OffsetStoreType;
import com.garrage.dvm.annotation.RecordOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = TypedDVMListenerTest.TestConfig.class,
                properties = {
                    "spring.datasource.url=jdbc:h2:mem:typeddb;DB_CLOSE_DELAY=-1",
                    "spring.datasource.driver-class-name=org.h2.Driver"
                })
@DirtiesContext
class TypedDVMListenerTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired OrderListener listener;

    @Test
    void typedRecordsAreMappedAndDeliveredInOrder() throws InterruptedException {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS DVM_ORDERS (
                    ID INT,
                    NAME VARCHAR(100),
                    ORDER_PLACED_DATE DATE,
                    RECORD_TIMESTAMP TIMESTAMP
                )""");

        jdbc.update("INSERT INTO DVM_ORDERS VALUES (1, 'Alpha', '2024-01-01', '2024-01-01 10:00:00')");
        jdbc.update("INSERT INTO DVM_ORDERS VALUES (2, 'Beta',  '2024-01-02', '2024-01-01 10:00:01')");
        jdbc.update("INSERT INTO DVM_ORDERS VALUES (3, 'Gamma', '2024-01-03', '2024-01-01 10:00:02')");

        boolean received = listener.latch.await(15, TimeUnit.SECONDS);
        assertThat(received).isTrue();

        List<Order> orders = listener.received;
        assertThat(orders).hasSize(3);

        assertThat(orders.get(0).getId()).isEqualTo(1);
        assertThat(orders.get(0).getName()).isEqualTo("Alpha");
        assertThat(orders.get(0).getOrderPlacedDate()).isEqualTo(LocalDate.of(2024, 1, 1));
        assertThat(orders.get(0).getRecordTimestamp()).isNotNull();

        assertThat(orders.get(1).getName()).isEqualTo("Beta");
        assertThat(orders.get(2).getName()).isEqualTo("Gamma");
    }

    // -------------------------------------------------------------------------

    @Configuration
    @EnableAutoConfiguration
    @EnableDVMListeners
    static class TestConfig {
        @Bean OrderListener orderListener() { return new OrderListener(); }
    }

    static class OrderListener {
        final List<Order> received = new ArrayList<>();
        final CountDownLatch latch = new CountDownLatch(3);

        @DVMListener(id = "typed-orders", table = "DVM_ORDERS",
                     pollIntervalMs = 500, batchSize = 10,
                     offsetStore = OffsetStoreType.NONE)
        public void onOrders(List<Order> orders) {
            received.addAll(orders);
            orders.forEach(o -> latch.countDown());
        }
    }

    // Domain class — mirrors DVM_ORDERS table
    public static class Order {
        private Integer id;
        private String name;
        private LocalDate orderPlacedDate;

        @RecordOffset                       // maps to RECORD_TIMESTAMP column
        private Timestamp recordTimestamp;

        public Integer getId() { return id; }
        public void setId(Integer id) { this.id = id; }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }

        public LocalDate getOrderPlacedDate() { return orderPlacedDate; }
        public void setOrderPlacedDate(LocalDate orderPlacedDate) { this.orderPlacedDate = orderPlacedDate; }

        public Timestamp getRecordTimestamp() { return recordTimestamp; }
        public void setRecordTimestamp(Timestamp recordTimestamp) { this.recordTimestamp = recordTimestamp; }
    }
}

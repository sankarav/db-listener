package com.garrage.dvm.container;

/**
 * Passed to a {@code @DVMListener} method when manual offset commit is desired.
 *
 * <p>Declare it as the second parameter to opt into manual mode:
 * <pre>{@code
 * @DVMListener(id = "orders", table = "DVM_ORDERS")
 * public void onOrders(List<Order> orders, DVMAcknowledger ack) {
 *     process(orders);
 *     ack.acknowledge();   // commit offset only when you're done
 * }
 * }</pre>
 *
 * <p>If {@code acknowledge()} is never called the offset does not advance —
 * the same batch will be redelivered on the next poll, which is safe.
 */
@FunctionalInterface
public interface DVMAcknowledger {

    /**
     * Commits the offset of the last record in the current batch.
     * Idempotent — calling more than once has no additional effect.
     */
    void acknowledge();
}

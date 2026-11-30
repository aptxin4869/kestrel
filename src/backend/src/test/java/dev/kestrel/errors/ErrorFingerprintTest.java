package dev.kestrel.errors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ErrorFingerprintTest {
    private static final UUID PROJECT = UUID.fromString("03ef3ce6-9d29-4a9f-b3ec-2a4e4f6892ae");

    @Test
    void groupsVariableIdentifiersButKeepsCodeLocation() {
        var checkout = List.of(new ErrorContracts.Frame("src/checkout.ts", "charge", 12, 2, true));
        var billing = List.of(new ErrorContracts.Frame("src/billing.ts", "charge", 12, 2, true));
        String first = ErrorFingerprint.of(PROJECT, "PaymentError", "Order 42 failed at 0xab12", checkout);
        String second = ErrorFingerprint.of(PROJECT, "PaymentError", "Order 99 failed at 0xcd34", checkout);
        assertEquals(first, second);
        assertNotEquals(first, ErrorFingerprint.of(PROJECT, "PaymentError", "Order 42 failed at 0xab12", billing));
        assertNotEquals(first, ErrorFingerprint.of(UUID.randomUUID(), "PaymentError", "Order 42 failed at 0xab12", checkout));
    }
}

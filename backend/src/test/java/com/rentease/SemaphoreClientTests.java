package com.rentease;

import com.rentease.integration.SemaphoreClient;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Tests the real SemaphoreClient (no Spring, no mocks) against an address nobody listens on,
 * which is what "the external system is down" looks like to the app.
 */
class SemaphoreClientTests {

    @Test
    void send_whenSemaphoreIsDown_returnsFailure_insteadOfThrowing() {
        SemaphoreClient client = new SemaphoreClient("fake-key", "", "http://localhost:1/api/v4/messages");

        assertThatCode(() -> client.send("639171234567", "hello")).doesNotThrowAnyException();

        SemaphoreClient.Result result = client.send("639171234567", "hello");
        assertThat(result.success()).isFalse();
        assertThat(result.detail()).isNotBlank();
    }

    @Test
    void send_withoutApiKey_returnsFailure_withoutCallingTheNetwork() {
        SemaphoreClient client = new SemaphoreClient("", "", "http://localhost:1/api/v4/messages");

        assertThat(client.isConfigured()).isFalse();
        assertThat(client.send("639171234567", "hello").success()).isFalse();
    }
}

package com.rentease;

import com.rentease.integration.SemaphoreClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

/** A Semaphore that is slow (not down): the app must give up after its timeout instead of hanging. */
class SemaphoreClientTimeoutTests {

    private HttpServer slowServer;

    @BeforeEach
    void startSlowServer() throws Exception {
        slowServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        slowServer.createContext("/", exchange -> {
            try {
                Thread.sleep(20_000); // far longer than the client's 10 second timeout
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        slowServer.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        }));
        slowServer.start();
    }

    @AfterEach
    void stopSlowServer() {
        slowServer.stop(0);
    }

    @Test
    void send_whenSemaphoreIsSlow_givesUpAfterTheTimeout_andReturnsFailure() {
        String url = "http://localhost:" + slowServer.getAddress().getPort() + "/api/v4/messages";
        SemaphoreClient client = new SemaphoreClient("fake-key", "", url);

        long start = System.currentTimeMillis();
        SemaphoreClient.Result result = client.send("639171234567", "hello");
        long seconds = (System.currentTimeMillis() - start) / 1000;

        assertThat(result.success()).isFalse();
        assertThat(seconds).isLessThan(15); // timeout is 10 seconds, the server would have waited 20
    }
}

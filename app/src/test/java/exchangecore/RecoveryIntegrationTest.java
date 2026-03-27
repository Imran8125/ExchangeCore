package exchangecore;

import com.fasterxml.jackson.databind.ObjectMapper;
import exchangecore.api.RestGateway.OrderPayload;
import exchangecore.domain.OrderSide;
import exchangecore.domain.OrderType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class RecoveryIntegrationTest {

    private final Path journalPath = Path.of("exchange_journal.dat");
    private final Path snapshotDir = Path.of("snapshots");
    private Thread runnerThread;

    @BeforeEach
    void setUp() {
        cleanRubble();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (runnerThread != null && runnerThread.isAlive()) {
            runnerThread.interrupt();
        }
        cleanRubble();
    }

    private void cleanRubble() {
        try {
            Files.deleteIfExists(journalPath);
        } catch (Exception e) {
            System.err.println("Could not delete journal: " + e.getMessage());
        }
        try {
            if (Files.exists(snapshotDir)) {
                Files.walk(snapshotDir)
                     .sorted(Comparator.reverseOrder())
                     .map(Path::toFile)
                     .forEach(File::delete);
            }
        } catch (Exception e) {
            System.err.println("Could not delete snapshots: " + e.getMessage());
        }
    }

    @Test
    void testEndToEndRecovery() throws Exception {
        // Start the engine
        runnerThread = new Thread(() -> {
            try {
                RecoveryRunner.main(new String[]{});
            } catch (Exception e) {
                // Ignore interruption
            }
        });
        runnerThread.start();

        // Wait for server to start
        Thread.sleep(2000);

        HttpClient client = HttpClient.newHttpClient();
        ObjectMapper mapper = new ObjectMapper();

        // Send a few orders
        int numOrders = 100;
        for (int i = 0; i < numOrders; i++) {
            OrderPayload payload = new OrderPayload();
            payload.tradingPair = "BTC_USD";
            payload.userId = "user1";
            payload.orderId = "order-" + i;
            payload.type = OrderType.LIMIT;
            payload.side = OrderSide.BUY;
            payload.price = 50000;
            payload.quantity = 1;

            String json = mapper.writeValueAsString(payload);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:8080/api/orders"))
                    .header("X-API-Key", "super-secret-key")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();

            HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
            assertEquals(202, resp.statusCode());
        }

        // Give it a moment to journal
        Thread.sleep(1000);

        // Kill the engine
        runnerThread.interrupt();
        runnerThread.join(2000);

        // Verify journal size
        long size = Files.size(journalPath);
        System.out.println("Journal size after 100 orders: " + size + " bytes");

        // Restart engine to trigger recovery
        Thread recoveryThread = new Thread(() -> {
            try {
                RecoveryRunner.main(new String[]{});
            } catch (Exception e) {
                // Ignore
            }
        });
        recoveryThread.start();
        
        // Wait for recovery and server start
        Thread.sleep(2000);

        // Send one more order to verify we are alive
        OrderPayload finalPayload = new OrderPayload();
        finalPayload.tradingPair = "BTC_USD";
        finalPayload.userId = "user1";
        finalPayload.orderId = "order-final";
        finalPayload.type = OrderType.LIMIT;
        finalPayload.side = OrderSide.BUY;
        finalPayload.price = 50000;
        finalPayload.quantity = 1;

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:8080/api/orders"))
                .header("X-API-Key", "super-secret-key")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(finalPayload)))
                .build();

        HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
        assertEquals(202, resp.statusCode());

        // Cleanup
        recoveryThread.interrupt();
    }
}

package exchangecore.journal;

import exchangecore.engine.ExchangeCoreHandler;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Manages periodic snapshots of the ExchangeCore state.
 */
public class SnapshotManager {
    private final Path snapshotDir;
    private final ExchangeCoreHandler coreHandler;

    public SnapshotManager(Path snapshotDir, ExchangeCoreHandler coreHandler) {
        this.snapshotDir = snapshotDir;
        this.coreHandler = coreHandler;
    }

    public void takeSnapshot(long sequenceNumber) {
        // In a complete implementation, this would serialize the OrderBook
        // and BalanceManager into a binary format or JSON, along with the sequenceNumber.
        // For this sprint, we simply record the sequence number to demonstrate the mechanism.
        File file = new File(snapshotDir.toFile(), "snapshot_" + sequenceNumber + ".meta");
        try {
            if (!file.getParentFile().exists()) {
                file.getParentFile().mkdirs();
            }
            Files.writeString(file.toPath(), String.valueOf(sequenceNumber));
            System.out.println("Snapshot taken at sequence: " + sequenceNumber);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public long loadLatestSnapshot() {
        // Mock loading. Should return the sequence number of the loaded snapshot.
        // In reality, it would deserialize the engine state.
        return 0L;
    }
}

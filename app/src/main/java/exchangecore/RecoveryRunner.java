package exchangecore;

import com.lmax.disruptor.BlockingWaitStrategy;
import com.lmax.disruptor.RingBuffer;
import com.lmax.disruptor.dsl.Disruptor;
import com.lmax.disruptor.dsl.ProducerType;
import exchangecore.api.RestGateway;
import exchangecore.disruptor.ExchangeEvent;
import exchangecore.disruptor.SequencerService;
import exchangecore.engine.BalanceManager;
import exchangecore.engine.ExchangeCoreHandler;
import exchangecore.journal.JournalWriter;
import exchangecore.journal.SnapshotManager;

import java.nio.file.Path;
import java.util.concurrent.Executors;

/**
 * The main bootstrapping application that handles recovery and starts the
 * Gateway.
 */
public class RecoveryRunner {

    public static void main(String[] args) throws Exception {
        System.out.println("Starting ExchangeCore Recovery Runner...");

        Path journalPath = Path.of("exchange_journal.dat");
        Path snapshotPath = Path.of("snapshots");

        // 1. Initialize core state
        BalanceManager balanceManager = new BalanceManager();
        ExchangeCoreHandler coreHandler = new ExchangeCoreHandler(balanceManager);
        SnapshotManager snapshotManager = new SnapshotManager(snapshotPath, coreHandler);

        // 2. Load latest snapshot
        long lastSnapshotSeq = snapshotManager.loadLatestSnapshot();

        // 3. Replay journal to recover state
        if (journalPath.toFile().exists()) {
            System.out.println("Replaying journal from sequence: " + lastSnapshotSeq);
            long recoveredRecords = JournalWriter.readAll(journalPath, (cmd, index) -> {
                if (cmd.sequenceNumber > lastSnapshotSeq) {
                    // Dry-run through matching engine directly
                    try {
                        coreHandler.getMatchingEngine().process(cmd, trade -> {
                        });
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            });
            System.out.println("Recovered " + recoveredRecords + " records from journal.");
        }

        // 4. Start Disruptor for new events
        int bufferSize = 1024 * 64;
        Disruptor<ExchangeEvent> disruptor = new Disruptor<>(
                ExchangeEvent::new,
                bufferSize,
                Executors.defaultThreadFactory(),
                ProducerType.MULTI,
                new BlockingWaitStrategy());

        JournalWriter journalWriter = new JournalWriter(journalPath);

        // Journal must complete before Core processes the event
        disruptor.handleEventsWith(journalWriter)
                .then(coreHandler);

        RingBuffer<ExchangeEvent> ringBuffer = disruptor.start();
        SequencerService sequencerService = new SequencerService(ringBuffer);

        // 5. Start API Gateway
        RestGateway gateway = new RestGateway(8080, sequencerService);
        System.out.println("ExchangeCore API Gateway started on port 8080");

        // Graceful shutdown
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("Shutting down ExchangeCore...");
            gateway.stop();
            disruptor.shutdown();
            try {
                journalWriter.close();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }));
    }
}

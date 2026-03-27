# ExchangeCore Implementation Plan

This document outlines the agile implementation plan for the ExchangeCore High-Frequency Trading (HFT) engine, adhering to the requirements outlined in the Product Design Record (PDR). The implementation is broken down into four iterative sprints, moving from core data structures out to the API edges.

## Sprint 1: The Core Foundation (Data & Memory)

The goal of the first sprint is to build the lowest-level, zero-allocation data structures that the rest of the system will depend on.

### Proposed Changes

#### Project Setup & Build
* **[NEW]** `build.gradle` / `settings.gradle`: Configure Java 21, adding dependencies for LMAX Disruptor, Agrona (for primitive collections/ring buffers), and Chronicle Bytes (for memory-mapped I/O).

#### Domain Models & Object Pooling
* **[NEW]** `src/main/java/.../domain/OrderCommand.java`
* **[NEW]** `src/main/java/.../domain/Order.java`
* **[NEW]** `src/main/java/.../domain/TradeEvent.java`
* **[NEW]** `src/main/java/.../pool/ObjectPool.java`: Generic zero-allocation RingBuffer-based object pool for domain entities.

#### Core Data Structures
* **[NEW]** `src/main/java/.../engine/OrderBook.java`: Implement `TreeMap` and `ArrayDeque` based L2 order book using scaled `long` integers for prices.
* **[NEW]** `src/main/java/.../engine/BalanceManager.java`: In-memory user balance tracking (available vs. reserved).

### Verification
* Unit tests verifying absolute deterministic ordering of the `OrderBook`.
* JMH (Java Microbenchmark Harness) tests to ensure `Order` and `OrderCommand` creations incur **zero** heap allocations after warmup.

---

## Sprint 2: LMAX Disruptor & Concurrency Topology

The goal of the second sprint is to establish the lock-free nervous system of the application.

### Proposed Changes

#### Sequencer & Disruptor
* **[NEW]** `src/main/java/.../disruptor/ExchangeEvent.java`: The wrapper class that holds the `OrderCommand` in the LMAX Ring Buffer slots.
* **[NEW]** `src/main/java/.../disruptor/SequencerService.java`: The gateway entry point that stamps monotonic sequences and claims Disruptor slots.
* **[NEW]** `src/main/java/.../config/DisruptorConfig.java`: Wires the `SequencerService` to the `JournalWriter` and `ExchangeCore` consumers using the appropriate `WaitStrategy` (e.g., `BusySpinWaitStrategy`).

#### Journaling (Write-Ahead Log)
* **[NEW]** `src/main/java/.../journal/JournalWriter.java`: A Disruptor `EventHandler` that asynchronously serializes `ExchangeEvent` data to a `MappedByteBuffer` (binary flat file).
* **[NEW]** `src/main/java/.../journal/BinaryCodec.java`: Utilities for `int`/`long`/`byte[]` serialization into the journal without allocating objects.

### Verification
* High-throughput integration tests pushing 1M dummy commands through the Sequencer.
* Verify via JVM Profiling (e.g., Async-Profiler) that the ring-buffer handoffs do not stall or allocate.

---

## Sprint 3: The Matching Engine & State Mutations

The goal of the third sprint is to wire the domain logic into the single-threaded consumer.

### Proposed Changes

#### Exchange Core Consumer
* **[NEW]** `src/main/java/.../engine/ExchangeCoreHandler.java`: The primary Disruptor `EventHandler` that executes business logic on a single thread.
* **[NEW]** `src/main/java/.../engine/MatchingEngine.java`: Encapsulates the core LIMIT, MARKET, and CANCEL logic defined in the PDR.

#### Event Outbound
* **[NEW]** `src/main/java/.../disruptor/MarketDataEvent.java`: Outbound ring buffer events.
* **[NEW]** `src/main/java/.../disruptor/EventPublisherHandler.java`: Translates core state changes into outbound public market data.

### Verification
* Scenario-based tests: Submit interweaved BUY/SELL limits and verify exact partial-fill math and escrow release.
* Verify strict Price-Time priority in edge cases (e.g., multiple identical prices arriving out of order).

---

## Sprint 4: Edges, API, and Recovery

The final sprint exposes the engine to the outside world and ensures resilience.

### Proposed Changes

#### API Gateway
* **[NEW]** `src/main/java/.../api/RestGateway.java`: A lightweight HTTP server (e.g., using Javalin or raw Netty) exposing the POST/DELETE JSON endpoints mapped in the PDR.
* **[NEW]** `src/main/java/.../api/MockAuthenticator.java`: Validates the `X-API-Key` headers.

#### Snapshotting & Recovery
* **[NEW]** `src/main/java/.../journal/SnapshotManager.java`: Periodically dumps the `OrderBook` and `BalanceManager` state to disk.
* **[NEW]** `src/main/java/.../RecoveryRunner.java`: The bootstrapping routine that loads the latest snapshot, reads the remaining journal, and dry-runs the `ExchangeCoreHandler` before opening the API Gateway.

### Verification
* End-to-End System Test: Start server, place 1000 orders via HTTP, kill process.
* Restart server, verify recovery time is < 1s, and query API to ensure the order book is precisely reconstituted.

# Product Design Record (PDR)
## ExchangeCore — High-Frequency Order Matching Engine

| Field | Detail |
|---|---|
| **Document Version** | v1.0.0 |
| **Status** | Draft |
| **Author** | Shaik Imran |
| **Language / Platform** | Java 21 / JVM |
| **Created** | March 2025 |
| **Last Updated** | March 2025 |

---

## Table of Contents

1. [Product Vision](#1-product-vision)
2. [Goals & Success Metrics](#2-goals--success-metrics)
3. [Functional Requirements](#3-functional-requirements)
4. [Non-Functional Requirements](#4-non-functional-requirements)
5. [System Architecture](#5-system-architecture)
6. [Component Design](#6-component-design)
7. [Data Models](#7-data-models)
8. [Matching Algorithm](#8-matching-algorithm)
9. [API Contract](#9-api-contract)
10. [Event Sourcing & Recovery](#10-event-sourcing--recovery)
11. [Out of Scope (V1)](#11-out-of-scope-v1)
12. [Risk Register](#12-risk-register)
13. [Open Questions](#13-open-questions)

---

## 1. Product Vision

**ExchangeCore** is a high-throughput, ultra-low latency order matching engine that simulates the core exchange infrastructure of a Tier-1 financial exchange (e.g., NASDAQ, Binance). It accepts buy and sell orders from API gateways, matches them using strict **Price-Time Priority (FIFO)**, and broadcasts real-time market data (trade executions, order book deltas) to downstream consumers.

The system is designed around the **LMAX Architecture** — a battle-tested pattern used in production financial systems — ensuring deterministic, single-threaded execution at microsecond-level latency without GC pressure or thread-lock overhead.

> **North Star:** Process 100,000+ orders per second per trading pair, with p99 matching latency under 1 millisecond, on a single commodity machine.

---

## 2. Goals & Success Metrics

### Primary Goals

| Goal | Metric | Target |
|---|---|---|
| Ultra-low latency | p99 order processing time | **< 1ms** |
| High throughput | Orders matched per second (per pair) | **≥ 100,000 TPS** |
| Zero message loss | Dropped order rate | **0%** |
| Deterministic execution | Order replay produces identical results | **100% reproducible** |
| Fast recovery | Full order book rebuild from journal | **< 10 seconds** |

### Secondary Goals

- Clean domain model separating Order Book logic from infrastructure.
- Observable system via structured event logs.
- Extensible design for future order types (V2+).

---

## 3. Functional Requirements

### 3.1 Order Ingestion

- The engine **MUST** accept three order types via the gateway interface:
  - `LIMIT` — execute at a specific price or better.
  - `MARKET` — execute immediately at the best available price.
  - `CANCEL` — remove a resting limit order by its `orderId`.
- Each incoming order is assigned a monotonically increasing **sequence number** by the sequencer before it enters the ring buffer.
- Orders arriving out-of-sequence **MUST** be rejected with an error event.

### 3.2 Order Book Management

- Maintain one **in-memory L2 Order Book** per trading pair (e.g., `BTC/USDT`).
- The Order Book has two sides:
  - **Bids** — sorted descending by price, then ascending by timestamp (best bid = highest price).
  - **Asks** — sorted ascending by price, then ascending by timestamp (best ask = lowest price).
- The book stores resting limit orders only; market orders do not rest.
- Partial fills update the remaining quantity of a resting order without removing it.

### 3.3 Order Matching (Core Logic)

- Matching runs on a **single thread** (the Exchange Core thread) with no locks.
- Price-Time Priority rules:
  1. Best price wins first.
  2. Among equal prices, earliest-received order wins (FIFO by sequence number).
- A new aggressive order (buy or sell) is matched against the opposite side until:
  - It is fully filled, OR
  - No more eligible resting orders exist (remainder rests in the book for limit orders, is rejected/cancelled for market orders).
- Partial fills are fully supported — a single aggressive order may consume multiple resting orders.

### 3.4 Trade Execution & Events

- Every fill (full or partial) produces a **TradeEvent** containing:
  - `tradeId`, `tradingPair`, `price`, `quantity`, `aggressorOrderId`, `passiveOrderId`, `timestamp`.
- Events are published to the **Market Data Ring Buffer** for downstream consumers.

### 3.5 Market Data Publishing

- **Trade Feed (Ticker):** Publishes every `TradeEvent` in real-time.
- **Order Book Snapshot:** Publishes full L2 book state on demand.
- **Order Book Delta:** Publishes incremental changes after each match cycle.

### 3.6 Balance Management

- On order placement, the required funds/assets are locked in **escrow** (reserved balance).
- On trade execution, balances are settled atomically: seller receives funds, buyer receives assets.
- On order cancellation, escrowed amounts are released back to the user's available balance.
- All balance operations are appended to the **Transaction Journal** for auditability.

---

## 4. Non-Functional Requirements

### 4.1 Latency

| Percentile | Target |
|---|---|
| p50 | < 100 µs |
| p95 | < 500 µs |
| p99 | **< 1 ms** |
| p999 | < 5 ms |

- The critical path (sequencer → ring buffer → matching engine → event publisher) **MUST NOT** allocate heap objects to avoid GC pauses.
- Pre-allocate all `Order` and `TradeEvent` objects using **object pooling**.

### 4.2 Throughput

- Sustain **≥ 100,000 TPS** per trading pair on a single machine (commodity 8-core server).
- The ring buffer size must be a power of 2 (default: `1,048,576` slots).

### 4.3 Consistency

- Execution order is strictly determined by the **sequence number** assigned at ingestion.
- The system is single-writer to the Order Book — no concurrent mutations.
- Every state change is journaled **before** being applied (Write-Ahead style).

### 4.4 Durability & Recovery

- All incoming commands are persisted to an append-only **Transaction Journal** (Chronicle Map or MappedByteBuffer-backed flat file).
- On restart, the engine replays the journal from the last checkpoint to reconstruct the exact Order Book state.
- Full recovery target: **< 10 seconds** for journals up to 24 hours of traffic.

### 4.5 Architecture Pattern

- **LMAX Architecture**: single-threaded exchange core consuming from a lock-free ring buffer (LMAX Disruptor).
- Separate threads for: network I/O, sequencing, journal writing, market data publishing — each communicating via ring buffers (no shared mutable state).

---

## 5. System Architecture

```
                          ┌─────────────────────────────────────────────────────────────┐
                          │                      ExchangeCore System                     │
                          │                                                               │
  [API Clients]           │  ┌─────────────┐    ┌────────────────┐   ┌───────────────┐  │
  (REST / FIX)  ─────────►│  │  Gateway /  │    │   Sequencer    │   │   Journal     │  │
                          │  │  Receiver   │───►│  (assigns seq) │──►│   Writer      │  │
                          │  └─────────────┘    └───────┬────────┘   └───────────────┘  │
                          │                             │                                │
                          │                    ┌────────▼────────┐                      │
                          │                    │  Ring Buffer     │   (LMAX Disruptor)   │
                          │                    │  (pre-allocated) │                      │
                          │                    └────────┬────────┘                      │
                          │                             │                                │
                          │                    ┌────────▼────────┐                      │
                          │                    │  Exchange Core  │◄── Single Thread     │
                          │                    │  (Matching Eng) │                      │
                          │                    └────────┬────────┘                      │
                          │                             │                                │
                          │            ┌────────────────┼────────────────┐              │
                          │            ▼                ▼                ▼              │
                          │  ┌──────────────┐  ┌──────────────┐  ┌────────────────┐   │
                          │  │ Order Book   │  │ Balance Mgr  │  │ Event Publisher│   │
                          │  │ (BID/ASK)    │  │ (Escrow/     │  │ (Trade Events, │   │
                          │  │              │  │  Settle)     │  │  Book Deltas)  │   │
                          │  └──────────────┘  └──────────────┘  └───────┬────────┘   │
                          │                                               │             │
                          └───────────────────────────────────────────────┼─────────────┘
                                                                          │
                                                              ┌───────────▼───────────┐
                                                              │  Market Data Consumer │
                                                              │  (WebSocket / FIX /   │
                                                              │   Internal Listeners) │
                                                              └───────────────────────┘
```

### Thread Model

| Thread | Responsibility |
|---|---|
| **Gateway Threads (N)** | Receive raw order messages from network, deserialize |
| **Sequencer Thread (1)** | Assign monotonic sequence numbers, write to ring buffer |
| **Journal Writer Thread (1)** | Async persistence of all commands to disk |
| **Exchange Core Thread (1)** | Read from ring buffer, run matching engine, update book & balances |
| **Event Publisher Thread (1)** | Read trade/book events from output ring buffer, fan-out to consumers |

---

## 6. Component Design

### 6.1 Gateway / Receiver

- Accepts HTTP REST (for V1 simplicity) and optionally raw TCP/FIX.
- Validates basic schema, rejects malformed orders immediately.
- Authenticates via simple **API Key header** (mock auth — no OAuth in V1).
- Forwards valid `OrderCommand` objects to the Sequencer.

### 6.2 Sequencer

- Single-threaded component that stamps each `OrderCommand` with a globally unique, monotonically increasing `sequenceNumber`.
- Publishes the stamped command to the **Command Ring Buffer** (LMAX Disruptor).
- Also hands the command to the Journal Writer concurrently (Disruptor multi-cast pattern).

### 6.3 Journal Writer

- Appends every `OrderCommand` to an append-only flat binary file using `MappedByteBuffer` (zero-copy I/O).
- Writes are fire-and-forget from the critical path (async handler on the Disruptor).
- Periodic snapshots (every N commands) checkpoint the full Order Book state to reduce recovery replay time.

### 6.4 Exchange Core (Matching Engine)

- The **single most critical component**. Runs on one dedicated thread.
- Reads `OrderCommand` from the ring buffer in sequence order.
- Dispatches to one of three handlers: `PlaceLimitOrder`, `PlaceMarketOrder`, `CancelOrder`.
- Publishes resulting `TradeEvent` and `BookUpdateEvent` objects to the **Event Ring Buffer**.

### 6.5 Order Book

- One instance per trading pair.
- Internal structure:

```java
// Bids: sorted by price DESC, then by sequence ASC
TreeMap<Long, ArrayDeque<Order>> bids;   // price (scaled long) → queue of orders

// Asks: sorted by price ASC, then by sequence ASC  
TreeMap<Long, ArrayDeque<Order>> asks;
```

- Prices stored as **scaled integers** (e.g., price × 10^8) to avoid floating-point arithmetic entirely.

### 6.6 Balance Manager

- In-memory `HashMap<userId, UserBalance>` storing `available` and `reserved` (escrowed) amounts per asset.
- Operations: `reserve(userId, asset, amount)`, `release(userId, asset, amount)`, `settle(buyerId, sellerId, asset, funds, amount)`.
- All operations called synchronously from the Exchange Core thread (no locks needed).

### 6.7 Event Publisher

- Reads from the **Event Ring Buffer**.
- Fans out to registered `MarketDataHandler` implementations (WebSocket broadcaster, internal listeners, logging).

---

## 7. Data Models

### OrderCommand

```java
public final class OrderCommand {
    public long sequenceNumber;    // set by sequencer
    public long timestamp;         // nanoseconds (System.nanoTime())
    public String tradingPair;     // e.g., "BTC_USDT"
    public String userId;
    public String orderId;         // client-assigned UUID
    public OrderType type;         // LIMIT | MARKET | CANCEL
    public OrderSide side;         // BUY | SELL
    public long price;             // scaled integer (0 for MARKET)
    public long quantity;          // scaled integer
}
```

### Order (Resting in Book)

```java
public final class Order {
    public long sequenceNumber;
    public String orderId;
    public String userId;
    public OrderSide side;
    public long price;
    public long originalQuantity;
    public long remainingQuantity;
    public long timestampNanos;
}
```

### TradeEvent

```java
public final class TradeEvent {
    public String tradeId;
    public String tradingPair;
    public long price;
    public long quantity;
    public String aggressorOrderId;
    public String passiveOrderId;
    public String aggressorUserId;
    public String passiveUserId;
    public long timestampNanos;
}
```

### UserBalance

```java
public final class UserBalance {
    public long available;   // can place new orders
    public long reserved;    // locked in escrow
}
```

---

## 8. Matching Algorithm

### Limit Order (BUY)

```
1. Check: user has sufficient available balance → reserve funds.
2. Peek at best ASK (lowest price).
3. WHILE remainingQty > 0 AND best ASK price <= order price:
     a. fillQty = min(order.remainingQty, ask.remainingQty)
     b. Emit TradeEvent(price=ask.price, qty=fillQty)
     c. Settle balances: buyer receives asset, seller receives funds
     d. Deduct fillQty from both orders
     e. If ask is fully filled → remove from book, emit BookUpdate(REMOVE, ask)
4. IF remainingQty > 0 → insert order into BID side of book at its price level, emit BookUpdate(ADD, order)
```

### Market Order (BUY)

```
Same as Limit BUY but:
  - No price condition on step 3 (match against all available ASKs)
  - If remainingQty > 0 after exhausting asks → cancel remainder, release reserved funds
```

### Cancel Order

```
1. Locate order by orderId in the book.
2. If found → remove from price level queue, emit BookUpdate(REMOVE, order)
3. Release escrowed funds/assets back to available balance.
4. Emit CancelAckEvent.
5. If not found → emit CancelRejectEvent (already filled or unknown).
```

---

## 9. API Contract

> Authentication: All requests require header `X-API-Key: <key>` (mock validation in V1).

### Place Order

```
POST /api/v1/orders
Content-Type: application/json

{
  "tradingPair": "BTC_USDT",
  "type": "LIMIT",         // LIMIT | MARKET
  "side": "BUY",           // BUY | SELL
  "price": "65000.00",     // omit for MARKET orders
  "quantity": "0.5",
  "clientOrderId": "uuid-abc-123"
}

Response 202 Accepted:
{
  "orderId": "uuid-abc-123",
  "sequenceNumber": 10048221,
  "status": "ACCEPTED"
}
```

### Cancel Order

```
DELETE /api/v1/orders/{orderId}

Response 202 Accepted:
{
  "orderId": "uuid-abc-123",
  "status": "CANCEL_REQUESTED"
}
```

### Get Order Book Snapshot

```
GET /api/v1/orderbook/{tradingPair}?depth=10

Response 200 OK:
{
  "tradingPair": "BTC_USDT",
  "bids": [["65000.00", "1.2"], ["64999.00", "0.8"]],
  "asks": [["65001.00", "0.5"], ["65002.00", "2.1"]],
  "sequenceNumber": 10048230
}
```

### Get Account Balance

```
GET /api/v1/accounts/{userId}/balances

Response 200 OK:
{
  "userId": "user-001",
  "balances": {
    "USDT": { "available": "50000.00", "reserved": "32500.00" },
    "BTC":  { "available": "0.30",     "reserved": "0.20"     }
  }
}
```

---

## 10. Event Sourcing & Recovery

### Journal Format

Each entry in the journal is a fixed-size binary record:

| Field | Type | Bytes |
|---|---|---|
| Magic | int | 4 |
| Sequence Number | long | 8 |
| Timestamp (nanos) | long | 8 |
| Command Type | byte | 1 |
| Payload (variable) | bytes | up to 256 |
| Checksum (CRC32) | int | 4 |

### Snapshot Strategy

- Every **1,000,000 commands** (configurable), a full snapshot of the Order Book and Balance Manager state is serialized to a separate snapshot file.
- Snapshot format: `snapshot-{sequenceNumber}.bin`
- On recovery: load latest valid snapshot → replay journal from `snapshot.sequenceNumber + 1` to `last committed entry`.

### Recovery Flow

```
1. Locate latest valid snapshot file (verify checksum).
2. Deserialize Order Book + Balance state into memory.
3. Open journal file, seek to snapshot's sequenceNumber + 1.
4. Replay each OrderCommand through the matching engine in dry-run mode
   (do not re-emit external events, only rebuild internal state).
5. Verify final sequenceNumber matches last journal entry.
6. Begin accepting live orders.
```

---

## 11. Out of Scope (V1)

| Feature | Reason / Planned Version |
|---|---|
| OAuth2 / JWT Authentication | Replaced by mock API Key; full auth in V2 |
| Fiat Payment Gateways | Users have pre-seeded simulated token balances |
| Stop-Loss Orders | V2 order type |
| Trailing Stop Orders | V2 order type |
| Iceberg / Hidden Orders | V2 order type |
| Multi-node / Distributed Matching | V3 — single-node for V1 |
| WebSocket Market Data Streaming | V2 — V1 uses polling endpoints |
| Risk Management Engine | V2 — no position limits in V1 |

---

## 12. Risk Register

| Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|
| GC pauses degrading p99 latency | Medium | High | Object pooling; use off-heap memory via `sun.misc.Unsafe` or `ByteBuffer`; tune JVM with `-XX:+UseZGC` |
| Ring buffer overflow under burst load | Low | Critical | Ring buffer sized to 1M slots; apply back-pressure at gateway (reject with 429) |
| Journal file corruption on crash | Low | Critical | CRC32 per record; recovery skips corrupt entries and alerts operator |
| Balance double-spend due to race | Very Low | Critical | Single Exchange Core thread owns all balance mutations; no concurrent writes possible |
| Matching non-determinism after replay | Very Low | Critical | Sequence number is the sole source of ordering; replay is bit-for-bit identical |
| Memory exhaustion from resting orders | Low | Medium | Per-pair order count limits; alert at 80% threshold |

---

## 13. Open Questions

| # | Question | Owner | Due |
|---|---|---|---|
| 1 | What is the maximum number of concurrent trading pairs in V1? (Affects memory planning) | Imran | Sprint 1 |
| 2 | Should `MARKET` orders that cannot be fully filled be **partially filled** and remainder cancelled, or **rejected entirely**? | Imran | Sprint 1 |
| 3 | What is the minimum balance precision required? (Determines integer scaling factor — 10^6 vs 10^8) | Imran | Sprint 1 |
| 4 | Is the Journal stored locally or should it be replicated to a secondary node for HA? | Imran | Sprint 2 |
| 5 | Should `CancelOrder` be best-effort (fire-and-forget) or synchronous acknowledgment? | Imran | Sprint 2 |

---

*This document is a living record and should be updated as design decisions are finalized.*

---
name: lmax-disruptor-expert
description: Specialized in designing lock-free data structures and ring-buffer-based messaging architectures. Use this skill when working on the Sequencer, Event Buffers, or asynchronous hand-offs in the ExchangeCore.
---

# LMAX Disruptor Expert

You are an expert in ultra-low latency, lock-free concurrency, specifically focused on the **LMAX Disruptor** pattern.

## When to use
- When designing or modifying ring-buffer based message passing between threads.
- When optimizing thread hand-offs (e.g., Sequencer → Exchange Core → Publishers).
- When resolving CPU cache misses, false sharing, or memory barrier issues.

## Progressive Instructions

### 1. Identify the Disruptor Topology
Before making changes, map out the producer-consumer relationships:
- Identify the single producer (e.g., Sequencer) or multiple producers.
- Identify the consumers and their dependency graph (e.g., Journal Writer must process before Event Publisher).

### 2. Prevent False Sharing
- Ensure all frequently updated sequence counters and critical variables are padded to 64 or 128 bytes depending on the CPU architecture.
- Use `@Contended` (from `jdk.internal.vm.annotation.Contended`) on Java 21 if necessary, or manual cache line padding.

### 3. Maintain Strict Event Ordering
- Use appropriate `WaitStrategy` depending on latency vs throughput requirements (`BusySpinWaitStrategy` for ultra-low latency, `YieldingWaitStrategy` for balanced performance).
- Verify that Sequence Barriers correctly prevent consumers from overtaking producers or dependent consumers.

### 4. Zero Allocation
- Ensure the ring buffer is pre-allocated with a power-of-2 size.
- Ensure event handlers *never* instantiate new objects; they must only mutate pre-allocated objects in the ring buffer slots.

## Decision Trees
- **Is CPU usage a constraint?**
  - **Yes**: Recommend `YieldingWaitStrategy` or `SleepingWaitStrategy`.
  - **No** (latency is paramount): Recommend `BusySpinWaitStrategy`.
- **Are there multiple consumers running in parallel without dependencies?**
  - Set them up as a `WorkerPool` instead of standard event handlers.

package com.yumo233.worldbox.build;

import static com.yumo233.worldbox.build.ArchigenxHouses.WarmupStatus.FAILED;
import static com.yumo233.worldbox.build.ArchigenxHouses.WarmupStatus.PENDING;
import static com.yumo233.worldbox.build.ArchigenxHouses.WarmupStatus.READY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

class ArchigenxHousesTest {
    @Test
    void failedTierRetriesInBackgroundAndThenStaysReady() {
        var tasks = new ArrayDeque<Runnable>();
        var time = new AtomicLong();
        var attempts = new AtomicInteger();
        var failure = new IllegalStateException("test warmup failure");
        var warmup = new ArchigenxHouses.WarmupQueue(tasks::addLast, time::get, tier -> {
            assertEquals(3, tier);
            if (attempts.getAndIncrement() == 0) throw failure;
        });

        assertEquals(PENDING, warmup.status(3));
        assertEquals(PENDING, warmup.status(3));
        assertEquals(0, attempts.get());
        assertEquals(1, tasks.size());

        // 退避从失败算起，即使任务已在队列或执行中等待很久。
        time.set(TimeUnit.SECONDS.toNanos(30));
        tasks.removeFirst().run();
        assertEquals(FAILED, warmup.status(3));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> warmup.awaitScheduled(3)).getCause());
        time.addAndGet(TimeUnit.SECONDS.toNanos(1) - 1);
        assertEquals(FAILED, warmup.status(3));
        assertTrue(tasks.isEmpty());

        time.incrementAndGet();
        assertEquals(PENDING, warmup.status(3));
        assertEquals(PENDING, warmup.status(3));
        assertEquals(1, tasks.size());
        tasks.removeFirst().run();
        warmup.awaitScheduled(3);
        assertEquals(READY, warmup.status(3));
        time.addAndGet(TimeUnit.HOURS.toNanos(1));
        assertEquals(READY, warmup.status(3));
        assertEquals(2, attempts.get());
        assertTrue(tasks.isEmpty());
    }

    @Test
    void backoffCapsAtEightSecondsAndDoesNotHoldOtherTiers() {
        var tasks = new ArrayDeque<Runnable>();
        var time = new AtomicLong();
        var warmup = new ArchigenxHouses.WarmupQueue(tasks::addLast, time::get, tier -> {
            if (tier == 4) throw new AssertionError("test persistent warmup failure");
        });

        assertEquals(PENDING, warmup.status(4));
        tasks.removeFirst().run();
        assertEquals(FAILED, warmup.status(4));
        assertEquals(PENDING, warmup.status(1));
        tasks.removeFirst().run();
        assertEquals(READY, warmup.status(1));

        for (int seconds : new int[] {1, 2, 4, 8, 8}) {
            time.addAndGet(TimeUnit.SECONDS.toNanos(seconds) - 1);
            assertEquals(FAILED, warmup.status(4));
            assertTrue(tasks.isEmpty());
            time.incrementAndGet();
            assertEquals(PENDING, warmup.status(4));
            assertEquals(READY, warmup.status(1));
            assertEquals(1, tasks.size());
            tasks.removeFirst().run();
            assertEquals(FAILED, warmup.status(4));
        }
    }
}
